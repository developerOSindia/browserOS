package in.devos.browser.ai;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLPeerUnverifiedException;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation tests for LocalModelManager / ModelDownloadService integrity metadata,
 * atomic replacement, honest unverified/user-import labeling, and mismatch rejection.
 * No external network access is performed.
 */
@RunWith(AndroidJUnit4.class)
public class ModelDownloadIntegrityTest {
    private Context ctx;
    private File tempDir;

    @Before
    public void setUp() {
        ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        tempDir = new File(ctx.getCacheDir(), "model-integrity-test-" + UUID.randomUUID());
        Assert.assertTrue(tempDir.mkdirs());
    }

    @After
    public void tearDown() {
        deleteTree(tempDir);
    }

    @Test
    public void catalogIntegrityMetadataIsConsistentAndHonest() {
        Pattern pinnedHfUrl = Pattern.compile("^https://huggingface\\.co/[^/]+/[^/]+/resolve/[0-9a-f]{40}/[^\\s]+\\.gguf$");

        int pinned = 0;
        boolean foundSmolLocal = false;
        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            Assert.assertTrue("Missing or invalid SHA-256 for " + m.id, m.hasExpectedSha256());
            Assert.assertTrue("Pinned model must include exact size: " + m.id, m.expectedSizeBytes > 0L);
            Assert.assertTrue("Unexpected or unpinned URL for " + m.id + ": " + m.url,
                pinnedHfUrl.matcher(m.url).matches());
            Assert.assertFalse("Pinned model must not track mutable main ref: " + m.id,
                m.url.contains("/resolve/main/"));
            if ("smollm2-360m".equals(m.id)) {
                Assert.assertEquals("smollm2-360m-instruct-q8_0.gguf", m.filename);
                Assert.assertEquals("Apache-2.0", m.license);
                Assert.assertEquals(369L, m.sizeMb);
                Assert.assertEquals(386404992L, m.expectedSizeBytes);
                Assert.assertEquals("48ab3034d0dd401fbc721eb1df3217902fee7dab9078992d66431f09b7750201", m.expectedSha256);
                Assert.assertTrue(m.url.contains("/resolve/593b5a2e04c8f3e4ee880263f93e0bd2901ad47f/smollm2-360m-instruct-q8_0.gguf"));
                foundSmolLocal = true;
            }
            pinned++;
        }
        Assert.assertEquals("Expected all 14 LocalModelManager.CATALOG entries", 14, LocalModelManager.CATALOG.size());
        Assert.assertEquals("Expected 14/14 pinned HF models", 14, pinned);
        Assert.assertTrue("Expected smollm2-360m in LocalModelManager.CATALOG", foundSmolLocal);

        int catalogPinned = 0;
        boolean foundSmolCatalog = false;
        for (ModelCatalog.Entry e : ModelCatalog.MODELS) {
            Assert.assertTrue("Invalid or missing SHA-256 in ModelCatalog for " + e.name, e.hasExpectedSha256());
            Assert.assertTrue("Missing exact size for pinned " + e.name, e.expectedSizeBytes > 0L);
            Assert.assertTrue("Unexpected or unpinned URL for " + e.name + ": " + e.sourceUrl,
                pinnedHfUrl.matcher(e.sourceUrl).matches());
            Assert.assertFalse("Unpinned main ref for " + e.name, e.sourceUrl.contains("/resolve/main/"));
            if ("SmolLM2 360M Instruct".equals(e.name)) {
                Assert.assertEquals("Q8_0", e.quantization);
                Assert.assertEquals("Apache-2.0", e.license);
                Assert.assertEquals(369L, e.sizeMb);
                Assert.assertEquals(386404992L, e.expectedSizeBytes);
                Assert.assertEquals("48ab3034d0dd401fbc721eb1df3217902fee7dab9078992d66431f09b7750201", e.expectedSha256);
                Assert.assertTrue(e.sourceUrl.contains("/resolve/593b5a2e04c8f3e4ee880263f93e0bd2901ad47f/smollm2-360m-instruct-q8_0.gguf"));
                foundSmolCatalog = true;
            }
            catalogPinned++;
        }
        Assert.assertEquals("Expected all 7 ModelCatalog.MODELS entries", 7, ModelCatalog.MODELS.size());
        Assert.assertEquals("Expected 7/7 pinned ModelCatalog entries", 7, catalogPinned);
        Assert.assertTrue("Expected SmolLM2 360M Instruct in ModelCatalog.MODELS", foundSmolCatalog);
    }

    @Test
    public void localImportAndVerifiedDownloadPreserveKnownGoodModel() throws Exception {
        byte[] good = "verified-model-content".getBytes(StandardCharsets.UTF_8);
        byte[] bad = "corrupt-model-content!".getBytes(StandardCharsets.UTF_8);
        String goodSha = sha256Hex(good);

        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        LocalModelManager manager = new LocalModelManager(
            ctx, tempDir,
            host -> new InetAddress[]{pub},
            (url, pinned, host, ct) -> new FakeConn(url, 200, good).header("ETag", "\"v1\""));

        LocalModelManager.DownloadableModel model = new LocalModelManager.DownloadableModel(
            "test-pinned", "Test Pinned", "test-pinned.gguf",
            "https://models.example/resolve/111/test-pinned.gguf",
            1, 100, "Apache-2.0", "en", "hi", goodSha, good.length);

        CountDownLatch okLatch = new CountDownLatch(1);
        AtomicReference<ModelDownloadVerifier.IntegrityResult> okResult = new AtomicReference<>();
        AtomicReference<String> errRef = new AtomicReference<>();
        manager.download(model, new AtomicBoolean(false), new LocalModelManager.ProgressListener() {
            @Override public void onProgress(long d, long t, int p) {}
            @Override public void onComplete(File file) { okLatch.countDown(); }
            @Override public void onCompleteWithStatus(File file, ModelDownloadVerifier.IntegrityResult r) {
                okResult.set(r);
                okLatch.countDown();
            }
            @Override public void onError(String message) {
                errRef.set(message);
                okLatch.countDown();
            }
        });
        Assert.assertTrue(okLatch.await(10, TimeUnit.SECONDS));
        Assert.assertNull("Unexpected error: " + errRef.get(), errRef.get());
        Assert.assertNotNull(okResult.get());
        Assert.assertTrue(okResult.get().isVerified());
        Assert.assertTrue(manager.isVerified(model));
        Assert.assertEquals("Verified (SHA-256)", manager.integritySummary(model));

        // Corrupt local import must NOT overwrite the verified model.
        File corruptSrc = new File(tempDir, "corrupt-src.gguf");
        Files.write(corruptSrc.toPath(), bad);
        ModelDownloadVerifier.IntegrityResult badImport = manager.importLocalFile(corruptSrc, model.filename, "");
        Assert.assertFalse(badImport.promoted);
        Assert.assertArrayEquals(good, Files.readAllBytes(manager.fileFor(model.filename).toPath()));

        // Fresh local import succeeds with honest USER_IMPORTED status.
        ModelDownloadVerifier.IntegrityResult userImport = manager.importLocalFile(corruptSrc, "custom-user.gguf", "");
        Assert.assertTrue(userImport.promoted);
        Assert.assertFalse(userImport.isVerified());
        Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.USER_IMPORTED, userImport.status);
        LocalModelManager.DownloadableModel customModel = new LocalModelManager.DownloadableModel(
            "custom", "Custom", "custom-user.gguf", "https://models.example/custom.gguf",
            1, 100, "Local", "en", "hi");
        Assert.assertFalse(manager.isVerified(customModel));
        Assert.assertEquals("User-imported (not catalog-verified)", manager.integritySummary(customModel));

        // Service status mapping stays strictly honest.
        ModelDownloadService.Status verifiedStatus = ModelDownloadService.statusFromIntegrity(
            "test-pinned", okResult.get(), good.length);
        Assert.assertEquals(ModelDownloadService.State.DONE, verifiedStatus.state);

        ModelDownloadVerifier.IntegrityResult unverifiedRes = new ModelDownloadVerifier.IntegrityResult(
            ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA, "abc", "", 10L, true, false,
            "Downloaded (UNVERIFIED — no trusted SHA-256 metadata)");
        Assert.assertEquals(ModelDownloadService.State.UNVERIFIED,
            ModelDownloadService.statusFromIntegrity("smollm2-360m", unverifiedRes, 10L).state);

        ModelDownloadVerifier.IntegrityResult unverifiedRefused = new ModelDownloadVerifier.IntegrityResult(
            ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA, "", "", 0L, false, false,
            "Unverified — refusing");
        Assert.assertEquals(ModelDownloadService.State.ERROR,
            ModelDownloadService.statusFromIntegrity("smollm2-360m", unverifiedRefused, 10L).state);
    }

    @Test
    public void unavailable404MissingMetadataResumeAndRollbackPreserveKnownGoodModel() throws Exception {
        byte[] v1 = new byte[120_000];
        byte[] v2 = new byte[120_000];
        for (int i = 0; i < v1.length; i++) {
            v1[i] = (byte) (i * 17 + 3);
            v2[i] = (byte) (i * 29 + 11);
        }
        String v1Sha = sha256Hex(v1);
        String v2Sha = sha256Hex(v2);
        String url = "https://models.example/resolve/111/test-model.gguf";
        InetAddress pub = InetAddress.getByAddress("models.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        File part = new File(tempDir, "test-model.gguf.part");
        File target = new File(tempDir, "test-model.gguf");

        // Seed verified v1 model.
        Assert.assertTrue(ModelDownloadVerifier.downloadAndVerify(
            url, v1Sha, v1.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 200, v1).header("ETag", "\"v1\""), null).isVerified());

        // HTTP 404 fails cleanly and preserves v1.
        ModelDownloadVerifier.IntegrityResult err404 = ModelDownloadVerifier.downloadAndVerify(
            url, v2Sha, v2.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 404, new byte[0]), null);
        Assert.assertFalse(err404.promoted);
        Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.FAILED, err404.status);
        Assert.assertTrue(err404.message.contains("404"));
        Assert.assertArrayEquals(v1, Files.readAllBytes(target.toPath()));
        Assert.assertTrue(ModelDownloadVerifier.isTargetVerified(target));

        // Missing metadata refuses when allowUnverified=false, and opt-in on fresh target is UNVERIFIED_NO_METADATA.
        AtomicInteger calls = new AtomicInteger();
        ModelDownloadVerifier.IntegrityResult refused = ModelDownloadVerifier.downloadAndVerify(
            url, "", 0L, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> {
                calls.incrementAndGet();
                return new FakeConn(u, 200, v2).header("ETag", "\"v2\"");
            }, null);
        Assert.assertEquals(0, calls.get());
        Assert.assertFalse(refused.promoted);
        Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA, refused.status);
        Assert.assertArrayEquals(v1, Files.readAllBytes(target.toPath()));

        File unvPart = new File(tempDir, "fresh-unv.gguf.part");
        File unvTarget = new File(tempDir, "fresh-unv.gguf");
        ModelDownloadVerifier.IntegrityResult optIn = ModelDownloadVerifier.downloadAndVerify(
            url, "", 0L, unvPart, unvTarget, true, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 200, v2).header("ETag", "\"u\""), null);
        Assert.assertTrue(optIn.promoted);
        Assert.assertFalse(optIn.isVerified());
        Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.UNVERIFIED_NO_METADATA, optIn.status);
        LocalModelManager manager = new LocalModelManager(
            ctx, tempDir, host -> new InetAddress[]{pub}, null);
        LocalModelManager.DownloadableModel unvModel = new LocalModelManager.DownloadableModel(
            "unv", "Unv", "fresh-unv.gguf", url, 1, 100, "Local", "en", "hi");
        Assert.assertFalse(manager.isVerified(unvModel));
        Assert.assertEquals("Unverified", manager.integritySummary(unvModel));

        // Rollback safety: block <target>.integrity.tmp with non-empty dir so sidecar write fails after move.
        File integrityFile = ModelDownloadVerifier.integrityFileFor(target);
        File blockingTmpDir = new File(tempDir, integrityFile.getName() + ".tmp");
        Assert.assertTrue(blockingTmpDir.mkdirs());
        Files.write(new File(blockingTmpDir, "lock").toPath(), "x".getBytes(StandardCharsets.UTF_8));
        try {
            ModelDownloadVerifier.IntegrityResult rolledBack = ModelDownloadVerifier.downloadAndVerify(
                url, v2Sha, v2.length, part, target, false, 2000, 2000, 5,
                host -> new InetAddress[]{pub}, null,
                (u, pinned, host, ct) -> new FakeConn(u, 200, v2).header("ETag", "\"v2\""), null);
            Assert.assertFalse(rolledBack.promoted);
            Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.FAILED, rolledBack.status);
            Assert.assertArrayEquals(v1, Files.readAllBytes(target.toPath()));
            Assert.assertTrue(ModelDownloadVerifier.isTargetVerified(target));
        } finally {
            deleteTree(blockingTmpDir);
        }

        // SHA-256 mismatch preserves v1.
        ModelDownloadVerifier.IntegrityResult mismatch = ModelDownloadVerifier.downloadAndVerify(
            url, v2Sha, v1.length, part, target, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 200, v1).header("ETag", "\"wrong\""), null);
        Assert.assertFalse(mismatch.promoted);
        Assert.assertEquals(ModelDownloadVerifier.IntegrityStatus.MISMATCH, mismatch.status);
        Assert.assertArrayEquals(v1, Files.readAllBytes(target.toPath()));

        // Interruption + 206 resume completes verified.
        File resPart = new File(tempDir, "resume.gguf.part");
        File resTarget = new File(tempDir, "resume.gguf");
        AtomicBoolean cancel = new AtomicBoolean(false);
        ModelDownloadVerifier.IntegrityResult paused = ModelDownloadVerifier.downloadAndVerify(
            url, v2Sha, v2.length, resPart, resTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 200, v2).header("ETag", "\"res-v2\""),
            new ModelDownloadVerifier.ProgressCallback() {
                @Override public void onProgress(long d, long t) { if (d >= 65_536) cancel.set(true); }
                @Override public boolean isCancelled() { return cancel.get(); }
            });
        Assert.assertTrue(paused.cancelled && !paused.promoted && !resTarget.exists());
        long saved = resPart.length();
        byte[] rest = Arrays.copyOfRange(v2, (int) saved, v2.length);
        ModelDownloadVerifier.IntegrityResult resumed = ModelDownloadVerifier.downloadAndVerify(
            url, v2Sha, v2.length, resPart, resTarget, false, 2000, 2000, 5,
            host -> new InetAddress[]{pub}, null,
            (u, pinned, host, ct) -> new FakeConn(u, 206, rest)
                .header("ETag", "\"res-v2\"")
                .header("Content-Range", "bytes " + saved + "-" + (v2.length - 1) + "/" + v2.length),
            null);
        Assert.assertTrue(resumed.isVerified());
        Assert.assertArrayEquals(v2, Files.readAllBytes(resTarget.toPath()));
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

    private static final class FakeConn extends HttpsURLConnection {
        private final int status;
        private final byte[] body;
        private final Map<String, String> headers = new HashMap<>();

        FakeConn(URL url, int status, byte[] body) {
            super(url);
            this.status = status;
            this.body = body;
        }

        FakeConn header(String k, String v) {
            headers.put(k.toLowerCase(Locale.ROOT), v);
            return this;
        }

        @Override public int getResponseCode() { return status; }
        @Override public long getContentLengthLong() { return body.length; }
        @Override public InputStream getInputStream() { return new ByteArrayInputStream(body); }
        @Override public String getHeaderField(String n) { return n == null ? null : headers.get(n.toLowerCase(Locale.ROOT)); }
        @Override public String getCipherSuite() { return "TLS_AES_128_GCM_SHA256"; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() throws SSLPeerUnverifiedException { return new Certificate[0]; }
        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
