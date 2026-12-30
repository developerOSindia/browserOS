package in.devos.browser;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.privacy.PinnedHttpsClient;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLSocketFactory;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation tests exercising PinnedHttpsClient against the actual Android Conscrypt /
 * HttpsURLConnection SSLSocketFactory stack (no network dependency required).
 */
@RunWith(AndroidJUnit4.class)
public class PinnedHttpsIntegrationTest {

    @Test
    public void layeredSocketRejectsMismatchedPeerOnAndroidSslStack() throws Exception {
        InetAddress pinnedPublic = InetAddress.getByAddress("public.example", new byte[]{93, (byte) 184, (byte) 216, 34});
        SSLSocketFactory androidDefault = HttpsURLConnection.getDefaultSSLSocketFactory();
        PinnedHttpsClient.PinnedSslSocketFactory factory =
            new PinnedHttpsClient.PinnedSslSocketFactory(androidDefault, "public.example", pinnedPublic, 5000);

        try (ServerSocket localServer = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            java.util.concurrent.ExecutorService acceptPool = java.util.concurrent.Executors.newSingleThreadExecutor();
            acceptPool.submit(() -> {
                while (!localServer.isClosed()) {
                    try (Socket accepted = localServer.accept()) {
                        // Accept and close deterministically.
                    } catch (IOException ignored) {
                        if (localServer.isClosed()) break;
                    }
                }
            });
            try {
                Socket connectedToLoopback = new Socket();
                connectedToLoopback.connect(new InetSocketAddress("127.0.0.1", localServer.getLocalPort()), 2000);
                try {
                    factory.createSocket(connectedToLoopback, "public.example", 443, true);
                    Assert.fail("Android layered createSocket must reject loopback peer IP mismatch");
                } catch (IOException expected) {
                    Assert.assertTrue(
                        "Expected peer/public rejection, got: " + expected.getMessage(),
                        expected.getMessage() != null && expected.getMessage().contains("not a public address"));
                }
                Assert.assertTrue("autoClose=true socket must be closed on rejection", connectedToLoopback.isClosed());
            } finally {
                localServer.close();
                acceptPool.shutdownNow();
            }
        }
    }

    @Test
    public void unpinnedZeroArgAndPrivatePinFailClosed() {
        SSLSocketFactory androidDefault = HttpsURLConnection.getDefaultSSLSocketFactory();
        try {
            new PinnedHttpsClient.PinnedSslSocketFactory(
                androidDefault, "example.org", InetAddress.getLoopbackAddress(), 5000);
            Assert.fail("Private pinned address must be rejected in constructor");
        } catch (IllegalArgumentException expected) {
            Assert.assertNotNull(expected.getMessage());
        }

        try {
            InetAddress pinnedPublic = InetAddress.getByAddress("example.org", new byte[]{93, (byte) 184, (byte) 216, 34});
            PinnedHttpsClient.PinnedSslSocketFactory factory =
                new PinnedHttpsClient.PinnedSslSocketFactory(androidDefault, "example.org", pinnedPublic, 5000);
            factory.createSocket();
            Assert.fail("Zero-arg unpinned createSocket() must fail closed");
        } catch (IOException expected) {
            Assert.assertNotNull(expected.getMessage());
        }
    }

    @Test
    public void strictHostnameVerifierRejectsMismatchedHost() {
        Assert.assertFalse(
            PinnedHttpsClient.strictHostnameVerifier("example.org").verify("attacker.org", null));
    }
}
