package in.devos.browser;

import in.devos.browser.ai.ModelDownloadVerifier;
import in.devos.browser.ai.ModelDownloadVerifier.ContentRange;
import in.devos.browser.ai.ModelDownloadVerifier.IntegrityRecord;
import in.devos.browser.ai.ModelDownloadVerifier.IntegrityResult;
import in.devos.browser.ai.ModelDownloadVerifier.IntegrityStatus;
import in.devos.browser.ai.ModelDownloadVerifier.PartialMeta;
import in.devos.browser.ai.ModelDownloadVerifier.ResumeAction;
import in.devos.browser.ai.ModelDownloadVerifier.ResumeDecision;
import in.devos.browser.privacy.PinnedHttpsClient;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;

/**
 * Pure-Java regression suite for {@link ModelDownloadVerifier}:
 * verifies SHA-256 checking, honest unverified handling, atomic replacement/rollback,
 * pinned HTTPS redirect validation, DNS rebinding / mixed-IP rejection, Content-Range and
 * validator resume checks, truncation, 412/416, and pause/resume.
 */
public final class ModelDownloadVerifierTest {
    private static final String MODEL_URL = "https://models.example/resolve/abc/model.gguf";
    private static final String CDN_URL = "https://cdn.example/blobs/model.gguf";

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("browseros-model-verify-");
        try {
            testSha256HelpersAndContentRangeParser();
            testValidDownloadAndVerifiedSidecar(tmp);
            testMissingMetadataRefusedOrHonestUnverified(tmp);
            testMismatchedSha256AndInvalidMetadataPreserveTarget(tmp);
            testRedirectsAndDnsPinning(tmp);
            testResumeValidationAndChangedUpstream(tmp);
            testTruncationOversizedAndPreconditionResponses(tmp);
            testInterruptAndResumeCompletesVerified(tmp);
            System.out.println("ModelDownloadVerifierTest passed");
        } finally {
            deleteTree(tmp.toFile());
        }
    }

    private static void testSha256HelpersAndContentRangeParser() {
        String valid = "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a";
        assert ModelDownloadVerifier.isValidSha256Hex(valid);
        assert ModelDownloadVerifier.isValidSha256Hex(valid.toUpperCase(Locale.ROOT));
        assert !ModelDownloadVerifier.isValidSha256Hex("");
        assert !ModelDownloadVerifier.isValidSha256Hex(valid.substring(0, 63));
        assert !ModelDownloadVerifier.isValidSha256Hex(valid.substring(0, 63) + "g");
        assert ModelDownloadVerifier.hasInvalidSha256Metadata("not-a-hash");
        assert !ModelDownloadVerifier.hasInvalidSha256Metadata("");

        ContentRange cr = ModelDownloadVerifier.parseContentRange("bytes 10-19/100");
        assert cr != null && !cr.unsatisfied && cr.start == 10 && cr.end == 19 && cr.total == 100 && cr.length() == 10;
        ContentRange star = ModelDownloadVerifier.parseContentRange("bytes 0-4/*");
        assert star != null && star.total == -1L && star.length() == 5;
        ContentRange unsat = ModelDownloadVerifier.parseContentRange("bytes */42");
        assert unsat != null && unsat.unsatisfied && unsat.total == 42;
        assert ModelDownloadVerifier.parseContentRange("bytes 20-10/100") == null;
        assert ModelDownloadVerifier.parseContentRange("bytes 10-100/100") == null;
        assert ModelDownloadVerifier.parseContentRange("items 0-5/10") == null;
        assert ModelDownloadVerifier.parseContentRange("bytes 0-5/10\r\nX: y") == null;
    }

    private static void testValidDownloadAndVerifiedSidecar(Path tmp) throws Exception {
        byte[] payload = "GGUF-valid-model-payload-0123456789".getBytes(StandardCharsets.UTF_8);
        String sha = sha256Hex(payload);
        File part = tmp.resolve("valid.gguf.part").toFile();
        File target = tmp.resolve("valid.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        IntegrityResult res = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, sha, payload.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, payload).header("ETag", "\"v1\""),
            null
        );
        assert res.isVerified() : "Expected verified: " + res.status + " " + res.message;
        assert res.promoted && res.status == IntegrityStatus.VERIFIED;
        assert res.computedSha256.equals(sha);
        assert Arrays.equals(payload, Files.readAllBytes(target.toPath()));
        assert !part.exists();
        assert !ModelDownloadVerifier.metaFileFor(part).exists();
        assert ModelDownloadVerifier.isTargetVerified(target);
        IntegrityRecord rec = IntegrityRecord.load(ModelDownloadVerifier.integrityFileFor(target));
        assert rec != null && rec.status == IntegrityStatus.VERIFIED && rec.matchesTarget(target, sha);
    }

    private static void testMissingMetadataRefusedOrHonestUnverified(Path tmp) throws Exception {
        byte[] good = "known-good-verified".getBytes(StandardCharsets.UTF_8);
        String goodSha = sha256Hex(good);
        File part = tmp.resolve("nometa.gguf.part").toFile();
        File target = tmp.resolve("nometa.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        // First install verified target.
        IntegrityResult seeded = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, good.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, good).header("ETag", "\"good\""), null);
        assert seeded.isVerified();

        // Missing metadata with allowUnverified=false refuses without hitting network or touching target.
        AtomicInteger calls = new AtomicInteger();
        IntegrityResult refused = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, "", 0L, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> {
                calls.incrementAndGet();
                return new FakeHttpsConn(url, 200, "new".getBytes(StandardCharsets.UTF_8));
            }, null);
        assert calls.get() == 0;
        assert !refused.promoted && refused.status == IntegrityStatus.UNVERIFIED_NO_METADATA;
        assert Arrays.equals(good, Files.readAllBytes(target.toPath()));

        // Even with allowUnverified=true, an unverified download MUST NOT overwrite a verified target.
        byte[] other = "unverified-bytes".getBytes(StandardCharsets.UTF_8);
        IntegrityResult blockedOverwrite = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, "", 0L, part, target, true, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, other).header("ETag", "\"u1\""), null);
        assert !blockedOverwrite.promoted && blockedOverwrite.status == IntegrityStatus.UNVERIFIED_NO_METADATA;
        assert Arrays.equals(good, Files.readAllBytes(target.toPath()));

        // On a fresh target with explicit opt-in, result is honestly UNVERIFIED_NO_METADATA (never VERIFIED).
        File freshTarget = tmp.resolve("fresh-unverified.gguf").toFile();
        File freshPart = tmp.resolve("fresh-unverified.gguf.part").toFile();
        IntegrityResult optIn = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, "", 0L, freshPart, freshTarget, true, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, other).header("ETag", "\"u2\""), null);
        assert optIn.promoted && !optIn.isVerified() && optIn.status == IntegrityStatus.UNVERIFIED_NO_METADATA;
        assert optIn.message.contains("UNVERIFIED");
        assert !ModelDownloadVerifier.isTargetVerified(freshTarget);

        // User local import without catalog SHA-256 is honestly labeled USER_IMPORTED and cannot overwrite verified target.
        File userSrc = tmp.resolve("user-model.bin").toFile();
        Files.write(userSrc.toPath(), other);
        Files.copy(userSrc.toPath(), part.toPath());
        IntegrityResult blockedImport = ModelDownloadVerifier.finalizeDownload(
            part, target, ModelDownloadVerifier.metaFileFor(part), "", 0L, "local-import", false, true);
        assert !blockedImport.promoted && Arrays.equals(good, Files.readAllBytes(target.toPath()));

        File importTarget = tmp.resolve("imported.gguf").toFile();
        File importPart = tmp.resolve("imported.gguf.part").toFile();
        Files.copy(userSrc.toPath(), importPart.toPath());
        IntegrityResult okImport = ModelDownloadVerifier.finalizeDownload(
            importPart, importTarget, ModelDownloadVerifier.metaFileFor(importPart), "", 0L, "local-import", false, true);
        assert okImport.promoted && !okImport.isVerified() && okImport.status == IntegrityStatus.USER_IMPORTED;
    }

    private static void testMismatchedSha256AndInvalidMetadataPreserveTarget(Path tmp) throws Exception {
        byte[] good = "known-good-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] bad = "tampered-bytes!!".getBytes(StandardCharsets.UTF_8);
        String goodSha = sha256Hex(good);
        File part = tmp.resolve("mismatch.gguf.part").toFile();
        File target = tmp.resolve("mismatch.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        assert ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, good.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, good).header("ETag", "\"g\""), null).isVerified();

        IntegrityResult badHash = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, bad.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, bad).header("ETag", "\"b\""), null);
        assert !badHash.promoted && badHash.status == IntegrityStatus.MISMATCH;
        assert !part.exists();
        assert Arrays.equals(good, Files.readAllBytes(target.toPath()));
        assert ModelDownloadVerifier.isTargetVerified(target);

        IntegrityResult badMeta = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, "not-64-hex", 0L, part, target, true, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, bad), null);
        assert !badMeta.promoted && badMeta.status == IntegrityStatus.INVALID_METADATA;
        assert Arrays.equals(good, Files.readAllBytes(target.toPath()));
    }

    private static void testRedirectsAndDnsPinning(Path tmp) throws Exception {
        byte[] payload = "redirected-model-ok".getBytes(StandardCharsets.UTF_8);
        String sha = sha256Hex(payload);
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        InetAddress loopback = InetAddress.getByAddress("models.example", new byte[]{127, 0, 0, 1});

        // Valid HTTPS redirect disconnects hop 0 and verifies hop 1.
        FakeHttpsConn hop0 = new FakeHttpsConn(new URL(MODEL_URL), 302, new byte[0]).header("Location", CDN_URL);
        FakeHttpsConn hop1 = new FakeHttpsConn(new URL(CDN_URL), 200, payload).header("ETag", "\"cdn-v1\"");
        AtomicInteger idx = new AtomicInteger();
        ModelDownloadVerifier.OpenedResponse resp = ModelDownloadVerifier.openPinnedWithRedirects(
            MODEL_URL, 2000, 2000, 5, 10L, "\"cdn-v1\"", null,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> idx.getAndIncrement() == 0 ? hop0 : hop1);
        assert resp.statusCode == 200 && resp.finalUrl.equals(CDN_URL);
        assert hop0.disconnected;
        assert "bytes=10-".equals(hop1.requestHeaders.get("range"));
        assert "\"cdn-v1\"".equals(hop1.requestHeaders.get("if-range"));
        resp.connection.disconnect();

        // Malicious redirect targets fail closed.
        String[] badTargets = new String[]{
            "http://cdn.example/insecure.gguf",
            "https://127.0.0.1/local.gguf",
            "https://10.0.0.5/lan.gguf",
            "https://100.64.0.1/cgnat.gguf",
            "https://cdn.example/a\r\nb.gguf"
        };
        for (String loc : badTargets) {
            FakeHttpsConn r0 = new FakeHttpsConn(new URL(MODEL_URL), 302, new byte[0]).header("Location", loc);
            boolean threw = false;
            try {
                ModelDownloadVerifier.openPinnedWithRedirects(
                    MODEL_URL, 2000, 2000, 5, 0L, null, null,
                    host -> new InetAddress[]{pub}, null,
                    (url, pinned, host, ct) -> r0);
            } catch (IOException expected) {
                threw = true;
            }
            assert threw : "Expected redirect block for " + loc;
            assert r0.disconnected;
        }

        // >5 redirects rejected.
        AtomicInteger hops = new AtomicInteger();
        boolean tooMany = false;
        try {
            ModelDownloadVerifier.openPinnedWithRedirects(
                MODEL_URL, 2000, 2000, 5, 0L, null, null,
                host -> new InetAddress[]{pub}, null,
                (url, pinned, host, ct) -> new FakeHttpsConn(url, 302, new byte[0])
                    .header("Location", "https://cdn.example/h" + hops.incrementAndGet()));
        } catch (IOException expected) {
            tooMany = true;
        }
        assert tooMany && hops.get() == 6;

        // Mixed public+private DNS rejected.
        boolean mixedBlocked = false;
        try {
            ModelDownloadVerifier.openPinnedWithRedirects(
                MODEL_URL, 2000, 2000, 5, 0L, null, null,
                host -> new InetAddress[]{pub, loopback}, null,
                (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, payload));
        } catch (IOException expected) {
            mixedBlocked = true;
        }
        assert mixedBlocked;

        // DNS rebinding across redirect hop fails closed.
        AtomicInteger dnsStep = new AtomicInteger();
        FakeHttpsConn rebindHop0 = new FakeHttpsConn(new URL(MODEL_URL), 302, new byte[0]).header("Location", CDN_URL);
        boolean rebindBlocked = false;
        try {
            ModelDownloadVerifier.openPinnedWithRedirects(
                MODEL_URL, 2000, 2000, 5, 0L, null, null,
                host -> dnsStep.incrementAndGet() == 1 ? new InetAddress[]{pub} : new InetAddress[]{loopback},
                null,
                (url, pinned, host, ct) -> rebindHop0);
        } catch (IOException expected) {
            rebindBlocked = true;
        }
        assert rebindBlocked && rebindHop0.disconnected;

        // Full download over redirect succeeds and verifies.
        File part = tmp.resolve("redir.gguf.part").toFile();
        File target = tmp.resolve("redir.gguf").toFile();
        AtomicInteger dIdx = new AtomicInteger();
        IntegrityResult r = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, sha, payload.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> dIdx.getAndIncrement() == 0
                ? new FakeHttpsConn(url, 302, new byte[0]).header("Location", CDN_URL)
                : new FakeHttpsConn(url, 200, payload).header("ETag", "\"ok\""),
            null);
        assert r.isVerified();
    }

    private static void testResumeValidationAndChangedUpstream(Path tmp) throws Exception {
        String sha = sha256Hex("0123456789".getBytes(StandardCharsets.UTF_8));
        PartialMeta meta = new PartialMeta(MODEL_URL, sha, "\"v1\"", "Mon, 01 Jan 2024 00:00:00 GMT", 10L);

        // Valid 206 append.
        ResumeDecision ok = ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, "bytes 4-9/10", "\"v1\"", "Mon, 01 Jan 2024 00:00:00 GMT", 6L);
        assert ok.action == ResumeAction.APPEND_FROM_OFFSET && ok.startOffset == 4L && ok.expectedBodyBytes == 6L;

        // Changed ETag -> restart from zero.
        ResumeDecision changedEtag = ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, "bytes 4-9/10", "\"v2\"", "Mon, 01 Jan 2024 00:00:00 GMT", 6L);
        assert changedEtag.action == ResumeAction.RESTART_FROM_ZERO;

        // Weak ETag rejected for resume.
        ResumeDecision weakEtag = ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, "bytes 4-9/10", "W/\"v1\"", null, 6L);
        assert weakEtag.action == ResumeAction.RESTART_FROM_ZERO;

        // Changed Last-Modified -> restart from zero.
        PartialMeta lmMeta = new PartialMeta(MODEL_URL, sha, "", "Mon, 01 Jan 2024 00:00:00 GMT", 10L);
        ResumeDecision changedLm = ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, lmMeta, "bytes 4-9/10", "", "Tue, 02 Jan 2024 00:00:00 GMT", 6L);
        assert changedLm.action == ResumeAction.RESTART_FROM_ZERO;

        // Mismatched Content-Range offset or total size -> restart from zero.
        assert ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, "bytes 3-9/10", "\"v1\"", null, 7L).action == ResumeAction.RESTART_FROM_ZERO;
        assert ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, "bytes 4-11/12", "\"v1\"", null, 8L).action == ResumeAction.RESTART_FROM_ZERO;
        assert ModelDownloadVerifier.evaluateResponse(
            206, MODEL_URL, sha, 4L, meta, null, "\"v1\"", null, 6L).action == ResumeAction.RESTART_FROM_ZERO;

        // HTTP 200 on Range request writes cleanly from byte 0 (no append corruption).
        byte[] full = "FULL-NEW-CONTENT".getBytes(StandardCharsets.UTF_8);
        String fullSha = sha256Hex(full);
        File part = tmp.resolve("r200.gguf.part").toFile();
        File target = tmp.resolve("r200.gguf").toFile();
        Files.write(part.toPath(), "STALE".getBytes(StandardCharsets.UTF_8));
        new PartialMeta(MODEL_URL, fullSha, "\"old\"", "", 100L).save(ModelDownloadVerifier.metaFileFor(part));
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        IntegrityResult r200 = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, full).header("ETag", "\"new\""), null);
        assert r200.isVerified();
        assert Arrays.equals(full, Files.readAllBytes(target.toPath()));
    }

    private static void testTruncationOversizedAndPreconditionResponses(Path tmp) throws Exception {
        byte[] full = "0123456789ABCDEF".getBytes(StandardCharsets.UTF_8);
        String fullSha = sha256Hex(full);
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        // Truncated body (Content-Length 16, only 8 bytes delivered) fails and never promotes.
        File tPart = tmp.resolve("trunc.gguf.part").toFile();
        File tTarget = tmp.resolve("trunc.gguf").toFile();
        IntegrityResult trunc = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, tPart, tTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, Arrays.copyOf(full, 8), 16L)
                .header("ETag", "\"e\""), null);
        assert !trunc.promoted && trunc.status == IntegrityStatus.FAILED && !tTarget.exists();

        // 412 restarts from 0 and succeeds cleanly.
        File pPart = tmp.resolve("p412.gguf.part").toFile();
        File pTarget = tmp.resolve("p412.gguf").toFile();
        Files.write(pPart.toPath(), "STALE".getBytes(StandardCharsets.UTF_8));
        new PartialMeta(MODEL_URL, fullSha, "\"stale\"", "", full.length).save(ModelDownloadVerifier.metaFileFor(pPart));
        AtomicInteger calls = new AtomicInteger();
        IntegrityResult p412 = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, pPart, pTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> calls.getAndIncrement() == 0
                ? new FakeHttpsConn(url, 412, new byte[0])
                : new FakeHttpsConn(url, 200, full).header("ETag", "\"fresh\""), null);
        assert p412.isVerified() && calls.get() == 2;
        assert Arrays.equals(full, Files.readAllBytes(pTarget.toPath()));

        // 416 with matching complete .part + SHA-256 verifies existing partial directly.
        File cPart = tmp.resolve("p416.gguf.part").toFile();
        File cTarget = tmp.resolve("p416.gguf").toFile();
        Files.write(cPart.toPath(), full);
        new PartialMeta(MODEL_URL, fullSha, "\"done\"", "", full.length).save(ModelDownloadVerifier.metaFileFor(cPart));
        IntegrityResult p416 = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, cPart, cTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 416, new byte[0])
                .header("Content-Range", "bytes */" + full.length)
                .header("ETag", "\"done\""), null);
        assert p416.isVerified();
        assert Arrays.equals(full, Files.readAllBytes(cTarget.toPath()));
    }

    private static void testInterruptAndResumeCompletesVerified(Path tmp) throws Exception {
        byte[] full = new byte[150_000];
        for (int i = 0; i < full.length; i++) full[i] = (byte) (i * 31 + 7);
        String fullSha = sha256Hex(full);
        File part = tmp.resolve("resume.gguf.part").toFile();
        File target = tmp.resolve("resume.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        AtomicBoolean cancel = new AtomicBoolean(false);
        IntegrityResult paused = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, full).header("ETag", "\"res-v1\""),
            new ModelDownloadVerifier.ProgressCallback() {
                @Override public void onProgress(long downloadedBytes, long totalBytes) {
                    if (downloadedBytes >= 65_536) cancel.set(true);
                }
                @Override public boolean isCancelled() { return cancel.get(); }
            });
        assert paused.cancelled && !paused.promoted && !target.exists();
        long saved = part.length();
        assert saved >= 65_536 && saved < full.length;

        byte[] rest = Arrays.copyOfRange(full, (int) saved, full.length);
        IntegrityResult resumed = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> {
                FakeHttpsConn c = new FakeHttpsConn(url, 206, rest)
                    .header("ETag", "\"res-v1\"")
                    .header("Content-Range", "bytes " + saved + "-" + (full.length - 1) + "/" + full.length);
                return c;
            }, null);
        assert resumed.isVerified();
        assert Arrays.equals(full, Files.readAllBytes(target.toPath()));
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        byte[] d = MessageDigest.getInstance("SHA-256").digest(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format(Locale.ROOT, "%02x", b));
        return sb.toString();
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static final class FakeHttpsConn extends HttpsURLConnection {
        private final int status;
        private final byte[] body;
        private final long declaredLength;
        final Map<String, String> headers = new HashMap<>();
        final Map<String, String> requestHeaders = new HashMap<>();
        volatile boolean disconnected;

        FakeHttpsConn(URL url, int status, byte[] body) {
            this(url, status, body, body == null ? 0L : body.length);
        }

        FakeHttpsConn(URL url, int status, byte[] body, long declaredLength) {
            super(url);
            this.status = status;
            this.body = body == null ? new byte[0] : body;
            this.declaredLength = declaredLength;
        }

        FakeHttpsConn header(String name, String value) {
            headers.put(name.toLowerCase(Locale.ROOT), value);
            return this;
        }

        @Override public void setRequestProperty(String k, String v) {
            if (k != null && v != null) requestHeaders.put(k.toLowerCase(Locale.ROOT), v);
        }
        @Override public String getRequestProperty(String k) {
            return k == null ? null : requestHeaders.get(k.toLowerCase(Locale.ROOT));
        }
        @Override public int getResponseCode() { return status; }
        @Override public long getContentLengthLong() { return declaredLength; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public String getHeaderField(String name) {
            return name == null ? null : headers.get(name.toLowerCase(Locale.ROOT));
        }
        @Override public String getCipherSuite() { return "TLS_AES_128_GCM_SHA256"; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() throws SSLPeerUnverifiedException { return new Certificate[0]; }
        @Override public void disconnect() { disconnected = true; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
