package in.devos.browser.desktop;

import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import in.devos.browser.DesktopPolicyBridge;
import in.devos.browser.agent.AgentMemory;
import in.devos.browser.ai.DevOsServerGuard;
import in.devos.browser.engine.BookmarkStore;
import in.devos.browser.extensions.api.SimpleJson;
import in.devos.browser.privacy.PrivacyEngine;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.BindException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Local loopback-only Streamable HTTP / JSON-RPC 2.0 MCP server for Rachana Desktop.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Strictly bound to {@code 127.0.0.1} (default port 9200 with fallback to ephemeral port 0).</li>
 *   <li>Secured via {@link DevOsServerGuard} ({@code lanEnabled = false}, 60 req/min rate limit,
 *       constant-time Bearer token check; raw token is never written to disk or stdout/stderr).</li>
 *   <li>Exposes safe, structured browser inspection &amp; URL-open-approval tools only — never
 *       arbitrary JS evaluation or shell execution.</li>
 *   <li>Never leaks private-browsing tabs, private pages, or private console errors.</li>
 * </ul>
 */
public final class DesktopMcpServer {
    public static final int DEFAULT_PORT = 9200;
    public static final int RATE_LIMIT_PER_MINUTE = 60;
    public static final int MAX_REQUEST_BYTES = 256 * 1024;
    public static final int MAX_PENDING_ACTIONS = 32;
    public static final int MAX_SNAPSHOT_TABS = 200;
    public static final int MAX_SNAPSHOT_ERRORS = 100;
    public static final int MAX_PAGE_TEXT_CHARS = 8000;
    public static final int MAX_BOOKMARK_RESULTS = 500;

    private static final String SERVER_NAME = "rachana-desktop-mcp";
    private static final String SERVER_VERSION = "1.0.0-alpha.1-rachana-desktop";
    private static final String DEFAULT_PROTOCOL_VERSION = "2024-11-05";

    public static final class TabSnapshot {
        public final String id;
        public final String title;
        public final String url;
        public final String spaceId;

        public TabSnapshot(String id, String title, String url, String spaceId) {
            this.id = id;
            this.title = title;
            this.url = url;
            this.spaceId = spaceId;
        }
    }

    public static final class ActivePageSnapshot {
        public final String url;
        public final String title;
        public final String text;

        public ActivePageSnapshot(String url, String title, String text) {
            this.url = url;
            this.title = title;
            this.text = text;
        }
    }

    public static final class ConsoleErrorSnapshot {
        public final String level;
        public final String message;
        public final String source;
        public final int line;

        public ConsoleErrorSnapshot(String level, String message, String source, int line) {
            this.level = level;
            this.message = message;
            this.source = source;
            this.line = line;
        }
    }

    public static final class QueuedAction {
        public final String actionId;
        public final String type;
        public final String url;
        public final boolean newTab;
        public final long createdAt;
        public String status;

        QueuedAction(String actionId, String type, String url, boolean newTab, long createdAt) {
            this.actionId = actionId;
            this.type = type;
            this.url = url;
            this.newTab = newTab;
            this.createdAt = createdAt;
            this.status = "PENDING_APPROVAL";
        }
    }

    public static final class SnapshotResult {
        public final int tabCount;
        public final int consoleErrorCount;
        public final boolean hasActivePage;

        SnapshotResult(int tabCount, int consoleErrorCount, boolean hasActivePage) {
            this.tabCount = tabCount;
            this.consoleErrorCount = consoleErrorCount;
            this.hasActivePage = hasActivePage;
        }
    }

    public static final class ResolveResult {
        public final boolean found;
        public final String actionId;
        public final String status;
        public final String url;
        public final boolean approved;
        public final int remaining;

        ResolveResult(boolean found, String actionId, String status, String url, boolean approved, int remaining) {
            this.found = found;
            this.actionId = actionId;
            this.status = status;
            this.url = url;
            this.approved = approved;
            this.remaining = remaining;
        }
    }

    private final Supplier<List<BookmarkStore.Entry>> bookmarksSupplier;
    private final Object lifecycleLock = new Object();
    private final Object stateLock = new Object();

    private HttpServer server;
    private ExecutorService executor;
    private DevOsServerGuard guard;
    private String activeToken = "";
    private String endpoint = "";
    private final AtomicLong requestsServed = new AtomicLong(0L);
    private final AtomicLong actionSeq = new AtomicLong(0L);

    private List<TabSnapshot> tabs = Collections.emptyList();
    private ActivePageSnapshot activePage = null;
    private List<ConsoleErrorSnapshot> consoleErrors = Collections.emptyList();
    private long snapshotUpdatedAt = 0L;

    private final Deque<QueuedAction> pendingActions = new ArrayDeque<>();
    private final Map<String, QueuedAction> pendingById = new LinkedHashMap<>();

    public DesktopMcpServer(Supplier<List<BookmarkStore.Entry>> bookmarksSupplier) {
        this.bookmarksSupplier = bookmarksSupplier;
    }

    public boolean isRunning() {
        synchronized (lifecycleLock) {
            return server != null;
        }
    }

    public String getEndpoint() {
        synchronized (lifecycleLock) {
            return server == null ? "" : endpoint;
        }
    }

    public long getRequestsServed() {
        return requestsServed.get();
    }

    public int getPendingActionCount() {
        synchronized (stateLock) {
            return pendingActions.size();
        }
    }

    /**
     * Starts the loopback HTTP MCP server bound strictly to {@code 127.0.0.1}.
     * Returns the bearer token strictly to the local stdin/stdout owner UI.
     */
    public String start(int requestedPort) throws IOException {
        if (requestedPort < 0 || requestedPort > 65535) {
            throw new IllegalArgumentException("Invalid TCP port: " + requestedPort);
        }
        synchronized (lifecycleLock) {
            if (server != null) {
                return activeToken;
            }
            InetAddress loopback = InetAddress.getByName("127.0.0.1");
            HttpServer created;
            try {
                created = HttpServer.create(new InetSocketAddress(loopback, requestedPort), 16);
            } catch (BindException busy) {
                if (requestedPort == 0) {
                    throw busy;
                }
                created = HttpServer.create(new InetSocketAddress(loopback, 0), 16);
            }

            String token = DevOsServerGuard.generateToken();
            DevOsServerGuard serverGuard = new DevOsServerGuard(token, RATE_LIMIT_PER_MINUTE, false);
            AtomicInteger threadCounter = new AtomicInteger(1);
            ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
                Thread t = new Thread(r, "rachana-mcp-" + threadCounter.getAndIncrement());
                t.setDaemon(true);
                return t;
            });

            created.createContext("/mcp", this::handleMcpExchange);
            created.createContext("/", exchange -> handleUnexpectedPath(exchange));
            created.setExecutor(pool);
            created.start();

            this.server = created;
            this.executor = pool;
            this.guard = serverGuard;
            this.activeToken = token;
            this.endpoint = "http://127.0.0.1:" + created.getAddress().getPort() + "/mcp";
            this.requestsServed.set(0L);
            return token;
        }
    }

    public void stop() {
        HttpServer toStop;
        ExecutorService pool;
        synchronized (lifecycleLock) {
            toStop = this.server;
            pool = this.executor;
            this.server = null;
            this.executor = null;
            this.guard = null;
            this.activeToken = "";
            this.endpoint = "";
        }
        synchronized (stateLock) {
            this.tabs = Collections.emptyList();
            this.activePage = null;
            this.consoleErrors = Collections.emptyList();
            this.snapshotUpdatedAt = 0L;
            this.pendingActions.clear();
            this.pendingById.clear();
        }
        if (toStop != null) {
            toStop.stop(0);
        }
        if (pool != null) {
            pool.shutdownNow();
        }
    }

    public SnapshotResult updateSnapshot(
            List<TabSnapshot> sanitizedTabs,
            ActivePageSnapshot sanitizedActivePage,
            List<ConsoleErrorSnapshot> sanitizedConsoleErrors) {
        List<TabSnapshot> safeTabs = sanitizedTabs == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(sanitizedTabs));
        List<ConsoleErrorSnapshot> safeErrors = sanitizedConsoleErrors == null
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(sanitizedConsoleErrors));
        synchronized (stateLock) {
            this.tabs = safeTabs;
            this.activePage = sanitizedActivePage;
            this.consoleErrors = safeErrors;
            this.snapshotUpdatedAt = System.currentTimeMillis();
        }
        return new SnapshotResult(safeTabs.size(), safeErrors.size(), sanitizedActivePage != null);
    }

    public List<QueuedAction> pollPendingActions() {
        synchronized (stateLock) {
            List<QueuedAction> copy = new ArrayList<>(pendingActions.size());
            for (QueuedAction a : pendingActions) {
                QueuedAction clone = new QueuedAction(a.actionId, a.type, a.url, a.newTab, a.createdAt);
                clone.status = a.status;
                copy.add(clone);
            }
            return copy;
        }
    }

    public ResolveResult resolveAction(String actionId, boolean approved) {
        String key = actionId == null ? "" : actionId.trim();
        synchronized (stateLock) {
            QueuedAction action = pendingById.remove(key);
            if (action == null) {
                return new ResolveResult(false, key, "NOT_FOUND", "", false, pendingActions.size());
            }
            pendingActions.remove(action);
            action.status = approved ? "APPROVED" : "DENIED";
            return new ResolveResult(
                true, action.actionId, action.status, action.url, approved, pendingActions.size()
            );
        }
    }

    private void handleUnexpectedPath(HttpExchange exchange) throws IOException {
        try {
            if (!checkSecurityGate(exchange)) {
                return;
            }
            sendJson(exchange, 404, jsonRpcError(null, -32004, "Not found"));
        } finally {
            exchange.close();
        }
    }

    private void handleMcpExchange(HttpExchange exchange) throws IOException {
        try {
            if (!checkSecurityGate(exchange)) {
                return;
            }
            String path = exchange.getRequestURI() == null ? "" : exchange.getRequestURI().getPath();
            if (!"/mcp".equals(path)) {
                sendJson(exchange, 404, jsonRpcError(null, -32004, "Not found"));
                return;
            }
            String method = exchange.getRequestMethod();
            if (!"POST".equalsIgnoreCase(method)) {
                exchange.getResponseHeaders().set("Allow", "POST");
                sendJson(exchange, 405, jsonRpcError(null, -32600, "Method not allowed; use POST /mcp"));
                return;
            }

            byte[] bodyBytes = readBoundedBody(exchange.getRequestBody(), MAX_REQUEST_BYTES);
            if (bodyBytes == null) {
                sendJson(exchange, 413, jsonRpcError(null, -32600, "Request body exceeds max size"));
                return;
            }
            String body = new String(bodyBytes, StandardCharsets.UTF_8).trim();
            if (body.isEmpty()) {
                sendJson(exchange, 400, jsonRpcError(null, -32700, "Empty JSON-RPC request body"));
                return;
            }

            Map<String, Object> req;
            try {
                req = SimpleJson.parseObject(body);
            } catch (Exception e) {
                sendJson(exchange, 400, jsonRpcError(null, -32700, "Invalid JSON payload"));
                return;
            }

            requestsServed.incrementAndGet();
            boolean hasId = req.containsKey("id");
            Object rpcId = req.get("id");
            String rpcMethod = asString(req.get("method")).trim();
            if (rpcMethod.isEmpty()) {
                sendJson(exchange, 400, jsonRpcError(rpcId, -32600, "Missing JSON-RPC method"));
                return;
            }

            if (rpcMethod.startsWith("notifications/") && !hasId) {
                sendEmpty(exchange, 202);
                return;
            }

            Map<String, Object> params = asStringMap(req.get("params"));
            switch (rpcMethod) {
                case "notifications/initialized":
                case "ping": {
                    Map<String, Object> empty = new LinkedHashMap<>();
                    sendJson(exchange, 200, jsonRpcResult(rpcId, empty));
                    return;
                }
                case "initialize": {
                    String requestedProtocol = asString(params.get("protocolVersion")).trim();
                    String protocolVersion = "2025-03-26".equals(requestedProtocol)
                        ? "2025-03-26"
                        : DEFAULT_PROTOCOL_VERSION;
                    Map<String, Object> toolsCap = new LinkedHashMap<>();
                    toolsCap.put("listChanged", Boolean.FALSE);
                    Map<String, Object> caps = new LinkedHashMap<>();
                    caps.put("tools", toolsCap);
                    Map<String, Object> serverInfo = new LinkedHashMap<>();
                    serverInfo.put("name", SERVER_NAME);
                    serverInfo.put("version", SERVER_VERSION);
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("protocolVersion", protocolVersion);
                    result.put("capabilities", caps);
                    result.put("serverInfo", serverInfo);
                    sendJson(exchange, 200, jsonRpcResult(rpcId, result));
                    return;
                }
                case "tools/list": {
                    Map<String, Object> result = new LinkedHashMap<>();
                    result.put("tools", buildToolDescriptors());
                    sendJson(exchange, 200, jsonRpcResult(rpcId, result));
                    return;
                }
                case "tools/call": {
                    String toolName = asString(params.get("name")).trim();
                    if (toolName.isEmpty()) {
                        sendJson(exchange, 200, jsonRpcError(rpcId, -32602, "Missing tool name"));
                        return;
                    }
                    Map<String, Object> args = asStringMap(params.get("arguments"));
                    Map<String, Object> toolResult = dispatchTool(toolName, args);
                    if (toolResult == null) {
                        sendJson(exchange, 200, jsonRpcError(rpcId, -32602, "Unknown tool: " + toolName));
                        return;
                    }
                    sendJson(exchange, 200, jsonRpcResult(rpcId, toolResult));
                    return;
                }
                default:
                    sendJson(exchange, 200, jsonRpcError(rpcId, -32601, "Method not found: " + rpcMethod));
            }
        } catch (Exception e) {
            sendJson(exchange, 500, jsonRpcError(null, -32603, "Internal server error"));
        } finally {
            exchange.close();
        }
    }

    private boolean checkSecurityGate(HttpExchange exchange) throws IOException {
        DevOsServerGuard currentGuard;
        synchronized (lifecycleLock) {
            currentGuard = this.guard;
        }
        if (currentGuard == null) {
            sendJson(exchange, 503, jsonRpcError(null, -32000, "MCP server is stopped"));
            return false;
        }
        InetSocketAddress remote = exchange.getRemoteAddress();
        String remoteIp = (remote != null && remote.getAddress() != null)
            ? remote.getAddress().getHostAddress()
            : "";
        if (!currentGuard.isClientAllowed(remoteIp)) {
            sendJson(exchange, 403, jsonRpcError(null, -32003, "Forbidden remote host"));
            return false;
        }
        // Reject cross-origin browser requests (DNS rebinding / CSRF protection).
        Headers headers = exchange.getRequestHeaders();
        String origin = headers.getFirst("Origin");
        if (origin != null && !origin.trim().isEmpty() && !isLoopbackOrigin(origin)) {
            sendJson(exchange, 403, jsonRpcError(null, -32003, "Forbidden cross-origin request"));
            return false;
        }
        String authHeader = headers.getFirst("Authorization");
        if (!currentGuard.isAuthorized(authHeader)) {
            exchange.getResponseHeaders().set("WWW-Authenticate", "Bearer realm=\"rachana-mcp\"");
            sendJson(exchange, 401, jsonRpcError(null, -32001, "Unauthorized"));
            return false;
        }
        if (!currentGuard.allowRequest(System.currentTimeMillis())) {
            exchange.getResponseHeaders().set("Retry-After", "60");
            sendJson(exchange, 429, jsonRpcError(null, -32002, "Rate limit exceeded (60 req/min)"));
            return false;
        }
        return true;
    }

    private static boolean isLoopbackOrigin(String origin) {
        try {
            URI u = URI.create(origin.trim());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null) return false;
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;
            String lower = host.toLowerCase(Locale.ROOT);
            return "127.0.0.1".equals(lower) || "localhost".equals(lower) || "::1".equals(lower) || "[::1]".equals(lower);
        } catch (Exception e) {
            return false;
        }
    }

    private Map<String, Object> dispatchTool(String name, Map<String, Object> args) {
        switch (name) {
            case "rachana_list_tabs":
                return toolListTabs();
            case "rachana_open_url":
                return toolOpenUrl(args);
            case "rachana_get_bookmarks":
                return toolGetBookmarks(args);
            case "rachana_get_console_errors":
                return toolGetConsoleErrors();
            case "rachana_get_page_text":
                return toolGetPageText();
            case "rachana_check_url":
                return toolCheckUrl(args);
            default:
                return null;
        }
    }

    private Map<String, Object> toolListTabs() {
        List<TabSnapshot> snap;
        long updated;
        synchronized (stateLock) {
            snap = this.tabs;
            updated = this.snapshotUpdatedAt;
        }
        List<Map<String, Object>> outTabs = new ArrayList<>(snap.size());
        for (TabSnapshot t : snap) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", t.id);
            m.put("title", t.title);
            m.put("url", t.url);
            m.put("spaceId", t.spaceId);
            outTabs.add(m);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("tabs", outTabs);
        payload.put("count", outTabs.size());
        payload.put("updatedAt", updated);
        return mcpToolSuccess(payload);
    }

    private Map<String, Object> toolOpenUrl(Map<String, Object> args) {
        String rawUrl = asString(args.get("url")).trim();
        if (!PrivacyEngine.isPublicHttpsUrl(rawUrl)) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("ok", Boolean.FALSE);
            err.put("blocked", Boolean.TRUE);
            err.put("reason", "Only public HTTPS URLs can be opened via Rachana MCP.");
            return mcpToolError(err);
        }
        String cleanUrl = PrivacyEngine.stripTrackingParams(rawUrl);
        if (!PrivacyEngine.isPublicHttpsUrl(cleanUrl)) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("ok", Boolean.FALSE);
            err.put("blocked", Boolean.TRUE);
            err.put("reason", "Only public HTTPS URLs can be opened via Rachana MCP.");
            return mcpToolError(err);
        }
        String host = PrivacyEngine.hostOf(cleanUrl);
        if (host.isEmpty() || DesktopPolicyBridge.isBlockedHost(host)) {
            Map<String, Object> err = new LinkedHashMap<>();
            err.put("ok", Boolean.FALSE);
            err.put("blocked", Boolean.TRUE);
            err.put("host", host);
            err.put("reason", "Host is blocked by Rachana privacy/tracker policy.");
            return mcpToolError(err);
        }

        boolean newTab = !Boolean.FALSE.equals(args.get("newTab"));
        String type = newTab ? "open_url" : "navigate";
        QueuedAction queued;
        synchronized (stateLock) {
            if (pendingActions.size() >= MAX_PENDING_ACTIONS) {
                Map<String, Object> err = new LinkedHashMap<>();
                err.put("ok", Boolean.FALSE);
                err.put("reason", "Pending action queue is full; await desktop UI approval.");
                return mcpToolError(err);
            }
            String actionId = "act-" + actionSeq.incrementAndGet();
            queued = new QueuedAction(actionId, type, cleanUrl, newTab, System.currentTimeMillis());
            pendingActions.addLast(queued);
            pendingById.put(actionId, queued);
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("ok", Boolean.TRUE);
        payload.put("actionId", queued.actionId);
        payload.put("type", queued.type);
        payload.put("url", queued.url);
        payload.put("newTab", queued.newTab);
        payload.put("status", queued.status);
        payload.put("pendingApproval", Boolean.TRUE);
        payload.put("message", "Request queued for human-in-the-loop approval in Rachana desktop UI.");
        return mcpToolSuccess(payload);
    }

    private Map<String, Object> toolGetBookmarks(Map<String, Object> args) {
        String folderFilter = asString(args.get("folder")).trim().toLowerCase(Locale.ROOT);
        String queryFilter = asString(args.get("query")).trim().toLowerCase(Locale.ROOT);
        List<BookmarkStore.Entry> current = bookmarksSupplier.get();
        List<Map<String, Object>> out = new ArrayList<>();
        if (current != null) {
            for (BookmarkStore.Entry e : current) {
                if (e == null) continue;
                if (!folderFilter.isEmpty() && !e.folder.toLowerCase(Locale.ROOT).contains(folderFilter)) {
                    continue;
                }
                if (!queryFilter.isEmpty()) {
                    boolean hit = e.title.toLowerCase(Locale.ROOT).contains(queryFilter)
                        || e.url.toLowerCase(Locale.ROOT).contains(queryFilter);
                    if (!hit) continue;
                }
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("url", e.url);
                m.put("title", AgentMemory.sanitizeUntrustedText(e.title, BookmarkStore.MAX_TITLE_LEN));
                m.put("folder", e.folder);
                m.put("favorite", e.favorite);
                out.add(m);
                if (out.size() >= MAX_BOOKMARK_RESULTS) break;
            }
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("bookmarks", out);
        payload.put("count", out.size());
        return mcpToolSuccess(payload);
    }

    private Map<String, Object> toolGetConsoleErrors() {
        List<ConsoleErrorSnapshot> snap;
        long updated;
        synchronized (stateLock) {
            snap = this.consoleErrors;
            updated = this.snapshotUpdatedAt;
        }
        List<Map<String, Object>> out = new ArrayList<>(snap.size());
        for (ConsoleErrorSnapshot e : snap) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("level", e.level);
            m.put("message", e.message);
            m.put("source", e.source);
            m.put("line", e.line);
            out.add(m);
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("consoleErrors", out);
        payload.put("count", out.size());
        payload.put("updatedAt", updated);
        return mcpToolSuccess(payload);
    }

    private Map<String, Object> toolGetPageText() {
        ActivePageSnapshot page;
        long updated;
        synchronized (stateLock) {
            page = this.activePage;
            updated = this.snapshotUpdatedAt;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        if (page == null) {
            payload.put("available", Boolean.FALSE);
            payload.put("url", "");
            payload.put("title", "");
            payload.put("text", "");
            payload.put("updatedAt", updated);
            payload.put("reason", "No non-private active page snapshot available.");
        } else {
            payload.put("available", Boolean.TRUE);
            payload.put("url", page.url);
            payload.put("title", AgentMemory.sanitizeUntrustedText(page.title, 200));
            payload.put("text", AgentMemory.sanitizeUntrustedText(page.text, MAX_PAGE_TEXT_CHARS));
            payload.put("untrusted", Boolean.TRUE);
            payload.put("updatedAt", updated);
        }
        return mcpToolSuccess(payload);
    }

    private Map<String, Object> toolCheckUrl(Map<String, Object> args) {
        String rawUrl = asString(args.get("url")).trim();
        String clean = PrivacyEngine.stripTrackingParams(rawUrl);
        String host = PrivacyEngine.hostOf(clean);
        boolean secure = PrivacyEngine.isPublicHttpsUrl(clean);
        boolean blocked = !host.isEmpty() && DesktopPolicyBridge.isBlockedHost(host);
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("url", clean);
        payload.put("host", host);
        payload.put("secure", secure);
        payload.put("blocked", blocked);
        payload.put("safeToOpen", secure && !blocked);
        return mcpToolSuccess(payload);
    }

    private static Map<String, Object> mcpToolSuccess(Map<String, Object> payload) {
        return mcpToolResult(payload, false);
    }

    private static Map<String, Object> mcpToolError(Map<String, Object> payload) {
        return mcpToolResult(payload, true);
    }

    private static Map<String, Object> mcpToolResult(Map<String, Object> payload, boolean isError) {
        Map<String, Object> textPart = new LinkedHashMap<>();
        textPart.put("type", "text");
        textPart.put("text", SimpleJson.stringify(payload));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("content", Collections.singletonList(textPart));
        res.put("isError", Boolean.valueOf(isError));
        return res;
    }

    private static List<Map<String, Object>> buildToolDescriptors() {
        List<Map<String, Object>> list = new ArrayList<>();
        list.add(toolDescriptor(
            "rachana_list_tabs",
            "List non-private open tabs in Rachana Desktop (private tabs are always excluded).",
            emptySchema()
        ));
        Map<String, Object> openProps = new LinkedHashMap<>();
        openProps.put("url", stringProp("Public HTTPS URL to open in Rachana."));
        openProps.put("newTab", boolProp("Open in a new tab (default true)."));
        list.add(toolDescriptor(
            "rachana_open_url",
            "Validate a public HTTPS URL against Rachana SSRF and tracker policies and queue a user-approved open/navigation request.",
            objectSchema(openProps, Collections.singletonList("url"))
        ));
        Map<String, Object> bmProps = new LinkedHashMap<>();
        bmProps.put("folder", stringProp("Optional folder substring filter."));
        bmProps.put("query", stringProp("Optional title or URL substring filter."));
        list.add(toolDescriptor(
            "rachana_get_bookmarks",
            "List regular Rachana bookmarks with optional folder or query filters.",
            objectSchema(bmProps, Collections.emptyList())
        ));
        list.add(toolDescriptor(
            "rachana_get_console_errors",
            "Return recent non-private console error snapshots pushed by Rachana Desktop.",
            emptySchema()
        ));
        list.add(toolDescriptor(
            "rachana_get_page_text",
            "Return the sanitized, bounded text snapshot of the active non-private tab.",
            emptySchema()
        ));
        Map<String, Object> checkProps = new LinkedHashMap<>();
        checkProps.put("url", stringProp("URL to check for public HTTPS safety and tracker blocking."));
        list.add(toolDescriptor(
            "rachana_check_url",
            "Check URL safety (SSRF/HTTPS) and tracker blocklist status without opening it.",
            objectSchema(checkProps, Collections.singletonList("url"))
        ));
        return list;
    }

    private static Map<String, Object> toolDescriptor(String name, String description, Map<String, Object> schema) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("description", description);
        m.put("inputSchema", schema);
        return m;
    }

    private static Map<String, Object> emptySchema() {
        return objectSchema(Collections.emptyMap(), Collections.emptyList());
    }

    private static Map<String, Object> objectSchema(Map<String, Object> properties, List<String> required) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("type", "object");
        s.put("properties", properties);
        if (!required.isEmpty()) {
            s.put("required", required);
        }
        s.put("additionalProperties", Boolean.FALSE);
        return s;
    }

    private static Map<String, Object> stringProp(String description) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", "string");
        p.put("description", description);
        return p;
    }

    private static Map<String, Object> boolProp(String description) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("type", "boolean");
        p.put("description", description);
        return p;
    }

    private static String jsonRpcResult(Object id, Object result) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("result", result);
        return SimpleJson.stringify(m);
    }

    private static String jsonRpcError(Object id, int code, String message) {
        Map<String, Object> err = new LinkedHashMap<>();
        err.put("code", code);
        err.put("message", message);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("jsonrpc", "2.0");
        m.put("id", id);
        m.put("error", err);
        return SimpleJson.stringify(m);
    }

    private static void sendEmpty(HttpExchange exchange, int status) throws IOException {
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, -1);
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
            os.flush();
        }
    }

    private static byte[] readBoundedBody(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int read;
        while ((read = in.read(buf)) != -1) {
            total += read;
            if (total > maxBytes) {
                return null;
            }
            out.write(buf, 0, read);
        }
        return out.toByteArray();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asStringMap(Object val) {
        if (val instanceof Map) {
            return (Map<String, Object>) val;
        }
        return Collections.emptyMap();
    }

    private static String asString(Object val) {
        return val instanceof String ? (String) val : (val == null ? "" : String.valueOf(val));
    }
}
