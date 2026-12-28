package in.devos.browser.agent;

import in.devos.browser.privacy.PrivacyEngine;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.json.*;

/**
 * Minimal Streamable HTTP MCP (Model Context Protocol) client.
 * - Opt-in only; never connects to unconfigured servers.
 * - Enforces public HTTPS URLs (SSRF protection) and strict timeouts.
 * - Never executes stdio/shell commands on Android.
 */
public final class McpClient {
    private static final int CONNECT_TIMEOUT_MS = 10_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    public static final class ServerConfig {
        public final String name;
        public final String endpointUrl;
        public final String bearerToken;
        final boolean invalidHeaderChars;

        public ServerConfig(String name, String endpointUrl, String bearerToken) {
            this.invalidHeaderChars = containsCrLfOrNull(name) || containsCrLfOrNull(bearerToken);
            this.name = name == null ? "" : name.trim();
            this.endpointUrl = endpointUrl == null ? "" : endpointUrl.trim();
            this.bearerToken = bearerToken == null ? "" : bearerToken.trim();
        }
    }

    private static boolean containsCrLfOrNull(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\r' || c == '\n' || c == '\0') return true;
        }
        return false;
    }

    private static void validateServerConfig(ServerConfig server) throws IOException {
        if (server == null) {
            throw new IOException("MCP server config is required");
        }
        if (server.invalidHeaderChars || containsCrLfOrNull(server.bearerToken) || containsCrLfOrNull(server.name)) {
            throw new IOException("Invalid MCP bearer token");
        }
        if (!PrivacyEngine.isPublicHttpsUrl(server.endpointUrl)) {
            throw new IOException("MCP endpoint must be a public HTTPS URL");
        }
    }

    public static JSONArray listTools(ServerConfig server) throws Exception {
        validateServerConfig(server);
        JSONObject req = new JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "tools/list")
            .put("params", new JSONObject());
        JSONObject resp = postJsonRpc(server, req);
        JSONObject result = resp.optJSONObject("result");
        return result == null ? new JSONArray() : result.optJSONArray("tools");
    }

    public static JSONObject callTool(ServerConfig server, String toolName, JSONObject arguments) throws Exception {
        validateServerConfig(server);
        JSONObject req = new JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 2)
            .put("method", "tools/call")
            .put("params", new JSONObject()
                .put("name", toolName)
                .put("arguments", arguments == null ? new JSONObject() : arguments));
        return postJsonRpc(server, req);
    }

    private static JSONObject postJsonRpc(ServerConfig server, JSONObject payload) throws Exception {
        validateServerConfig(server);
        URI uri = URI.create(server.endpointUrl);
        URL url = uri.toURL();
        if (uri.getHost() == null || !uri.getHost().equalsIgnoreCase(url.getHost())) {
            throw new IOException("MCP host validation mismatch");
        }
        final String host = url.getHost();
        final InetAddress[] resolved = InetAddress.getAllByName(host);
        if (resolved == null || resolved.length == 0) {
            throw new IOException("Unable to resolve MCP host");
        }
        for (InetAddress addr : resolved) {
            if (addr.isAnyLocalAddress() || addr.isLoopbackAddress() || addr.isLinkLocalAddress()
                    || addr.isSiteLocalAddress() || addr.isMulticastAddress()
                    || PrivacyEngine.isPrivateOrLocalHost(addr.getHostAddress())) {
                throw new IOException("MCP host resolves to non-public address");
            }
        }
        final InetAddress pinned = resolved[0];
        javax.net.ssl.HttpsURLConnection c = (javax.net.ssl.HttpsURLConnection) url.openConnection(Proxy.NO_PROXY);
        final javax.net.ssl.SSLSocketFactory baseFactory = javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory();
        c.setSSLSocketFactory(new PinnedHostSocketFactory(baseFactory, host, pinned));
        c.setConnectTimeout(CONNECT_TIMEOUT_MS);
        c.setReadTimeout(READ_TIMEOUT_MS);
        c.setInstanceFollowRedirects(false);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json");
        if (!server.bearerToken.isEmpty()) {
            if (containsCrLfOrNull(server.bearerToken)) {
                throw new IOException("Invalid MCP bearer token");
            }
            c.setRequestProperty("Authorization", "Bearer " + server.bearerToken);
        }
        try {
            byte[] body = payload.toString().getBytes(StandardCharsets.UTF_8);
            try (OutputStream out = c.getOutputStream()) {
                out.write(body);
            }
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("MCP HTTP " + status);
            }
            StringBuilder sb = new StringBuilder();
            try (Reader in = new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buf = new char[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    sb.append(buf, 0, n);
                    if (sb.length() > 1_000_000) throw new IOException("MCP response too large");
                }
            }
            return new JSONObject(sb.toString());
        } finally {
            c.disconnect();
        }
    }

    /** Pins a pre-validated InetAddress to eliminate DNS-rebinding TOCTOU while keeping TLS SNI/hostname checks. */
    private static final class PinnedHostSocketFactory extends javax.net.ssl.SSLSocketFactory {
        private final javax.net.ssl.SSLSocketFactory delegate;
        private final String expectedHost;
        private final InetAddress pinnedAddress;

        PinnedHostSocketFactory(javax.net.ssl.SSLSocketFactory delegate, String expectedHost, InetAddress pinnedAddress) {
            this.delegate = delegate;
            this.expectedHost = expectedHost;
            this.pinnedAddress = pinnedAddress;
        }

        @Override public String[] getDefaultCipherSuites() { return delegate.getDefaultCipherSuites(); }
        @Override public String[] getSupportedCipherSuites() { return delegate.getSupportedCipherSuites(); }

        @Override
        public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected TLS host: " + host);
            return delegate.createSocket(s, host, port, autoClose);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected redirect host: " + host);
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected redirect host: " + host);
            Socket raw = new Socket();
            raw.bind(new InetSocketAddress(localHost, localPort));
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(InetAddress address, int port) throws IOException {
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            Socket raw = new Socket();
            raw.bind(new InetSocketAddress(localAddress, localPort));
            raw.connect(new InetSocketAddress(pinnedAddress, port), CONNECT_TIMEOUT_MS);
            return delegate.createSocket(raw, expectedHost, port, true);
        }
    }
}
