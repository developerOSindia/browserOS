package in.devos.browser;

import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import in.devos.browser.privacy.PinnedHttpsClient;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.cert.Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocketFactory;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Controlled instrumentation tests for DownloadLibrary HTTPS pinning, redirect validation,
 * DNS-rebinding resistance, Range/If-Range/ETag/Last-Modified handling, and pause/resume integrity.
 * No external network access is required.
 */
@RunWith(AndroidJUnit4.class)
public class DownloadLibrarySecurityTest {
    private java.io.File tempBase;
    private final List<DownloadLibrary> createdLibraries = new ArrayList<>();

    private static InetAddress publicIp(String host) throws Exception {
        return InetAddress.getByAddress(host, new byte[]{93, (byte) 184, (byte) 216, 34});
    }

    @Before
    public void setUp() {
        Context ctx = InstrumentationRegistry.getInstrumentation().getTargetContext();
        tempBase = new java.io.File(ctx.getCacheDir(), "dl-sec-test-" + UUID.randomUUID());
        Assert.assertTrue(tempBase.mkdirs());
    }

    @After
    public void tearDown() {
        for (DownloadLibrary lib : createdLibraries) {
            lib.workers.shutdownNow();
        }
        createdLibraries.clear();
        if (tempBase != null) {
            DownloadLibrary.erase(tempBase);
        }
    }

    private DownloadLibrary newLibrary(
            PinnedHttpsClient.DnsResolver dns, PinnedHttpsClient.ConnectionOpener opener) {
        DownloadLibrary lib = new DownloadLibrary(new java.io.File(tempBase, UUID.randomUUID().toString()), dns, opener);
        createdLibraries.add(lib);
        return lib;
    }

    private DownloadLibrary.Job newJob(DownloadLibrary lib, String url) {
        java.io.File folder = new java.io.File(lib.base, UUID.randomUUID().toString());
        Assert.assertTrue(folder.mkdirs());
        DownloadLibrary.Job job = new DownloadLibrary.Job(folder, url, "clip.mp4", "", false);
        job.paused = false;
        return job;
    }

    // ---- 1. DNS Rebinding & Layered Peer Verification ----

    @Test
    public void dnsRebindingSingleResolutionPerHopAndRedirectRebindBlocked() throws Exception {
        InetAddress pub = publicIp("video.example");
        InetAddress loopback = InetAddress.getByAddress("video.example", new byte[]{127, 0, 0, 1});

        // Flip DNS to loopback after first resolution: hop 0 resolves ONCE and pins public IP.
        AtomicInteger dnsCalls = new AtomicInteger();
        List<String> pinnedSeen = new ArrayList<>();
        PinnedHttpsClient.DnsResolver flippingDns = host ->
            dnsCalls.incrementAndGet() == 1 ? new InetAddress[]{pub} : new InetAddress[]{loopback};

        HttpURLConnection conn = DownloadLibrary.openHttpsConnection(
            "https://video.example/file.mp4", 2000, 2000, null, null,
            flippingDns,
            (url, pinned, expectedHost, ct) -> {
                pinnedSeen.add(pinned.getHostAddress());
                return new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1, 2, 3});
            });
        conn.disconnect();
        Assert.assertEquals("Hop 0 must resolve DNS exactly once", 1, dnsCalls.get());
        Assert.assertEquals(Collections.singletonList("93.184.216.34"), pinnedSeen);

        // If the server redirects to the same host and DNS has now rebound to 127.0.0.1, hop 1 MUST fail closed.
        AtomicInteger rebindDns = new AtomicInteger();
        AtomicInteger openerCalls = new AtomicInteger();
        FakeDownloadConn hop0 = new FakeDownloadConn(
            new URL("https://video.example/start.mp4"), 302, null, new byte[0])
            .header("Location", "https://video.example/final.mp4");
        try {
            DownloadLibrary.openHttpsConnection(
                "https://video.example/start.mp4", 2000, 2000, null, null,
                host -> rebindDns.incrementAndGet() == 1 ? new InetAddress[]{pub} : new InetAddress[]{loopback},
                (url, pinned, expectedHost, ct) -> {
                    openerCalls.incrementAndGet();
                    return hop0;
                });
            Assert.fail("Redirect hop resolving to rebound loopback IP must fail closed");
        } catch (IOException expected) {
            Assert.assertTrue("Expected non-public rejection: " + expected.getMessage(),
                expected.getMessage() != null && expected.getMessage().contains("non-public"));
        }
        Assert.assertEquals("Hop 1 must be blocked before opening a second connection", 1, openerCalls.get());
        Assert.assertTrue("Intermediate redirect connection must be disconnected", hop0.disconnected);
    }

    @Test
    public void layeredSocketPeerMismatchOnLoopbackServerFailsClosed() throws Exception {
        InetAddress pub = publicIp("cdn.example");
        SSLSocketFactory androidDefault = HttpsURLConnection.getDefaultSSLSocketFactory();
        PinnedHttpsClient.PinnedSslSocketFactory factory =
            new PinnedHttpsClient.PinnedSslSocketFactory(androidDefault, "cdn.example", pub, 3000);

        try (ServerSocket server = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            Thread acceptThread = new Thread(() -> {
                while (!server.isClosed()) {
                    try (Socket accepted = server.accept()) {
                        // Accept and close deterministically so probes never time out.
                    } catch (IOException ignored) {
                        if (server.isClosed()) break;
                    }
                }
            }, "dl-sec-loopback-accept");
            acceptThread.setDaemon(true);
            acceptThread.start();

            try {
                Socket reboundSocket = new Socket();
                reboundSocket.connect(new InetSocketAddress("127.0.0.1", server.getLocalPort()), 2000);

                // ConnectionOpener simulates DNS returning public IP while the connected socket lands on 127.0.0.1.
                DownloadLibrary lib = newLibrary(
                    host -> new InetAddress[]{pub},
                    (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[]{9, 9}) {
                        @Override
                        public int getResponseCode() throws IOException {
                            factory.createSocket(reboundSocket, expectedHost, 443, true);
                            return 200;
                        }
                    });
                DownloadLibrary.Job job = newJob(lib, "https://cdn.example/video.mp4");
                java.io.File part = new java.io.File(job.folder, "working.part");
                byte[] existing = new byte[]{10, 20, 30};
                Files.write(part.toPath(), existing);
                Files.write(new java.io.File(job.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));

                try {
                    lib.downloadFile(job, part);
                    Assert.fail("Peer mismatch on layered socket must fail download");
                } catch (IOException expected) {
                    Assert.assertTrue("Unexpected error: " + expected.getMessage(),
                        expected.getMessage() != null && expected.getMessage().contains("not a public address"));
                }
                Assert.assertTrue("Rejected autoClose=true socket must be closed", reboundSocket.isClosed());
                Assert.assertFalse("Download must not be marked complete", job.complete());
                Assert.assertArrayEquals("Existing .part bytes must remain intact", existing, Files.readAllBytes(part.toPath()));
            } finally {
                server.close();
            }
        }
    }

    // ---- 2. Private / Local / CGNAT / IPv6-Mapped / Mixed DNS Rejection ----

    @Test
    public void privateLoopbackCgnatIpv6MappedAndMixedDnsRejectedBeforeConnection() throws Exception {
        InetAddress pub = publicIp("host.example");
        List<InetAddress[]> blockedResults = Arrays.asList(
            new InetAddress[]{InetAddress.getByAddress(new byte[]{127, 0, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{10, 0, 0, 5})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 172, 16, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 192, (byte) 168, 1, 10})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 169, (byte) 254, (byte) 169, (byte) 254})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{100, 64, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{100, 127, (byte) 255, (byte) 254})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 1, 2, 3})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 224, 0, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{(byte) 240, 0, 0, 1})},
            new InetAddress[]{InetAddress.getByName("::1")},
            new InetAddress[]{InetAddress.getByName("fe80::1")},
            new InetAddress[]{InetAddress.getByName("fd00::1")},
            new InetAddress[]{InetAddress.getByName("fc00::1")},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 127, 0, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 100, 64, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 10, 0, 0, 1})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, 0, 1, 2, 3})},
            new InetAddress[]{InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 127, 0, 0, 1})},
            // Mixed public + private/CGNAT
            new InetAddress[]{pub, InetAddress.getByAddress(new byte[]{127, 0, 0, 1})},
            new InetAddress[]{pub, InetAddress.getByAddress(new byte[]{100, 64, 0, 2})},
            new InetAddress[]{pub, InetAddress.getByAddress(new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 192, (byte) 168, 1, 1})}
        );

        AtomicInteger openerCalls = new AtomicInteger();
        for (InetAddress[] addrs : blockedResults) {
            try {
                DownloadLibrary.openHttpsConnection(
                    "https://host.example/video.mp4", 2000, 2000, null, null,
                    host -> addrs,
                    (url, pinned, expectedHost, ct) -> {
                        openerCalls.incrementAndGet();
                        return new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1});
                    });
                Assert.fail("Expected rejection for DNS result: " + Arrays.toString(addrs));
            } catch (IOException expected) {
                Assert.assertNotNull(expected.getMessage());
            }
        }
        Assert.assertEquals("No connection may be opened for blocked DNS results", 0, openerCalls.get());
    }

    // ---- 3. Malformed / Insecure / Credentials / Control Chars URLs ----

    @Test
    public void insecureMalformedUserinfoControlCharAndPrivateLiteralUrlsRejected() throws Exception {
        InetAddress pub = publicIp("example.org");
        List<String> badUrls = Arrays.asList(
            null,
            "",
            "   ",
            "http://example.org/video.mp4",
            "file:///etc/passwd",
            "ftp://example.org/video.mp4",
            "https://user:pass@example.org/video.mp4",
            "https://user@example.org/video.mp4",
            "https://example.org/video.mp4\r\nX-Evil: 1",
            "https://example.org/video.mp4\r\n",
            "\nhttps://example.org/video.mp4",
            "https://example.org/bad\u0000.mp4",
            "https://example.org:0/video.mp4",
            "https://example.org:70000/video.mp4",
            "https://example.org:/video.mp4",
            "https://example.org/a b.mp4",
            "https://127.0.0.1/video.mp4",
            "https://100.64.0.1/video.mp4",
            "https://100.127.255.254/video.mp4",
            "https://0.1.2.3/video.mp4",
            "https://2130706433/video.mp4",
            "https://0x7f000001/video.mp4",
            "https://[::1]/video.mp4",
            "https://[::ffff:127.0.0.1]/video.mp4",
            "https://[::ffff:100.64.0.1]/video.mp4",
            "https://[::ffff:0.1.2.3]/video.mp4",
            "https://[fe80::1%25eth0]/video.mp4",
            "https://localhost/video.mp4"
        );

        AtomicInteger openerCalls = new AtomicInteger();
        DownloadLibrary lib = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                openerCalls.incrementAndGet();
                return new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1});
            });

        for (String bad : badUrls) {
            try {
                DownloadLibrary.openHttpsConnection(
                    bad, 2000, 2000, null, null,
                    host -> new InetAddress[]{pub},
                    (url, pinned, expectedHost, ct) -> {
                        openerCalls.incrementAndGet();
                        return new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1});
                    });
                Assert.fail("Expected rejection for URL: " + bad);
            } catch (IOException expected) {
                Assert.assertNotNull(expected.getMessage());
            }

            try {
                lib.add(bad, false, "bad.mp4", null);
                Assert.fail("add() must reject URL: " + bad);
            } catch (IOException expected) {
                Assert.assertNotNull(expected.getMessage());
            }
        }
        Assert.assertEquals("No connection may be opened for invalid URLs", 0, openerCalls.get());
        Assert.assertEquals("No jobs may be created for invalid URLs", 0, lib.list().size());

        // Control chars in Range / If-Range rejected too.
        try {
            DownloadLibrary.openHttpsConnection(
                "https://example.org/video.mp4", 2000, 2000, "bytes=0-1\r\nX-Inject: 1", null,
                host -> new InetAddress[]{pub},
                (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1}));
            Assert.fail("CRLF in Range must be rejected");
        } catch (IOException expected) {
            Assert.assertTrue(expected.getMessage().contains("control"));
        }
        try {
            DownloadLibrary.openHttpsConnection(
                "https://example.org/video.mp4", 2000, 2000, "bytes=0-", "\"v1\"\nX-Inject: 1",
                host -> new InetAddress[]{pub},
                (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[]{1}));
            Assert.fail("CRLF in If-Range must be rejected");
        } catch (IOException expected) {
            Assert.assertTrue(expected.getMessage().contains("control"));
        }
    }

    // ---- 4. Redirect Chains ----

    @Test
    public void validRedirectChainPreservesRangeAndIfRangeAndDisconnectsIntermediates() throws Exception {
        InetAddress pub = publicIp("cdn.example");
        List<FakeDownloadConn> conns = new ArrayList<>();
        // 5 redirects = exact maximum allowed (6 total requests).
        HttpURLConnection finalConn = DownloadLibrary.openHttpsConnection(
            "https://origin.example/hop0", 2000, 2000, "bytes=50-", "\"etag-1\"",
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                int idx = conns.size();
                FakeDownloadConn c;
                if (idx < 5) {
                    String loc = idx == 2 ? "/hop3-relative" : "https://cdn" + (idx + 1) + ".example/hop" + (idx + 1);
                    c = new FakeDownloadConn(url, idx == 0 ? 301 : 307, null, new byte[0])
                        .header("Location", loc);
                } else {
                    c = new FakeDownloadConn(url, 206, "video/mp4", new byte[]{42})
                        .header("ETag", "\"etag-1\"")
                        .header("Content-Range", "bytes 50-50/51");
                }
                conns.add(c);
                return c;
            });

        Assert.assertEquals(6, conns.size());
        Assert.assertEquals(206, finalConn.getResponseCode());
        for (int i = 0; i < conns.size(); i++) {
            FakeDownloadConn c = conns.get(i);
            Assert.assertEquals("identity", c.requestHeaders.get("accept-encoding"));
            Assert.assertEquals("bytes=50-", c.requestHeaders.get("range"));
            Assert.assertEquals("\"etag-1\"", c.requestHeaders.get("if-range"));
            if (i < 5) {
                Assert.assertTrue("Intermediate hop " + i + " must be disconnected", c.disconnected);
                Assert.assertEquals("Intermediate hop " + i + " disconnected exactly once", 1, c.disconnectCount);
            } else {
                Assert.assertFalse("Final hop must stay open for caller", c.disconnected);
            }
        }
        // Verify relative redirect resolved against hop 2's host.
        Assert.assertEquals("https://cdn2.example/hop3-relative", conns.get(3).getURL().toString());
        finalConn.disconnect();
    }

    @Test
    public void unsafeAndExcessRedirectsRejectedAndDisconnected() throws Exception {
        InetAddress pub = publicIp("cdn.example");
        InetAddress priv = InetAddress.getByAddress("priv.example", new byte[]{10, 20, 30, 40});

        List<String> badLocations = Arrays.asList(
            null,
            "",
            "   ",
            "http://cdn.example/plain.mp4",
            "https://127.0.0.1/secret.mp4",
            "https://100.64.0.9/cgnat.mp4",
            "https://priv.example/internal.mp4",
            "https://user:pass@cdn.example/auth.mp4",
            "https://cdn.example/ok\r\nX-Injected: 1",
            "https://cdn.example/ok\r\n",
            "https://cdn.example/bad space.mp4"
        );

        for (String loc : badLocations) {
            List<FakeDownloadConn> opened = new ArrayList<>();
            try {
                DownloadLibrary.openHttpsConnection(
                    "https://origin.example/start.mp4", 2000, 2000, "bytes=0-", null,
                    host -> "priv.example".equals(host) ? new InetAddress[]{priv} : new InetAddress[]{pub},
                    (url, pinned, expectedHost, ct) -> {
                        FakeDownloadConn c = new FakeDownloadConn(url, 302, null, new byte[0]);
                        if (loc != null) c.header("Location", loc);
                        opened.add(c);
                        return c;
                    });
                Assert.fail("Expected unsafe redirect rejection for Location: " + loc);
            } catch (IOException expected) {
                Assert.assertNotNull(expected.getMessage());
            }
            Assert.assertEquals("Only initial hop should open for Location: " + loc, 1, opened.size());
            Assert.assertTrue("Redirect connection must be disconnected for Location: " + loc, opened.get(0).disconnected);
        }

        // 6 redirects (>5) must fail and disconnect every hop.
        List<FakeDownloadConn> excess = new ArrayList<>();
        try {
            DownloadLibrary.openHttpsConnection(
                "https://origin.example/hop0", 2000, 2000, null, null,
                host -> new InetAddress[]{pub},
                (url, pinned, expectedHost, ct) -> {
                    FakeDownloadConn c = new FakeDownloadConn(url, 302, null, new byte[0])
                        .header("Location", "https://cdn.example/hop" + (excess.size() + 1));
                    excess.add(c);
                    return c;
                });
            Assert.fail("6 redirects (>5) must fail");
        } catch (IOException expected) {
            Assert.assertTrue("Expected redirect limit error: " + expected.getMessage(),
                expected.getMessage() != null && expected.getMessage().contains("Too many redirects"));
        }
        Assert.assertEquals(6, excess.size());
        for (FakeDownloadConn c : excess) {
            Assert.assertTrue("All excess redirect connections must be disconnected", c.disconnected);
        }
    }

    // ---- 5. Range / 206 / 200 / ETag / Last-Modified / Content-Range Integrity ----

    @Test
    public void resumeWithEtagAndLastModifiedSucceedsAnd200RestartsCleanly() throws Exception {
        InetAddress pub = publicIp("media.example");
        byte[] full = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ".getBytes(StandardCharsets.UTF_8);

        // Case A: ETag 206 resume completes with exact bytes.
        List<FakeDownloadConn> etagConns = new ArrayList<>();
        DownloadLibrary libA = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                FakeDownloadConn c = new FakeDownloadConn(
                    url, 206, "video/mp4", Arrays.copyOfRange(full, 10, full.length))
                    .header("ETag", "\"v1\"")
                    .header("Content-Range", "bytes 10-" + (full.length - 1) + "/" + full.length);
                etagConns.add(c);
                return c;
            });
        DownloadLibrary.Job jobA = newJob(libA, "https://media.example/a.mp4");
        java.io.File partA = new java.io.File(jobA.folder, "working.part");
        Files.write(partA.toPath(), Arrays.copyOfRange(full, 0, 10));
        Files.write(new java.io.File(jobA.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));
        libA.downloadFile(jobA, partA);
        Assert.assertEquals("bytes=10-", etagConns.get(0).requestHeaders.get("range"));
        Assert.assertEquals("\"v1\"", etagConns.get(0).requestHeaders.get("if-range"));
        Assert.assertArrayEquals(full, Files.readAllBytes(partA.toPath()));

        // Case B: Initial 200 with no ETag stores Last-Modified; resume sends If-Range with Last-Modified.
        String lm = "Wed, 21 Oct 2015 07:28:00 GMT";
        AtomicInteger lmStep = new AtomicInteger();
        List<FakeDownloadConn> lmConns = new ArrayList<>();
        DownloadLibrary libB = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                FakeDownloadConn c;
                if (lmStep.getAndIncrement() == 0) {
                    c = new FakeDownloadConn(url, 200, "video/mp4", Arrays.copyOfRange(full, 0, 12)) {
                        @Override
                        public long getContentLengthLong() { return full.length; }
                    }.header("Last-Modified", lm);
                } else {
                    c = new FakeDownloadConn(url, 206, "video/mp4", Arrays.copyOfRange(full, 12, full.length))
                        .header("Last-Modified", lm)
                        .header("Content-Range", "bytes 12-" + (full.length - 1) + "/" + full.length);
                }
                lmConns.add(c);
                return c;
            });
        DownloadLibrary.Job jobB = newJob(libB, "https://media.example/b.mp4");
        java.io.File partB = new java.io.File(jobB.folder, "working.part");
        try {
            libB.downloadFile(jobB, partB);
            Assert.fail("Truncated initial 200 must throw Incomplete file");
        } catch (IOException expected) {
            Assert.assertTrue(expected.getMessage().contains("Incomplete file"));
        }
        Assert.assertEquals("LM:" + lm,
            new String(Files.readAllBytes(new java.io.File(jobB.folder, "validator").toPath()), StandardCharsets.UTF_8));
        libB.downloadFile(jobB, partB);
        Assert.assertEquals("bytes=12-", lmConns.get(1).requestHeaders.get("range"));
        Assert.assertEquals(lm, lmConns.get(1).requestHeaders.get("if-range"));
        Assert.assertArrayEquals(full, Files.readAllBytes(partB.toPath()));

        // Case C: Server ignores Range and returns 200 with updated full bytes -> restarts cleanly, NO corrupt append.
        byte[] replacement = "NEW_VERSION_PAYLOAD_BYTES_1234567890".getBytes(StandardCharsets.UTF_8);
        DownloadLibrary libC = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", replacement)
                .header("ETag", "\"v2\""));
        DownloadLibrary.Job jobC = newJob(libC, "https://media.example/c.mp4");
        java.io.File partC = new java.io.File(jobC.folder, "working.part");
        Files.write(partC.toPath(), "STALE_OLD_PREFIX".getBytes(StandardCharsets.UTF_8));
        Files.write(new java.io.File(jobC.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));
        Files.write(new java.io.File(jobC.folder, "chunks.json").toPath(), "{}".getBytes(StandardCharsets.UTF_8));
        libC.downloadFile(jobC, partC);
        Assert.assertArrayEquals("200 must replace stale .part content cleanly", replacement, Files.readAllBytes(partC.toPath()));
        Assert.assertEquals("\"v2\"",
            new String(Files.readAllBytes(new java.io.File(jobC.folder, "validator").toPath()), StandardCharsets.UTF_8));
        Assert.assertFalse("Stale chunks.json must be removed on 200 restart",
            new java.io.File(jobC.folder, "chunks.json").exists());
    }

    @Test
    public void mismatchedContentRangeOrValidatorRejectedWithoutCorruptingPart() throws Exception {
        InetAddress pub = publicIp("media.example");
        byte[] prefix = "0123456789".getBytes(StandardCharsets.UTF_8);

        List<FakeDownloadConn> badResponses = Arrays.asList(
            // Wrong range start
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v1\"").header("Content-Range", "bytes 0-2/13"),
            // Wrong ETag
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v2\"").header("Content-Range", "bytes 10-12/13"),
            // Weak ETag
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "W/\"v1\"").header("Content-Range", "bytes 10-12/13"),
            // Unknown total '*'
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v1\"").header("Content-Range", "bytes 10-12/*"),
            // Content-Range doesn't reach end
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v1\"").header("Content-Range", "bytes 10-12/20"),
            // Content-Length mismatch
            new FakeDownloadConn(new URL("https://media.example/v.mp4"), 206, "video/mp4", "XY".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v1\"").header("Content-Range", "bytes 10-12/13")
        );

        for (FakeDownloadConn resp : badResponses) {
            DownloadLibrary lib = newLibrary(host -> new InetAddress[]{pub}, (url, p, h, ct) -> resp);
            DownloadLibrary.Job job = newJob(lib, "https://media.example/v.mp4");
            java.io.File part = new java.io.File(job.folder, "working.part");
            Files.write(part.toPath(), prefix);
            Files.write(new java.io.File(job.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));
            try {
                lib.downloadFile(job, part);
                Assert.fail("Bad 206 response must be rejected: " + resp.headers);
            } catch (IOException expected) {
                Assert.assertNotNull(expected.getMessage());
            }
            Assert.assertArrayEquals("Rejected 206 must not modify .part", prefix, Files.readAllBytes(part.toPath()));
            Assert.assertFalse("Rejected 206 must not complete job", job.complete());
        }

        // Unexpected 206 when start == 0 (no Range sent) must be rejected too.
        DownloadLibrary libUnexpected = newLibrary(
            host -> new InetAddress[]{pub},
            (url, p, h, ct) -> new FakeDownloadConn(url, 206, "video/mp4", "ABC".getBytes(StandardCharsets.UTF_8))
                .header("ETag", "\"v1\"").header("Content-Range", "bytes 0-2/3"));
        DownloadLibrary.Job jobUnexpected = newJob(libUnexpected, "https://media.example/u.mp4");
        java.io.File partUnexpected = new java.io.File(jobUnexpected.folder, "working.part");
        Files.write(new java.io.File(jobUnexpected.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));
        try {
            libUnexpected.downloadFile(jobUnexpected, partUnexpected);
            Assert.fail("Unexpected 206 without Range request must fail");
        } catch (IOException expected) {
            Assert.assertTrue(expected.getMessage().contains("Unexpected HTTP 206"));
        }
        Assert.assertFalse(partUnexpected.exists());

        // Mismatched Last-Modified on LM: resume must be rejected without corrupting .part.
        DownloadLibrary libLmBad = newLibrary(
            host -> new InetAddress[]{pub},
            (url, p, h, ct) -> new FakeDownloadConn(url, 206, "video/mp4", "XYZ".getBytes(StandardCharsets.UTF_8))
                .header("Last-Modified", "Thu, 22 Oct 2015 07:28:00 GMT")
                .header("Content-Range", "bytes 10-12/13"));
        DownloadLibrary.Job jobLmBad = newJob(libLmBad, "https://media.example/lm.mp4");
        java.io.File partLmBad = new java.io.File(jobLmBad.folder, "working.part");
        Files.write(partLmBad.toPath(), prefix);
        Files.write(new java.io.File(jobLmBad.folder, "validator").toPath(),
            "LM:Wed, 21 Oct 2015 07:28:00 GMT".getBytes(StandardCharsets.UTF_8));
        try {
            libLmBad.downloadFile(jobLmBad, partLmBad);
            Assert.fail("Mismatched Last-Modified on 206 must fail");
        } catch (IOException expected) {
            Assert.assertTrue(expected.getMessage().contains("Last-Modified"));
        }
        Assert.assertArrayEquals(prefix, Files.readAllBytes(partLmBad.toPath()));
        Assert.assertFalse(jobLmBad.complete());
    }

    // ---- 6. Multi-thread downloadFileFast & Redirects / Rejection ----

    @Test
    public void multiThreadDownloadFollowsRedirectWithRangeAndRejects200Chunk() throws Exception {
        InetAddress pub = publicIp("cdn.example");
        final int total = 1024 * 1024;
        byte[] payload = new byte[total];
        for (int i = 0; i < total; i++) payload[i] = (byte) ((i * 31 + 7) & 0xFF);

        List<FakeDownloadConn> seenChunks = new CopyOnWriteArrayList<>();
        DownloadLibrary lib = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                FakeDownloadConn[] holder = new FakeDownloadConn[1];
                holder[0] = new FakeDownloadConn(url, 200, "video/mp4", new byte[0]) {
                    @Override
                    public int getResponseCode() {
                        if (url.getPath().equals("/start.mp4")) {
                            header("Location", "https://cdn.example/final.mp4");
                            return 302;
                        }
                        String range = requestHeaders.get("range");
                        if ("bytes=0-0".equals(range)) {
                            header("ETag", "\"fast-v1\"");
                            header("Content-Range", "bytes 0-0/" + total);
                            setBody(new byte[]{payload[0]});
                            return 206;
                        }
                        seenChunks.add(this);
                        String spec = range.substring("bytes=".length());
                        String[] parts = spec.split("-");
                        int s = Integer.parseInt(parts[0]);
                        int e = Integer.parseInt(parts[1]);
                        header("ETag", "\"fast-v1\"");
                        header("Content-Range", "bytes " + s + "-" + e + "/" + total);
                        setBody(Arrays.copyOfRange(payload, s, e + 1));
                        return 206;
                    }
                };
                return holder[0];
            });

        DownloadLibrary.Job job = newJob(lib, "https://origin.example/start.mp4");
        java.io.File part = new java.io.File(job.folder, "working.part");
        lib.downloadFileFast(job, part);
        Assert.assertArrayEquals(payload, Files.readAllBytes(part.toPath()));
        Assert.assertFalse("chunks.json must be cleaned up on completion",
            new java.io.File(job.folder, "chunks.json").exists());
        Assert.assertTrue("Expected >= 2 chunk workers", seenChunks.size() >= 2);
        for (FakeDownloadConn chunk : seenChunks) {
            Assert.assertEquals("\"fast-v1\"", chunk.requestHeaders.get("if-range"));
            Assert.assertEquals("identity", chunk.requestHeaders.get("accept-encoding"));
        }

        // Chunk worker returning HTTP 200 (ignoring Range) must fail closed without completing job.
        DownloadLibrary libChunk200 = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[0]) {
                @Override
                public int getResponseCode() {
                    if ("bytes=0-0".equals(requestHeaders.get("range"))) {
                        header("ETag", "\"fast-v1\"");
                        header("Content-Range", "bytes 0-0/" + total);
                        setBody(new byte[]{payload[0]});
                        return 206;
                    }
                    header("ETag", "\"fast-v1\"");
                    setBody(payload);
                    return 200;
                }
            });
        DownloadLibrary.Job jobChunk200 = newJob(libChunk200, "https://cdn.example/chunk200.mp4");
        java.io.File partChunk200 = new java.io.File(jobChunk200.folder, "working.part");
        try {
            libChunk200.downloadFileFast(jobChunk200, partChunk200);
            Assert.fail("Chunk worker returning 200 must fail");
        } catch (IOException expected) {
            Assert.assertTrue("Expected HTTP 200 rejection: " + expected.getMessage(),
                expected.getMessage() != null && expected.getMessage().contains("200"));
        }
        Assert.assertFalse(jobChunk200.complete());

        // Probe TLS failure must NOT swallow error and retry in downloadFile.
        AtomicInteger tlsAttempts = new AtomicInteger();
        DownloadLibrary libTls = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[0]) {
                @Override
                public int getResponseCode() throws IOException {
                    tlsAttempts.incrementAndGet();
                    throw new SSLHandshakeException("Certificate verification failed");
                }
            });
        DownloadLibrary.Job jobTls = newJob(libTls, "https://cdn.example/tls-fail.mp4");
        java.io.File partTls = new java.io.File(jobTls.folder, "working.part");
        try {
            libTls.downloadFileFast(jobTls, partTls);
            Assert.fail("TLS failure on probe must propagate");
        } catch (SSLHandshakeException expected) {
            Assert.assertNotNull(expected.getMessage());
        }
        Assert.assertEquals("TLS failure must not fall back to a second request", 1, tlsAttempts.get());
        Assert.assertFalse(jobTls.complete());
    }

    // ---- 7. Pause / Resume & Failed TLS Leave Job Incomplete ----

    @Test
    public void pauseResumeAndFailedTlsLeavePartialUnpublished() throws Exception {
        InetAddress pub = publicIp("media.example");
        byte[] full = new byte[4096];
        for (int i = 0; i < full.length; i++) full[i] = (byte) (i & 0xFF);
        AtomicInteger readCalls = new AtomicInteger();
        AtomicInteger callCount = new AtomicInteger();
        final DownloadLibrary.Job[] jobRef = new DownloadLibrary.Job[1];

        DownloadLibrary lib = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                int call = callCount.incrementAndGet();
                if (call == 1) {
                    return new FakeDownloadConn(url, 200, "video/mp4", full) {
                        @Override
                        public InputStream getInputStream() {
                            return new InputStream() {
                                int pos = 0;
                                @Override public int read() {
                                    if (pos >= full.length) return -1;
                                    return full[pos++] & 0xFF;
                                }
                                @Override public int read(byte[] b, int off, int len) {
                                    if (pos >= full.length) return -1;
                                    int take = Math.min(512, Math.min(len, full.length - pos));
                                    System.arraycopy(full, pos, b, off, take);
                                    pos += take;
                                    // Pause on the 2nd read so the first 512 bytes are persisted before interruption.
                                    if (readCalls.incrementAndGet() == 2 && jobRef[0] != null) {
                                        jobRef[0].paused = true;
                                    }
                                    return take;
                                }
                            };
                        }
                    }.header("ETag", "\"pr-1\"");
                }
                return new FakeDownloadConn(url, 206, "video/mp4", Arrays.copyOfRange(full, 512, full.length))
                    .header("ETag", "\"pr-1\"")
                    .header("Content-Range", "bytes 512-" + (full.length - 1) + "/" + full.length);
            });

        DownloadLibrary.Job job = newJob(lib, "https://media.example/pause.mp4");
        jobRef[0] = job;
        java.io.File part = new java.io.File(job.folder, "working.part");
        job.paused = false;
        try {
            lib.downloadFile(job, part);
            Assert.fail("Paused download must throw InterruptedIOException");
        } catch (java.io.InterruptedIOException expected) {
            // Expected pause interruption.
        }
        Assert.assertFalse("Paused download must not be marked complete", job.complete());
        Assert.assertEquals(512L, part.length());

        // Resume and finish cleanly.
        job.paused = false;
        lib.downloadFile(job, part);
        Assert.assertArrayEquals(full, Files.readAllBytes(part.toPath()));

        // Verify resume() job runner marks failed=true on TLS error without completing.
        DownloadLibrary libFail = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> new FakeDownloadConn(url, 200, "video/mp4", new byte[0]) {
                @Override
                public int getResponseCode() throws IOException {
                    throw new SSLHandshakeException("Untrusted cert");
                }
            });
        DownloadLibrary.Job failJob = newJob(libFail, "https://media.example/fail.mp4");
        failJob.paused = true;
        java.io.File failPart = new java.io.File(failJob.folder, "working.part");
        Files.write(failPart.toPath(), new byte[]{7, 8, 9});
        libFail.resume(failJob);
        long deadline = System.currentTimeMillis() + 5000L;
        while (failJob.running && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        Assert.assertFalse("Job worker must finish", failJob.running);
        Assert.assertTrue("TLS failure must set failed=true", failJob.failed);
        Assert.assertFalse("TLS failure must not mark complete", failJob.complete());
        Assert.assertArrayEquals(new byte[]{7, 8, 9}, Files.readAllBytes(failPart.toPath()));
    }

    @Test
    public void resumedHttp412And416RestartOnceFromZeroAndFailIfRepeated() throws Exception {
        InetAddress pub = publicIp("media.example");
        byte[] fresh412 = "fresh-content-after-412".getBytes(StandardCharsets.UTF_8);
        byte[] fresh416 = "fresh-content-after-416".getBytes(StandardCharsets.UTF_8);
        int[] statuses = new int[]{412, 416};
        byte[][] payloads = new byte[][]{fresh412, fresh416};

        for (int i = 0; i < statuses.length; i++) {
            int staleStatus = statuses[i];
            byte[] fresh = payloads[i];
            AtomicInteger calls = new AtomicInteger();
            List<String> ranges = new CopyOnWriteArrayList<>();
            List<String> ifRanges = new CopyOnWriteArrayList<>();
            DownloadLibrary lib = newLibrary(
                host -> new InetAddress[]{pub},
                (url, pinned, expectedHost, ct) -> {
                    int n = calls.incrementAndGet();
                    FakeDownloadConn conn = n == 1
                        ? new FakeDownloadConn(url, staleStatus, "video/mp4", new byte[0])
                        : new FakeDownloadConn(url, 200, "video/mp4", fresh).header("ETag", "\"new-v2\"");
                    return new FakeDownloadConn(url, conn.status, conn.contentType, conn.body) {
                        { headers.putAll(conn.headers); }
                        @Override
                        public void setRequestProperty(String key, String value) {
                            super.setRequestProperty(key, value);
                            if ("Range".equalsIgnoreCase(key)) ranges.add(value);
                            if ("If-Range".equalsIgnoreCase(key)) ifRanges.add(value);
                        }
                    };
                });

            DownloadLibrary.Job job = newJob(lib, "https://media.example/stale-" + staleStatus + ".mp4");
            java.io.File part = new java.io.File(job.folder, "working.part");
            Files.write(part.toPath(), "stale-partial-bytes".getBytes(StandardCharsets.UTF_8));
            Files.write(new java.io.File(job.folder, "validator").toPath(), "\"old-v1\"".getBytes(StandardCharsets.UTF_8));

            lib.downloadFile(job, part);
            Assert.assertEquals("Must retry once from byte 0 after HTTP " + staleStatus, 2, calls.get());
            Assert.assertEquals(1, ranges.size());
            Assert.assertEquals(1, ifRanges.size());
            Assert.assertArrayEquals(fresh, Files.readAllBytes(part.toPath()));
            Assert.assertEquals("\"new-v2\"",
                new String(Files.readAllBytes(new java.io.File(job.folder, "validator").toPath()), StandardCharsets.UTF_8));
        }

        // If HTTP 416 repeats on byte 0, it must fail closed without looping.
        AtomicInteger loopCalls = new AtomicInteger();
        DownloadLibrary libLoop = newLibrary(
            host -> new InetAddress[]{pub},
            (url, pinned, expectedHost, ct) -> {
                loopCalls.incrementAndGet();
                return new FakeDownloadConn(url, 416, "video/mp4", new byte[0]);
            });
        DownloadLibrary.Job loopJob = newJob(libLoop, "https://media.example/always-416.mp4");
        java.io.File loopPart = new java.io.File(loopJob.folder, "working.part");
        Files.write(loopPart.toPath(), "old".getBytes(StandardCharsets.UTF_8));
        Files.write(new java.io.File(loopJob.folder, "validator").toPath(), "\"v1\"".getBytes(StandardCharsets.UTF_8));
        try {
            libLoop.downloadFile(loopJob, loopPart);
            Assert.fail("Repeated HTTP 416 must fail closed");
        } catch (IOException expected) {
            Assert.assertEquals("HTTP 416", expected.getMessage());
        }
        Assert.assertEquals("Must attempt at most twice (resume + single byte-0 restart)", 2, loopCalls.get());
    }

    // ---- Test Helper ----

    private static class FakeDownloadConn extends HttpsURLConnection {
        private final int status;
        private final String contentType;
        private byte[] body;
        final Map<String, String> headers = new HashMap<>();
        final Map<String, String> requestHeaders = new HashMap<>();
        volatile boolean disconnected;
        volatile int disconnectCount;

        FakeDownloadConn(URL url, int status, String contentType, byte[] body) {
            super(url);
            this.status = status;
            this.contentType = contentType;
            this.body = body != null ? body : new byte[0];
        }

        FakeDownloadConn header(String name, String value) {
            headers.put(name.toLowerCase(Locale.ROOT), value);
            return this;
        }

        void setBody(byte[] next) {
            this.body = next != null ? next : new byte[0];
        }

        @Override
        public void setRequestProperty(String key, String value) {
            if (key != null && value != null) {
                requestHeaders.put(key.toLowerCase(Locale.ROOT), value);
            }
        }

        @Override
        public String getRequestProperty(String key) {
            return key == null ? null : requestHeaders.get(key.toLowerCase(Locale.ROOT));
        }

        @Override public int getResponseCode() throws IOException { return status; }
        @Override public String getContentType() { return contentType; }
        @Override public long getContentLengthLong() { return body.length; }
        @Override public InputStream getInputStream() throws IOException { return new ByteArrayInputStream(body); }

        @Override
        public String getHeaderField(String name) {
            if (name == null) return null;
            if ("content-type".equalsIgnoreCase(name)) return contentType;
            return headers.get(name.toLowerCase(Locale.ROOT));
        }

        @Override public String getCipherSuite() { return "TLS_AES_128_GCM_SHA256"; }
        @Override public Certificate[] getLocalCertificates() { return null; }
        @Override public Certificate[] getServerCertificates() throws SSLPeerUnverifiedException { return new Certificate[0]; }
        @Override public void disconnect() { disconnected = true; disconnectCount++; }
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}
    }
}
