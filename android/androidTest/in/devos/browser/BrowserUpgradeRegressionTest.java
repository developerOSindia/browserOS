package in.devos.browser;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.engine.BookmarkStore;
import in.devos.browser.privacy.SitePermissionPolicy;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.ui.FeatureRegistry;
import java.util.*;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Instrumentation regression tests for P0/P1 browser upgrades:
 * - DevOsDb v4 -> v5 bookmark migration preserving existing rows
 * - Nested bookmark folder rename, bulk delete, duplicate-safe import
 * - History time-range deletion and auto-expiration pruning
 * - SitePermissionPolicy persistence & private-mode isolation
 * - FeatureRegistry terminology & honesty checks
 */
@RunWith(AndroidJUnit4.class)
public final class BrowserUpgradeRegressionTest {

    @Test
    public void devOsDbV4ToV5MigrationPreservesBookmarksAndSupportsNewOps() {
        Context ctx = ApplicationProvider.getApplicationContext();
        String dbName = "devos.db";
        String legacyUrl = "https://legacy-migrate-test.example.org/page";
        DevOsDb db = DevOsDb.get(ctx);

        // Verify v4->v5 upgrade SQLite path on a real isolated DB file
        String testDbPath = ctx.getDatabasePath("v4_migration_probe.db").getAbsolutePath();
        ctx.getDatabasePath("v4_migration_probe.db").delete();
        SQLiteDatabase v4 = SQLiteDatabase.openOrCreateDatabase(testDbPath, null);
        try {
            v4.execSQL("CREATE TABLE bookmarks (url TEXT PRIMARY KEY, title TEXT NOT NULL DEFAULT '', folder TEXT NOT NULL DEFAULT '', created_at INTEGER NOT NULL)");
            ContentValues cv = new ContentValues();
            cv.put("url", legacyUrl);
            cv.put("title", "Legacy Bookmark");
            cv.put("folder", "Saved");
            cv.put("created_at", 1700000000000L);
            v4.insert("bookmarks", null, cv);
            v4.setVersion(4);
            // Exercise the real DevOsDb v5 migration method (and verify idempotency)
            DevOsDb.migrateV5Bookmarks(v4);
            DevOsDb.migrateV5Bookmarks(v4);
            v4.setVersion(5);
            try (android.database.Cursor c = v4.query("bookmarks", new String[]{"url", "title", "folder", "favorite", "sort_order"}, null, null, null, null, null)) {
                Assert.assertTrue("legacy row preserved", c.moveToFirst());
                Assert.assertEquals(legacyUrl, c.getString(0));
                Assert.assertEquals("Legacy Bookmark", c.getString(1));
                Assert.assertEquals("Saved", c.getString(2));
                Assert.assertEquals(0, c.getInt(3));
                Assert.assertEquals(0, c.getInt(4));
            }
        } finally {
            v4.close();
            ctx.getDatabasePath("v4_migration_probe.db").delete();
        }

        // Exercise live DevOsDb v5 bookmark CRUD, canonical dedup, update preservation, wildcard-safe folder rename & bulk delete
        String u1 = "https://btest-one.example.org/a";
        String u2 = "https://btest-two.example.org/b";
        String u3 = "https://btest-three.example.org/c";
        String u4 = "https://btest-four.example.org/d";
        db.bulkRemoveBookmarks(Arrays.asList(u1, u2, u3, u4));
        try {
            db.saveBookmark(u1, "One", "Alpha/Sub", true, 7);
            db.saveBookmark(u2, "Two", "Alpha", false, 2);
            db.saveBookmark(u3, "Pct", "50%/Sub", false, 3);
            db.saveBookmark(u4, "OtherPct", "500/Sub", false, 4);
            Assert.assertTrue(db.isBookmarked(u1));
            Assert.assertTrue("canonical lookup ignores host case", db.hasCanonicalBookmark("https://BTEST-ONE.EXAMPLE.ORG/a"));
            int imported = db.importBookmarks(Arrays.asList(
                new BookmarkStore.Entry(u1, "Dup", "Other", false, 0, 1L),
                new BookmarkStore.Entry("javascript:alert(1)", "Bad", "", false, 0, 1L)
            ));
            Assert.assertEquals("duplicate & javascript URL skipped", 0, imported);

            Assert.assertFalse("collision rejected when editing URL to existing bookmark",
                db.updateBookmark(u2, u1, "Overwrite", "Alpha", false));
            Assert.assertTrue("in-place edit succeeds", db.updateBookmark(u1, u1, "One Edited", "Alpha/Sub", true));
            for (DevOsDb.Bookmark bm : db.listBookmarks("Alpha/Sub")) {
                if (u1.equals(bm.url)) {
                    Assert.assertEquals("One Edited", bm.title);
                    Assert.assertEquals("sort_order preserved across edit", 7, bm.sortOrder);
                }
            }

            db.renameBookmarkFolder("Alpha", "Beta");
            db.renameBookmarkFolder("50%", "Half");
            List<String> folders = db.listBookmarkFolders();
            Assert.assertTrue("renamed parent folder", folders.contains("Beta"));
            Assert.assertTrue("renamed nested child folder", folders.contains("Beta/Sub"));
            Assert.assertTrue("renamed wildcard folder", folders.contains("Half/Sub"));
            Assert.assertTrue("non-matching 500/Sub left untouched", folders.contains("500/Sub"));

            int removed = db.bulkRemoveBookmarks(Arrays.asList(u1, u2, u3, u4));
            Assert.assertEquals(4, removed);
            Assert.assertFalse(db.isBookmarked(u1));
            Assert.assertFalse(db.isBookmarked(u2));
        } finally {
            db.bulkRemoveBookmarks(Arrays.asList(u1, u2, u3, u4));
        }
        Assert.assertNotNull(ctx.getDatabasePath(dbName));
    }

    @Test
    public void historyTimeRangeDeleteAndPrune() {
        Context ctx = ApplicationProvider.getApplicationContext();
        DevOsDb db = DevOsDb.get(ctx);
        String oldUrl = "https://hist-old.example.org/";
        String newUrl = "https://hist-new.example.org/";
        SQLiteDatabase wdb = db.getWritableDatabase();
        long now = System.currentTimeMillis();
        try {
            ContentValues oldCv = new ContentValues();
            oldCv.put("url", oldUrl);
            oldCv.put("title", "Old");
            oldCv.put("visited_at", now - 10L * 86_400_000L);
            oldCv.put("visit_count", 1);
            wdb.insertWithOnConflict("history", null, oldCv, SQLiteDatabase.CONFLICT_REPLACE);

            ContentValues newCv = new ContentValues();
            newCv.put("url", newUrl);
            newCv.put("title", "New");
            newCv.put("visited_at", now - 60_000L);
            newCv.put("visit_count", 1);
            wdb.insertWithOnConflict("history", null, newCv, SQLiteDatabase.CONFLICT_REPLACE);

            int pruned = db.pruneHistoryOlderThan(now - 7L * 86_400_000L);
            Assert.assertTrue("old entry pruned", pruned >= 1);
            Assert.assertTrue("recent entry kept", db.searchHistory("hist-new.example.org", 10).size() == 1);

            int rangeDel = db.deleteHistorySince(now - 3_600_000L);
            Assert.assertTrue("recent entry deleted by time range", rangeDel >= 1);
            Assert.assertTrue(db.searchHistory("hist-new.example.org", 10).isEmpty());
        } finally {
            wdb.delete("history", "url IN (?,?)", new String[]{oldUrl, newUrl});
        }
    }

    @Test
    public void featureRegistryTerminologyAndWorkflowHonesty() {
        Set<String> seenIds = new HashSet<>();
        for (FeatureRegistry.Feature f : FeatureRegistry.FEATURES) {
            Assert.assertTrue("unique feature id: " + f.id, seenIds.add(f.id));
            Assert.assertFalse("EN name non-empty: " + f.id, f.nameEn.trim().isEmpty());
            Assert.assertFalse("HI name non-empty: " + f.id, f.nameHi.trim().isEmpty());
            Assert.assertFalse("EN desc non-empty: " + f.id, f.descEn.trim().isEmpty());
            Assert.assertFalse("HI desc non-empty: " + f.id, f.descHi.trim().isEmpty());
            Assert.assertFalse("No misleading 'Dark Web' wording in " + f.id,
                f.nameEn.toLowerCase(Locale.ROOT).contains("dark web")
                || f.descEn.toLowerCase(Locale.ROOT).contains("dark web"));
        }
        FeatureRegistry.Feature wf = FeatureRegistry.find("workflow_studio");
        Assert.assertNotNull(wf);
        Assert.assertTrue("workflow description mentions live execution",
            wf.descEn.toLowerCase(Locale.ROOT).contains("live"));
        Assert.assertFalse("workflow description no longer claims live runner pending",
            wf.descEn.toLowerCase(Locale.ROOT).contains("live runner pending"));

        FeatureRegistry.Feature dark = FeatureRegistry.find("page_dark");
        Assert.assertNotNull(dark);
        Assert.assertEquals("Dark Pages", dark.nameEn);
    }

    @Test
    public void sitePermissionPolicyRoundTripAndIsolation() {
        SitePermissionPolicy policy = new SitePermissionPolicy();
        policy.setDecision("https://meet.example.org", SitePermissionPolicy.PermissionType.CAMERA,
            SitePermissionPolicy.Decision.ALLOW, false);
        Assert.assertEquals(SitePermissionPolicy.Decision.ASK,
            policy.getDecision("https://meet.example.org", SitePermissionPolicy.PermissionType.CAMERA, true));
        Assert.assertFalse(policy.setDecision("https://priv.example.org", SitePermissionPolicy.PermissionType.MICROPHONE,
            SitePermissionPolicy.Decision.ALLOW, true));
        Assert.assertEquals(SitePermissionPolicy.Decision.ASK,
            policy.getDecision("https://priv.example.org", SitePermissionPolicy.PermissionType.MICROPHONE, false));
    }
}
