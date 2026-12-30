package in.devos.browser.desktop;

import in.devos.browser.DesktopPolicyBridge;
import in.devos.browser.Offline;
import in.devos.browser.agent.AgentActionParser;
import in.devos.browser.engine.BookmarkStore;
import in.devos.browser.engine.DownloadQueuePolicy;
import in.devos.browser.privacy.PrivacyEngine;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Cross-platform (macOS / Windows / Linux) pure-Java core host for browserOS Desktop.
 * Communicates over stdin/stdout JSON-lines so zero TCP ports are opened and the process
 * terminates cleanly when the native UI exits.
 */
public final class DesktopCoreMain {
    private static final List<BookmarkStore.Entry> bookmarks = new ArrayList<>();
    private static Path bookmarksFile;
    private static int filterListEntries = 0;

    private DesktopCoreMain() {}

    public static void main(String[] args) throws Exception {
        String filterPath = null;
        for (int i = 0; i < args.length; i++) {
            if ("--filters".equals(args[i]) && i + 1 < args.length) {
                filterPath = args[++i];
            } else if ("--data-dir".equals(args[i]) && i + 1 < args.length) {
                bookmarksFile = Paths.get(args[++i], "bookmarks.json");
            }
        }
        if (bookmarksFile == null) {
            bookmarksFile = defaultDataDir().resolve("bookmarks.json");
        }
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

        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        PrintWriter out = new PrintWriter(System.out, true, StandardCharsets.UTF_8);

        String line;
        while ((line = in.readLine()) != null) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) continue;
            JSONObject resp = handleRequest(trimmed);
            out.println(resp.toString());
            out.flush();
        }
    }

    private static JSONObject handleRequest(String jsonLine) {
        JSONObject resp = new JSONObject();
        try {
            JSONObject req = new JSONObject(jsonLine);
            String cmd = req.optString("cmd", "");
            long id = req.optLong("id", 0L);
            resp.put("id", id);

            switch (cmd) {
                case "ping":
                    resp.put("ok", true);
                    resp.put("version", "1.0.0-alpha.1-desktop");
                    resp.put("filterEntries", filterListEntries);
                    resp.put("dataPath", bookmarksFile.toString());
                    break;

                case "check_url": {
                    String rawUrl = req.optString("url", "");
                    String clean = PrivacyEngine.stripTrackingParams(rawUrl);
                    String host = PrivacyEngine.hostOf(clean);
                    boolean secure = PrivacyEngine.isPublicHttpsUrl(clean);
                    boolean blocked = !host.isEmpty() && DesktopPolicyBridge.isBlockedHost(host);
                    resp.put("ok", true);
                    resp.put("url", clean);
                    resp.put("host", host);
                    resp.put("secure", secure);
                    resp.put("blocked", blocked);
                    break;
                }

                case "strip_think": {
                    String text = req.optString("text", "");
                    resp.put("ok", true);
                    resp.put("text", AgentActionParser.stripThinkTags(text));
                    break;
                }

                case "bookmarks_list":
                    resp.put("ok", true);
                    resp.put("bookmarks", serializeBookmarks());
                    break;

                case "bookmarks_add": {
                    String url = req.optString("url", "").trim();
                    String title = req.optString("title", "").trim();
                    String folder = req.optString("folder", "").trim();
                    if (!BookmarkStore.isValidBookmarkUrl(url)) {
                        resp.put("ok", false);
                        resp.put("error", "Only public HTTPS URLs can be bookmarked.");
                        break;
                    }
                    String key = BookmarkStore.canonicalKey(url);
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
                    resp.put("ok", true);
                    resp.put("bookmarks", serializeBookmarks());
                    break;
                }

                case "bookmarks_remove": {
                    String url = req.optString("url", "").trim();
                    String key = BookmarkStore.canonicalKey(url);
                    bookmarks.removeIf(e -> BookmarkStore.canonicalKey(e.url).equals(key));
                    saveBookmarks();
                    resp.put("ok", true);
                    resp.put("bookmarks", serializeBookmarks());
                    break;
                }

                case "export_bookmarks_html":
                    resp.put("ok", true);
                    resp.put("html", BookmarkStore.exportNetscapeHtml(bookmarks));
                    break;

                case "download_info": {
                    String name = req.optString("filename", "download");
                    String mime = req.optString("mime", "");
                    long total = req.optLong("totalBytes", -1L);
                    long done = req.optLong("downloadedBytes", 0L);
                    long speed = req.optLong("speedBytesPerSec", 0L);
                    String safe = DownloadQueuePolicy.sanitizeFilename(name);
                    DownloadQueuePolicy.Category cat = DownloadQueuePolicy.classify(safe, mime);
                    long remaining = (total > 0 && total > done) ? (total - done) : 0L;
                    resp.put("ok", true);
                    resp.put("safeName", safe);
                    resp.put("category", cat.name());
                    resp.put("eta", DownloadQueuePolicy.formatEta(remaining, speed));
                    break;
                }

                case "search_offline": {
                    String query = req.optString("query", "");
                    String text = req.optString("text", "");
                    resp.put("ok", true);
                    resp.put("result", Offline.find(query, text, "No matching lines found."));
                    break;
                }

                default:
                    resp.put("ok", false);
                    resp.put("error", "Unknown command: " + cmd);
                    break;
            }
        } catch (Exception e) {
            resp.put("ok", false);
            resp.put("error", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return resp;
    }

    private static Path defaultDataDir() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String home = System.getProperty("user.home", ".");
        if (os.contains("mac")) {
            return Paths.get(home, "Library", "Application Support", "browserOS");
        }
        if (os.contains("win")) {
            String appData = System.getenv("APPDATA");
            return appData != null && !appData.isEmpty()
                ? Paths.get(appData, "browserOS")
                : Paths.get(home, "AppData", "Roaming", "browserOS");
        }
        return Paths.get(home, ".config", "browserOS");
    }

    private static void loadBookmarks() {
        bookmarks.clear();
        try {
            if (Files.isRegularFile(bookmarksFile)) {
                String json = new String(Files.readAllBytes(bookmarksFile), StandardCharsets.UTF_8);
                BookmarkStore.ImportResult parsed = BookmarkStore.parseJson(json, java.util.Collections.emptySet());
                bookmarks.addAll(parsed.entries);
                return;
            }
        } catch (Exception ignored) {
            // Start with starter bookmarks below if missing/corrupt.
        }
        bookmarks.add(new BookmarkStore.Entry("https://duckduckgo.com", "DuckDuckGo", "Search", true, 0, System.currentTimeMillis()));
        bookmarks.add(new BookmarkStore.Entry("https://en.wikipedia.org", "Wikipedia", "Reference", true, 1, System.currentTimeMillis()));
        bookmarks.add(new BookmarkStore.Entry("https://github.com/developerOSindia/browserOS", "browserOS GitHub", "Dev", false, 2, System.currentTimeMillis()));
    }

    private static void saveBookmarks() {
        try {
            Path parent = bookmarksFile.getParent();
            if (parent != null) Files.createDirectories(parent);
            String json = BookmarkStore.toJson(bookmarks);
            Files.write(bookmarksFile, json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
    }

    private static JSONArray serializeBookmarks() {
        JSONArray arr = new JSONArray();
        for (BookmarkStore.Entry e : bookmarks) {
            arr.put(new JSONObject()
                .put("url", e.url)
                .put("title", e.title)
                .put("folder", e.folder)
                .put("favorite", e.favorite));
        }
        return arr;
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
