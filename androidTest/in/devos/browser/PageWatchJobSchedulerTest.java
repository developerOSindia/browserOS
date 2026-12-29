package in.devos.browser;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import in.devos.browser.agent.AgentLearningStore;
import in.devos.browser.agent.CronBotJobService;
import in.devos.browser.agent.CronBotScheduler;
import in.devos.browser.engine.PageWatchStore;
import in.devos.browser.privacy.ZeroHistoryCoordinator;
import in.devos.browser.storage.ZeroHistoryPolicy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * JobScheduler & SharedPreferences integration tests for CronBotScheduler race-safety,
 * isolated cancellation (never touching unrelated jobs), and Zero History enforcement.
 */
@RunWith(AndroidJUnit4.class)
public class PageWatchJobSchedulerTest {
    private static final int UNRELATED_JOB_ID = 99_123;
    private static final int ORPHAN_WATCH_JOB_ID = 45_999;
    private static final int RACE_CRON_JOB_ID = 43_005;
    private static final String WATCH_PREFS = "devos_page_watches_v1";
    private static final String KEY_WATCHES = "entries";
    private Context ctx;
    private boolean prevZeroHistory;

    @Before
    public void setUp() {
        ctx = ApplicationProvider.getApplicationContext();
        ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
        prevZeroHistory = ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true);
        CronBotScheduler.clearAllWatches(ctx);
    }

    @After
    public void tearDown() {
        ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
        CronBotScheduler.clearAllWatches(ctx);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        if (js != null) {
            js.cancel(UNRELATED_JOB_ID);
            js.cancel(ORPHAN_WATCH_JOB_ID);
            js.cancel(RACE_CRON_JOB_ID);
        }
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .edit().putBoolean("no_history_tracking", prevZeroHistory).commit();
    }

    @Test
    public void cancelWatchDoesNotCancelUnrelatedJobs() {
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .edit().putBoolean("no_history_tracking", false).commit();
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);

        JobInfo unrelated = new JobInfo.Builder(
                UNRELATED_JOB_ID, new ComponentName(ctx, CronBotJobService.class))
            .setMinimumLatency(3_600_000L)
            .build();
        Assert.assertEquals(JobScheduler.RESULT_SUCCESS, js.schedule(unrelated));

        PageWatchStore.Watch draft = new PageWatchStore.Watch(
            "w-int-1", 1, "Test Watch", "https://example.org", 60,
            true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, "");
        PageWatchStore.Watch added = CronBotScheduler.addWatch(ctx, draft);
        Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, added.scheduleState);

        Assert.assertTrue(CronBotScheduler.removeWatch(ctx, added.id));
        Assert.assertNull("Watch job must be cancelled", js.getPendingJob(CronBotScheduler.watchJobId(added.jobSlot)));
        Assert.assertNotNull("Unrelated job MUST remain scheduled", js.getPendingJob(UNRELATED_JOB_ID));
    }

    @Test
    public void zeroHistoryBlocksSchedulingAndPausesWatches() {
        CronBotScheduler.setZeroHistory(ctx, false);
        PageWatchStore.Watch draft = new PageWatchStore.Watch(
            "w-zh-1", 1, "Blocked Watch", "https://example.org", 60,
            true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, "");
        PageWatchStore.Watch active = CronBotScheduler.addWatch(ctx, draft);
        Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, active.scheduleState);

        // Toggling Zero History ON synchronously commits pref and cancels active watch job
        CronBotScheduler.setZeroHistory(ctx, true);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);
        Assert.assertNull("Watch job must be cancelled when Zero History turns ON",
            js.getPendingJob(CronBotScheduler.watchJobId(active.jobSlot)));

        PageWatchStore.Watch added = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
            "w-zh-2", 2, "Blocked Watch 2", "https://example.org/2", 60,
            true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
        Assert.assertEquals(PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY, added.scheduleState);
    }

    @Test
    public void hashCollidingScheduledBotsGetDistinctJobIdsAndCancelIndependently() {
        CronBotScheduler.setZeroHistory(ctx, false);
        in.devos.browser.agent.AgentLearningStore store = new in.devos.browser.agent.AgentLearningStore(ctx);
        store.clearSchedules();
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);

        // "Aa" and "BB" intentionally share the exact same Java String.hashCode() (2112).
        in.devos.browser.agent.AgentLearningStore.CronTask a =
            CronBotScheduler.scheduleTask(ctx, "Aa", "https://example.org/a", 60);
        in.devos.browser.agent.AgentLearningStore.CronTask b =
            CronBotScheduler.scheduleTask(ctx, "BB", "https://example.org/b", 60);
        Assert.assertNotNull(a);
        Assert.assertNotNull(b);
        Assert.assertNotEquals("Hash-colliding bots must get distinct JobScheduler IDs", a.jobId, b.jobId);
        Assert.assertNotNull("Task A must be scheduled", js.getPendingJob(a.jobId));
        Assert.assertNotNull("Task B must be scheduled", js.getPendingJob(b.jobId));

        Assert.assertTrue(CronBotScheduler.removeCronTask(ctx, a.id));
        Assert.assertNull("Task A must be cancelled", js.getPendingJob(a.jobId));
        Assert.assertNotNull("Task B MUST remain scheduled", js.getPendingJob(b.jobId));
        CronBotScheduler.removeCronTask(ctx, b.id);
    }

    @Test
    public void multiInstanceConcurrentSchedulingAssignsUniqueIdsAndCancelsIndependently() throws Exception {
        CronBotScheduler.setZeroHistory(ctx, false);
        AgentLearningStore setupStore = new AgentLearningStore(ctx);
        setupStore.clearSchedules();
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);

        // "Aa" and "BB" intentionally share Java String.hashCode() == 2112.
        final String[] names = {"Aa", "BB", "Watch-3", "Watch-4", "Watch-5", "Watch-6"};
        final int count = names.length;
        final CountDownLatch ready = new CountDownLatch(count);
        final CountDownLatch start = new CountDownLatch(1);
        final CountDownLatch done = new CountDownLatch(count);
        final List<AgentLearningStore.CronTask> created =
            Collections.synchronizedList(new ArrayList<>());
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        for (int i = 0; i < count; i++) {
            final int idx = i;
            final String name = names[i];
            final String goal = "https://example.org/concurrent/" + i;
            new Thread(() -> {
                AgentLearningStore localStore = new AgentLearningStore(ctx);
                ready.countDown();
                try {
                    start.await(5, TimeUnit.SECONDS);
                    AgentLearningStore.CronTask task = (idx % 2 == 0)
                        ? localStore.allocateAndAddSchedule(name, goal, 60, 43_000, 44_999)
                        : CronBotScheduler.scheduleTask(ctx, name, goal, 60);
                    Assert.assertNotNull("Task must be created for " + name, task);
                    if (idx % 2 == 0) {
                        String state = CronBotScheduler.scheduleWithJobId(
                            ctx, task.jobId, task.name, task.goal, task.intervalMinutes);
                        task = localStore.updateScheduleState(task.id, task.jobId, state, "concurrent-test");
                        Assert.assertNotNull(task);
                    }
                    created.add(task);
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                } finally {
                    done.countDown();
                }
            }, "cron-concurrency-" + i).start();
        }

        Assert.assertTrue("Worker threads failed to become ready", ready.await(5, TimeUnit.SECONDS));
        start.countDown();
        Assert.assertTrue("Worker threads did not finish in time", done.await(15, TimeUnit.SECONDS));
        if (failure.get() != null) {
            throw new AssertionError("Concurrent schedule failure", failure.get());
        }

        Assert.assertEquals("All tasks must be created with zero lost updates", count, created.size());
        List<AgentLearningStore.CronTask> persisted = new AgentLearningStore(ctx).listSchedules();
        Assert.assertEquals("All tasks must be persisted with zero lost updates", count, persisted.size());

        Set<Integer> jobIds = new HashSet<>();
        for (AgentLearningStore.CronTask t : persisted) {
            Assert.assertTrue("Job ID must be in dedicated cron range 43_000..44_999: " + t.jobId,
                t.jobId >= 43_000 && t.jobId <= 44_999);
            Assert.assertTrue("Duplicate jobId detected: " + t.jobId, jobIds.add(t.jobId));
            Assert.assertNotNull("Job must be scheduled in JobScheduler: " + t.jobId,
                js.getPendingJob(t.jobId));
        }

        // Cancel one task and verify all other tasks remain scheduled independently.
        AgentLearningStore.CronTask removed = created.get(0);
        Assert.assertTrue(CronBotScheduler.removeCronTask(ctx, removed.id));
        Assert.assertNull("Removed job must be cancelled", js.getPendingJob(removed.jobId));
        for (int i = 1; i < created.size(); i++) {
            AgentLearningStore.CronTask other = created.get(i);
            Assert.assertNotNull("Other job MUST remain scheduled: " + other.jobId,
                js.getPendingJob(other.jobId));
            Assert.assertTrue(CronBotScheduler.removeCronTask(ctx, other.id));
        }
    }

    @Test
    public void clearAllWatchesPreservesCronAndUnrelatedJobsAndUnrelatedPrefs() {
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        AgentLearningStore store = new AgentLearningStore(ctx);
        store.clearSchedules();
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);

        AgentLearningStore.CronTask cron =
            CronBotScheduler.scheduleTask(ctx, "KeepCron", "https://example.org/cron-keep", 60);
        Assert.assertNotNull(cron);
        Assert.assertTrue("Cron job must be in 43_000..44_999",
            cron.jobId >= 43_000 && cron.jobId <= 44_999);
        Assert.assertNotNull(js.getPendingJob(cron.jobId));

        JobInfo unrelated = new JobInfo.Builder(
                UNRELATED_JOB_ID, new ComponentName(ctx, CronBotJobService.class))
            .setMinimumLatency(3_600_000L)
            .build();
        Assert.assertEquals(JobScheduler.RESULT_SUCCESS, js.schedule(unrelated));

        JobInfo orphanWatch = new JobInfo.Builder(
                ORPHAN_WATCH_JOB_ID, new ComponentName(ctx, CronBotJobService.class))
            .setMinimumLatency(3_600_000L)
            .build();
        Assert.assertEquals(JobScheduler.RESULT_SUCCESS, js.schedule(orphanWatch));

        ctx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
            .edit().putString("unrelated_sentinel", "keep").commit();
        try {
            PageWatchStore.Watch w1 = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                "w-clr-1", 1, "Watch 1", "https://example.org/1", 60,
                true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
            PageWatchStore.Watch w2 = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                "w-clr-2", 2, "Watch 2", "https://example.org/2", 60,
                true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
            Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, w1.scheduleState);
            Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, w2.scheduleState);

            CronBotScheduler.clearAllWatches(ctx);

            Assert.assertTrue("All watches must be removed", CronBotScheduler.loadWatches(ctx).isEmpty());
            Assert.assertFalse("entries key must be removed",
                ctx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE).contains(KEY_WATCHES));
            Assert.assertEquals("Unrelated pref key must not be wiped", "keep",
                ctx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
                    .getString("unrelated_sentinel", null));
            Assert.assertNull(js.getPendingJob(CronBotScheduler.watchJobId(w1.jobSlot)));
            Assert.assertNull(js.getPendingJob(CronBotScheduler.watchJobId(w2.jobSlot)));
            Assert.assertNull("Orphan watch-range job must be cleared", js.getPendingJob(ORPHAN_WATCH_JOB_ID));
            Assert.assertNotNull("Cron job MUST remain scheduled", js.getPendingJob(cron.jobId));
            Assert.assertNotNull("Unrelated job MUST remain scheduled", js.getPendingJob(UNRELATED_JOB_ID));
        } finally {
            ctx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
                .edit().remove("unrelated_sentinel").commit();
            CronBotScheduler.removeCronTask(ctx, cron.id);
        }
    }

    @Test
    public void clearAllWatchesRacingWithConcurrentAddIsLinearizable() throws Exception {
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        AgentLearningStore store = new AgentLearningStore(ctx);
        store.clearSchedules();
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);

        AgentLearningStore.CronTask cron =
            CronBotScheduler.scheduleTask(ctx, "RaceKeepCron", "https://example.org/cron-race", 60);
        Assert.assertNotNull(cron);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 25; round++) {
                CronBotScheduler.clearAllWatches(ctx);
                final int r = round;
                PageWatchStore.Watch seed = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                    "w-seed-" + r, 1, "Seed " + r, "https://example.org/seed/" + r, 60,
                    true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
                Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, seed.scheduleState);
                final String newId = "w-new-" + r;
                final CyclicBarrier barrier = new CyclicBarrier(2);

                Future<?> clearFuture = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    CronBotScheduler.clearAllWatches(ctx);
                    return null;
                });
                Future<PageWatchStore.Watch> addFuture = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                        newId, 1, "New " + r, "https://example.org/new/" + r, 60,
                        true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
                });

                clearFuture.get(10, TimeUnit.SECONDS);
                PageWatchStore.Watch added = addFuture.get(10, TimeUnit.SECONDS);
                Assert.assertEquals(PageWatchStore.ScheduleState.ACTIVE, added.scheduleState);

                List<PageWatchStore.Watch> persisted = CronBotScheduler.loadWatches(ctx);
                Set<String> rawEntries = ctx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
                    .getStringSet(KEY_WATCHES, Collections.emptySet());
                Assert.assertNotNull("Cron job MUST survive clearAllWatches race",
                    js.getPendingJob(cron.jobId));

                if (persisted.isEmpty()) {
                    // Linearization: addWatch ran first, then clearAllWatches cleared both.
                    Assert.assertTrue("WATCH_PREFS entries must be empty after clear",
                        rawEntries == null || rawEntries.isEmpty());
                    Assert.assertNull("Cleared seed job must not remain scheduled",
                        js.getPendingJob(CronBotScheduler.watchJobId(seed.jobSlot)));
                    Assert.assertNull("Cleared new job must not remain scheduled",
                        js.getPendingJob(CronBotScheduler.watchJobId(added.jobSlot)));
                } else {
                    // Linearization: clearAllWatches ran first, then addWatch added newId (reusing slot 1).
                    Assert.assertEquals("Only the newly added watch may survive", 1, persisted.size());
                    Assert.assertEquals(newId, persisted.get(0).id);
                    Assert.assertTrue("New watch must remain in WATCH_PREFS",
                        rawEntries != null && rawEntries.size() == 1);
                    Assert.assertNotNull("New watch JobScheduler job MUST survive (even on reused slot)",
                        js.getPendingJob(CronBotScheduler.watchJobId(persisted.get(0).jobSlot)));
                    // Verify stale DELETED worker cannot cancel the newly added watch on the same slot.
                    Assert.assertFalse("Unoccupied-slot cancel must skip occupied slot",
                        CronBotScheduler.cancelWatchJobIfUnoccupied(
                            ctx, CronBotScheduler.watchJobId(persisted.get(0).jobSlot)));
                    Assert.assertNotNull("New watch job must still be scheduled after stale abort",
                        js.getPendingJob(CronBotScheduler.watchJobId(persisted.get(0).jobSlot)));
                }
            }
            // Verify unoccupied slot IS cancelled cleanly.
            CronBotScheduler.clearAllWatches(ctx);
            JobInfo orphan = new JobInfo.Builder(
                    ORPHAN_WATCH_JOB_ID, new ComponentName(ctx, CronBotJobService.class))
                .setMinimumLatency(3_600_000L)
                .build();
            Assert.assertEquals(JobScheduler.RESULT_SUCCESS, js.schedule(orphan));
            Assert.assertTrue(CronBotScheduler.cancelWatchJobIfUnoccupied(ctx, ORPHAN_WATCH_JOB_ID));
            Assert.assertNull(js.getPendingJob(ORPHAN_WATCH_JOB_ID));
        } finally {
            pool.shutdownNow();
            CronBotScheduler.removeCronTask(ctx, cron.id);
        }
    }

    @Test
    public void clearAllWatchesRacingWithSetWatchEnabledAndZeroHistory() throws Exception {
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try {
            // (a) clearAllWatches vs disable/re-enable must never resurrect a cleared watch.
            for (int round = 0; round < 15; round++) {
                CronBotScheduler.clearAllWatches(ctx);
                PageWatchStore.Watch w = CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                    "w-tog-" + round, 1, "Toggle " + round, "https://example.org/tog/" + round, 60,
                    true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
                final CyclicBarrier barrier = new CyclicBarrier(2);
                Future<?> clearFuture = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    CronBotScheduler.clearAllWatches(ctx);
                    return null;
                });
                Future<?> toggleFuture = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    CronBotScheduler.setWatchEnabled(ctx, w.id, false);
                    CronBotScheduler.setWatchEnabled(ctx, w.id, true);
                    return null;
                });
                clearFuture.get(10, TimeUnit.SECONDS);
                toggleFuture.get(10, TimeUnit.SECONDS);

                Assert.assertTrue("Cleared watch must never be resurrected by setWatchEnabled",
                    CronBotScheduler.loadWatches(ctx).isEmpty());
                Assert.assertNull(js.getPendingJob(CronBotScheduler.watchJobId(w.jobSlot)));
            }

            // (b) clearAllWatches + addWatch + ZeroHistory toggle must not deadlock and must end paused/cancelled.
            Future<?> clearLoop = pool.submit(() -> {
                for (int i = 0; i < 20; i++) {
                    CronBotScheduler.clearAllWatches(ctx);
                }
            });
            Future<?> addLoop = pool.submit(() -> {
                for (int i = 0; i < 20; i++) {
                    CronBotScheduler.addWatch(ctx, new PageWatchStore.Watch(
                        "w-zh-race-" + i, 1, "ZH " + i, "https://example.org/zh/" + i, 60,
                        true, true, PageWatchStore.ScheduleState.DISABLED, "", 0L, "", 0, ""));
                }
            });
            Future<?> privacyLoop = pool.submit(() -> {
                for (int i = 0; i < 10; i++) {
                    ZeroHistoryPolicy.setZeroHistory(ctx, i % 2 == 0);
                }
                ZeroHistoryPolicy.setZeroHistory(ctx, true);
            });
            clearLoop.get(15, TimeUnit.SECONDS);
            addLoop.get(15, TimeUnit.SECONDS);
            privacyLoop.get(15, TimeUnit.SECONDS);

            Assert.assertTrue(ZeroHistoryPolicy.isZeroHistory(ctx));
            for (PageWatchStore.Watch remaining : CronBotScheduler.loadWatches(ctx)) {
                Assert.assertEquals(PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY,
                    remaining.scheduleState);
                Assert.assertNull("No watch job may remain scheduled with Zero History ON",
                    js.getPendingJob(CronBotScheduler.watchJobId(remaining.jobSlot)));
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    public void pausedCronScheduleCannotBypassZeroHistoryToggle() throws Exception {
        ZeroHistoryPolicy.setZeroHistory(ctx, false);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        Assert.assertNotNull(js);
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

        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<String> scheduleFuture = pool.submit(() ->
                CronBotScheduler.scheduleWithJobId(
                    ctx, RACE_CRON_JOB_ID, "RaceCron", "https://example.org/cron-zh", 60));
            Assert.assertTrue("scheduleWithJobId did not reach ZeroHistoryCoordinator boundary",
                paused.await(5, TimeUnit.SECONDS));

            ZeroHistoryPolicy.setZeroHistory(ctx, true);
            resume.countDown();

            Assert.assertEquals(
                "Paused scheduleWithJobId must abort once Zero History is ON",
                AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY,
                scheduleFuture.get(5, TimeUnit.SECONDS));
            Assert.assertNull("Cron job must NOT be scheduled while Zero History is ON",
                js.getPendingJob(RACE_CRON_JOB_ID));
        } finally {
            ZeroHistoryCoordinator.SHARED.setBoundaryListener(null);
            pool.shutdownNow();
        }
    }
}
