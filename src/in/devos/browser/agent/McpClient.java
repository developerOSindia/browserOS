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
    public static final class ServerConfig {
        public final String name;
        public final String endpointUrl;
        public final String bearerToken;

        public ServerConfig(String name, String endpointUrl, String bearerToken) {
            this.name = name == null ? "" : name.trim();
            this.endpointUrl = endpointUrl == null ? "" : endpointUrl.trim();
            this.bearerToken = bearerToken == null ? "" : bearerToken.trim();
        }
    }

    public static JSONArray listTools(ServerConfig server) throws Exception {
        if (!PrivacyEngine.isPublicHttpsUrl(server.endpointUrl)) {
            throw new IOException("MCP endpoint must be a public HTTPS URL");
        }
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
        if (!PrivacyEngine.isPublicHttpsUrl(server.endpointUrl)) {
            throw new IOException("MCP endpoint must be a public HTTPS URL");
        }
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
        c.setConnectTimeout(10_000);
        c.setReadTimeout(20_000);
        c.setInstanceFollowRedirects(false);
        c.setDoOutput(true);
        c.setRequestMethod("POST");
        c.setRequestProperty("Content-Type", "application/json");
        c.setRequestProperty("Accept", "application/json");
        if (!server.bearerToken.isEmpty()) {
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
            return delegate.createSocket(s, host, port, autoClose);
        }

        @Override
        public Socket createSocket(String host, int port) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected redirect host: " + host);
            Socket raw = new Socket();
            raw.connect(new InetSocketAddress(pinnedAddress, port), 10_000);
            return delegate.createSocket(raw, host, port, true);
        }

        @Override
        public Socket createSocket(String host, int port, InetAddress localHost, int localPort) throws IOException {
            if (!expectedHost.equalsIgnoreCase(host)) throw new IOException("Unexpected redirect host: " + host);
            Socket raw = new Socket();
            raw.bind(new InetSocketAddress(localHost, localPort));
            raw.connect(new InetSocketAddress(pinnedAddress, port), 10_000);
            return delegate.createSocket(raw, host, port, true);
        }

        @Override
        public Socket createSocket(InetAddress address, int port) throws IOException {
            return delegate.createSocket(pinnedAddress, port);
        }

        @Override
        public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) throws IOException {
            return delegate.createSocket(pinnedAddress, port, localAddress, localPort);
        }
    }
}
