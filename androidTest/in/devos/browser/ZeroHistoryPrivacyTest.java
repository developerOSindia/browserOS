package in.devos.browser;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.agent.AgentInbox;
import in.devos.browser.agent.AgentMode;
import in.devos.browser.agent.AgentStudio;
import in.devos.browser.agent.BotMemoryStore;
import in.devos.browser.agent.BotTeamPrefs;
import in.devos.browser.agent.CronBotScheduler;
import in.devos.browser.automation.WorkflowEngine;
import in.devos.browser.engine.PageWatchStore;
import in.devos.browser.privacy.ZeroHistoryCoordinator;
import in.devos.browser.storage.DevOsDb;
import in.devos.browser.storage.ZeroHistoryPolicy;
import in.devos.browser.ui.AgentInboxScreen;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * End-to-end Android integration tests for Zero History privacy enforcement:
 * - ZeroHistoryPolicy.setZeroHistory & wipeAllHistoryNow
 * - DevOsDb.*IfAllowed atomic privacy gates
 * - BotTeamPrefs bot notes/missions wiped while custom bot templates survive
 * - AgentInboxScreen persistence gating & clearing
 * - Bookmarks, saved knowledge, and site settings survive toggle + wipe
 * - Paused-writer vs toggle concurrency race on real SQLite & SharedPreferences
 * - Simulated process restart verification from on-disk SQLite & SharedPreferences
 */
@RunWith(AndroidJUnit4.class)
public class ZeroHistoryPrivacyTest {
    private static final String TEST_BOOKMARK_URL = "https://example.org/zh-bookmark";
    private static final String TEST_SITE_HOST = "zh-site.example.org";
    private static final String TEST_BOT_ID = "zhbot";

    private Context ctx;
    private DevOsDb db;
    private boolean prevZeroHistory;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        prevZeroHistory = ZeroHistoryPolicy.isZeroHistory(ctx);
        db = DevOsDb.get(ctx);
        ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        ZeroHistoryPolicy.wipeAllHistoryNow(ctx);
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
    }

    @After
    public void tearDown() {
        ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
        db.removeBookmark(TEST_BOOKMARK_URL);
        db.getWritableDatabase().delete("site_settings", "host=?", new String[]{TEST_SITE_HOST});
        db.getWritableDatabase().delete("knowledge", "title=?", new String[]{"Saved User Note"});
        db.getWritableDatabase().delete("knowledge_fts", "title=?", new String[]{"Saved User Note"});
        db.getWritableDatabase().delete("knowledge", "title=?", new String[]{"Auto Report Blocked"});
        db.getWritableDatabase().delete("knowledge_fts", "title=?", new String[]{"Auto Report Blocked"});
        BotTeamPrefs.INSTANCE.deleteCustomBot(ctx, false, TEST_BOT_ID);
        CronBotScheduler.clearAllWatches(ctx);
        ZeroHistoryPolicy.wipeAllHistoryNow(ctx);
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .edit().putBoolean("no_history_tracking", prevZeroHistory).commit();
    }

    @Test
    public void toggleWipesHistoryAndPreservesExplicitUserContentAcrossRestart() {
        // Seed explicitly saved user content (MUST survive wipe/toggle).
        db.saveBookmark(TEST_BOOKMARK_URL, "ZH Bookmark", "Docs");
        long savedNoteId = db.addKnowledge("note", "Saved User Note", TEST_BOOKMARK_URL, "keep me", "privacy");
        Assert.assertTrue(savedNoteId > 0);
        db.setSiteSettings(TEST_SITE_HOST, true, 1, true);
        AgentStudio.Profile customBot = new AgentStudio.Profile(
            TEST_BOT_ID, "ZH Test Bot", "Privacy test bot", "Z", "Verify templates survive",
            4, true, AgentMode.RESEARCH, Collections.singleton("example.org"), true, "read_page");
        Assert.assertNull(BotTeamPrefs.INSTANCE.saveCustomBot(ctx, false, customBot));

        // Seed history & agent state via *IfAllowed wrappers while Zero History is OFF.
        Assert.assertTrue(db.recordVisitIfAllowed("https://example.org/visited", "Visited"));
        Assert.assertTrue(db.replaceTabsIfAllowed(Collections.singletonList(
            new DevOsDb.SavedTab("https://example.org/tab", "Open Tab", false, false))));
        long taskId = db.createAgentTaskIfAllowed("Test goal", "RESEARCH");
        Assert.assertTrue(taskId > 0);
        Assert.assertTrue(db.updateAgentTaskIfAllowed(taskId, "done", "report"));
        Assert.assertTrue(db.logAuditIfAllowed(taskId, "read_page", "LOW", "ALLOW", "ok"));
        long now = System.currentTimeMillis();
        DevOsDb.PendingApprovalRecord approval = new DevOsDb.PendingApprovalRecord(
            "zh-app-1", "WF", "CREATE_NOTE", "n", "", "", "", "approval",
            "pending", now, "tpl.test", "s1", 0, "{}", now + 60_000L);
        Assert.assertTrue(db.savePendingApprovalIfAllowed(approval));
        Assert.assertTrue(db.claimPendingApproval(
            "zh-app-1", "running", WorkflowEngine.ApprovalRecovery.PHASE_CLAIMED, "tok-zh", now));
        Assert.assertTrue(db.updatePendingApprovalPhaseIfAllowed(
            "zh-app-1", "tok-zh", WorkflowEngine.ApprovalRecovery.PHASE_EXECUTING, "step1", now + 1));

        AgentInbox inbox = AgentInboxScreen.shared(ctx);
        inbox.add(AgentInbox.Category.REPORT, "Seeded report", "body", "https://example.org", now);
        Assert.assertFalse(db.loadInboxItems(20).isEmpty());
        Assert.assertFalse(inbox.list(null, "", true).isEmpty());

        Assert.assertNull(BotTeamPrefs.INSTANCE.addBotNote(ctx, false, TEST_BOT_ID, "Remember this"));
        BotTeamPrefs.INSTANCE.recordMission(ctx, false,
            new BotMemoryStore.Mission("m-zh-1", TEST_BOT_ID, "ZH Test Bot", "goal", "done", "", "ok", now));
        Assert.assertFalse(BotTeamPrefs.INSTANCE.loadMemoryStore(ctx, false).listNotes(TEST_BOT_ID).isEmpty());
        Assert.assertFalse(BotTeamPrefs.INSTANCE.loadMissions(ctx, false).isEmpty());

        ctx.getSharedPreferences("player_positions", Context.MODE_PRIVATE)
            .edit().putLong("https://example.org/video.mp4", 42_000L).commit();

        PageWatchStore.Watch watch = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
            "w-zh-policy", 1, "Policy Watch", "https://example.org/watch", 60,
            true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
        Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, watch.scheduleState);

        // Toggle Zero History ON atomically.
        ZeroHistoryPolicy.setZeroHistory(ctx, true);
        Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));

        // Verify all history/agent state wiped in memory & SQLite.
        Assert.assertTrue(db.searchHistory("", 50).isEmpty());
        Assert.assertTrue(db.loadTabs().isEmpty());
        Assert.assertTrue(db.listRecentAgentTasks(50).isEmpty());
        Assert.assertEquals(0, countRows("agent_audit"));
        Assert.assertTrue(db.loadInboxItems(50).isEmpty());
        Assert.assertTrue(db.listAllApprovals(50).isEmpty());
        Assert.assertTrue(inbox.list(null, "", true).isEmpty());
        Assert.assertTrue(BotTeamPrefs.INSTANCE.loadMemoryStore(ctx, false).listNotes(TEST_BOT_ID).isEmpty());
        Assert.assertTrue(BotTeamPrefs.INSTANCE.loadMissions(ctx, false).isEmpty());
        Assert.assertTrue(ctx.getSharedPreferences("player_positions", Context.MODE_PRIVATE).getAll().isEmpty());

        List<PageWatchStore.Watch> watches = CronBotScheduler.loadWatches(ctx);
        Assert.assertEquals(1, watches.size());
        Assert.assertEquals(PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY, watches.get(0).scheduleState);
        Assert.assertTrue(watches.get(0).configGeneration > watch.configGeneration);

        // Verify all *IfAllowed writes are strictly blocked while Zero History is ON.
        Assert.assertFalse(db.recordVisitIfAllowed("https://example.org/blocked", "Blocked"));
        Assert.assertFalse(db.replaceTabsIfAllowed(Collections.singletonList(
            new DevOsDb.SavedTab("https://example.org/blocked-tab", "Blocked", false, false))));
        Assert.assertEquals(-1L, db.createAgentTaskIfAllowed("Blocked goal", "RESEARCH"));
        Assert.assertFalse(db.updateAgentTaskIfAllowed(taskId, "blocked", "no"));
        Assert.assertFalse(db.logAuditIfAllowed(taskId, "read_page", "LOW", "ALLOW", "blocked"));
        Assert.assertEquals(-1L, db.addKnowledgeIfAllowed("report", "Auto Report Blocked", "", "body", "agent"));
        Assert.assertFalse(db.upsertInboxItemIfAllowed(
            new AgentInbox.Item("zh-blocked-item", AgentInbox.Category.REPORT, "Blocked", "body", "", now)));
        Assert.assertFalse(db.savePendingApprovalIfAllowed(approval));
        Assert.assertFalse(db.updatePendingApprovalPhaseIfAllowed(
            "zh-app-1", "tok-zh", WorkflowEngine.ApprovalRecovery.PHASE_STEP_COMPLETED, "blocked", now + 2));
        Assert.assertFalse(db.finalizeAttemptAndSaveNextIfAllowed(
            "zh-app-1", "tok-zh", "completed", "blocked", now + 3, approval));
        Assert.assertFalse(db.recoverApprovalRowIfAllowed(
            "zh-app-1", "tok-zh", "interrupted", WorkflowEngine.ApprovalRecovery.PHASE_FINALIZED, "blocked", now + 4));
        Assert.assertNotNull(BotTeamPrefs.INSTANCE.addBotNote(ctx, false, TEST_BOT_ID, "Blocked note"));
        BotTeamPrefs.INSTANCE.recordMission(ctx, false,
            new BotMemoryStore.Mission("m-zh-blocked", TEST_BOT_ID, "ZH Test Bot", "blocked", "done", "", "no", now));

        // Verify explicitly user-saved content survived.
        Assert.assertTrue(db.isBookmarked(TEST_BOOKMARK_URL));
        Assert.assertFalse(db.searchKnowledge("Saved User Note", 10).isEmpty());
        Assert.assertTrue(db.searchKnowledge("Auto Report Blocked", 10).isEmpty());
        Assert.assertTrue(db.isAdsAllowed(TEST_SITE_HOST));
        Assert.assertEquals(1, db.getJsOverride(TEST_SITE_HOST));
        Assert.assertNotNull(BotTeamPrefs.INSTANCE.loadStudio(ctx, false).get(TEST_BOT_ID));

        // Simulated process restart: verify persisted on-disk SQLite directly + pref state.
        String dbPath = ctx.getDatabasePath("devos.db").getAbsolutePath();
        try (SQLiteDatabase reopened = SQLiteDatabase.openDatabase(dbPath, null, SQLiteDatabase.OPEN_READONLY)) {
            Assert.assertEquals(0, countRows(reopened, "history"));
            Assert.assertEquals(0, countRows(reopened, "tabs"));
            Assert.assertEquals(0, countRows(reopened, "agent_tasks"));
            Assert.assertEquals(0, countRows(reopened, "agent_audit"));
            Assert.assertEquals(0, countRows(reopened, "agent_inbox"));
            Assert.assertEquals(0, countRows(reopened, "pending_approvals"));
            Assert.assertTrue(countRows(reopened, "bookmarks") >= 1);
        }
        Assert.assertTrue(ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", false));
    }

    @Test
    public void pausedWriterCannotPersistAcrossZeroHistoryToggle() throws Exception {
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicBoolean pauseOnce = new AtomicBoolean(true);

        ZeroHistoryCoordinator.SHARED.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
            @Override public void onBeforeAcquire() {
                if (pauseOnce.compareAndSet(true, false)) {
                    paused.countDown();
                    try {
                        resume.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
        });

        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            Future<Boolean> visitFuture = pool.submit(() ->
                db.recordVisitIfAllowed("https://example.org/race-visit", "Race Visit"));
            Assert.assertTrue(paused.await(5, TimeUnit.SECONDS));

            // Toggle Zero History ON while writer is paused right before acquiring the privacy lock.
            ZeroHistoryPolicy.setZeroHistory(ctx, true);
            resume.countDown();

            Assert.assertFalse("Paused writer must abort after Zero History turns ON",
                visitFuture.get(5, TimeUnit.SECONDS));
            Assert.assertTrue("SQLite history must stay empty", db.searchHistory("", 20).isEmpty());

            // Also verify concurrent inbox add + toggle completes cleanly with zero deadlock and zero SQLite rows.
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            ZeroHistoryPolicy.setZeroHistory(ctx, false);
            AgentInbox inbox = AgentInboxScreen.shared(ctx);
            Future<?> adder = pool.submit(() -> {
                for (int i = 0; i < 40; i++) {
                    inbox.add(AgentInbox.Category.AUTOMATION, "Race " + i, "body", "", System.currentTimeMillis());
                }
            });
            Future<?> toggler = pool.submit(() -> {
                for (int i = 0; i < 10; i++) {
                    ZeroHistoryPolicy.setZeroHistory(ctx, i % 2 == 0);
                }
                ZeroHistoryPolicy.setZeroHistory(ctx, true);
            });
            adder.get(10, TimeUnit.SECONDS);
            toggler.get(10, TimeUnit.SECONDS);
            Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));
            Assert.assertTrue("Inbox DB must be empty after final Zero History ON", db.loadInboxItems(50).isEmpty());
            Assert.assertTrue("Inbox memory must be empty after final Zero History ON", inbox.list(null, "", true).isEmpty());
        } finally {
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            pool.shutdownNow();
        }
    }

    @Test
    public void wipeAllHistoryNowClearsStateWithoutChangingToggle() {
        Assert.assertFalse(ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertTrue(db.recordVisitIfAllowed("https://example.org/wipe-now", "Wipe"));
        db.saveBookmark(TEST_BOOKMARK_URL, "Keep", "Docs");

        ZeroHistoryPolicy.wipeAllHistoryNow(ctx);

        Assert.assertFalse("wipeAllHistoryNow leaves toggle unchanged", ZeroHistoryPolicy.isZeroHistory(ctx));
        Assert.assertTrue(db.searchHistory("", 20).isEmpty());
        Assert.assertTrue(db.isBookmarked(TEST_BOOKMARK_URL));
    }

    @Test
    public void agentInboxManualWipeAndRapidToggleClosePersistenceRace() throws Exception {
        Assert.assertFalse(ZeroHistoryPolicy.isZeroHistory(ctx));
        AgentInbox inbox = AgentInboxScreen.shared(ctx);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // 1. Pause inbox.add() right before ZeroHistoryCoordinator.SHARED, run manual wipe
            //    leaving Zero History OFF, then resume -> neither memory nor SQLite retains it.
            CountDownLatch pausedAdd = new CountDownLatch(1);
            CountDownLatch resumeAdd = new CountDownLatch(1);
            AtomicBoolean pauseOnce = new AtomicBoolean(true);
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeAcquire() {
                    if (pauseOnce.compareAndSet(true, false)) {
                        pausedAdd.countDown();
                        try {
                            resumeAdd.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            });

            long now = System.currentTimeMillis();
            Future<AgentInbox.Item> addFuture = pool.submit(() ->
                inbox.add(AgentInbox.Category.REPORT, "Pre-Wipe Report", "stale", "https://example.org/pre", now));
            Assert.assertTrue(pausedAdd.await(5, TimeUnit.SECONDS));

            ZeroHistoryPolicy.wipeAllHistoryNow(ctx);
            Assert.assertFalse("Manual wipe leaves Zero History OFF", ZeroHistoryPolicy.isZeroHistory(ctx));
            resumeAdd.countDown();
            addFuture.get(5, TimeUnit.SECONDS);

            Assert.assertTrue("Memory must not contain pre-wipe item", inbox.list(null, "", true).isEmpty());
            Assert.assertTrue("SQLite must not contain pre-wipe item", db.loadInboxItems(50).isEmpty());
            assertOnDiskInboxCount(0);

            // 2. Post-wipe item persists cleanly on the already-held inbox reference and normal
            //    markRead/archive updates propagate to both memory and SQLite.
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            AgentInbox.Item post = inbox.add(
                AgentInbox.Category.REPORT, "Post-Wipe Report", "fresh", "https://example.org/post", now + 10);
            Assert.assertEquals(1, inbox.list(null, "", false).size());
            Assert.assertEquals(1, inbox.unreadCount());
            List<AgentInbox.Item> dbAfterPost = db.loadInboxItems(20);
            Assert.assertEquals(1, dbAfterPost.size());
            Assert.assertEquals(post.id, dbAfterPost.get(0).id);
            Assert.assertFalse(dbAfterPost.get(0).read);

            Assert.assertTrue(inbox.markRead(post.id));
            Assert.assertEquals(0, inbox.unreadCount());
            Assert.assertTrue(db.loadInboxItems(20).get(0).read);

            Assert.assertTrue(inbox.archive(post.id));
            Assert.assertTrue(inbox.list(null, "", false).isEmpty());
            Assert.assertEquals(1, inbox.list(null, "", true).size());
            Assert.assertTrue(db.loadInboxItems(20).get(0).archived);

            // 3. Paused markRead() and archive() across wipeAllHistoryNow() must not resurrect rows.
            for (boolean doArchive : new boolean[]{false, true}) {
                ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
                AgentInbox.Item seed = inbox.add(
                    AgentInbox.Category.AUTOMATION, "Seed " + doArchive, "body", "", now + 20);
                CountDownLatch pausedMut = new CountDownLatch(1);
                CountDownLatch resumeMut = new CountDownLatch(1);
                AtomicBoolean pauseMutOnce = new AtomicBoolean(true);
                ZeroHistoryCoordinator.SHARED.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                    @Override public void onBeforeAcquire() {
                        if (pauseMutOnce.compareAndSet(true, false)) {
                            pausedMut.countDown();
                            try {
                                resumeMut.await(5, TimeUnit.SECONDS);
                            } catch (InterruptedException e) {
                                Thread.currentThread().interrupt();
                            }
                        }
                    }
                });
                Future<Boolean> mutFuture = pool.submit(() ->
                    doArchive ? inbox.archive(seed.id) : inbox.markRead(seed.id));
                Assert.assertTrue(pausedMut.await(5, TimeUnit.SECONDS));

                ZeroHistoryPolicy.wipeAllHistoryNow(ctx);
                resumeMut.countDown();
                mutFuture.get(5, TimeUnit.SECONDS);

                Assert.assertTrue("Memory must remain empty after wipe during " + (doArchive ? "archive" : "markRead"),
                    inbox.list(null, "", true).isEmpty());
                Assert.assertTrue("SQLite must remain empty after wipe during " + (doArchive ? "archive" : "markRead"),
                    db.loadInboxItems(50).isEmpty());
            }

            // 4. Rapid Zero History ON -> OFF toggle while inbox.add() is paused before SHARED.
            CountDownLatch pausedToggle = new CountDownLatch(1);
            CountDownLatch resumeToggle = new CountDownLatch(1);
            AtomicBoolean pauseToggleOnce = new AtomicBoolean(true);
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(new ZeroHistoryCoordinator.BoundaryListener() {
                @Override public void onBeforeAcquire() {
                    if (pauseToggleOnce.compareAndSet(true, false)) {
                        pausedToggle.countDown();
                        try {
                            resumeToggle.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                }
            });
            Future<AgentInbox.Item> toggleAdd = pool.submit(() ->
                inbox.add(AgentInbox.Category.PRICE_ALERT, "Pre-Toggle Alert", "stale", "", now + 30));
            Assert.assertTrue(pausedToggle.await(5, TimeUnit.SECONDS));

            ZeroHistoryPolicy.setZeroHistory(ctx, true);
            ZeroHistoryPolicy.setZeroHistory(ctx, false);
            Assert.assertFalse(ZeroHistoryPolicy.isZeroHistory(ctx));
            resumeToggle.countDown();
            toggleAdd.get(5, TimeUnit.SECONDS);

            Assert.assertTrue("Memory empty after rapid ON->OFF toggle", inbox.list(null, "", true).isEmpty());
            Assert.assertTrue("SQLite empty after rapid ON->OFF toggle", db.loadInboxItems(50).isEmpty());
            assertOnDiskInboxCount(0);

            // 5. Re-fetching AgentInboxScreen.shared(ctx) after ON->OFF toggle persists new items cleanly.
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            AgentInbox reopenedInbox = AgentInboxScreen.shared(ctx);
            AgentInbox.Item afterToggle = reopenedInbox.add(
                AgentInbox.Category.BRIEFING, "After Toggle", "persisted", "https://example.org/after", now + 40);
            AgentInbox reloaded = new AgentInbox();
            reloaded.loadExisting(db.loadInboxItems(20));
            Assert.assertEquals(1, reloaded.list(null, "", true).size());
            Assert.assertEquals(afterToggle.id, reloaded.list(null, "", true).get(0).id);
        } finally {
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            pool.shutdownNow();
        }
    }

    private void assertOnDiskInboxCount(int expected) {
        String dbPath = ctx.getDatabasePath("devos.db").getAbsolutePath();
        try (SQLiteDatabase reopened = SQLiteDatabase.openDatabase(dbPath, null, SQLiteDatabase.OPEN_READONLY)) {
            Assert.assertEquals(expected, countRows(reopened, "agent_inbox"));
        }
    }

    private int countRows(String table) {
        return countRows(db.getReadableDatabase(), table);
    }

    private static int countRows(SQLiteDatabase database, String table) {
        try (Cursor c = database.rawQuery("SELECT COUNT(*) FROM " + table, null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }
}
