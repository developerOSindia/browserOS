package in.devos.browser.desktop;

import in.devos.browser.DesktopPolicyBridge;
import in.devos.browser.Offline;
import in.devos.browser.agent.AgentActionParser;
import in.devos.browser.agent.AgentMemory;
import in.devos.browser.connectivity.DropProtocol;
import in.devos.browser.connectivity.WebDavSyncPlan;
import in.devos.browser.engine.BookmarkStore;
import in.devos.browser.engine.DownloadQueuePolicy;
import in.devos.browser.extensions.api.ExtensionManifest;
import in.devos.browser.extensions.api.SimpleJson;
import in.devos.browser.extensions.installer.ExtensionValidator;
import in.devos.browser.privacy.FilterSubscriptionManager;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.privacy.SitePermissionPolicy;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Cross-platform (macOS / Windows / Linux) pure-Java core host for Rachana Desktop.
 * Communicates over stdin/stdout JSON-lines and optionally hosts a loopback-only
 * {@link DesktopMcpServer} guarded by {@link in.devos.browser.ai.DevOsServerGuard}.
 * Terminates cleanly when the native UI closes stdin.
 */
public final class DesktopCoreMain {
    private static final int MAX_HISTORY_ENTRIES = 500;
    private static final int MIN_RESEARCH_SOURCES = 3;
    private static final int MAX_CHROMIUM_JSON_DEPTH = 64;
    private static final long CHROMIUM_EPOCH_OFFSET_US = 11_644_473_600_000_000L;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static final class HistoryEntry {
        final String url;
        final String title;
        final long timestamp;

        HistoryEntry(String url, String title, long timestamp) {
            this.url = url;
            this.title = title;
            this.timestamp = timestamp;
        }
    }

    private static final class SyncBookmark {
        final String url;
        final String canonicalKey;
        final String title;
        final long updatedAt;
        final String hash;

        SyncBookmark(String url, String canonicalKey, String title, long updatedAt, String hash) {
            this.url = url;
            this.canonicalKey = canonicalKey;
            this.title = title;
            this.updatedAt = updatedAt;
            this.hash = hash;
        }
    }

    private static final List<BookmarkStore.Entry> bookmarks = new ArrayList<>();
    private static final List<HistoryEntry> history = new ArrayList<>();
    private static final SitePermissionPolicy sitePermissions = new SitePermissionPolicy();
    private static final DesktopMcpServer mcpServer = new DesktopMcpServer(DesktopCoreMain::snapshotBookmarks);
    private static Path legacyDataDir;
    private static Path bookmarksFile;
    private static Path historyFile;
    private static Path sitePermissionsFile;
    private static int filterListEntries = 0;

    private DesktopCoreMain() {}

    public static void main(String[] args) throws Exception {
        String filterPath = null;
        Path dataDir = null;
        for (int i = 0; i < args.length; i++) {
            if ("--filters".equals(args[i]) && i + 1 < args.length) {
                filterPath = args[++i];
            } else if ("--data-dir".equals(args[i]) && i + 1 < args.length) {
                dataDir = Paths.get(args[++i]);
            }
        }
        if (dataDir == null) {
            dataDir = defaultDataDir();
            legacyDataDir = legacyDefaultDataDir();
        } else {
            legacyDataDir = null;
        }
        bookmarksFile = dataDir.resolve("bookmarks.json");
        historyFile = dataDir.resolve("history.json");
        sitePermissionsFile = dataDir.resolve("site_permissions.json");
        if (filterPath != null) {
            File f = new File(filterPath);
            if (f.isFile()) {
                try (FileInputStream fis = new FileInputStream(f)) {
                    DesktopPolicyBridge.loadFilters(fis);
                    filterListEntries = countLines(f);
                } catch (Exception ignored) {
                    // Fallback to built-in Policy.BLOCKED array.
                }
            }
        }
        loadBookmarks();
        loadHistory();
        loadSitePermissions();

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);

        try {
            String line;
            while ((line = in.readLine()) != null) {
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                out.println(handleRequestJson(trimmed));
                out.flush();
            }
        } finally {
            mcpServer.stop();
        }
    }

    private static String handleRequestJson(String jsonLine) {
        long id = 0L;
        try {
            JSONObject req = new JSONObject(jsonLine);
            String cmd = req.optString("cmd", "");
            id = req.optLong("id", 0L);

            switch (cmd) {
                case "ping":
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "version", "1.0.0-alpha.1-rachana-desktop",
                        "filterEntries", filterListEntries,
                        "dataPath", bookmarksFile.toString()
                    );

                case "check_url": {
                    String rawUrl = req.optString("url", "");
                    String clean = PrivacyEngine.stripTrackingParams(rawUrl);
                    String host = PrivacyEngine.hostOf(clean);
                    boolean secure = PrivacyEngine.isPublicHttpsUrl(clean);
                    boolean blocked = !host.isEmpty() && DesktopPolicyBridge.isBlockedHost(host);
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "url", clean,
                        "host", host,
                        "secure", secure,
                        "blocked", blocked
                    );
                }

                case "strip_think": {
                    String text = req.optString("text", "");
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "text", AgentActionParser.stripThinkTags(text)
                    );
                }

                case "bookmarks_list":
                    return "{\"id\":" + id + ",\"ok\":true,\"bookmarks\":" + serializeBookmarksJson() + "}";

                case "bookmarks_add": {
                    String url = req.optString("url", "").trim();
                    String title = req.optString("title", "").trim();
                    String folder = req.optString("folder", "").trim();
                    if (!BookmarkStore.isValidBookmarkUrl(url)) {
                        return jsonError(id, "Only public HTTPS URLs can be bookmarked.");
                    }
                    String key = BookmarkStore.canonicalKey(url);
                    synchronized (bookmarks) {
                        boolean replaced = false;
                        for (int i = 0; i < bookmarks.size(); i++) {
                            if (BookmarkStore.canonicalKey(bookmarks.get(i).url).equals(key)) {
                                BookmarkStore.Entry old = bookmarks.get(i);
                                bookmarks.set(i, new BookmarkStore.Entry(
                                    url, title.isEmpty() ? old.title : title,
                                    folder.isEmpty() ? old.folder : folder,
                                    old.favorite, old.sortOrder, old.createdAt
                                ));
                                replaced = true;
                                break;
                            }
                        }
                        if (!replaced) {
                            bookmarks.add(new BookmarkStore.Entry(
                                url, title, folder, false, bookmarks.size(), System.currentTimeMillis()
                            ));
                        }
                        saveBookmarks();
                    }
                    return "{\"id\":" + id + ",\"ok\":true,\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "bookmarks_remove": {
                    String url = req.optString("url", "").trim();
                    String key = BookmarkStore.canonicalKey(url);
                    synchronized (bookmarks) {
                        bookmarks.removeIf(e -> BookmarkStore.canonicalKey(e.url).equals(key));
                        saveBookmarks();
                    }
                    return "{\"id\":" + id + ",\"ok\":true,\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "bookmarks_toggle_favorite": {
                    String url = req.optString("url", "").trim();
                    String key = BookmarkStore.canonicalKey(url);
                    if (key.isEmpty()) {
                        return jsonError(id, "Bookmark not found.");
                    }
                    boolean nextFavorite;
                    synchronized (bookmarks) {
                        int matchIdx = -1;
                        for (int i = 0; i < bookmarks.size(); i++) {
                            if (BookmarkStore.canonicalKey(bookmarks.get(i).url).equals(key)) {
                                matchIdx = i;
                                break;
                            }
                        }
                        if (matchIdx < 0) {
                            return jsonError(id, "Bookmark not found.");
                        }
                        BookmarkStore.Entry old = bookmarks.get(matchIdx);
                        nextFavorite = !old.favorite;
                        bookmarks.set(matchIdx, new BookmarkStore.Entry(
                            old.url, old.title, old.folder, nextFavorite, old.sortOrder, old.createdAt
                        ));
                        saveBookmarks();
                    }
                    return "{\"id\":" + id
                        + ",\"ok\":true"
                        + ",\"favorite\":" + nextFavorite
                        + ",\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "bookmarks_export_json":
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "json", BookmarkStore.toJson(snapshotBookmarks())
                    );

                case "bookmarks_import_json": {
                    String json = req.optString("json", "");
                    BookmarkStore.ImportResult res;
                    synchronized (bookmarks) {
                        Set<String> existingUrls = new HashSet<>();
                        for (BookmarkStore.Entry e : bookmarks) {
                            existingUrls.add(e.url);
                        }
                        res = BookmarkStore.parseJson(json, existingUrls);
                        for (BookmarkStore.Entry e : res.entries) {
                            bookmarks.add(new BookmarkStore.Entry(
                                e.url, e.title, e.folder, e.favorite, bookmarks.size(), e.createdAt
                            ));
                        }
                        if (!res.entries.isEmpty()) {
                            saveBookmarks();
                        }
                    }
                    return "{\"id\":" + id
                        + ",\"ok\":true"
                        + ",\"imported\":" + res.entries.size()
                        + ",\"skippedDuplicates\":" + res.skippedDuplicates
                        + ",\"skippedInvalid\":" + res.skippedInvalid
                        + ",\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "export_bookmarks_html":
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "html", BookmarkStore.exportNetscapeHtml(snapshotBookmarks())
                    );

                case "bookmarks_import_html": {
                    String html = req.optString("html", "");
                    BookmarkStore.ImportResult res;
                    synchronized (bookmarks) {
                        Set<String> existingUrls = new HashSet<>();
                        for (BookmarkStore.Entry e : bookmarks) {
                            existingUrls.add(e.url);
                        }
                        res = BookmarkStore.parseNetscapeHtml(html, existingUrls);
                        for (BookmarkStore.Entry e : res.entries) {
                            bookmarks.add(new BookmarkStore.Entry(
                                e.url, e.title, e.folder, e.favorite, bookmarks.size(), e.createdAt
                            ));
                        }
                        if (!res.entries.isEmpty()) {
                            saveBookmarks();
                        }
                    }
                    return "{\"id\":" + id
                        + ",\"ok\":true"
                        + ",\"imported\":" + res.entries.size()
                        + ",\"skippedDuplicates\":" + res.skippedDuplicates
                        + ",\"skippedInvalid\":" + res.skippedInvalid
                        + ",\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "bookmarks_import_chromium": {
                    String json = req.optString("json", "");
                    if (json.trim().isEmpty()) {
                        return "{\"id\":" + id
                            + ",\"ok\":true"
                            + ",\"imported\":0"
                            + ",\"skippedDuplicates\":0"
                            + ",\"skippedInvalid\":0"
                            + ",\"bookmarks\":" + serializeBookmarksJson() + "}";
                    }
                    if (json.getBytes(StandardCharsets.UTF_8).length > BookmarkStore.MAX_FILE_BYTES) {
                        return jsonError(id, "Chromium bookmarks JSON exceeds 8 MB limit.");
                    }
                    Map<String, Object> rootDoc;
                    try {
                        rootDoc = parseChromiumJsonObject(json);
                    } catch (Exception e) {
                        String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                        return jsonError(id, "Invalid Chromium Bookmarks JSON: " + msg);
                    }
                    Object rootsObj = rootDoc.get("roots");
                    if (!(rootsObj instanceof Map)) {
                        return jsonError(id, "Invalid Chromium Bookmarks JSON: missing 'roots' object.");
                    }
                    @SuppressWarnings("unchecked")
                    Map<String, Object> roots = (Map<String, Object>) rootsObj;
                    int importedCount = 0;
                    int skippedDuplicates = 0;
                    int skippedInvalid = 0;
                    synchronized (bookmarks) {
                        Set<String> seenKeys = new HashSet<>();
                        for (BookmarkStore.Entry e : bookmarks) {
                            String k = BookmarkStore.canonicalKey(e.url);
                            if (!k.isEmpty()) seenKeys.add(k);
                        }
                        List<BookmarkStore.Entry> imported = new ArrayList<>();
                        int[] counts = new int[2]; // [0]=skippedDuplicates, [1]=skippedInvalid
                        walkChromiumRoot(roots.get("bookmark_bar"), "Chrome Bar", seenKeys, imported, counts, bookmarks.size());
                        walkChromiumRoot(roots.get("other"), "Other Bookmarks", seenKeys, imported, counts, bookmarks.size());
                        walkChromiumRoot(roots.get("synced"), "Synced Bookmarks", seenKeys, imported, counts, bookmarks.size());
                        for (BookmarkStore.Entry e : imported) {
                            bookmarks.add(new BookmarkStore.Entry(
                                e.url, e.title, e.folder, e.favorite, bookmarks.size(), e.createdAt
                            ));
                        }
                        if (!imported.isEmpty()) {
                            saveBookmarks();
                        }
                        importedCount = imported.size();
                        skippedDuplicates = counts[0];
                        skippedInvalid = counts[1];
                    }
                    return "{\"id\":" + id
                        + ",\"ok\":true"
                        + ",\"imported\":" + importedCount
                        + ",\"skippedDuplicates\":" + skippedDuplicates
                        + ",\"skippedInvalid\":" + skippedInvalid
                        + ",\"bookmarks\":" + serializeBookmarksJson() + "}";
                }

                case "history_list": {
                    String query = req.optString("query", "").trim().toLowerCase(Locale.ROOT);
                    return "{\"id\":" + id + ",\"ok\":true,\"history\":" + serializeHistoryJson(query) + "}";
                }

                case "history_add": {
                    String rawUrl = req.optString("url", "").trim();
                    String rawTitle = req.optString("title", "").trim();
                    if (!PrivacyEngine.isPublicHttpsUrl(rawUrl)) {
                        return jsonError(id, "Only public HTTPS URLs can be added to history.");
                    }
                    String cleanUrl = PrivacyEngine.stripTrackingParams(rawUrl);
                    if (!PrivacyEngine.isPublicHttpsUrl(cleanUrl)) {
                        return jsonError(id, "Only public HTTPS URLs can be added to history.");
                    }
                    long now = System.currentTimeMillis();
                    if (!history.isEmpty() && history.get(0).url.equals(cleanUrl)) {
                        HistoryEntry prev = history.get(0);
                        String title = rawTitle.isEmpty()
                            ? prev.title
                            : BookmarkStore.normalizeTitle(rawTitle, cleanUrl);
                        history.set(0, new HistoryEntry(cleanUrl, title, now));
                    } else {
                        String title = BookmarkStore.normalizeTitle(rawTitle, cleanUrl);
                        history.add(0, new HistoryEntry(cleanUrl, title, now));
                        while (history.size() > MAX_HISTORY_ENTRIES) {
                            history.remove(history.size() - 1);
                        }
                    }
                    saveHistory();
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true,\"url\":");
                    SimpleJson.writeString(cleanUrl, sb);
                    sb.append(",\"count\":").append(history.size())
                        .append(",\"history\":").append(serializeHistoryJson(""))
                        .append('}');
                    return sb.toString();
                }

                case "history_clear":
                    history.clear();
                    saveHistory();
                    return "{\"id\":" + id + ",\"ok\":true,\"history\":[]}";

                case "download_info": {
                    String name = req.optString("filename", "download");
                    String mime = req.optString("mime", "");
                    long total = req.optLong("totalBytes", -1L);
                    long done = req.optLong("downloadedBytes", 0L);
                    long speed = req.optLong("speedBytesPerSec", 0L);
                    String safe = DownloadQueuePolicy.sanitizeFilename(name);
                    DownloadQueuePolicy.Category cat = DownloadQueuePolicy.classify(safe, mime);
                    long remaining = (total > 0 && total > done) ? (total - done) : 0L;
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "safeName", safe,
                        "category", cat.name(),
                        "eta", DownloadQueuePolicy.formatEta(remaining, speed)
                    );
                }

                case "download_progress": {
                    long total = req.optLong("totalBytes", -1L);
                    long done = req.optLong("downloadedBytes", 0L);
                    long speed = req.optLong("speedBytesPerSec", 0L);
                    int percent;
                    if (total <= 0L) {
                        percent = -1;
                    } else if (done <= 0L) {
                        percent = 0;
                    } else if (done >= total) {
                        percent = 100;
                    } else {
                        percent = (int) ((done * 100.0) / total);
                    }
                    long remaining = (total > 0L && total > done) ? (total - done) : 0L;
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "percent", percent,
                        "eta", DownloadQueuePolicy.formatEta(remaining, speed)
                    );
                }

                case "search_offline": {
                    String query = req.optString("query", "");
                    String text = req.optString("text", "");
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "result", Offline.find(query, text, "No matching lines found.")
                    );
                }

                case "site_perm_list": {
                    boolean isPrivate = req.optBoolean("isPrivate", false);
                    return "{\"id\":" + id + ",\"ok\":true,\"rules\":" + serializeSitePermissionsJson(isPrivate) + "}";
                }

                case "site_perm_set": {
                    String origin = SitePermissionPolicy.normalizeOrigin(req.optString("origin", ""));
                    if (origin.isEmpty()) {
                        return jsonError(id, "Only valid HTTPS origins are allowed for site permissions.");
                    }
                    SitePermissionPolicy.PermissionType permType = parsePermissionType(req.optString("type", ""));
                    if (permType == null) {
                        return jsonError(id, "Invalid permission type. Expected CAMERA, MICROPHONE, or LOCATION.");
                    }
                    SitePermissionPolicy.Decision decision = parsePermissionDecision(req.optString("decision", ""));
                    if (decision == null) {
                        return jsonError(id, "Invalid permission decision. Expected ASK, ALLOW, or BLOCK.");
                    }
                    boolean isPrivate = req.optBoolean("isPrivate", false);
                    boolean persisted = sitePermissions.setDecision(origin, permType, decision, isPrivate);
                    if (persisted) {
                        saveSitePermissions();
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true,\"origin\":");
                    SimpleJson.writeString(origin, sb);
                    sb.append(",\"type\":");
                    SimpleJson.writeString(permType.name(), sb);
                    sb.append(",\"decision\":");
                    SimpleJson.writeString(decision.name(), sb);
                    sb.append(",\"persisted\":").append(persisted)
                        .append(",\"rules\":").append(serializeSitePermissionsJson(isPrivate))
                        .append('}');
                    return sb.toString();
                }

                case "site_perm_revoke": {
                    String origin = SitePermissionPolicy.normalizeOrigin(req.optString("origin", ""));
                    if (origin.isEmpty()) {
                        return jsonError(id, "Only valid HTTPS origins are allowed for site permissions.");
                    }
                    String rawType = req.optString("type", "").trim();
                    boolean isPrivate = req.optBoolean("isPrivate", false);
                    if (rawType.isEmpty()) {
                        sitePermissions.revokeOrigin(origin, isPrivate);
                    } else {
                        SitePermissionPolicy.PermissionType permType = parsePermissionType(rawType);
                        if (permType == null) {
                            return jsonError(id, "Invalid permission type. Expected CAMERA, MICROPHONE, or LOCATION.");
                        }
                        sitePermissions.revokePermission(origin, permType, isPrivate);
                    }
                    if (!isPrivate) {
                        saveSitePermissions();
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true,\"origin\":");
                    SimpleJson.writeString(origin, sb);
                    sb.append(",\"persisted\":").append(!isPrivate)
                        .append(",\"rules\":").append(serializeSitePermissionsJson(isPrivate))
                        .append('}');
                    return sb.toString();
                }

                case "site_perm_reset_all": {
                    boolean isPrivate = req.optBoolean("isPrivate", false);
                    if (isPrivate) {
                        sitePermissions.clearSession();
                    } else {
                        sitePermissions.clearPersistent();
                        saveSitePermissions();
                    }
                    return "{\"id\":" + id + ",\"ok\":true,\"rules\":[]}";
                }

                case "extension_validate_manifest": {
                    String manifestJson = req.optString("manifestJson", "");
                    List<String> errors = new ArrayList<>();
                    String extId = "";
                    String extName = "";
                    String extVersion = "";
                    List<String> permissions = new ArrayList<>();
                    if (manifestJson.trim().isEmpty()) {
                        errors.add("Manifest JSON is empty.");
                    } else if (manifestJson.getBytes(StandardCharsets.UTF_8).length > ExtensionValidator.MAX_ENTRY_BYTES) {
                        errors.add("Manifest exceeds max entry size.");
                    } else {
                        try {
                            ExtensionManifest manifest = ExtensionManifest.parseAndValidate(manifestJson);
                            extId = manifest.id;
                            extName = manifest.name;
                            extVersion = manifest.version;
                            permissions.addAll(manifest.permissions);
                            if (manifest.manifestVersion != 1) {
                                errors.add("Only Rachana declarative manifest_version 1 can be installed (got "
                                    + manifest.manifestVersion + "). Use Compatibility Checker for MV2/MV3 inspection.");
                            }
                            if (manifest.hasUnsupportedScripts) {
                                errors.add("Third-party executable scripts are disabled in declarative v1");
                            }
                        } catch (Exception e) {
                            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                            errors.add(msg);
                        }
                    }
                    boolean valid = errors.isEmpty();
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true,\"valid\":").append(valid)
                        .append(",\"extensionId\":");
                    SimpleJson.writeString(extId, sb);
                    sb.append(",\"name\":");
                    SimpleJson.writeString(extName, sb);
                    sb.append(",\"version\":");
                    SimpleJson.writeString(extVersion, sb);
                    sb.append(",\"permissions\":");
                    writeStringArray(permissions, sb);
                    sb.append(",\"errors\":");
                    writeStringArray(errors, sb);
                    sb.append('}');
                    return sb.toString();
                }

                case "drop_pairing_pin": {
                    String pin = String.format(Locale.ROOT, "%06d", SECURE_RANDOM.nextInt(1_000_000));
                    if (!DropProtocol.isValidPairingPin(pin)) {
                        return jsonError(id, "Generated pairing PIN failed validation.");
                    }
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "pin", pin
                    );
                }

                case "drop_sanitize_file": {
                    String rawFilename = req.optString("filename", "");
                    long sizeBytes = req.optLong("sizeBytes", 0L);
                    if (sizeBytes < 0L) {
                        return jsonError(id, "sizeBytes must be non-negative.");
                    }
                    String expectedSha = req.optString("expectedSha256", "").trim().toLowerCase(Locale.ROOT);
                    if (!expectedSha.isEmpty() && !expectedSha.matches("[0-9a-f]{64}")) {
                        return jsonError(id, "Invalid expectedSha256: expected 64 hex characters.");
                    }
                    DropProtocol.TransferOffer offer = new DropProtocol.TransferOffer(
                        "offer-preview", "local-check", "Sender", rawFilename, sizeBytes, expectedSha, false
                    );
                    boolean sanitized = !rawFilename.equals(offer.fileName);
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "safeName", offer.fileName,
                        "sanitized", sanitized,
                        "sizeBytes", offer.sizeBytes,
                        "expectedSha256", offer.expectedSha256,
                        "hasSha256", !offer.expectedSha256.isEmpty(),
                        "status", offer.status.name(),
                        "requiresApproval", offer.status == DropProtocol.Status.PENDING_APPROVAL
                    );
                }

                case "sync_plan_bookmarks": {
                    if (!WebDavSyncPlan.isSyncAllowed(WebDavSyncPlan.Scope.BOOKMARKS)) {
                        return jsonError(id, "Bookmark sync is disabled by policy.");
                    }
                    long lastSyncMs = req.optLong("lastSyncMs", 0L);
                    if (lastSyncMs < 0L) {
                        return jsonError(id, "lastSyncMs must be non-negative.");
                    }
                    int[] excluded = new int[]{0};
                    Map<String, SyncBookmark> localMap = readSyncBookmarkMap(req.optJSONArray("local"), excluded);
                    Map<String, SyncBookmark> remoteMap = readSyncBookmarkMap(req.optJSONArray("remote"), excluded);
                    Set<String> allKeys = new TreeSet<>();
                    allKeys.addAll(localMap.keySet());
                    allKeys.addAll(remoteMap.keySet());
                    List<WebDavSyncPlan.SyncItem> candidates = new ArrayList<>(allKeys.size());
                    for (String key : allKeys) {
                        SyncBookmark local = localMap.get(key);
                        SyncBookmark remote = remoteMap.get(key);
                        candidates.add(new WebDavSyncPlan.SyncItem(
                            WebDavSyncPlan.Scope.BOOKMARKS,
                            key,
                            local == null ? 0L : local.updatedAt,
                            remote == null ? 0L : remote.updatedAt,
                            local == null ? "" : local.hash,
                            remote == null ? "" : remote.hash
                        ));
                    }
                    List<WebDavSyncPlan.SyncItem> allowed = WebDavSyncPlan.filterAllowed(candidates);
                    int uploadCount = 0;
                    int downloadCount = 0;
                    int conflictCount = 0;
                    int inSyncCount = 0;
                    StringBuilder actionsSb = new StringBuilder();
                    actionsSb.append('[');
                    for (int i = 0; i < allowed.size(); i++) {
                        WebDavSyncPlan.SyncItem item = allowed.get(i);
                        SyncBookmark local = localMap.get(item.path);
                        SyncBookmark remote = remoteMap.get(item.path);
                        WebDavSyncPlan.ConflictState state;
                        if (local != null && remote == null) {
                            state = WebDavSyncPlan.ConflictState.LOCAL_NEWER;
                        } else if (local == null && remote != null) {
                            state = WebDavSyncPlan.ConflictState.REMOTE_NEWER;
                        } else {
                            state = WebDavSyncPlan.evaluate(item, lastSyncMs);
                            if (state == WebDavSyncPlan.ConflictState.IN_SYNC && !item.localHash.equals(item.remoteHash)) {
                                state = WebDavSyncPlan.ConflictState.CONFLICT;
                            }
                        }
                        String action;
                        switch (state) {
                            case LOCAL_NEWER:
                                action = "UPLOAD";
                                uploadCount++;
                                break;
                            case REMOTE_NEWER:
                                action = "DOWNLOAD";
                                downloadCount++;
                                break;
                            case CONFLICT:
                                action = "CONFLICT";
                                conflictCount++;
                                break;
                            default:
                                action = "IN_SYNC";
                                inSyncCount++;
                                break;
                        }
                        String outUrl = (state == WebDavSyncPlan.ConflictState.REMOTE_NEWER && remote != null)
                            ? remote.url
                            : (local != null ? local.url : remote.url);
                        String outTitle = (state == WebDavSyncPlan.ConflictState.REMOTE_NEWER && remote != null)
                            ? remote.title
                            : (local != null ? local.title : remote.title);
                        if (i > 0) actionsSb.append(',');
                        actionsSb.append("{\"url\":");
                        SimpleJson.writeString(outUrl, actionsSb);
                        actionsSb.append(",\"canonicalKey\":");
                        SimpleJson.writeString(item.path, actionsSb);
                        actionsSb.append(",\"title\":");
                        SimpleJson.writeString(outTitle, actionsSb);
                        actionsSb.append(",\"action\":");
                        SimpleJson.writeString(action, actionsSb);
                        actionsSb.append(",\"state\":");
                        SimpleJson.writeString(state.name(), actionsSb);
                        actionsSb.append(",\"localUpdatedAt\":").append(item.localModifiedMs)
                            .append(",\"remoteUpdatedAt\":").append(item.remoteModifiedMs)
                            .append(",\"localTitle\":");
                        SimpleJson.writeString(local == null ? "" : local.title, actionsSb);
                        actionsSb.append(",\"remoteTitle\":");
                        SimpleJson.writeString(remote == null ? "" : remote.title, actionsSb);
                        actionsSb.append('}');
                    }
                    actionsSb.append(']');

                    List<String> forbidden = new ArrayList<>();
                    for (WebDavSyncPlan.Scope s : WebDavSyncPlan.Scope.values()) {
                        if (!WebDavSyncPlan.isSyncAllowed(s)) forbidden.add(s.name());
                    }
                    forbidden.sort(String::compareTo);

                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true,\"scope\":\"BOOKMARKS\",\"syncAllowed\":true")
                        .append(",\"lastSyncMs\":").append(lastSyncMs)
                        .append(",\"excluded\":").append(excluded[0])
                        .append(",\"forbiddenScopes\":");
                    writeStringArray(forbidden, sb);
                    sb.append(",\"actions\":").append(actionsSb)
                        .append(",\"uploadCount\":").append(uploadCount)
                        .append(",\"downloadCount\":").append(downloadCount)
                        .append(",\"conflictCount\":").append(conflictCount)
                        .append(",\"inSyncCount\":").append(inSyncCount)
                        .append('}');
                    return sb.toString();
                }

                case "research_brief": {
                    String goal = req.optString("goal", "").trim();
                    JSONArray sourcesArr = req.optJSONArray("sources");
                    AgentMemory memory = new AgentMemory();
                    List<String[]> rejected = new ArrayList<>();
                    if (sourcesArr != null) {
                        for (int i = 0; i < sourcesArr.length(); i++) {
                            JSONObject src = sourcesArr.optJSONObject(i);
                            if (src == null) continue;
                            String rawUrl = src.optString("url", "").trim();
                            if (!PrivacyEngine.isPublicHttpsUrl(rawUrl)) {
                                rejected.add(new String[]{rawUrl, "unsafe_or_non_https_url"});
                                continue;
                            }
                            String cleanUrl = PrivacyEngine.stripTrackingParams(rawUrl);
                            if (!PrivacyEngine.isPublicHttpsUrl(cleanUrl)) {
                                rejected.add(new String[]{rawUrl, "unsafe_or_non_https_url"});
                                continue;
                            }
                            String host = PrivacyEngine.hostOf(cleanUrl);
                            if (host.isEmpty() || DesktopPolicyBridge.isBlockedHost(host)) {
                                rejected.add(new String[]{cleanUrl, "blocked_tracker_host"});
                                continue;
                            }
                            String rawText = src.optString("text", "").trim();
                            if (rawText.isEmpty()) {
                                rejected.add(new String[]{cleanUrl, "empty_content"});
                                continue;
                            }
                            String safeTitle = AgentMemory.sanitizeUntrustedText(src.optString("title", "").trim(), 120);
                            String safeText = AgentMemory.sanitizeUntrustedText(rawText, 600);
                            memory.addCitation(cleanUrl, safeTitle, safeText);
                        }
                    }
                    int distinctHosts = memory.distinctSourceHosts().size();
                    int sourceCount = memory.citations().size();
                    boolean hasSufficientSources = memory.hasMinSources(MIN_RESEARCH_SOURCES);
                    List<String> conflicts = memory.detectPotentialConflicts();
                    String report = memory.formatEvidenceReport(goal, MIN_RESEARCH_SOURCES);
                    if (!hasSufficientSources && distinctHosts > 0) {
                        report = report + "\n\n> Insufficient evidence: only " + distinctHosts + " of "
                            + MIN_RESEARCH_SOURCES
                            + " distinct public HTTPS source(s) were verified. Gather additional independent sources before drawing conclusions; no claims were invented.";
                    }
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id)
                        .append(",\"ok\":true")
                        .append(",\"distinctHosts\":").append(distinctHosts)
                        .append(",\"sourceCount\":").append(sourceCount)
                        .append(",\"hasSufficientSources\":").append(hasSufficientSources)
                        .append(",\"conflicts\":");
                    writeStringArray(conflicts, sb);
                    sb.append(",\"citations\":[");
                    int cIdx = 0;
                    for (AgentMemory.Citation c : memory.citations()) {
                        if (cIdx > 0) sb.append(',');
                        sb.append("{\"url\":");
                        SimpleJson.writeString(c.url, sb);
                        sb.append(",\"host\":");
                        SimpleJson.writeString(PrivacyEngine.hostOf(c.url), sb);
                        sb.append(",\"title\":");
                        SimpleJson.writeString(c.title, sb);
                        sb.append(",\"excerpt\":");
                        SimpleJson.writeString(c.excerpt, sb);
                        sb.append('}');
                        cIdx++;
                    }
                    sb.append("],\"rejected\":[");
                    for (int i = 0; i < rejected.size(); i++) {
                        if (i > 0) sb.append(',');
                        sb.append("{\"url\":");
                        SimpleJson.writeString(rejected.get(i)[0], sb);
                        sb.append(",\"reason\":");
                        SimpleJson.writeString(rejected.get(i)[1], sb);
                        sb.append('}');
                    }
                    sb.append("],\"report\":");
                    SimpleJson.writeString(report, sb);
                    sb.append('}');
                    return sb.toString();
                }

                case "mcp_start": {
                    int port = req.optInt("port", DesktopMcpServer.DEFAULT_PORT);
                    String token = mcpServer.start(port);
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "running", mcpServer.isRunning(),
                        "endpoint", mcpServer.getEndpoint(),
                        "token", token
                    );
                }

                case "mcp_stop": {
                    mcpServer.stop();
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "running", false
                    );
                }

                case "mcp_status": {
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "running", mcpServer.isRunning(),
                        "endpoint", mcpServer.getEndpoint(),
                        "requestsServed", mcpServer.getRequestsServed(),
                        "pendingActions", mcpServer.getPendingActionCount()
                    );
                }

                case "mcp_update_snapshot": {
                    List<DesktopMcpServer.TabSnapshot> safeTabs = new ArrayList<>();
                    Set<String> privateTabIds = new HashSet<>();
                    JSONArray tabsArr = req.optJSONArray("tabs");
                    if (tabsArr != null) {
                        for (int i = 0; i < tabsArr.length(); i++) {
                            JSONObject t = tabsArr.optJSONObject(i);
                            if (t == null) continue;
                            String tabId = sanitizeSnapshotField(t.optString("id", ""), 64);
                            if (t.optBoolean("isPrivate", false)) {
                                if (!tabId.isEmpty()) privateTabIds.add(tabId);
                                continue;
                            }
                            if (safeTabs.size() >= DesktopMcpServer.MAX_SNAPSHOT_TABS) continue;
                            String title = AgentMemory.sanitizeUntrustedText(t.optString("title", ""), 200);
                            String url = sanitizeSnapshotField(t.optString("url", ""), 2048);
                            String spaceId = sanitizeSnapshotField(t.optString("spaceId", ""), 64);
                            safeTabs.add(new DesktopMcpServer.TabSnapshot(tabId, title, url, spaceId));
                        }
                    }

                    DesktopMcpServer.ActivePageSnapshot safePage = null;
                    JSONObject pageObj = req.optJSONObject("activePage");
                    if (pageObj != null && !pageObj.optBoolean("isPrivate", false)) {
                        String pageTabId = sanitizeSnapshotField(pageObj.optString("tabId", ""), 64);
                        if (pageTabId.isEmpty() || !privateTabIds.contains(pageTabId)) {
                            String pageUrl = sanitizeSnapshotField(pageObj.optString("url", ""), 2048);
                            String pageTitle = AgentMemory.sanitizeUntrustedText(pageObj.optString("title", ""), 200);
                            String pageText = AgentMemory.sanitizeUntrustedText(
                                pageObj.optString("text", ""), DesktopMcpServer.MAX_PAGE_TEXT_CHARS);
                            if (!pageUrl.isEmpty() || !pageText.isEmpty()) {
                                safePage = new DesktopMcpServer.ActivePageSnapshot(pageUrl, pageTitle, pageText);
                            }
                        }
                    }

                    List<DesktopMcpServer.ConsoleErrorSnapshot> safeErrors = new ArrayList<>();
                    JSONArray errArr = req.optJSONArray("consoleErrors");
                    if (errArr != null) {
                        for (int i = 0; i < errArr.length() && safeErrors.size() < DesktopMcpServer.MAX_SNAPSHOT_ERRORS; i++) {
                            JSONObject err = errArr.optJSONObject(i);
                            if (err == null || err.optBoolean("isPrivate", false)) continue;
                            String errTabId = sanitizeSnapshotField(err.optString("tabId", ""), 64);
                            if (!errTabId.isEmpty() && privateTabIds.contains(errTabId)) continue;
                            String level = AgentMemory.sanitizeUntrustedText(err.optString("level", "error"), 32);
                            String message = AgentMemory.sanitizeUntrustedText(err.optString("message", ""), 500);
                            String source = AgentMemory.sanitizeUntrustedText(err.optString("source", ""), 256);
                            int line = Math.max(0, err.optInt("line", 0));
                            safeErrors.add(new DesktopMcpServer.ConsoleErrorSnapshot(level, message, source, line));
                        }
                    }

                    DesktopMcpServer.SnapshotResult res = mcpServer.updateSnapshot(safeTabs, safePage, safeErrors);
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "tabCount", res.tabCount,
                        "consoleErrorCount", res.consoleErrorCount,
                        "hasActivePage", res.hasActivePage
                    );
                }

                case "mcp_poll_actions": {
                    List<DesktopMcpServer.QueuedAction> pending = mcpServer.pollPendingActions();
                    StringBuilder sb = new StringBuilder();
                    sb.append("{\"id\":").append(id).append(",\"ok\":true,\"actions\":[");
                    for (int i = 0; i < pending.size(); i++) {
                        DesktopMcpServer.QueuedAction a = pending.get(i);
                        if (i > 0) sb.append(',');
                        sb.append("{\"actionId\":");
                        SimpleJson.writeString(a.actionId, sb);
                        sb.append(",\"type\":");
                        SimpleJson.writeString(a.type, sb);
                        sb.append(",\"url\":");
                        SimpleJson.writeString(a.url, sb);
                        sb.append(",\"newTab\":").append(a.newTab)
                            .append(",\"status\":");
                        SimpleJson.writeString(a.status, sb);
                        sb.append(",\"createdAt\":").append(a.createdAt).append('}');
                    }
                    sb.append("]}");
                    return sb.toString();
                }

                case "mcp_resolve_action": {
                    String actionId = req.optString("actionId", "").trim();
                    if (actionId.isEmpty()) {
                        return jsonError(id, "Missing actionId.");
                    }
                    boolean approved = req.optBoolean("approved", false);
                    DesktopMcpServer.ResolveResult res = mcpServer.resolveAction(actionId, approved);
                    if (!res.found) {
                        return jsonError(id, "Unknown or already resolved MCP action: " + actionId);
                    }
                    return jsonObj(
                        "id", id,
                        "ok", true,
                        "actionId", res.actionId,
                        "approved", res.approved,
                        "status", res.status,
                        "url", res.url,
                        "remaining", res.remaining
                    );
                }

                default:
                    return jsonError(id, "Unknown command: " + cmd);
            }
        } catch (Exception e) {
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return jsonError(id, msg);
        }
    }

    private static String jsonError(long id, String error) {
        return jsonObj("id", id, "ok", false, "error", error);
    }

    private static String jsonObj(Object... kv) {
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        for (int i = 0; i < kv.length; i += 2) {
            if (i > 0) sb.append(',');
            SimpleJson.writeString(String.valueOf(kv[i]), sb);
            sb.append(':');
            Object v = kv[i + 1];
            if (v == null) {
                sb.append("null");
            } else if (v instanceof Number || v instanceof Boolean) {
                sb.append(v);
            } else {
                SimpleJson.writeString(String.valueOf(v), sb);
            }
        }
        sb.append('}');
        return sb.toString();
    }

    private static Path defaultDataDir() {
        return appDataDirFor("rachana");
    }

    private static Path legacyDefaultDataDir() {
        return appDataDirFor("browserOS");
    }

    private static Path appDataDirFor(String appName) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");
        if (os.contains("mac")) {
            return Paths.get(home, "Library", "Application Support", appName);
        }
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            return appData != null && !appData.isEmpty()
                ? Paths.get(appData, appName)
                : Paths.get(home, "AppData", "Roaming", appName);
        }
        return Paths.get(home, ".config", appName);
    }

    private static Path resolveReadableFile(Path primary, String filename) {
        if (Files.isRegularFile(primary)) {
            return primary;
        }
        if (legacyDataDir != null) {
            Path legacy = legacyDataDir.resolve(filename);
            if (Files.isRegularFile(legacy)) {
                return legacy;
            }
        }
        return null;
    }

    private static List<BookmarkStore.Entry> snapshotBookmarks() {
        synchronized (bookmarks) {
            return new ArrayList<>(bookmarks);
        }
    }

    private static void loadBookmarks() {
        synchronized (bookmarks) {
            bookmarks.clear();
            try {
                Path source = resolveReadableFile(bookmarksFile, "bookmarks.json");
                if (source != null) {
                    String json = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
                    BookmarkStore.ImportResult parsed = BookmarkStore.parseJson(json, Collections.emptySet());
                    bookmarks.addAll(parsed.entries);
                    return;
                }
            } catch (Exception ignored) {
                // Start with starter bookmarks below if missing/corrupt.
            }
            bookmarks.add(new BookmarkStore.Entry("https://duckduckgo.com", "DuckDuckGo", "Search", true, 0, System.currentTimeMillis()));
            bookmarks.add(new BookmarkStore.Entry("https://en.wikipedia.org", "Wikipedia", "Reference", true, 1, System.currentTimeMillis()));
            bookmarks.add(new BookmarkStore.Entry("https://github.com/developerOSindia/browserOS", "Rachana GitHub", "Dev", false, 2, System.currentTimeMillis()));
        }
    }

    private static void saveBookmarks() {
        try {
            String json = BookmarkStore.toJson(snapshotBookmarks());
            writeFileAtomically(bookmarksFile, json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static void loadHistory() {
        history.clear();
        try {
            Path source = resolveReadableFile(historyFile, "history.json");
            if (source == null) return;
            String raw = new String(Files.readAllBytes(source), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return;
            JSONArray arr = raw.startsWith("[")
                ? new JSONObject("{\"history\":" + raw + "}").optJSONArray("history")
                : new JSONObject(raw).optJSONArray("history");
            if (arr == null) return;
            for (int i = 0; i < arr.length() && history.size() < MAX_HISTORY_ENTRIES; i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String url = obj.optString("url", "").trim();
                if (!PrivacyEngine.isPublicHttpsUrl(url)) continue;
                String cleanUrl = PrivacyEngine.stripTrackingParams(url);
                if (!PrivacyEngine.isPublicHttpsUrl(cleanUrl)) continue;
                String title = BookmarkStore.normalizeTitle(obj.optString("title", ""), cleanUrl);
                long ts = obj.optLong("timestamp", 0L);
                history.add(new HistoryEntry(cleanUrl, title, ts));
            }
        } catch (Exception ignored) {
            history.clear();
        }
    }

    private static void saveHistory() {
        try {
            writeFileAtomically(historyFile, serializeHistoryJson("").getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static void loadSitePermissions() {
        sitePermissions.clearPersistent();
        try {
            Path source = resolveReadableFile(sitePermissionsFile, "site_permissions.json");
            if (source == null) return;
            String raw = new String(Files.readAllBytes(source), StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) return;
            JSONArray arr = raw.startsWith("[")
                ? new JSONObject("{\"rules\":" + raw + "}").optJSONArray("rules")
                : new JSONObject(raw).optJSONArray("rules");
            if (arr == null) return;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                String origin = SitePermissionPolicy.normalizeOrigin(obj.optString("origin", ""));
                SitePermissionPolicy.PermissionType permType = parsePermissionType(obj.optString("type", ""));
                SitePermissionPolicy.Decision decision = parsePermissionDecision(obj.optString("decision", ""));
                if (origin.isEmpty() || permType == null || decision == null || decision == SitePermissionPolicy.Decision.ASK) {
                    continue;
                }
                sitePermissions.setDecision(origin, permType, decision, false);
            }
        } catch (Exception ignored) {
            sitePermissions.clearPersistent();
        }
    }

    private static void saveSitePermissions() throws Exception {
        String json = "{\"rules\":" + serializeSitePermissionsJson(false) + "}";
        writeFileAtomically(sitePermissionsFile, json.getBytes(StandardCharsets.UTF_8));
    }

    private static SitePermissionPolicy.PermissionType parsePermissionType(String raw) {
        if (raw == null) return null;
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (norm.isEmpty()) return null;
        for (SitePermissionPolicy.PermissionType t : SitePermissionPolicy.PermissionType.values()) {
            if (t.name().equals(norm)) return t;
        }
        return null;
    }

    private static SitePermissionPolicy.Decision parsePermissionDecision(String raw) {
        if (raw == null) return null;
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        switch (norm) {
            case "ASK": return SitePermissionPolicy.Decision.ASK;
            case "ALLOW": return SitePermissionPolicy.Decision.ALLOW;
            case "BLOCK": return SitePermissionPolicy.Decision.BLOCK;
            default: return null;
        }
    }

    private static String serializeSitePermissionsJson(boolean privateMode) {
        List<SitePermissionPolicy.GrantEntry> grants = sitePermissions.listGrants(privateMode);
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < grants.size(); i++) {
            if (i > 0) sb.append(',');
            SitePermissionPolicy.GrantEntry g = grants.get(i);
            sb.append("{\"origin\":");
            SimpleJson.writeString(g.origin, sb);
            sb.append(",\"type\":");
            SimpleJson.writeString(g.type.name(), sb);
            sb.append(",\"decision\":");
            SimpleJson.writeString(g.decision.name(), sb);
            sb.append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    private static Map<String, SyncBookmark> readSyncBookmarkMap(JSONArray arr, int[] excludedOut) {
        Map<String, SyncBookmark> map = new TreeMap<>();
        if (arr == null) return map;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) continue;
            if (obj.optBoolean("isPrivate", false)
                || !obj.optString("password", "").isEmpty()
                || !obj.optString("apiKey", "").isEmpty()
                || !obj.optString("privateKey", "").isEmpty()
                || !obj.optString("sessionCookie", "").isEmpty()
                || !obj.optString("secret", "").isEmpty()
                || !obj.optString("token", "").isEmpty()) {
                excludedOut[0]++;
                continue;
            }
            String rawScope = obj.optString("scope", "").trim();
            if (!rawScope.isEmpty()) {
                WebDavSyncPlan.Scope parsedScope = null;
                String normScope = rawScope.toUpperCase(Locale.ROOT);
                for (WebDavSyncPlan.Scope s : WebDavSyncPlan.Scope.values()) {
                    if (s.name().equals(normScope)) {
                        parsedScope = s;
                        break;
                    }
                }
                if (!WebDavSyncPlan.isSyncAllowed(parsedScope)) {
                    excludedOut[0]++;
                    continue;
                }
            }
            String url = obj.optString("url", "").trim();
            if (!BookmarkStore.isValidBookmarkUrl(url)) {
                excludedOut[0]++;
                continue;
            }
            String canonical = BookmarkStore.canonicalKey(url);
            String title = BookmarkStore.normalizeTitle(obj.optString("title", ""), url);
            long updatedAt = Math.max(0L, obj.optLong("updatedAt", 0L));
            String hash = FilterSubscriptionManager.sha256Hex(
                (canonical + "\n" + title).getBytes(StandardCharsets.UTF_8)
            );
            SyncBookmark existing = map.get(canonical);
            if (existing == null || updatedAt >= existing.updatedAt) {
                map.put(canonical, new SyncBookmark(url, canonical, title, updatedAt, hash));
            }
        }
        return map;
    }

    private static void writeStringArray(List<String> items, StringBuilder sb) {
        sb.append('[');
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            SimpleJson.writeString(items.get(i), sb);
        }
        sb.append(']');
    }

    private static void writeFileAtomically(Path target, byte[] bytes) throws Exception {
        Path parent = target.getParent();
        if (parent != null) Files.createDirectories(parent);
        Path dir = parent != null ? parent : Paths.get(".");
        Path tmp = Files.createTempFile(dir, target.getFileName().toString() + ".", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (Exception e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (Exception ignored) {
            }
            throw e;
        }
    }

    private static String serializeBookmarksJson() {
        List<BookmarkStore.Entry> snap = snapshotBookmarks();
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < snap.size(); i++) {
            if (i > 0) sb.append(',');
            BookmarkStore.Entry e = snap.get(i);
            sb.append("{\"url\":");
            SimpleJson.writeString(e.url, sb);
            sb.append(",\"title\":");
            SimpleJson.writeString(e.title, sb);
            sb.append(",\"folder\":");
            SimpleJson.writeString(e.folder, sb);
            sb.append(",\"favorite\":").append(e.favorite).append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    private static String sanitizeSnapshotField(String raw, int maxLen) {
        if (raw == null || maxLen <= 0) return "";
        StringBuilder sb = new StringBuilder(Math.min(raw.length(), maxLen));
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7F) continue;
            sb.append(c);
            if (sb.length() >= maxLen) break;
        }
        return sb.toString().trim();
    }

    private static Map<String, Object> parseChromiumJsonObject(String json) {
        if (json.length() <= 512 * 1024) {
            try {
                return SimpleJson.parseObject(json);
            } catch (IllegalArgumentException e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (!msg.contains("nesting too deep")) {
                    throw e;
                }
            }
        }
        return new BoundedChromiumJsonParser(json, MAX_CHROMIUM_JSON_DEPTH).parseObject();
    }

    @SuppressWarnings("unchecked")
    private static void walkChromiumRoot(
            Object rootObj,
            String fallbackName,
            Set<String> seenKeys,
            List<BookmarkStore.Entry> importedOut,
            int[] counts,
            int baseSize) {
        if (!(rootObj instanceof Map)) {
            return;
        }
        Map<String, Object> root = (Map<String, Object>) rootObj;
        String rawName = asString(root.get("name")).replace('/', ' ').replace('\\', ' ').trim();
        String rootFolder = rawName.isEmpty() ? fallbackName : rawName;
        List<String> path = new ArrayList<>(BookmarkStore.MAX_FOLDER_DEPTH);
        path.add(rootFolder);
        Object childrenObj = root.get("children");
        if (childrenObj instanceof List) {
            walkChromiumChildren((List<Object>) childrenObj, path, seenKeys, importedOut, counts, baseSize, 1);
        }
    }

    @SuppressWarnings("unchecked")
    private static void walkChromiumChildren(
            List<Object> children,
            List<String> folderPath,
            Set<String> seenKeys,
            List<BookmarkStore.Entry> importedOut,
            int[] counts,
            int baseSize,
            int depth) {
        if (children == null || depth > MAX_CHROMIUM_JSON_DEPTH) {
            return;
        }
        for (Object item : children) {
            if (!(item instanceof Map)) {
                continue;
            }
            Map<String, Object> node = (Map<String, Object>) item;
            String type = asString(node.get("type")).trim().toLowerCase(Locale.ROOT);
            Object subChildren = node.get("children");
            if ("folder".equals(type) || (type.isEmpty() && subChildren instanceof List)) {
                String seg = asString(node.get("name")).replace('/', ' ').replace('\\', ' ').trim();
                List<String> nextPath = new ArrayList<>(folderPath);
                if (!seg.isEmpty() && nextPath.size() < BookmarkStore.MAX_FOLDER_DEPTH) {
                    nextPath.add(seg);
                }
                if (subChildren instanceof List) {
                    walkChromiumChildren((List<Object>) subChildren, nextPath, seenKeys, importedOut, counts, baseSize, depth + 1);
                }
            } else if ("url".equals(type)) {
                String url = asString(node.get("url")).trim();
                if (!BookmarkStore.isValidBookmarkUrl(url)) {
                    counts[1]++;
                    continue;
                }
                String key = BookmarkStore.canonicalKey(url);
                if (key.isEmpty()) {
                    counts[1]++;
                    continue;
                }
                if (!seenKeys.add(key)) {
                    counts[0]++;
                    continue;
                }
                if (baseSize + importedOut.size() >= BookmarkStore.MAX_BOOKMARKS) {
                    counts[1]++;
                    continue;
                }
                String title = asString(node.get("name"));
                String folder = BookmarkStore.normalizeFolder(String.join("/", folderPath));
                long createdAt = parseChromiumDateAdded(node.get("date_added"));
                importedOut.add(new BookmarkStore.Entry(
                    url, title, folder, false, baseSize + importedOut.size(), createdAt
                ));
            }
        }
    }

    private static long parseChromiumDateAdded(Object rawDate) {
        long now = System.currentTimeMillis();
        if (rawDate == null) return now;
        try {
            long micros = rawDate instanceof Number
                ? ((Number) rawDate).longValue()
                : Long.parseLong(String.valueOf(rawDate).trim());
            if (micros <= CHROMIUM_EPOCH_OFFSET_US) return now;
            long unixMs = (micros - CHROMIUM_EPOCH_OFFSET_US) / 1000L;
            if (unixMs > 0L && unixMs <= now + 86_400_000L) {
                return unixMs;
            }
        } catch (Exception ignored) {
        }
        return now;
    }

    private static String asString(Object val) {
        return val instanceof String ? (String) val : (val == null ? "" : String.valueOf(val));
    }

    /**
     * Bounded recursive-descent JSON parser for Chromium Bookmarks files up to 8 MB
     * or folder depths exceeding SimpleJson's 512 KB / 16-level manifest limits.
     */
    private static final class BoundedChromiumJsonParser {
        private final String src;
        private final int maxDepth;
        private int pos;

        BoundedChromiumJsonParser(String src, int maxDepth) {
            this.src = src;
            this.maxDepth = maxDepth;
        }

        @SuppressWarnings("unchecked")
        Map<String, Object> parseObject() {
            skipWs();
            Object v = readValue(0);
            skipWs();
            if (pos != src.length()) {
                throw new IllegalArgumentException("Trailing content at position " + pos);
            }
            if (!(v instanceof Map)) {
                throw new IllegalArgumentException("Expected JSON object");
            }
            return (Map<String, Object>) v;
        }

        private Object readValue(int depth) {
            if (depth > maxDepth) {
                throw new IllegalArgumentException("JSON nesting exceeds max depth (" + maxDepth + ")");
            }
            skipWs();
            if (pos >= src.length()) throw new IllegalArgumentException("Unexpected end of JSON");
            char c = src.charAt(pos);
            if (c == '{') return readMap(depth + 1);
            if (c == '[') return readList(depth + 1);
            if (c == '"') return readString();
            if (c == 't') { expect("true"); return Boolean.TRUE; }
            if (c == 'f') { expect("false"); return Boolean.FALSE; }
            if (c == 'n') { expect("null"); return null; }
            if (c == '-' || (c >= '0' && c <= '9')) return readNumber();
            throw new IllegalArgumentException("Unexpected char '" + c + "' at " + pos);
        }

        private Map<String, Object> readMap(int depth) {
            pos++;
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == '}') { pos++; return map; }
            while (true) {
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != '"') {
                    throw new IllegalArgumentException("Expected object key at " + pos);
                }
                String key = readString();
                skipWs();
                if (pos >= src.length() || src.charAt(pos) != ':') {
                    throw new IllegalArgumentException("Expected ':' at " + pos);
                }
                pos++;
                map.put(key, readValue(depth));
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("Unterminated object");
                char next = src.charAt(pos++);
                if (next == '}') return map;
                if (next != ',') throw new IllegalArgumentException("Expected ',' or '}' at " + (pos - 1));
            }
        }

        private List<Object> readList(int depth) {
            pos++;
            List<Object> list = new ArrayList<>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) == ']') { pos++; return list; }
            while (true) {
                list.add(readValue(depth));
                skipWs();
                if (pos >= src.length()) throw new IllegalArgumentException("Unterminated array");
                char next = src.charAt(pos++);
                if (next == ']') return list;
                if (next != ',') throw new IllegalArgumentException("Expected ',' or ']' at " + (pos - 1));
            }
        }

        private String readString() {
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < src.length()) {
                char c = src.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c < 0x20) throw new IllegalArgumentException("Control char in string at " + (pos - 1));
                if (c == '\\') {
                    if (pos >= src.length()) throw new IllegalArgumentException("Unterminated escape");
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'b': sb.append('\b'); break;
                        case 'f': sb.append('\f'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > src.length()) throw new IllegalArgumentException("Short unicode escape");
                            for (int h = 0; h < 4; h++) {
                                char hc = src.charAt(pos + h);
                                boolean hex = (hc >= '0' && hc <= '9')
                                    || (hc >= 'a' && hc <= 'f')
                                    || (hc >= 'A' && hc <= 'F');
                                if (!hex) throw new IllegalArgumentException("Invalid unicode escape");
                            }
                            sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default:
                            throw new IllegalArgumentException("Invalid escape \\" + esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Unterminated string");
        }

        private Number readNumber() {
            int start = pos;
            if (src.charAt(pos) == '-') pos++;
            if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Invalid number at " + start);
            }
            if (src.charAt(pos) == '0') pos++;
            else while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            boolean isFloat = false;
            if (pos < src.length() && src.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid fraction at " + pos);
                }
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
                if (pos >= src.length() || !Character.isDigit(src.charAt(pos))) {
                    throw new IllegalArgumentException("Invalid exponent at " + pos);
                }
                while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
            }
            String token = src.substring(start, pos);
            if (isFloat) return Double.parseDouble(token);
            try {
                return Long.parseLong(token);
            } catch (NumberFormatException overflow) {
                return Double.parseDouble(token);
            }
        }

        private void expect(String literal) {
            if (!src.startsWith(literal, pos)) {
                throw new IllegalArgumentException("Expected " + literal + " at " + pos);
            }
            pos += literal.length();
        }

        private void skipWs() {
            while (pos < src.length()) {
                char c = src.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++;
                else break;
            }
        }
    }

    private static String serializeHistoryJson(String queryLower) {
        StringBuilder sb = new StringBuilder();
        String q = queryLower == null ? "" : queryLower;
        sb.append('[');
        int written = 0;
        for (HistoryEntry e : history) {
            if (!q.isEmpty()) {
                boolean matchUrl = e.url.toLowerCase(Locale.ROOT).contains(q);
                boolean matchTitle = e.title.toLowerCase(Locale.ROOT).contains(q);
                if (!matchUrl && !matchTitle) continue;
            }
            if (written > 0) sb.append(',');
            sb.append("{\"url\":");
            SimpleJson.writeString(e.url, sb);
            sb.append(",\"title\":");
            SimpleJson.writeString(e.title, sb);
            sb.append(",\"timestamp\":").append(e.timestamp).append('}');
            written++;
        }
        sb.append(']');
        return sb.toString();
    }

    private static int countLines(File f) {
        int count = 0;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String s;
            while ((s = br.readLine()) != null) {
                String t = s.trim();
                if (!t.isEmpty() && !t.startsWith("#")) count++;
            }
        } catch (Exception ignored) {}
        return count;
    }
}
