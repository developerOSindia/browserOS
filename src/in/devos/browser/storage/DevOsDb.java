package in.devos.browser.storage;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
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
    private static final int DB_VERSION = 1;
    private static DevOsDb instance;

    public static synchronized DevOsDb get(Context context) {
        if (instance == null) {
            instance = new DevOsDb(context.getApplicationContext());
        }
        return instance;
    }

    private DevOsDb(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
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
            "created_at INTEGER NOT NULL)");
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
    }

    @Override public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Forward-compatible migrations will be added here as schema evolves.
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

    public synchronized void clearHistory() {
        getWritableDatabase().delete("history", null, null);
    }

    // ---- Bookmarks ----

    public static final class Bookmark {
        public final String url, title, folder;
        public Bookmark(String url, String title, String folder) {
            this.url = url;
            this.title = title;
            this.folder = folder;
        }
    }

    public synchronized void saveBookmark(String url, String title, String folder) {
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title == null ? "" : title.trim());
        v.put("folder", folder == null ? "" : folder.trim());
        v.put("created_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict("bookmarks", null, v, SQLiteDatabase.CONFLICT_REPLACE);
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

    public synchronized List<Bookmark> listBookmarks(String folder) {
        List<Bookmark> out = new ArrayList<>();
        String sel = (folder == null || folder.isEmpty()) ? null : "folder=?";
        String[] args = (folder == null || folder.isEmpty()) ? null : new String[]{folder};
        try (Cursor c = getReadableDatabase().query("bookmarks",
            new String[]{"url", "title", "folder"}, sel, args, null, null, "title COLLATE NOCASE ASC")) {
            while (c.moveToNext()) {
                out.add(new Bookmark(c.getString(0), c.getString(1), c.getString(2)));
            }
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

    public synchronized void clearAllBrowsingData() {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete("history", null, null);
            db.delete("tabs", null, null);
            db.delete("agent_tasks", null, null);
            db.delete("agent_audit", null, null);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }
}
