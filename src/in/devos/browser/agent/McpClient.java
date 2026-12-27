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
        HttpURLConnection c = (HttpURLConnection) new URL(server.endpointUrl).openConnection(Proxy.NO_PROXY);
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
}
