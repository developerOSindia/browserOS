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
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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
            testCatalogSourcePinsAllEntries();
            testSha256HelpersAndContentRangeParser();
            testValidDownloadAndVerifiedSidecar(tmp);
            testMissingMetadataRefusedOrHonestUnverified(tmp);
            testMismatchedSha256AndInvalidMetadataPreserveTarget(tmp);
            testHttp404UnavailableArtifactPreservesTarget(tmp);
            testRedirectsAndDnsPinning(tmp);
            testResumeValidationAndChangedUpstream(tmp);
            testTruncationOversizedAndPreconditionResponses(tmp);
            testInterruptAndResumeCompletesVerified(tmp);
            testRollbackRestoresKnownGoodTargetWhenSidecarWriteFails(tmp);
            System.out.println("ModelDownloadVerifierTest passed");
        } finally {
            deleteTree(tmp.toFile());
        }
    }

    private static void testCatalogSourcePinsAllEntries() throws Exception {
        Pattern pinnedHfUrl = Pattern.compile("^https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/[^\\s]+\\.gguf$");

        String localSrc = new String(
            Files.readAllBytes(Path.of("android/src/in/devos/browser/ai/LocalModelManager.java")),
            StandardCharsets.UTF_8);
        int localStart = localSrc.indexOf("public static final List<DownloadableModel> CATALOG");
        int localEnd = localSrc.indexOf("));", localStart);
        assert localStart >= 0 && localEnd > localStart : "Could not locate LocalModelManager.CATALOG";
        String localBlock = localSrc.substring(localStart, localEnd);
        int localTotal = countOccurrences(localBlock, "new DownloadableModel(");
        assert localTotal == 14 : "Expected 14 LocalModelManager.CATALOG entries, got " + localTotal;
        assert !localBlock.contains("/resolve/main/") : "LocalModelManager.CATALOG must not reference /resolve/main/";

        Pattern localEntry = Pattern.compile(
            "new DownloadableModel\\(\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*" +
            "(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*(\\d+)L\\s*\\)",
            Pattern.DOTALL);
        Matcher lm = localEntry.matcher(localBlock);
        int localMatched = 0;
        boolean foundSmolLocal = false;
        while (lm.find()) {
            String id = lm.group(1);
            String filename = lm.group(3);
            String url = lm.group(4);
            long sizeMb = Long.parseLong(lm.group(5));
            String license = lm.group(7);
            String sha = lm.group(8);
            long sizeBytes = Long.parseLong(lm.group(9));
            assert pinnedHfUrl.matcher(url).matches() : "Unpinned or invalid URL for " + id + ": " + url;
            assert ModelDownloadVerifier.isValidSha256Hex(sha) : "Invalid SHA-256 for " + id + ": " + sha;
            assert sizeBytes > 0L : "Expected positive sizeBytes for " + id;
            assert Math.abs(sizeMb * 1024L * 1024L - sizeBytes) <= 1024L * 1024L
                : "sizeMb mismatch for " + id + ": " + sizeMb + " vs " + sizeBytes;
            if ("smollm2-360m".equals(id)) {
                assert "smollm2-360m-instruct-q8_0.gguf".equals(filename);
                assert "Apache-2.0".equals(license);
                assert sizeMb == 369L && sizeBytes == 386404992L;
                assert "48ab3034d0dd401fbc721eb1df3217902fee7dab9078992d66431f09b7750201".equals(sha);
                assert url.contains("/resolve/593b5a2e04c8f3e4ee880263f93e0bd2901ad47f/smollm2-360m-instruct-q8_0.gguf");
                foundSmolLocal = true;
            }
            localMatched++;
        }
        assert localMatched == 14 && foundSmolLocal : "Expected 14/14 pinned LocalModelManager entries, got " + localMatched;

        String catSrc = new String(
            Files.readAllBytes(Path.of("android/src/in/devos/browser/ai/ModelCatalog.java")),
            StandardCharsets.UTF_8);
        int catStart = catSrc.indexOf("public static final List<Entry> MODELS");
        int catEnd = catSrc.indexOf("));", catStart);
        assert catStart >= 0 && catEnd > catStart : "Could not locate ModelCatalog.MODELS";
        String catBlock = catSrc.substring(catStart, catEnd);
        int catTotal = countOccurrences(catBlock, "new Entry(");
        assert catTotal == 7 : "Expected 7 ModelCatalog.MODELS entries, got " + catTotal;
        assert !catBlock.contains("/resolve/main/") : "ModelCatalog.MODELS must not reference /resolve/main/";

        Pattern catEntry = Pattern.compile(
            "new Entry\\(\\s*\"([^\"]+)\"\\s*,\\s*\"[^\"]+\"\\s*,\\s*\"[^\"]+\"\\s*,\\s*\"([^\"]+)\"\\s*,\\s*" +
            "(\\d+)\\s*,\\s*(\\d+)\\s*,\\s*\"([^\"]+)\"\\s*,\\s*\"[^\"]*\"\\s*,\\s*\"([^\"]*)\"\\s*,\\s*(\\d+)L\\s*,\\s*\"([^\"]*)\"\\s*\\)",
            Pattern.DOTALL);
        Matcher cm = catEntry.matcher(catBlock);
        int catMatched = 0;
        boolean foundSmolCat = false;
        while (cm.find()) {
            String name = cm.group(1);
            String quant = cm.group(2);
            long sizeMb = Long.parseLong(cm.group(3));
            String license = cm.group(5);
            String sha = cm.group(6);
            long sizeBytes = Long.parseLong(cm.group(7));
            String url = cm.group(8);
            assert pinnedHfUrl.matcher(url).matches() : "Unpinned or invalid URL for " + name + ": " + url;
            assert ModelDownloadVerifier.isValidSha256Hex(sha) : "Invalid SHA-256 for " + name + ": " + sha;
            assert sizeBytes > 0L : "Expected positive sizeBytes for " + name;
            assert Math.abs(sizeMb * 1024L * 1024L - sizeBytes) <= 1024L * 1024L
                : "sizeMb mismatch for " + name + ": " + sizeMb + " vs " + sizeBytes;
            if ("SmolLM2 360M Instruct".equals(name)) {
                assert "Q8_0".equals(quant);
                assert "Apache-2.0".equals(license);
                assert sizeMb == 369L && sizeBytes == 386404992L;
                assert "48ab3034d0dd401fbc721eb1df3217902fee7dab9078992d66431f09b7750201".equals(sha);
                assert url.contains("/resolve/593b5a2e04c8f3e4ee880263f93e0bd2901ad47f/smollm2-360m-instruct-q8_0.gguf");
                foundSmolCat = true;
            }
            catMatched++;
        }
        assert catMatched == 7 && foundSmolCat : "Expected 7/7 pinned ModelCatalog entries, got " + catMatched;
    }

    private static int countOccurrences(String haystack, String needle) {
        int count = 0;
        int idx = 0;
        while ((idx = haystack.indexOf(needle, idx)) >= 0) {
            count++;
            idx += needle.length();
        }
        return count;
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

    private static void testHttp404UnavailableArtifactPreservesTarget(Path tmp) throws Exception {
        byte[] good = "known-good-before-404".getBytes(StandardCharsets.UTF_8);
        String goodSha = sha256Hex(good);
        File part = tmp.resolve("http404.gguf.part").toFile();
        File target = tmp.resolve("http404.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        assert ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, good.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, good).header("ETag", "\"ok\""), null).isVerified();

        IntegrityResult notFound = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, good.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 404, new byte[0]), null);
        assert !notFound.promoted && notFound.status == IntegrityStatus.FAILED;
        assert notFound.message.contains("404") : "Expected 404 error message, got: " + notFound.message;
        assert Arrays.equals(good, Files.readAllBytes(target.toPath()));
        assert ModelDownloadVerifier.isTargetVerified(target);

        File freshPart = tmp.resolve("fresh404.gguf.part").toFile();
        File freshTarget = tmp.resolve("fresh404.gguf").toFile();
        IntegrityResult freshNotFound = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, goodSha, good.length, freshPart, freshTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 404, new byte[0]), null);
        assert !freshNotFound.promoted && freshNotFound.status == IntegrityStatus.FAILED;
        assert freshNotFound.message.contains("404");
        assert !freshTarget.exists() && !freshPart.exists();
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

        // Oversized response (more bytes than expected/declared) is discarded and preserves existing target.
        File oPart = tmp.resolve("over.gguf.part").toFile();
        File oTarget = tmp.resolve("over.gguf").toFile();
        assert ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, oPart, oTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, full).header("ETag", "\"good\""), null).isVerified();
        byte[] oversized = Arrays.copyOf(full, full.length + 5);
        IntegrityResult over = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, fullSha, full.length, oPart, oTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, oversized, -1L).header("ETag", "\"over\""), null);
        assert !over.promoted && over.status == IntegrityStatus.FAILED;
        assert !oPart.exists();
        assert Arrays.equals(full, Files.readAllBytes(oTarget.toPath()));
        assert ModelDownloadVerifier.isTargetVerified(oTarget);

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

    private static void testRollbackRestoresKnownGoodTargetWhenSidecarWriteFails(Path tmp) throws Exception {
        byte[] v1 = "known-good-model-v1-content".getBytes(StandardCharsets.UTF_8);
        byte[] v2 = "replacement-model-v2-bytes!".getBytes(StandardCharsets.UTF_8);
        String v1Sha = sha256Hex(v1);
        String v2Sha = sha256Hex(v2);
        File part = tmp.resolve("rollback.gguf.part").toFile();
        File target = tmp.resolve("rollback.gguf").toFile();
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});

        IntegrityResult seeded = ModelDownloadVerifier.downloadAndVerify(
            MODEL_URL, v1Sha, v1.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, v1).header("ETag", "\"v1\""), null);
        assert seeded.isVerified();

        // Block writePropertiesAtomically(integrityFile) by placing a non-empty directory at <target>.integrity.tmp.
        File integrityFile = ModelDownloadVerifier.integrityFileFor(target);
        File blockingTmpDir = new File(integrityFile.getParentFile(), integrityFile.getName() + ".tmp");
        assert blockingTmpDir.mkdirs();
        File blockerChild = new File(blockingTmpDir, "lock");
        Files.write(blockerChild.toPath(), "x".getBytes(StandardCharsets.UTF_8));
        try {
            IntegrityResult failed = ModelDownloadVerifier.downloadAndVerify(
                MODEL_URL, v2Sha, v2.length, part, target, false, 2000, 2000, 5,
                host -> new InetAddress[]{pub}, null,
                (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, v2).header("ETag", "\"v2\""), null);
            assert !failed.promoted && failed.status == IntegrityStatus.FAILED;
            assert failed.message.contains("existing file preserved") : "Unexpected message: " + failed.message;
            assert Arrays.equals(v1, Files.readAllBytes(target.toPath())) : "Target was not rolled back to v1";
            assert ModelDownloadVerifier.isTargetVerified(target) : "Original VERIFIED sidecar was not restored";
            IntegrityRecord rec = IntegrityRecord.load(integrityFile);
            assert rec != null && rec.status == IntegrityStatus.VERIFIED && rec.matchesTarget(target, v1Sha);
            assert !ModelDownloadVerifier.backupFileFor(target).exists();
        } finally {
            deleteTree(blockingTmpDir);
        }

        // Also verify rollback when no prior target existed leaves no orphaned target file behind.
        File freshPart = tmp.resolve("rollback-fresh.gguf.part").toFile();
        File freshTarget = tmp.resolve("rollback-fresh.gguf").toFile();
        File freshIntegrity = ModelDownloadVerifier.integrityFileFor(freshTarget);
        File freshBlockingTmpDir = new File(freshIntegrity.getParentFile(), freshIntegrity.getName() + ".tmp");
        assert freshBlockingTmpDir.mkdirs();
        Files.write(new File(freshBlockingTmpDir, "lock").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        try {
            IntegrityResult failedFresh = ModelDownloadVerifier.downloadAndVerify(
                MODEL_URL, v2Sha, v2.length, freshPart, freshTarget, false, 2000, 2000, 5,
                host -> new InetAddress[]{pub}, null,
                (url, pinned, host, ct) -> new FakeHttpsConn(url, 200, v2).header("ETag", "\"v2\""), null);
            assert !failedFresh.promoted && failedFresh.status == IntegrityStatus.FAILED;
            assert !freshTarget.exists() : "Orphaned target remained after failed fresh finalize";
            assert !freshIntegrity.exists();
        } finally {
            deleteTree(freshBlockingTmpDir);
        }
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
