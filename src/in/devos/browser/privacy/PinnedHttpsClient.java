package in.devos.browser.privacy;

import java.io.IOException;
import java.net.*;
import java.util.*;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Single-resolution, IP-pinned HTTPS connector with hop-by-hop redirect validation.
 *
 * Guarantees for direct HttpsURLConnection callers (McpClient, Hls, CronBotScheduler,
 * non-loopback AiProvider):
 * - Resolves each hop's hostname ONCE and verifies EVERY returned address is public
 *   (rejecting mixed public+private, loopback, link-local, site-local, CGNAT, multicast).
 * - Pins that single validated InetAddress inside {@link PinnedSslSocketFactory} across ALL
 *   supported {@code createSocket(...)} overloads, INCLUDING layered
 *   {@code createSocket(Socket, host, port, autoClose)}, verifying the connected peer bytes
 *   match the exact pinned public address (failing closed otherwise, including on multi-IP CDNs
 *   if the platform HTTP stack chooses a different IP).
 * - Rejects unpinned zero-arg {@code createSocket()}.
 * - Preserves TLS certificate checks, SNI ({@link SNIHostName}), and strict HTTPS hostname
 *   verification ({@code endpointIdentificationAlgorithm="HTTPS"} plus explicit
 *   {@link HostnameVerifier}).
 * - Disables automatic redirects and manually validates every redirect hop for HTTPS,
 *   public destination, CR/LF cleanliness, and optional domain scope.
 *
 * Limitation: Android System WebView does NOT expose a socket-factory hook for Chromium's
 * internal DNS stack, so WebView navigation cannot use this class for connection-level
 * DNS-rebinding pinning.
 *
 * Pure Java (zero Android dependencies) so DNS rebinding, layered sockets, and redirects
 * are JVM-testable.
 */
public final class PinnedHttpsClient {
    public interface DnsResolver {
        InetAddress[] resolveAll(String host) throws UnknownHostException;
    }

    public interface DomainScope {
        boolean isAllowed(String host);
    }

    public interface ConnectionOpener {
        HttpsURLConnection open(URL url, InetAddress pinnedAddress, String expectedHost, int connectTimeoutMs) throws IOException;
    }

    public static final class PreparedConnection {
        public final HttpsURLConnection connection;
        public final String finalUrl;
        public final InetAddress pinnedAddress;
        public final List<String> redirects;

        public PreparedConnection(HttpsURLConnection connection, String finalUrl,
                                  InetAddress pinnedAddress, List<String> redirects) {
            this.connection = connection;
            this.finalUrl = finalUrl;
            this.pinnedAddress = pinnedAddress;
            this.redirects = Collections.unmodifiableList(new ArrayList<>(redirects));
        }
    }

    private PinnedHttpsClient() {}

    /** Resolves host ONCE and returns the first verified public InetAddress, rejecting mixed/private results. */
    public static InetAddress resolveAndVerifyPublic(String host, DnsResolver resolver) throws IOException {
        if (host == null || host.trim().isEmpty()) {
            throw new IOException("Empty hostname");
        }
        String norm = normalizeHost(host);
        if (norm.isEmpty() || PrivacyEngine.isPrivateOrLocalHost(norm)) {
            throw new IOException("Blocked private or local host: " + norm);
        }
        DnsResolver r = resolver != null ? resolver : InetAddress::getAllByName;
        InetAddress[] addrs = r.resolveAll(norm);
        if (addrs == null || addrs.length == 0) {
            throw new IOException("No DNS addresses resolved for: " + norm);
        }
        for (InetAddress a : addrs) {
            if (!isPublicAddress(a)) {
                throw new IOException("Host resolves to non-public address: " + norm);
            }
        }
        return addrs[0];
    }

    public static boolean isPublicAddress(InetAddress a) {
        if (a == null) return false;
        if (a.isAnyLocalAddress() || a.isLoopbackAddress() || a.isLinkLocalAddress()
                || a.isSiteLocalAddress() || a.isMulticastAddress()) {
            return false;
        }
        return !PrivacyEngine.isPrivateOrLocalHost(a.getHostAddress());
    }

    /** Creates a strict HostnameVerifier bound to {@code expectedHost} delegating to the platform verifier. */
    public static HostnameVerifier strictHostnameVerifier(String expectedHost) {
        final String normExpected = normalizeHost(expectedHost);
        final HostnameVerifier base = HttpsURLConnection.getDefaultHostnameVerifier();
        return (String hostname, SSLSession session) -> {
            if (normExpected.isEmpty() || hostname == null || session == null) return false;
            if (!normExpected.equalsIgnoreCase(normalizeHost(hostname))) return false;
            return base != null && base.verify(normExpected, session);
        };
    }

    public static PreparedConnection openValidated(
            String initialUrl,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxRedirects,
            boolean followRedirects,
            DnsResolver resolver,
            DomainScope scope
    ) throws IOException {
        return openValidated(initialUrl, connectTimeoutMs, readTimeoutMs, maxRedirects, followRedirects,
            resolver, scope, PinnedHttpsClient::defaultOpen);
    }

    public static PreparedConnection openValidated(
            String initialUrl,
            int connectTimeoutMs,
            int readTimeoutMs,
            int maxRedirects,
            boolean followRedirects,
            DnsResolver resolver,
            DomainScope scope,
            ConnectionOpener opener
    ) throws IOException {
        String currentUrl = initialUrl == null ? "" : initialUrl.trim();
        List<String> hops = new ArrayList<>();
        int allowedHops = followRedirects ? Math.max(0, Math.min(maxRedirects, 5)) : 0;

        for (int hop = 0; hop <= allowedHops; hop++) {
            if (containsControlChars(currentUrl)) {
                throw new IOException("Blocked URL containing control characters");
            }
            if (!PrivacyEngine.isPublicHttpsUrl(currentUrl)) {
                throw new IOException("Blocked non-public or insecure URL: " + currentUrl);
            }
            URI uri = URI.create(currentUrl);
            String host = uri.getHost();
            if (host == null || host.isEmpty()) {
                throw new IOException("Missing host in URL: " + currentUrl);
            }
            String normHost = normalizeHost(host);
            if (scope != null && !scope.isAllowed(normHost)) {
                throw new IOException("Blocked destination outside scope: " + normHost);
            }
            // Single DNS resolution — exact InetAddress is pinned and verified on the TLS socket factory!
            InetAddress pinned = resolveAndVerifyPublic(normHost, resolver);
            URL url = uri.toURL();
            if (!normHost.equalsIgnoreCase(normalizeHost(url.getHost()))) {
                throw new IOException("URL host mismatch");
            }
            HttpsURLConnection conn = opener.open(url, pinned, normHost, connectTimeoutMs);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);

            if (!followRedirects) {
                return new PreparedConnection(conn, currentUrl, pinned, hops);
            }

            int status = conn.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new IOException("Redirect HTTP " + status + " missing Location header");
                }
                String cleanLoc = loc.trim();
                if (containsControlChars(cleanLoc)) {
                    throw new IOException("Blocked redirect Location containing control characters");
                }
                if (hop == allowedHops) {
                    throw new IOException("Too many redirects (>" + allowedHops + ")");
                }
                final String resolvedNext;
                try {
                    resolvedNext = uri.resolve(cleanLoc).toString();
                } catch (IllegalArgumentException e) {
                    throw new IOException("Malformed redirect Location header", e);
                }
                if (containsControlChars(resolvedNext) || !PrivacyEngine.isPublicHttpsUrl(resolvedNext)) {
                    throw new IOException("Blocked redirect to non-public or insecure URL: " + resolvedNext);
                }
                String nextHost = normalizeHost(PrivacyEngine.hostOf(resolvedNext));
                if (nextHost.isEmpty()) {
                    throw new IOException("Blocked redirect missing valid host: " + resolvedNext);
                }
                if (scope != null && !scope.isAllowed(nextHost)) {
                    throw new IOException("Blocked redirect outside scope: " + nextHost);
                }
                hops.add(resolvedNext);
                currentUrl = resolvedNext;
                continue;
            }
            return new PreparedConnection(conn, currentUrl, pinned, hops);
        }
        throw new IOException("Exceeded redirect limit");
    }

    private static HttpsURLConnection defaultOpen(URL url, InetAddress pinned, String expectedHost, int connectTimeoutMs)
            throws IOException {
        HttpsURLConnection conn = (HttpsURLConnection) url.openConnection(Proxy.NO_PROXY);
        conn.setSSLSocketFactory(new PinnedSslSocketFactory(
            HttpsURLConnection.getDefaultSSLSocketFactory(), expectedHost, pinned, connectTimeoutMs));
        conn.setHostnameVerifier(strictHostnameVerifier(expectedHost));
        return conn;
    }

    private static String normalizeHost(String host) {
        if (host == null) return "";
        String h = host.trim().toLowerCase(Locale.ROOT);
        if (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty() || h.endsWith(".") || h.contains("..")) return "";
        return h;
    }

    private static boolean containsControlChars(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7F) return true;
        }
        return false;
    }

    /**
     * Pins a single pre-validated public {@link InetAddress} across every supported socket creation path,
     * including layered {@link #createSocket(Socket, String, int, boolean)}, while preserving TLS
     * certificate checks, SNI, and strict HTTPS hostname verification.
     */
    public static final class PinnedSslSocketFactory extends SSLSocketFactory {
        private final SSLSocketFactory delegate;
        private final String expectedHost;
        private final InetAddress pinnedAddress;
        private final int connectTimeoutMs;

        public PinnedSslSocketFactory(SSLSocketFactory delegate, String expectedHost,
                                     InetAddress pinnedAddress, int connectTimeoutMs) {
            if (delegate == null) throw new IllegalArgumentException("Delegate SSLSocketFactory is required");
            String norm = normalizeHost(expectedHost);
            if (norm.isEmpty()) throw new IllegalArgumentException("Expected TLS host is required");
            if (!isPublicAddress(pinnedAddress)) {
                throw new IllegalArgumentException("Pinned address must be a verified public address");
            }
            this.delegate = delegate;
            this.expectedHost = norm;
            this.pinnedAddress = pinnedAddress;
            this.connectTimeoutMs = connectTimeoutMs > 0 ? connectTimeoutMs : 10_000;
        }

        public InetAddress pinnedAddress() { return pinnedAddress; }
        public String expectedHost() { return expectedHost; }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        /** Fail closed: unconnected sockets cannot guarantee pinned peer enforcement. */
        @Override
        public Socket createSocket() throws IOException {
            throw new IOException("Unpinned unconnected sockets are disallowed");
        }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            try {
                verifyHostMatches(host, "TLS");
                verifyConnectedPeer(s);
            } catch (IOException e) {
                if (autoClose && s != null) {
                    try { s.close(); } catch (IOException ignored) {}
                }
                throw e;
            }
            Socket wrapped = delegate.createSocket(s, expectedHost, port, autoClose);
            configureTlsSocket(wrapped);
            return wrapped;
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            verifyHostMatches(host, "connection");
            Socket raw = new Socket();
            try {
                raw.connect(new InetSocketAddress(pinnedAddress, port), connectTimeoutMs);
                verifyConnectedPeer(raw);
                Socket wrapped = delegate.createSocket(raw, expectedHost, port, true);
                configureTlsSocket(wrapped);
                return wrapped;
            } catch (IOException | RuntimeException e) {
                try { raw.close(); } catch (IOException ignored) {}
                throw e;
            }
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            verifyHostMatches(host, "connection");
            Socket raw = new Socket();
            try {
                raw.bind(new InetSocketAddress(localHost, localPort));
                raw.connect(new InetSocketAddress(pinnedAddress, port), connectTimeoutMs);
                verifyConnectedPeer(raw);
                Socket wrapped = delegate.createSocket(raw, expectedHost, port, true);
                configureTlsSocket(wrapped);
                return wrapped;
            } catch (IOException | RuntimeException e) {
                try { raw.close(); } catch (IOException ignored) {}
                throw e;
            }
        }

        @Override
        public Socket createSocket(InetAddress address, int port) throws IOException {
            verifyAddressMatches(address);
            Socket raw = new Socket();
            try {
                raw.connect(new InetSocketAddress(pinnedAddress, port), connectTimeoutMs);
                verifyConnectedPeer(raw);
                Socket wrapped = delegate.createSocket(raw, expectedHost, port, true);
                configureTlsSocket(wrapped);
                return wrapped;
            } catch (IOException | RuntimeException e) {
                try { raw.close(); } catch (IOException ignored) {}
                throw e;
            }
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            verifyAddressMatches(address);
            Socket raw = new Socket();
            try {
                raw.bind(new InetSocketAddress(localAddress, localPort));
                raw.connect(new InetSocketAddress(pinnedAddress, port), connectTimeoutMs);
                verifyConnectedPeer(raw);
                Socket wrapped = delegate.createSocket(raw, expectedHost, port, true);
                configureTlsSocket(wrapped);
                return wrapped;
            } catch (IOException | RuntimeException e) {
                try { raw.close(); } catch (IOException ignored) {}
                throw e;
            }
        }

        private void verifyHostMatches(String host, String context) throws IOException {
            String norm = normalizeHost(host);
            if (norm.isEmpty() || !expectedHost.equalsIgnoreCase(norm)) {
                throw new IOException("Unexpected " + context + " host: " + host);
            }
        }

        private void verifyAddressMatches(InetAddress address) throws IOException {
            if (address == null || !Arrays.equals(pinnedAddress.getAddress(), address.getAddress())) {
                throw new IOException("Unexpected connection address: "
                    + (address == null ? "null" : address.getHostAddress()));
            }
        }

        private void verifyConnectedPeer(Socket s) throws IOException {
            if (s == null || s.isClosed() || !s.isConnected()) {
                throw new IOException("Socket is not connected; cannot verify pinned peer address");
            }
            SocketAddress remote = s.getRemoteSocketAddress();
            if (!(remote instanceof InetSocketAddress)) {
                throw new IOException("Unable to verify remote socket address type");
            }
            InetAddress peer = ((InetSocketAddress) remote).getAddress();
            if (peer == null) {
                throw new IOException("Connected peer address is unresolved");
            }
            if (!isPublicAddress(peer)) {
                throw new IOException("Connected peer is not a public address: " + peer.getHostAddress());
            }
            if (!Arrays.equals(pinnedAddress.getAddress(), peer.getAddress())) {
                throw new IOException("Connected peer " + peer.getHostAddress()
                    + " does not match pinned address " + pinnedAddress.getHostAddress());
            }
        }

        private void configureTlsSocket(Socket socket) {
            if (!(socket instanceof SSLSocket)) return;
            SSLSocket ssl = (SSLSocket) socket;
            SSLParameters params = ssl.getSSLParameters();
            if (params == null) return;
            params.setEndpointIdentificationAlgorithm("HTTPS");
            if (!isIpLiteral(expectedHost)) {
                try {
                    params.setServerNames(Collections.singletonList(new SNIHostName(expectedHost)));
                } catch (IllegalArgumentException ignored) {
                    // Leave SNI unset if host is not representable as DNS SNI name
                }
            }
            ssl.setSSLParameters(params);
        }

        private static boolean isIpLiteral(String host) {
            return host.matches("^\\d{1,3}(?:\\.\\d{1,3}){3}$") || host.contains(":");
        }
    }
}
