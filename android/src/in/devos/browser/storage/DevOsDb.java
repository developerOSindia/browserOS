package in.devos.browser.storage;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import in.devos.browser.privacy.ZeroHistoryCoordinator;
import java.util.*;

/**
 * Local-first SQLite database with FTS4 full-text search for:
 * - Persistent tabs & session restoration
 * - Browsing history
 * - Bookmark folders
 * - Knowledge library (saved articles, notes, research reports, transcripts)
 * - Per-site privacy & user-agent settings
 * - Autonomous agent tasks & audit log
 */
public final class DevOsDb extends SQLiteOpenHelper {
    private static final String DB_NAME = "devos.db";
    private static final int DB_VERSION = 5;
    private static DevOsDb instance;
    private final Context appCtx;

    public static synchronized DevOsDb get(Context context) {
        if (instance == null) {
            instance = new DevOsDb(context.getApplicationContext());
        }
        return instance;
    }

    private DevOsDb(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
        this.appCtx = context.getApplicationContext();
    }

    private boolean isHistoryAllowed() {
        return !appCtx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true);
    }

    @Override public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        db.enableWriteAheadLogging();
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE tabs (" +
            "id INTEGER PRIMARY KEY AUTOINCREMENT," +
            "url TEXT NOT NULL," +
            "title TEXT NOT NULL DEFAULT ''," +
            "pinned INTEGER NOT NULL DEFAULT 0," +
            "desktop INTEGER NOT NULL DEFAULT 0," +
            "sort_order INTEGER NOT NULL DEFAULT 0," +
            "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE TABLE history (" +
            "id INTEGER PRIMARY KEY AUTOINCREMENT," +
            "url TEXT NOT NULL UNIQUE," +
            "title TEXT NOT NULL DEFAULT ''," +
            "visited_at INTEGER NOT NULL," +
            "visit_count INTEGER NOT NULL DEFAULT 1)");
        db.execSQL("CREATE INDEX idx_history_visited ON history(visited_at DESC)");

        db.execSQL("CREATE TABLE bookmarks (" +
            "url TEXT PRIMARY KEY," +
            "title TEXT NOT NULL DEFAULT ''," +
            "folder TEXT NOT NULL DEFAULT ''," +
            "created_at INTEGER NOT NULL," +
            "favorite INTEGER NOT NULL DEFAULT 0," +
            "sort_order INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX idx_bookmarks_folder ON bookmarks(folder)");

        db.execSQL("CREATE TABLE knowledge (" +
            "id INTEGER PRIMARY KEY AUTOINCREMENT," +
            "kind TEXT NOT NULL," +
            "title TEXT NOT NULL," +
            "url TEXT NOT NULL DEFAULT ''," +
            "body TEXT NOT NULL," +
            "tags TEXT NOT NULL DEFAULT ''," +
            "created_at INTEGER NOT NULL," +
            "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_knowledge_updated ON knowledge(updated_at DESC)");
        db.execSQL("CREATE VIRTUAL TABLE knowledge_fts USING fts4(" +
            "doc_id UNINDEXED, title, body, tags, url)");

        db.execSQL("CREATE TABLE site_settings (" +
            "host TEXT PRIMARY KEY," +
            "allow_ads INTEGER NOT NULL DEFAULT 0," +
            "js_override INTEGER NOT NULL DEFAULT -1," +
            "desktop_mode INTEGER NOT NULL DEFAULT 0," +
            "updated_at INTEGER NOT NULL)");

        db.execSQL("CREATE TABLE agent_tasks (" +
            "id INTEGER PRIMARY KEY AUTOINCREMENT," +
            "goal TEXT NOT NULL," +
            "mode TEXT NOT NULL," +
            "status TEXT NOT NULL," +
            "report TEXT NOT NULL DEFAULT ''," +
            "created_at INTEGER NOT NULL," +
            "updated_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_agent_tasks_updated ON agent_tasks(updated_at DESC)");

        db.execSQL("CREATE TABLE agent_audit (" +
            "id INTEGER PRIMARY KEY AUTOINCREMENT," +
            "task_id INTEGER NOT NULL," +
            "tool_name TEXT NOT NULL," +
            "risk_level TEXT NOT NULL," +
            "decision TEXT NOT NULL," +
            "detail TEXT NOT NULL DEFAULT ''," +
            "created_at INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX idx_agent_audit_task ON agent_audit(task_id)");
        createV2Tables(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            createV2Tables(db);
        }
        if (oldVersion < 3) {
            migrateV3PendingApprovals(db);
        }
        if (oldVersion < 4) {
            migrateV4PendingApprovals(db);
        }
        if (oldVersion < 5) {
            migrateV5Bookmarks(db);
        }
    }

    public static void migrateV5Bookmarks(SQLiteDatabase db) {
        Set<String> cols = new HashSet<>();
        try (Cursor c = db.rawQuery("PRAGMA table_info(bookmarks)", null)) {
            while (c.moveToNext()) {
                int nameIdx = c.getColumnIndex("name");
                if (nameIdx >= 0) cols.add(c.getString(nameIdx).toLowerCase(Locale.ROOT));
            }
        }
        if (!cols.contains("favorite")) {
            db.execSQL("ALTER TABLE bookmarks ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0");
        }
        if (!cols.contains("sort_order")) {
            db.execSQL("ALTER TABLE bookmarks ADD COLUMN sort_order INTEGER NOT NULL DEFAULT 0");
        }
    }

    private static void migrateV3PendingApprovals(SQLiteDatabase db) {
        String[] alters = {
            "ALTER TABLE pending_approvals ADD COLUMN workflow_id TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE pending_approvals ADD COLUMN step_id TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE pending_approvals ADD COLUMN resume_index INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE pending_approvals ADD COLUMN vars_json TEXT NOT NULL DEFAULT '{}'",
            "ALTER TABLE pending_approvals ADD COLUMN expires_at INTEGER NOT NULL DEFAULT 0"
        };
        for (String sql : alters) {
            try { db.execSQL(sql); } catch (Exception ignored) {}
        }
    }

    private static void migrateV4PendingApprovals(SQLiteDatabase db) {
        String[] alters = {
            "ALTER TABLE pending_approvals ADD COLUMN execution_phase TEXT NOT NULL DEFAULT 'idle'",
            "ALTER TABLE pending_approvals ADD COLUMN outcome_note TEXT NOT NULL DEFAULT ''",
            "ALTER TABLE pending_approvals ADD COLUMN updated_at INTEGER NOT NULL DEFAULT 0",
            "ALTER TABLE pending_approvals ADD COLUMN attempt_token TEXT NOT NULL DEFAULT ''"
        };
        for (String sql : alters) {
            try { db.execSQL(sql); } catch (Exception ignored) {}
        }
    }

    private static void createV2Tables(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS agent_inbox (" +
            "id TEXT PRIMARY KEY," +
            "category TEXT NOT NULL," +
            "title TEXT NOT NULL," +
            "body TEXT NOT NULL," +
            "source_url TEXT NOT NULL DEFAULT ''," +
            "timestamp_ms INTEGER NOT NULL," +
            "is_read INTEGER NOT NULL DEFAULT 0," +
            "is_archived INTEGER NOT NULL DEFAULT 0)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_agent_inbox_ts ON agent_inbox(timestamp_ms DESC)");

        db.execSQL("CREATE TABLE IF NOT EXISTS pending_approvals (" +
            "id TEXT PRIMARY KEY," +
            "source_name TEXT NOT NULL," +
            "tool_name TEXT NOT NULL," +
            "args_json TEXT NOT NULL," +
            "destination_host TEXT NOT NULL DEFAULT ''," +
            "page_url TEXT NOT NULL DEFAULT ''," +
            "observation_id TEXT NOT NULL DEFAULT ''," +
            "reason TEXT NOT NULL DEFAULT ''," +
            "status TEXT NOT NULL DEFAULT 'pending'," +
            "created_at INTEGER NOT NULL," +
            "workflow_id TEXT NOT NULL DEFAULT ''," +
            "step_id TEXT NOT NULL DEFAULT ''," +
            "resume_index INTEGER NOT NULL DEFAULT 0," +
            "vars_json TEXT NOT NULL DEFAULT '{}'," +
            "expires_at INTEGER NOT NULL DEFAULT 0," +
            "execution_phase TEXT NOT NULL DEFAULT 'idle'," +
            "outcome_note TEXT NOT NULL DEFAULT ''," +
            "updated_at INTEGER NOT NULL DEFAULT 0," +
            "attempt_token TEXT NOT NULL DEFAULT '')");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_pending_approvals_status ON pending_approvals(status, created_at DESC)");
    }

    // ---- Persistent Tabs ----

    public static final class SavedTab {
        public final String url, title;
        public final boolean pinned, desktop;
        public SavedTab(String url, String title, boolean pinned, boolean desktop) {
            this.url = url;
            this.title = title == null ? "" : title;
            this.pinned = pinned;
            this.desktop = desktop;
        }
    }

    public boolean replaceTabsIfAllowed(List<SavedTab> list) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> replaceTabs(list)
        );
    }

    public synchronized void replaceTabs(List<SavedTab> list) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("tabs", null, null);
            long now = System.currentTimeMillis();
            for (int i = 0; i < list.size(); i++) {
                SavedTab t = list.get(i);
                ContentValues v = new ContentValues();
                v.put("url", t.url);
                v.put("title", t.title);
                v.put("pinned", t.pinned ? 1 : 0);
                v.put("desktop", t.desktop ? 1 : 0);
                v.put("sort_order", i);
                v.put("updated_at", now);
                db.insert("tabs", null, v);
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    public synchronized List<SavedTab> loadTabs() {
        List<SavedTab> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(
            "tabs", new String[]{"url", "title", "pinned", "desktop"},
            null, null, null, null, "sort_order ASC")) {
            while (c.moveToNext()) {
                out.add(new SavedTab(c.getString(0), c.getString(1), c.getInt(2) == 1, c.getInt(3) == 1));
            }
        }
        return out;
    }

    // ---- History ----

    public static final class HistoryEntry {
        public final long id, visitedAt;
        public final String url, title;
        public final int visits;
        public HistoryEntry(long id, String url, String title, long visitedAt, int visits) {
            this.id = id;
            this.url = url;
            this.title = title;
            this.visitedAt = visitedAt;
            this.visits = visits;
        }
    }

    public boolean recordVisitIfAllowed(String url, String title) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> recordVisit(url, title)
        );
    }

    public synchronized void recordVisit(String url, String title) {
        if (url == null || url.isEmpty() || !url.startsWith("https://")) return;
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        String safeTitle = title == null ? "" : title.trim();
        try (Cursor c = db.query("history", new String[]{"visit_count", "title"},
            "url=?", new String[]{url}, null, null, null)) {
            if (c.moveToFirst()) {
                ContentValues v = new ContentValues();
                v.put("visited_at", now);
                v.put("visit_count", c.getInt(0) + 1);
                if (!safeTitle.isEmpty()) v.put("title", safeTitle);
                db.update("history", v, "url=?", new String[]{url});
                return;
            }
        }
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", safeTitle);
        v.put("visited_at", now);
        v.put("visit_count", 1);
        db.insertWithOnConflict("history", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<HistoryEntry> searchHistory(String query, int limit) {
        List<HistoryEntry> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        String sel = q.isEmpty() ? null : "(url LIKE ? OR title LIKE ?)";
        String[] args = q.isEmpty() ? null : new String[]{"%" + q + "%", "%" + q + "%"};
        try (Cursor c = getReadableDatabase().query("history",
            new String[]{"id", "url", "title", "visited_at", "visit_count"},
            sel, args, null, null, "visited_at DESC", String.valueOf(limit))) {
            while (c.moveToNext()) {
                out.add(new HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4)));
            }
        }
        return out;
    }

    public synchronized void deleteHistory(long id) {
        getWritableDatabase().delete("history", "id=?", new String[]{String.valueOf(id)});
    }

    public synchronized int deleteHistorySince(long sinceEpochMs) {
        if (sinceEpochMs <= 0L) {
            int count = getWritableDatabase().delete("history", null, null);
            return count;
        }
        return getWritableDatabase().delete("history", "visited_at>=?",
            new String[]{String.valueOf(sinceEpochMs)});
    }

    public synchronized int pruneHistoryOlderThan(long cutoffEpochMs) {
        if (cutoffEpochMs <= 0L) return 0;
        return getWritableDatabase().delete("history", "visited_at<?",
            new String[]{String.valueOf(cutoffEpochMs)});
    }

    public synchronized void clearHistory() {
        getWritableDatabase().delete("history", null, null);
    }

    // ---- Bookmarks ----

    public static final class Bookmark {
        public final String url, title, folder;
        public final boolean favorite;
        public final int sortOrder;
        public final long createdAt;

        public Bookmark(String url, String title, String folder) {
            this(url, title, folder, false, 0, 0L);
        }

        public Bookmark(String url, String title, String folder, boolean favorite, int sortOrder, long createdAt) {
            this.url = url;
            this.title = title;
            this.folder = folder;
            this.favorite = favorite;
            this.sortOrder = sortOrder;
            this.createdAt = createdAt;
        }
    }

    public synchronized void saveBookmark(String url, String title, String folder) {
        saveBookmark(url, title, folder, false, 0);
    }

    public synchronized void saveBookmark(String url, String title, String folder, boolean favorite, int sortOrder) {
        if (!in.devos.browser.engine.BookmarkStore.isValidBookmarkUrl(url)) return;
        String safeTitle = in.devos.browser.engine.BookmarkStore.normalizeTitle(title, url);
        String safeFolder = in.devos.browser.engine.BookmarkStore.normalizeFolder(folder);
        ContentValues v = new ContentValues();
        v.put("url", url.trim());
        v.put("title", safeTitle);
        v.put("folder", safeFolder);
        v.put("favorite", favorite ? 1 : 0);
        v.put("sort_order", sortOrder);
        v.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized boolean updateBookmark(String oldUrl, String newUrl, String title, String folder, boolean favorite) {
        if (oldUrl == null || !in.devos.browser.engine.BookmarkStore.isValidBookmarkUrl(newUrl)) return false;
        String trimmedNew = newUrl.trim();
        String oldKey = in.devos.browser.engine.BookmarkStore.canonicalKey(oldUrl);
        String newKey = in.devos.browser.engine.BookmarkStore.canonicalKey(trimmedNew);
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            int existingOrder = 0;
            long existingCreated = System.currentTimeMillis();
            try (Cursor c = db.query("bookmarks", new String[]{"sort_order", "created_at"},
                    "url=?", new String[]{oldUrl}, null, null, null)) {
                if (c.moveToFirst()) {
                    existingOrder = c.getInt(0);
                    existingCreated = c.getLong(1);
                }
            }
            if (!oldKey.equals(newKey)) {
                try (Cursor dup = db.query("bookmarks", new String[]{"url"}, null, null, null, null, null)) {
                    while (dup.moveToNext()) {
                        String u = dup.getString(0);
                        if (!u.equals(oldUrl) && in.devos.browser.engine.BookmarkStore.canonicalKey(u).equals(newKey)) {
                            return false;
                        }
                    }
                }
            }
            ContentValues v = new ContentValues();
            v.put("url", trimmedNew);
            v.put("title", in.devos.browser.engine.BookmarkStore.normalizeTitle(title, trimmedNew));
            v.put("folder", in.devos.browser.engine.BookmarkStore.normalizeFolder(folder));
            v.put("favorite", favorite ? 1 : 0);
            v.put("sort_order", existingOrder);
            v.put("created_at", existingCreated);
            if (!oldUrl.equals(trimmedNew)) {
                db.delete("bookmarks", "url=?", new String[]{oldUrl});
                db.insertOrThrow("bookmarks", null, v);
            } else {
                int updated = db.update("bookmarks", v, "url=?", new String[]{oldUrl});
                if (updated == 0) db.insertOrThrow("bookmarks", null, v);
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public synchronized boolean hasCanonicalBookmark(String rawUrl) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return false;
        String trimmed = rawUrl.trim();
        if (isBookmarked(trimmed)) return true;
        String key = in.devos.browser.engine.BookmarkStore.canonicalKey(trimmed);
        if (key.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().query("bookmarks", new String[]{"url"}, null, null, null, null, null)) {
            while (c.moveToNext()) {
                if (in.devos.browser.engine.BookmarkStore.canonicalKey(c.getString(0)).equals(key)) return true;
            }
        }
        return false;
    }

    public synchronized int bulkRemoveBookmarks(Collection<String> urls) {
        if (urls == null || urls.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int removed = 0;
        db.beginTransaction();
        try {
            for (String u : urls) {
                if (u != null) removed += db.delete("bookmarks", "url=?", new String[]{u});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return removed;
    }

    public synchronized int renameBookmarkFolder(String oldFolder, String newFolder) {
        String from = in.devos.browser.engine.BookmarkStore.normalizeFolder(oldFolder);
        String to = in.devos.browser.engine.BookmarkStore.normalizeFolder(newFolder);
        if (from.isEmpty() || from.equals(to)) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int updated = 0;
        db.beginTransaction();
        try {
            ContentValues exact = new ContentValues();
            exact.put("folder", to);
            updated += db.update("bookmarks", exact, "folder=?", new String[]{from});
            String prefix = from + "/";
            String escapedPrefix = prefix.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            try (Cursor c = db.query("bookmarks", new String[]{"url", "folder"},
                    "folder LIKE ? ESCAPE '\\'", new String[]{escapedPrefix}, null, null, null)) {
                while (c.moveToNext()) {
                    String u = c.getString(0);
                    String child = c.getString(1);
                    String suffix = child.substring(prefix.length());
                    String next = to.isEmpty() ? suffix : (to + "/" + suffix);
                    ContentValues cv = new ContentValues();
                    cv.put("folder", in.devos.browser.engine.BookmarkStore.normalizeFolder(next));
                    updated += db.update("bookmarks", cv, "url=?", new String[]{u});
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return updated;
    }

    public synchronized void removeBookmark(String url) {
        getWritableDatabase().delete("bookmarks", "url=?", new String[]{url});
    }

    public synchronized boolean isBookmarked(String url) {
        try (Cursor c = getReadableDatabase().query("bookmarks", new String[]{"url"},
            "url=?", new String[]{url}, null, null, null)) {
            return c.moveToFirst();
        }
    }

    public synchronized Set<String> bookmarkUrls() {
        Set<String> out = new TreeSet<>();
        try (Cursor c = getReadableDatabase().query("bookmarks", new String[]{"url"},
            null, null, null, null, null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    public synchronized List<String> listBookmarkFolders() {
        TreeSet<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        try (Cursor c = getReadableDatabase().query(true, "bookmarks", new String[]{"folder"},
            "folder != ''", null, null, null, "folder COLLATE NOCASE ASC", null)) {
            while (c.moveToNext()) {
                String f = in.devos.browser.engine.BookmarkStore.normalizeFolder(c.getString(0));
                if (!f.isEmpty()) out.add(f);
            }
        }
        return new ArrayList<>(out);
    }

    public synchronized int importBookmarks(List<in.devos.browser.engine.BookmarkStore.Entry> entries) {
        if (entries == null || entries.isEmpty()) return 0;
        SQLiteDatabase db = getWritableDatabase();
        int inserted = 0;
        db.beginTransaction();
        try {
            Set<String> existing = new HashSet<>();
            try (Cursor c = db.query("bookmarks", new String[]{"url"}, null, null, null, null, null)) {
                while (c.moveToNext()) {
                    existing.add(in.devos.browser.engine.BookmarkStore.canonicalKey(c.getString(0)));
                }
            }
            for (in.devos.browser.engine.BookmarkStore.Entry e : entries) {
                if (e == null || !in.devos.browser.engine.BookmarkStore.isValidBookmarkUrl(e.url)) continue;
                String key = in.devos.browser.engine.BookmarkStore.canonicalKey(e.url);
                if (!existing.add(key)) continue;
                ContentValues v = new ContentValues();
                v.put("url", e.url.trim());
                v.put("title", e.title);
                v.put("folder", e.folder);
                v.put("favorite", e.favorite ? 1 : 0);
                v.put("sort_order", e.sortOrder);
                v.put("created_at", e.createdAt > 0L ? e.createdAt : System.currentTimeMillis());
                if (db.insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                    inserted++;
                }
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return inserted;
    }

    public synchronized List<Bookmark> listBookmarks(String folder) {
        List<Bookmark> out = new ArrayList<>();
        String sel = (folder == null || folder.isEmpty()) ? null : "folder=?";
        String[] args = (folder == null || folder.isEmpty()) ? null : new String[]{folder};
        try (Cursor c = getReadableDatabase().query("bookmarks",
            new String[]{"url", "title", "folder", "favorite", "sort_order", "created_at"},
            sel, args, null, null, "favorite DESC, sort_order ASC, title COLLATE NOCASE ASC")) {
            while (c.moveToNext()) {
                out.add(new Bookmark(c.getString(0), c.getString(1), c.getString(2),
                    c.getInt(3) == 1, c.getInt(4), c.getLong(5)));
            }
        }
        return out;
    }

    public synchronized List<in.devos.browser.engine.BookmarkStore.Entry> listBookmarkEntries() {
        List<in.devos.browser.engine.BookmarkStore.Entry> out = new ArrayList<>();
        for (Bookmark b : listBookmarks(null)) {
            out.add(new in.devos.browser.engine.BookmarkStore.Entry(
                b.url, b.title, b.folder, b.favorite, b.sortOrder, b.createdAt));
        }
        return out;
    }

    // ---- Knowledge Library (SQLite FTS4) ----

    public static final class KnowledgeItem {
        public final long id, updatedAt;
        public final String kind, title, url, body, tags;
        public KnowledgeItem(long id, String kind, String title, String url, String body, String tags, long updatedAt) {
            this.id = id;
            this.kind = kind;
            this.title = title;
            this.url = url;
            this.body = body;
            this.tags = tags;
            this.updatedAt = updatedAt;
        }
    }

    public long addKnowledgeIfAllowed(String kind, String title, String url, String body, String tags) {
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            this::isHistoryAllowed,
            -1L,
            () -> addKnowledge(kind, title, url, body, tags)
        );
    }

    public synchronized long addKnowledge(String kind, String title, String url, String body, String tags) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("kind", kind == null ? "note" : kind);
        v.put("title", title == null || title.trim().isEmpty() ? "Untitled" : title.trim());
        v.put("url", url == null ? "" : url.trim());
        v.put("body", body == null ? "" : body);
        v.put("tags", tags == null ? "" : tags.trim());
        v.put("created_at", now);
        v.put("updated_at", now);
        long id = db.insert("knowledge", null, v);
        if (id > 0) {
            ContentValues fts = new ContentValues();
            fts.put("doc_id", id);
            fts.put("title", v.getAsString("title"));
            fts.put("body", v.getAsString("body"));
            fts.put("tags", v.getAsString("tags"));
            fts.put("url", v.getAsString("url"));
            db.insert("knowledge_fts", null, fts);
        }
        return id;
    }

    public synchronized void deleteKnowledge(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("knowledge", "id=?", new String[]{String.valueOf(id)});
        db.delete("knowledge_fts", "doc_id=?", new String[]{String.valueOf(id)});
    }

    public synchronized List<KnowledgeItem> searchKnowledge(String query, int limit) {
        List<KnowledgeItem> out = new ArrayList<>();
        String q = query == null ? "" : query.trim();
        SQLiteDatabase db = getReadableDatabase();
        if (q.isEmpty()) {
            try (Cursor c = db.query("knowledge",
                new String[]{"id", "kind", "title", "url", "body", "tags", "updated_at"},
                null, null, null, null, "updated_at DESC", String.valueOf(limit))) {
                while (c.moveToNext()) out.add(readKnowledge(c));
            }
            return out;
        }
        // Safe FTS4 query tokenizing alphanumeric words with prefix match
        String[] tokens = q.replaceAll("[^\\p{L}\\p{N}\\s]", " ").trim().split("\\s+");
        StringBuilder match = new StringBuilder();
        for (String tok : tokens) {
            if (tok.isEmpty()) continue;
            if (match.length() > 0) match.append(" ");
            match.append(tok).append('*');
        }
        if (match.length() == 0) return out;
        try (Cursor c = db.rawQuery(
            "SELECT k.id, k.kind, k.title, k.url, k.body, k.tags, k.updated_at " +
            "FROM knowledge_fts f JOIN knowledge k ON k.id = f.doc_id " +
            "WHERE knowledge_fts MATCH ? ORDER BY k.updated_at DESC LIMIT ?",
            new String[]{match.toString(), String.valueOf(limit)})) {
            while (c.moveToNext()) out.add(readKnowledge(c));
        } catch (Exception fallback) {
            try (Cursor c = db.query("knowledge",
                new String[]{"id", "kind", "title", "url", "body", "tags", "updated_at"},
                "title LIKE ? OR body LIKE ? OR tags LIKE ?",
                new String[]{"%" + q + "%", "%" + q + "%", "%" + q + "%"},
                null, null, "updated_at DESC", String.valueOf(limit))) {
                while (c.moveToNext()) out.add(readKnowledge(c));
            }
        }
        return out;
    }

    private static KnowledgeItem readKnowledge(Cursor c) {
        return new KnowledgeItem(c.getLong(0), c.getString(1), c.getString(2),
            c.getString(3), c.getString(4), c.getString(5), c.getLong(6));
    }

    // ---- Per-site settings ----

    public synchronized boolean isAdsAllowed(String host) {
        if (host == null || host.isEmpty()) return false;
        try (Cursor c = getReadableDatabase().query("site_settings", new String[]{"allow_ads"},
            "host=?", new String[]{host}, null, null, null)) {
            return c.moveToFirst() && c.getInt(0) == 1;
        }
    }

    public synchronized int getJsOverride(String host) {
        if (host == null || host.isEmpty()) return -1;
        try (Cursor c = getReadableDatabase().query("site_settings", new String[]{"js_override"},
            "host=?", new String[]{host}, null, null, null)) {
            return c.moveToFirst() ? c.getInt(0) : -1;
        }
    }

    public synchronized void setSiteSettings(String host, boolean allowAds, int jsOverride, boolean desktopMode) {
        if (host == null || host.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("host", host);
        v.put("allow_ads", allowAds ? 1 : 0);
        v.put("js_override", jsOverride);
        v.put("desktop_mode", desktopMode ? 1 : 0);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("site_settings", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    // ---- Agent Tasks & Audit Log ----

    public long createAgentTaskIfAllowed(String goal, String mode) {
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            this::isHistoryAllowed,
            -1L,
            () -> createAgentTask(goal, mode)
        );
    }

    public synchronized long createAgentTask(String goal, String mode) {
        long now = System.currentTimeMillis();
        ContentValues v = new ContentValues();
        v.put("goal", goal);
        v.put("mode", mode);
        v.put("status", "running");
        v.put("report", "");
        v.put("created_at", now);
        v.put("updated_at", now);
        return getWritableDatabase().insert("agent_tasks", null, v);
    }

    public boolean updateAgentTaskIfAllowed(long id, String status, String report) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> updateAgentTask(id, status, report)
        );
    }

    public synchronized void updateAgentTask(long id, String status, String report) {
        ContentValues v = new ContentValues();
        v.put("status", status);
        if (report != null) v.put("report", report);
        v.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().update("agent_tasks", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static final class AgentTaskItem {
        public final long id, updatedAt;
        public final String goal, mode, status, report;
        public AgentTaskItem(long id, String goal, String mode, String status, String report, long updatedAt) {
            this.id = id;
            this.goal = goal == null ? "" : goal;
            this.mode = mode == null ? "" : mode;
            this.status = status == null ? "" : status;
            this.report = report == null ? "" : report;
            this.updatedAt = updatedAt;
        }
    }

    public synchronized List<AgentTaskItem> listRecentAgentTasks(int limit) {
        List<AgentTaskItem> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("agent_tasks",
            new String[]{"id", "goal", "mode", "status", "report", "updated_at"},
            null, null, null, null, "updated_at DESC", String.valueOf(Math.max(1, limit)))) {
            while (c.moveToNext()) {
                out.add(new AgentTaskItem(c.getLong(0), c.getString(1), c.getString(2),
                    c.getString(3), c.getString(4), c.getLong(5)));
            }
        }
        return out;
    }

    public boolean logAuditIfAllowed(long taskId, String tool, String risk, String decision, String detail) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> logAudit(taskId, tool, risk, decision, detail)
        );
    }

    public synchronized void logAudit(long taskId, String tool, String risk, String decision, String detail) {
        ContentValues v = new ContentValues();
        v.put("task_id", taskId);
        v.put("tool_name", tool);
        v.put("risk_level", risk);
        v.put("decision", decision);
        v.put("detail", detail == null ? "" : detail.substring(0, Math.min(500, detail.length())));
        v.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insert("agent_audit", null, v);
    }

    // ---- Persistent Agent Inbox & Pending Approvals ----

    public boolean upsertInboxItemIfAllowed(in.devos.browser.agent.AgentInbox.Item item) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> upsertInboxItem(item)
        );
    }

    public synchronized void upsertInboxItem(in.devos.browser.agent.AgentInbox.Item item) {
        if (item == null || item.id == null) return;
        ContentValues v = new ContentValues();
        v.put("id", item.id);
        v.put("category", item.category == null ? "AUTOMATION" : item.category.name());
        v.put("title", item.title);
        v.put("body", item.body);
        v.put("source_url", item.sourceUrl);
        v.put("timestamp_ms", item.timestampMs);
        v.put("is_read", item.read ? 1 : 0);
        v.put("is_archived", item.archived ? 1 : 0);
        getWritableDatabase().insertWithOnConflict("agent_inbox", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<in.devos.browser.agent.AgentInbox.Item> loadInboxItems(int limit) {
        List<in.devos.browser.agent.AgentInbox.Item> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(
            "agent_inbox",
            new String[]{"id", "category", "title", "body", "source_url", "timestamp_ms", "is_read", "is_archived"},
            null, null, null, null, "timestamp_ms DESC", String.valueOf(Math.max(1, limit)))) {
            while (c.moveToNext()) {
                in.devos.browser.agent.AgentInbox.Category cat;
                try {
                    cat = in.devos.browser.agent.AgentInbox.Category.valueOf(c.getString(1));
                } catch (Exception ignored) {
                    cat = in.devos.browser.agent.AgentInbox.Category.AUTOMATION;
                }
                out.add(new in.devos.browser.agent.AgentInbox.Item(
                    c.getString(0), cat, c.getString(2), c.getString(3), c.getString(4),
                    c.getLong(5), c.getInt(6) == 1, c.getInt(7) == 1));
            }
        }
        return out;
    }

    public synchronized void clearInboxItems() {
        getWritableDatabase().delete("agent_inbox", null, null);
    }

    public static final class PendingApprovalRecord {
        public final String id, sourceName, toolName, argsJson, destinationHost, pageUrl, observationId, reason, status;
        public final String workflowId, stepId, varsJson;
        public final String executionPhase, outcomeNote, attemptToken;
        public final int resumeIndex;
        public final long createdAt, expiresAt, updatedAt;

        public PendingApprovalRecord(String id, String sourceName, String toolName, String argsJson,
                                     String destinationHost, String pageUrl, String observationId,
                                     String reason, String status, long createdAt) {
            this(id, sourceName, toolName, argsJson, destinationHost, pageUrl, observationId,
                reason, status, createdAt, "", "", 0, "{}", createdAt + 86_400_000L,
                "idle", "", createdAt, "");
        }

        public PendingApprovalRecord(String id, String sourceName, String toolName, String argsJson,
                                     String destinationHost, String pageUrl, String observationId,
                                     String reason, String status, long createdAt,
                                     String workflowId, String stepId, int resumeIndex,
                                     String varsJson, long expiresAt) {
            this(id, sourceName, toolName, argsJson, destinationHost, pageUrl, observationId,
                reason, status, createdAt, workflowId, stepId, resumeIndex, varsJson, expiresAt,
                "idle", "", createdAt, "");
        }

        public PendingApprovalRecord(String id, String sourceName, String toolName, String argsJson,
                                     String destinationHost, String pageUrl, String observationId,
                                     String reason, String status, long createdAt,
                                     String workflowId, String stepId, int resumeIndex,
                                     String varsJson, long expiresAt,
                                     String executionPhase, String outcomeNote, long updatedAt, String attemptToken) {
            this.id = id;
            this.sourceName = sourceName;
            this.toolName = toolName;
            this.argsJson = argsJson;
            this.destinationHost = destinationHost;
            this.pageUrl = pageUrl;
            this.observationId = observationId;
            this.reason = reason;
            this.status = status;
            this.createdAt = createdAt;
            this.workflowId = workflowId == null ? "" : workflowId;
            this.stepId = stepId == null ? "" : stepId;
            this.resumeIndex = resumeIndex;
            this.varsJson = varsJson == null ? "{}" : varsJson;
            this.expiresAt = expiresAt;
            this.executionPhase = executionPhase == null || executionPhase.isEmpty() ? "idle" : executionPhase;
            this.outcomeNote = outcomeNote == null ? "" : outcomeNote;
            this.updatedAt = updatedAt;
            this.attemptToken = attemptToken == null ? "" : attemptToken;
        }
    }

    public boolean savePendingApprovalIfAllowed(PendingApprovalRecord rec) {
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            this::isHistoryAllowed,
            () -> savePendingApproval(rec)
        );
    }

    public synchronized void savePendingApproval(PendingApprovalRecord rec) {
        if (rec == null || rec.id == null) return;
        ContentValues v = new ContentValues();
        v.put("id", rec.id);
        v.put("source_name", rec.sourceName);
        v.put("tool_name", rec.toolName);
        v.put("args_json", rec.argsJson);
        v.put("destination_host", rec.destinationHost);
        v.put("page_url", rec.pageUrl);
        v.put("observation_id", rec.observationId);
        v.put("reason", rec.reason);
        v.put("status", rec.status);
        v.put("created_at", rec.createdAt);
        v.put("workflow_id", rec.workflowId);
        v.put("step_id", rec.stepId);
        v.put("resume_index", rec.resumeIndex);
        v.put("vars_json", rec.varsJson);
        v.put("expires_at", rec.expiresAt);
        v.put("execution_phase", rec.executionPhase);
        v.put("outcome_note", rec.outcomeNote);
        v.put("updated_at", rec.updatedAt > 0 ? rec.updatedAt : rec.createdAt);
        v.put("attempt_token", rec.attemptToken);
        getWritableDatabase().insertWithOnConflict("pending_approvals", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public synchronized List<PendingApprovalRecord> listPendingApprovals() {
        return listApprovalsByStatus("pending");
    }

    public synchronized List<PendingApprovalRecord> listRunningApprovals() {
        return listApprovalsByStatus("running");
    }

    public synchronized List<PendingApprovalRecord> listAllApprovals(int limit) {
        List<PendingApprovalRecord> out = listApprovalsByStatus(null);
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    private List<PendingApprovalRecord> listApprovalsByStatus(String statusFilter) {
        List<PendingApprovalRecord> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query(
            "pending_approvals",
            new String[]{"id", "source_name", "tool_name", "args_json", "destination_host",
                "page_url", "observation_id", "reason", "status", "created_at",
                "workflow_id", "step_id", "resume_index", "vars_json", "expires_at",
                "execution_phase", "outcome_note", "updated_at", "attempt_token"},
            statusFilter == null ? null : "status=?",
            statusFilter == null ? null : new String[]{statusFilter},
            null, null, "created_at DESC")) {
            while (c.moveToNext()) {
                out.add(new PendingApprovalRecord(
                    c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                    c.getString(4), c.getString(5), c.getString(6), c.getString(7),
                    c.getString(8), c.getLong(9), c.getString(10), c.getString(11),
                    c.getInt(12), c.getString(13), c.getLong(14),
                    c.getString(15), c.getString(16), c.getLong(17), c.getString(18)));
            }
        }
        return out;
    }

    /** Atomically claims a pending approval once so duplicate clicks cannot run side effects twice. */
    public synchronized boolean claimPendingApproval(String id, String nextStatus) {
        return claimPendingApproval(id, nextStatus, "claimed", "", System.currentTimeMillis());
    }

    public synchronized boolean claimPendingApproval(String id, String nextStatus, String phase,
                                                     String attemptToken, long nowMs) {
        if (id == null || id.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("status", nextStatus);
        v.put("execution_phase", phase == null ? "claimed" : phase);
        v.put("attempt_token", attemptToken == null ? "" : attemptToken);
        v.put("updated_at", nowMs);
        int rows = getWritableDatabase().update("pending_approvals", v, "id=? AND status='pending'", new String[]{id});
        return rows == 1;
    }

    public boolean updatePendingApprovalPhaseIfAllowed(String id, String attemptToken, String phase,
                                                       String outcomeNote, long nowMs) {
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            this::isHistoryAllowed,
            false,
            () -> updatePendingApprovalPhase(id, attemptToken, phase, outcomeNote, nowMs)
        );
    }

    /** Returns true ONLY if the row was running with the matching attempt token and updated (rows == 1). */
    public synchronized boolean updatePendingApprovalPhase(String id, String attemptToken, String phase,
                                                           String outcomeNote, long nowMs) {
        if (id == null || id.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("execution_phase", phase == null ? "executing" : phase);
        if (outcomeNote != null) v.put("outcome_note", outcomeNote);
        v.put("updated_at", nowMs);
        int rows = getWritableDatabase().update(
            "pending_approvals", v,
            "id=? AND status='running' AND attempt_token=?",
            new String[]{id, attemptToken == null ? "" : attemptToken});
        return rows == 1;
    }

    public synchronized void updatePendingApprovalStatus(String id, String status) {
        finalizePendingApproval(id, status, null, System.currentTimeMillis());
    }

    public synchronized boolean finalizePendingApproval(String id, String status, String outcomeNote, long nowMs) {
        if (id == null || id.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("status", status);
        v.put("execution_phase", "finalized");
        if (outcomeNote != null) v.put("outcome_note", outcomeNote);
        v.put("updated_at", nowMs);
        int rows = getWritableDatabase().update("pending_approvals", v, "id=?", new String[]{id});
        return rows == 1;
    }

    /** Atomically finalizes a running attempt only if attempt_token still matches (never overwrites recovery or newer attempt). */
    public synchronized boolean finalizeAttempt(String id, String attemptToken, String status,
                                                String outcomeNote, long nowMs) {
        return finalizeAttemptAndSaveNext(id, attemptToken, status, outcomeNote, nowMs, null);
    }

    public boolean finalizeAttemptAndSaveNextIfAllowed(String id, String attemptToken, String status,
                                                       String outcomeNote, long nowMs,
                                                       PendingApprovalRecord nextApproval) {
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            this::isHistoryAllowed,
            false,
            () -> finalizeAttemptAndSaveNext(id, attemptToken, status, outcomeNote, nowMs, nextApproval)
        );
    }

    /**
     * Crash-safe atomic transition: finalizes the consumed running approval (guarded by
     * {@code status='running' AND attempt_token=?}) AND inserts {@code nextApproval} (if non-null)
     * in a single SQLite transaction. Process death before commit leaves the running row recoverable;
     * process death after commit preserves both the finalized row and the next pending checkpoint.
     */
    public synchronized boolean finalizeAttemptAndSaveNext(String id, String attemptToken, String status,
                                                           String outcomeNote, long nowMs,
                                                           PendingApprovalRecord nextApproval) {
        if (id == null || id.isEmpty()) return false;
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("status", status);
            v.put("execution_phase", "finalized");
            if (outcomeNote != null) v.put("outcome_note", outcomeNote);
            v.put("updated_at", nowMs);
            int rows = db.update(
                "pending_approvals", v,
                "id=? AND status='running' AND attempt_token=?",
                new String[]{id, attemptToken == null ? "" : attemptToken});
            if (rows != 1) {
                return false;
            }
            if (nextApproval != null && nextApproval.id != null && !nextApproval.id.isEmpty()) {
                ContentValues nv = new ContentValues();
                nv.put("id", nextApproval.id);
                nv.put("source_name", nextApproval.sourceName);
                nv.put("tool_name", nextApproval.toolName);
                nv.put("args_json", nextApproval.argsJson);
                nv.put("destination_host", nextApproval.destinationHost);
                nv.put("page_url", nextApproval.pageUrl);
                nv.put("observation_id", nextApproval.observationId);
                nv.put("reason", nextApproval.reason);
                nv.put("status", nextApproval.status);
                nv.put("created_at", nextApproval.createdAt);
                nv.put("workflow_id", nextApproval.workflowId);
                nv.put("step_id", nextApproval.stepId);
                nv.put("resume_index", nextApproval.resumeIndex);
                nv.put("vars_json", nextApproval.varsJson);
                nv.put("expires_at", nextApproval.expiresAt);
                nv.put("execution_phase", nextApproval.executionPhase);
                nv.put("outcome_note", nextApproval.outcomeNote);
                nv.put("updated_at", nextApproval.updatedAt > 0 ? nextApproval.updatedAt : nowMs);
                nv.put("attempt_token", nextApproval.attemptToken);
                long ins = db.insertWithOnConflict("pending_approvals", null, nv, SQLiteDatabase.CONFLICT_REPLACE);
                if (ins == -1L) {
                    return false;
                }
            }
            db.setTransactionSuccessful();
            return true;
        } finally {
            db.endTransaction();
        }
    }

    public boolean recoverApprovalRowIfAllowed(String id, String expectedAttemptToken,
                                               String nextStatus, String nextPhase,
                                               String outcomeNote, long nowMs) {
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            this::isHistoryAllowed,
            false,
            () -> recoverApprovalRow(id, expectedAttemptToken, nextStatus, nextPhase, outcomeNote, nowMs)
        );
    }

    /** Atomically transitions an orphaned running row to its recovered state only if attempt_token still matches. */
    public synchronized boolean recoverApprovalRow(String id, String expectedAttemptToken,
                                                   String nextStatus, String nextPhase,
                                                   String outcomeNote, long nowMs) {
        if (id == null || id.isEmpty()) return false;
        ContentValues v = new ContentValues();
        v.put("status", nextStatus);
        v.put("execution_phase", nextPhase == null ? "finalized" : nextPhase);
        v.put("outcome_note", outcomeNote == null ? "" : outcomeNote);
        v.put("updated_at", nowMs);
        int rows = getWritableDatabase().update(
            "pending_approvals", v,
            "id=? AND status='running' AND attempt_token=?",
            new String[]{id, expectedAttemptToken == null ? "" : expectedAttemptToken});
        return rows == 1;
    }

    public synchronized void clearPendingApprovals() {
        getWritableDatabase().delete("pending_approvals", null, null);
    }

    public synchronized void clearAllBrowsingData() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("history", null, null);
            db.delete("tabs", null, null);
            db.delete("agent_tasks", null, null);
            db.delete("agent_audit", null, null);
            db.delete("agent_inbox", null, null);
            db.delete("pending_approvals", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
