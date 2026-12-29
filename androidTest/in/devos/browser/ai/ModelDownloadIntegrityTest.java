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
import java.util.concurrent.atomic.AtomicReference;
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
        int pinned = 0;
        int unverified = 0;
        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            if (m.hasExpectedSha256()) {
                Assert.assertTrue("Pinned model must include exact size: " + m.id, m.expectedSizeBytes > 0L);
                Assert.assertFalse("Pinned model must not track mutable main ref: " + m.id, m.url.contains("/resolve/main/"));
                pinned++;
            } else {
                unverified++;
            }
        }
        Assert.assertTrue("Expected at least 10 pinned HF models, got " + pinned, pinned >= 10);
        Assert.assertTrue("SmolLM2 360M Q4_K_M should remain honestly unverified", unverified >= 1);

        int catalogPinned = 0;
        for (ModelCatalog.Entry e : ModelCatalog.MODELS) {
            if (e.expectedSha256 != null && !e.expectedSha256.isEmpty()) {
                Assert.assertTrue("Invalid SHA-256 in ModelCatalog for " + e.name, e.hasExpectedSha256());
                Assert.assertTrue("Missing exact size for pinned " + e.name, e.expectedSizeBytes > 0L);
                Assert.assertTrue("Unexpected URL for " + e.name, e.sourceUrl.startsWith("https://huggingface.co/"));
                Assert.assertFalse("Unpinned main ref for " + e.name, e.sourceUrl.contains("/resolve/main/"));
                catalogPinned++;
            } else {
                Assert.assertFalse(e.hasExpectedSha256());
            }
        }
        Assert.assertTrue("Expected at least 6 pinned ModelCatalog entries, got " + catalogPinned, catalogPinned >= 6);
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
