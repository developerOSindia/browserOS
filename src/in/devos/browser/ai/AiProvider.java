package in.devos.browser.ai;

import android.content.Context;
import in.devos.browser.security.KeyStoreVault;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.json.*;

/**
 * Unified AI provider layer supporting:
 * - Offline page search & extractive summaries
 * - Local OpenAI-compatible server (127.0.0.1:8080)
 * - Ollama (127.0.0.1:11434)
 * - OpenAI, Gemini, Anthropic (native Messages API), OpenRouter, Groq, Cloudflare Workers AI
 * - Custom HTTPS OpenAI-compatible endpoints
 *
 * API keys are encrypted via Android Keystore (AES-256-GCM) when saved in regular mode.
 * Never persists keys in private browsing mode.
 */
public final class AiProvider {
    public enum Kind {
        OFFLINE("Offline • Page search", "ऑफ़लाइन • पेज खोज", "", ""),
        LOCAL("Local OpenAI server", "स्थानीय सर्वर", "http://127.0.0.1:8080/v1/chat/completions", "local"),
        LM_STUDIO("LM Studio (Local)", "LM Studio (स्थानीय)", "http://127.0.0.1:1234/v1/chat/completions", "local-model"),
        OLLAMA("Ollama (Local)", "ओलामा (स्थानीय)", "http://127.0.0.1:11434/v1/chat/completions", "llama3.2"),
        XAI_GROK("xAI Grok", "xAI Grok", "https://api.x.ai/v1/chat/completions", "grok-2-latest"),
        OPENAI("OpenAI", "OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4o-mini"),
        GEMINI("Gemini", "Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions", "gemini-2.5-flash"),
        ANTHROPIC("Anthropic Claude", "Anthropic Claude", "https://api.anthropic.com/v1/messages", "claude-3-5-sonnet-latest"),
        OPENROUTER("OpenRouter", "OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "openai/gpt-4o-mini"),
        GROQ("Groq", "Groq", "https://api.groq.com/openai/v1/chat/completions", "llama-3.3-70b-versatile"),
        CLOUDFLARE("Cloudflare Workers AI", "Cloudflare Workers AI", "", "@cf/meta/llama-3.1-8b-instruct"),
        CUSTOM("Custom HTTPS endpoint", "कस्टम HTTPS एंडपॉइंट", "", "");

        public final String labelEn, labelHi, defaultEndpoint, defaultModel;
        Kind(String labelEn, String labelHi, String defaultEndpoint, String defaultModel) {
            this.labelEn = labelEn;
            this.labelHi = labelHi;
            this.defaultEndpoint = defaultEndpoint;
            this.defaultModel = defaultModel;
        }
        public String label(boolean hindi) { return hindi ? labelHi : labelEn; }
        public boolean requiresKey() { return this != OFFLINE && this != LOCAL && this != LM_STUDIO && this != OLLAMA; }
    }

    public static final class Response {
        public final String text;
        public final int promptTokens;
        public final int completionTokens;
        public Response(String text, int promptTokens, int completionTokens) {
            this.text = text;
            this.promptTokens = promptTokens;
            this.completionTokens = completionTokens;
        }
    }

    public static final AtomicInteger totalRequests = new AtomicInteger();
    public static final AtomicInteger totalTokens = new AtomicInteger();

    private static final String PREFS = "devos_ai_prefs";
    private final KeyStoreVault vault;
    private final boolean guest;
    private final Context appContext;

    public volatile HttpURLConnection activeConnection;

    public AiProvider(Context context, boolean guest) {
        this.appContext = context.getApplicationContext();
        this.guest = guest;
        this.vault = guest ? null : new KeyStoreVault(this.appContext);
    }

    public Kind getSelectedKind() {
        int ord = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt("kind", 0);
        Kind[] vals = Kind.values();
        return ord >= 0 && ord < vals.length ? vals[ord] : Kind.OFFLINE;
    }

    public void setSelectedKind(Kind kind) {
        if (guest) return;
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("kind", kind.ordinal()).apply();
    }

    public String getModel(Kind kind) {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("model_" + kind.name(), kind.defaultModel);
    }

    public void setModel(Kind kind, String model) {
        if (guest) return;
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("model_" + kind.name(), model == null ? "" : model.trim()).apply();
    }

    public String getEndpoint(Kind kind) {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString("endpoint_" + kind.name(), kind.defaultEndpoint);
    }

    public void setEndpoint(Kind kind, String endpoint) {
        if (guest) return;
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("endpoint_" + kind.name(), endpoint == null ? "" : endpoint.trim()).apply();
    }

    public String getAccountId() {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("cf_account", "");
    }

    public void setAccountId(String id) {
        if (guest) return;
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("cf_account", id == null ? "" : id.trim()).apply();
    }

    public String getApiKey(Kind kind) {
        if (guest || vault == null) return "";
        return vault.getSecret("key_" + kind.name());
    }

    public boolean setApiKey(Kind kind, String key) {
        if (guest || vault == null) return false;
        return vault.putSecret("key_" + kind.name(), key == null ? "" : key.trim());
    }

    public void clearAllKeys() {
        if (vault != null) vault.clearAll();
    }

    public void cancelActive() {
        HttpURLConnection c = activeConnection;
        if (c != null) new Thread(c::disconnect).start();
    }

    public Response complete(Kind kind, String model, String apiKey, String endpointOverride,
                             String accountId, String systemPrompt, JSONArray messages) throws Exception {
        if (kind == Kind.OFFLINE) {
            throw new IllegalStateException("Offline mode does not use network completion");
        }
        if (apiKey != null && (apiKey.indexOf('\r') >= 0 || apiKey.indexOf('\n') >= 0)) {
            throw new IOException("Invalid control characters in API key");
        }
        String endpoint;
        if (kind == Kind.CLOUDFLARE) {
            String acct = accountId == null ? "" : accountId.trim();
            if (!acct.matches("^[a-fA-F0-9]{32}$")) {
                throw new IOException("Invalid Cloudflare Account ID format");
            }
            endpoint = "https://api.cloudflare.com/client/v4/accounts/" + acct + "/ai/v1/chat/completions";
        } else {
            endpoint = (endpointOverride != null && !endpointOverride.isEmpty()) ? endpointOverride.trim() : kind.defaultEndpoint;
        }
        if (endpoint == null || endpoint.isEmpty()) throw new IOException("Endpoint not configured");
        if (kind == Kind.LOCAL || kind == Kind.LM_STUDIO || kind == Kind.OLLAMA) {
            URI u = URI.create(endpoint);
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase(Locale.ROOT);
            if (!("http".equals(scheme) || "https".equals(scheme)) || u.getRawUserInfo() != null) {
                throw new IOException("Local server endpoint must be HTTP/HTTPS without credentials");
            }
            String host = u.getHost() == null ? "" : u.getHost().toLowerCase(Locale.ROOT);
            if (!("127.0.0.1".equals(host) || "localhost".equals(host) || "::1".equals(host) || "[::1]".equals(host))) {
                throw new IOException("Local server endpoint must point to loopback (127.0.0.1 / localhost / [::1])");
            }
            String lookupHost = host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
            InetAddress[] resolved = InetAddress.getAllByName(lookupHost);
            if (resolved == null || resolved.length == 0) {
                throw new IOException("Local server endpoint did not resolve");
            }
            for (InetAddress addr : resolved) {
                if (!addr.isLoopbackAddress()) {
                    throw new IOException("Local server endpoint must resolve strictly to loopback");
                }
            }
        } else if (!in.devos.browser.privacy.PrivacyEngine.isPublicHttpsUrl(endpoint)) {
            throw new IOException("Cloud AI endpoint must be a public HTTPS URL");
        }

        byte[] payload;
        if (kind == Kind.ANTHROPIC) {
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("max_tokens", 1024);
            if (systemPrompt != null && !systemPrompt.isEmpty()) body.put("system", systemPrompt);
            body.put("messages", messages);
            payload = body.toString().getBytes(StandardCharsets.UTF_8);
        } else {
            JSONArray fullMessages = new JSONArray();
            if (systemPrompt != null && !systemPrompt.isEmpty()) {
                fullMessages.put(new JSONObject().put("role", "system").put("content", systemPrompt));
            }
            for (int i = 0; i < messages.length(); i++) fullMessages.put(messages.get(i));
            JSONObject body = new JSONObject();
            body.put("model", model);
            body.put("messages", fullMessages);
            payload = body.toString().getBytes(StandardCharsets.UTF_8);
        }

        HttpURLConnection c;
        if (kind == Kind.LOCAL || kind == Kind.LM_STUDIO || kind == Kind.OLLAMA) {
            // Explicitly configured loopback-only local AI server path (never reachable from untrusted agent tools)
            c = (HttpURLConnection) new URL(endpoint).openConnection(Proxy.NO_PROXY);
            c.setConnectTimeout(12_000);
            c.setReadTimeout(90_000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
        } else {
            // Single DNS resolution + pinned InetAddress + no redirects for external cloud providers
            in.devos.browser.privacy.PinnedHttpsClient.PreparedConnection prep =
                in.devos.browser.privacy.PinnedHttpsClient.openValidated(
                    endpoint, 12_000, 90_000, 0, false, null, null);
            c = prep.connection;
        }
        activeConnection = c;
        try {
            c.setDoOutput(true);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json");
            if (kind == Kind.ANTHROPIC) {
                c.setRequestProperty("x-api-key", apiKey);
                c.setRequestProperty("anthropic-version", "2023-06-01");
            } else if (kind.requiresKey()) {
                c.setRequestProperty("Authorization", "Bearer " + apiKey);
            }
            try (OutputStream out = c.getOutputStream()) {
                out.write(payload);
            }
            int status = c.getResponseCode();
            if (status != 200) {
                throw new IOException("HTTP " + status);
            }
            StringBuilder raw = new StringBuilder();
            try (Reader in = new InputStreamReader(c.getInputStream(), StandardCharsets.UTF_8)) {
                char[] buf = new char[4096];
                for (int n; (n = in.read(buf)) != -1;) {
                    raw.append(buf, 0, n);
                    if (raw.length() > 2_000_000) throw new IOException("Response too large");
                }
            }
            JSONObject json = new JSONObject(raw.toString());
            String text;
            int inTok = 0, outTok = 0;
            if (kind == Kind.ANTHROPIC) {
                JSONArray content = json.getJSONArray("content");
                text = content.getJSONObject(0).getString("text");
                JSONObject usage = json.optJSONObject("usage");
                if (usage != null) {
                    inTok = usage.optInt("input_tokens", 0);
                    outTok = usage.optInt("output_tokens", 0);
                }
            } else {
                text = json.getJSONArray("choices").getJSONObject(0)
                    .getJSONObject("message").getString("content");
                JSONObject usage = json.optJSONObject("usage");
                if (usage != null) {
                    inTok = usage.optInt("prompt_tokens", 0);
                    outTok = usage.optInt("completion_tokens", 0);
                }
            }
            totalRequests.incrementAndGet();
            totalTokens.addAndGet(inTok + outTok);
            return new Response(text, inTok, outTok);
        } finally {
            activeConnection = null;
            c.disconnect();
        }
    }
}
