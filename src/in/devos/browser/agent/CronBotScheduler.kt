package `in`.devos.browser.agent

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import `in`.devos.browser.Browser
import `in`.devos.browser.engine.PageWatchStore
import `in`.devos.browser.privacy.PinnedHttpsClient
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.privacy.ZeroHistoryCoordinator
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.storage.ZeroHistoryPolicy
import `in`.devos.browser.ui.AgentInboxScreen
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.regex.Pattern

/**
 * Schedules battery-aware Cron Bot tasks and consent-gated Page Watches via Android [JobScheduler].
 *
 * Distinct job ID ranges eliminate collisions:
 * - Cron Bot schedules: 43_000..44_999
 * - Page Watches (stable per-watch slot): 45_001..61_000
 *
 * Security & race-safety:
 * - Lock hierarchy: [ZeroHistoryCoordinator.SHARED] -> [PageWatchStore.WatchCoordinator]
 *   (never acquire SHARED inside WatchCoordinator).
 * - All watch list mutations, clears, slot-scoped cancels, restores, and background check commits
 *   pass through [ZeroHistoryCoordinator.SHARED] -> [PageWatchStore.WatchCoordinator] with
 *   synchronous `.commit()` writes so concurrent deletes, clears, disables, consent revocations,
 *   or Zero History toggles can never be undone by an in-flight worker or lose a new watch.
 * - Cron scheduling re-checks Zero History inside [ZeroHistoryCoordinator.SHARED] immediately
 *   before calling `JobScheduler.schedule`.
 * - Workers re-check Zero History, stopped flag, watch existence, enabled/consent state, and
 *   `configGeneration` after network fetches and immediately before persisting or notifying.
 * - Direct public HTTPS fetches reuse [PinnedHttpsClient] (single DNS resolution, pinned peer IP,
 *   TLS SNI & hostname verification, and hop-by-hop redirect validation).
 */
object CronBotScheduler {
    internal const val CRON_JOB_ID_BASE = 43_000
    internal const val CRON_JOB_ID_MAX = 44_999
    private const val WATCH_JOB_ID_BASE = 45_000
    private const val WATCH_JOB_ID_MAX = 61_000
    private const val WATCH_PREFS = "devos_page_watches_v1"
    private const val KEY_WATCHES = "entries"

    internal const val EXTRA_KIND = "job_kind"
    internal const val KIND_CRON = "cron"
    internal const val KIND_WATCH = "watch"
    internal const val EXTRA_WATCH_ID = "watch_id"
    internal const val EXTRA_NAME = "cron_name"
    internal const val EXTRA_GOAL = "cron_goal"
    internal const val EXTRA_INTERVAL = "cron_interval"
    internal const val CHANNEL_ID = "browseros_cron_bot"
    private val TITLE_PATTERN = Pattern.compile("<title[^>]*>(.*?)</title>", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)

    private val coordinator = PageWatchStore.WatchCoordinator()
    private val NO_OP_SCHEDULER = object : PageWatchStore.SchedulerPort {
        override fun schedule(watch: PageWatchStore.Watch): PageWatchStore.ScheduleState =
            PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY
        override fun cancelSlot(jobSlot: Int) {}
    }

    @JvmStatic
    fun jobIdFor(name: String, goal: String): String = "${name.trim()}|${goal.trim()}"

    @JvmStatic
    fun watchJobId(jobSlot: Int): Int = WATCH_JOB_ID_BASE + jobSlot.coerceIn(1, 16_000)

    internal fun isZeroHistory(context: Context): Boolean = ZeroHistoryPolicy.isZeroHistory(context)

    private fun backingStore(appCtx: Context): PageWatchStore.BackingStore =
        object : PageWatchStore.BackingStore {
            override fun load(): List<PageWatchStore.Watch> = loadWatches(appCtx)
            override fun save(watches: List<PageWatchStore.Watch>) {
                saveWatchesCommit(appCtx, watches)
            }
        }

    private fun privacyPolicy(appCtx: Context): PageWatchStore.PrivacyPolicy =
        PageWatchStore.PrivacyPolicy { !isZeroHistory(appCtx) }

    private fun schedulerPort(appCtx: Context): PageWatchStore.SchedulerPort =
        object : PageWatchStore.SchedulerPort {
            override fun schedule(watch: PageWatchStore.Watch): PageWatchStore.ScheduleState =
                scheduleWatchLocked(appCtx, watch)
            override fun cancelSlot(jobSlot: Int) {
                cancelWatch(appCtx, jobSlot)
            }
        }

    private fun buildCronJobInfo(
        appCtx: Context,
        jobId: Int,
        name: String,
        goal: String,
        intervalMinutes: Int,
        isPublicUrlGoal: Boolean
    ): JobInfo {
        val safeInterval = intervalMinutes.coerceAtLeast(15)
        val extras = PersistableBundle().apply {
            putString(EXTRA_KIND, KIND_CRON)
            putString(EXTRA_NAME, name.ifBlank { "Scheduled Bot" })
            putString(EXTRA_GOAL, goal.trim())
            putInt(EXTRA_INTERVAL, safeInterval)
        }
        val builder = JobInfo.Builder(jobId, ComponentName(appCtx, CronBotJobService::class.java))
            .setExtras(extras)
            .setPeriodic(safeInterval * 60_000L)
            .setPersisted(true)
        if (isPublicUrlGoal) {
            builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        }
        return builder.build()
    }

    private fun scheduleCronJobInfoLocked(
        scheduler: JobScheduler,
        jobInfo: JobInfo,
        isPublicUrlGoal: Boolean
    ): String {
        val ok = scheduler.schedule(jobInfo) == JobScheduler.RESULT_SUCCESS
        return when {
            !ok -> AgentLearningStore.CronTask.STATE_FAILED
            isPublicUrlGoal -> AgentLearningStore.CronTask.STATE_SCHEDULED
            else -> AgentLearningStore.CronTask.STATE_REMINDER_ONLY
        }
    }

    private fun scheduleWithJobIdLocked(
        appCtx: Context,
        jobId: Int,
        name: String,
        goal: String,
        intervalMinutes: Int
    ): String {
        if (isZeroHistory(appCtx)) return AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY
        if (jobId !in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) return AgentLearningStore.CronTask.STATE_FAILED
        val scheduler = appCtx.getSystemService(JobScheduler::class.java)
            ?: return AgentLearningStore.CronTask.STATE_FAILED
        val isPublicUrlGoal = PrivacyEngine.isPublicHttpsUrl(goal.trim())
        val jobInfo = buildCronJobInfo(appCtx, jobId, name, goal, intervalMinutes, isPublicUrlGoal)
        return scheduleCronJobInfoLocked(scheduler, jobInfo, isPublicUrlGoal)
    }

    /** Schedules a Cron Bot with an explicit, unique, persisted jobId (never hash-based). */
    @JvmStatic
    fun scheduleWithJobId(
        context: Context,
        jobId: Int,
        name: String,
        goal: String,
        intervalMinutes: Int
    ): String {
        val appCtx = context.applicationContext
        if (jobId !in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) return AgentLearningStore.CronTask.STATE_FAILED
        val scheduler = appCtx.getSystemService(JobScheduler::class.java)
            ?: return AgentLearningStore.CronTask.STATE_FAILED
        val isPublicUrlGoal = PrivacyEngine.isPublicHttpsUrl(goal.trim())
        val jobInfo = buildCronJobInfo(appCtx, jobId, name, goal, intervalMinutes, isPublicUrlGoal)
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            { !isZeroHistory(appCtx) },
            AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY
        ) {
            scheduleCronJobInfoLocked(scheduler, jobInfo, isPublicUrlGoal)
        }
    }

    private fun cronStateNote(state: String): String = when (state) {
        AgentLearningStore.CronTask.STATE_SCHEDULED -> "Read-only HTTPS title check active"
        AgentLearningStore.CronTask.STATE_REMINDER_ONLY -> "Queues reminder in Agent Inbox (no background WebView)"
        AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY -> "Zero History blocks background scheduling"
        else -> "Android JobScheduler did not accept this job"
    }

    /** Creates a persisted scheduled bot with a unique collision-free jobId and schedules it. */
    @JvmStatic
    fun scheduleTask(
        context: Context,
        name: String,
        goal: String,
        intervalMinutes: Int
    ): AgentLearningStore.CronTask? {
        val appCtx = context.applicationContext
        val store = AgentLearningStore(appCtx)
        val created = store.allocateAndAddSchedule(name, goal, intervalMinutes, CRON_JOB_ID_BASE, CRON_JOB_ID_MAX)
            ?: return null
        if (created.jobId <= 0) {
            return created
        }
        val state = scheduleWithJobId(appCtx, created.jobId, created.name, created.goal, created.intervalMinutes)
        val note = cronStateNote(state)
        val updated = store.updateScheduleState(created.id, created.jobId, state, note) ?: return created
        return when (state) {
            AgentLearningStore.CronTask.STATE_SCHEDULED,
            AgentLearningStore.CronTask.STATE_REMINDER_ONLY ->
                store.recordScheduleRunState(
                    created.id,
                    AgentLearningStore.CronTask.RUN_QUEUED,
                    note,
                    false,
                    true,
                    0L
                ) ?: updated
            AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY ->
                store.recordScheduleRunState(
                    created.id,
                    AgentLearningStore.CronTask.RUN_PAUSED_ZERO_HISTORY,
                    note,
                    false,
                    false,
                    0L
                ) ?: updated
            else -> updated
        }
    }

    @JvmStatic
    fun setCronTaskEnabled(context: Context, taskId: String, enabled: Boolean): AgentLearningStore.CronTask? {
        val appCtx = context.applicationContext
        val store = AgentLearningStore(appCtx)
        val updated = store.setScheduleEnabled(taskId, enabled) ?: return null
        val scheduler = appCtx.getSystemService(JobScheduler::class.java)
        if (!enabled) {
            if (updated.jobId in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) scheduler?.cancel(updated.jobId)
            return store.updateScheduleState(taskId, updated.jobId, AgentLearningStore.CronTask.STATE_DISABLED, "Disabled by user")
        }
        val jid = if (updated.jobId in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) {
            updated.jobId
        } else {
            val migrated = store.migrateMissingJobIds(CRON_JOB_ID_BASE, CRON_JOB_ID_MAX)
                .firstOrNull { it.id == taskId }?.jobId ?: 0
            migrated
        }
        val state = scheduleWithJobId(appCtx, jid, updated.name, updated.goal, updated.intervalMinutes)
        val note = cronStateNote(state)
        val scheduled = store.updateScheduleState(taskId, jid, state, note) ?: return updated
        return when (state) {
            AgentLearningStore.CronTask.STATE_SCHEDULED,
            AgentLearningStore.CronTask.STATE_REMINDER_ONLY ->
                store.recordScheduleRunState(
                    taskId,
                    AgentLearningStore.CronTask.RUN_QUEUED,
                    note,
                    false,
                    true,
                    0L
                ) ?: scheduled
            AgentLearningStore.CronTask.STATE_PAUSED_ZERO_HISTORY ->
                store.recordScheduleRunState(
                    taskId,
                    AgentLearningStore.CronTask.RUN_PAUSED_ZERO_HISTORY,
                    note,
                    false,
                    false,
                    0L
                ) ?: scheduled
            else -> scheduled
        }
    }

    @JvmStatic
    fun removeCronTask(context: Context, taskId: String): Boolean {
        val appCtx = context.applicationContext
        val removed = AgentLearningStore(appCtx).removeSchedule(taskId) ?: return false
        if (removed.jobId in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) {
            appCtx.getSystemService(JobScheduler::class.java)?.cancel(removed.jobId)
        }
        return true
    }

    /** Legacy wrapper: avoids hash-based collisions and races via atomic AgentLearningStore allocation. */
    @JvmStatic
    fun schedule(
        context: Context,
        id: String,
        name: String,
        goal: String,
        intervalMinutes: Int
    ): Boolean {
        val appCtx = context.applicationContext
        if (isZeroHistory(appCtx)) return false
        val store = AgentLearningStore(appCtx)
        val task = store.findOrAllocateSchedule(id, name, goal, intervalMinutes, CRON_JOB_ID_BASE, CRON_JOB_ID_MAX)
            ?: return false
        if (task.jobId !in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) return false
        val state = scheduleWithJobId(appCtx, task.jobId, task.name, task.goal, intervalMinutes.coerceAtLeast(15))
        val note = cronStateNote(state)
        store.updateScheduleState(task.id, task.jobId, state, note)
        if (state == AgentLearningStore.CronTask.STATE_SCHEDULED ||
            state == AgentLearningStore.CronTask.STATE_REMINDER_ONLY) {
            store.recordScheduleRunState(
                task.id,
                AgentLearningStore.CronTask.RUN_QUEUED,
                note,
                false,
                true,
                0L
            )
            return true
        }
        return false
    }

    @JvmStatic
    fun scheduleWatch(context: Context, watch: PageWatchStore.Watch): PageWatchStore.ScheduleState {
        val appCtx = context.applicationContext
        var state = PageWatchStore.ScheduleState.SCHEDULE_FAILED
        ZeroHistoryCoordinator.SHARED.runExclusive {
            state = scheduleWatchLocked(appCtx, watch)
        }
        return state
    }

    private fun scheduleWatchLocked(appCtx: Context, watch: PageWatchStore.Watch): PageWatchStore.ScheduleState {
        if (!PrivacyEngine.isPublicHttpsUrl(watch.url)) return PageWatchStore.ScheduleState.UNSUPPORTED_URL
        if (!watch.consentGranted) {
            cancelWatch(appCtx, watch.jobSlot)
            return PageWatchStore.ScheduleState.PAUSED_NO_CONSENT
        }
        if (!watch.enabled) {
            cancelWatch(appCtx, watch.jobSlot)
            return PageWatchStore.ScheduleState.DISABLED
        }
        if (isZeroHistory(appCtx)) {
            cancelWatch(appCtx, watch.jobSlot)
            return PageWatchStore.ScheduleState.UNSCHEDULED_ZERO_HISTORY
        }
        val scheduler = appCtx.getSystemService(JobScheduler::class.java)
            ?: return PageWatchStore.ScheduleState.SCHEDULE_FAILED
        val safeInterval = PageWatchStore.clampInterval(watch.intervalMinutes)
        val extras = PersistableBundle().apply {
            putString(EXTRA_KIND, KIND_WATCH)
            putString(EXTRA_WATCH_ID, watch.id)
            putString(EXTRA_NAME, watch.label.ifBlank { PrivacyEngine.hostOf(watch.url) })
            putString(EXTRA_GOAL, watch.url)
            putInt(EXTRA_INTERVAL, safeInterval)
        }
        val jobInfo = JobInfo.Builder(watchJobId(watch.jobSlot), ComponentName(appCtx, CronBotJobService::class.java))
            .setExtras(extras)
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(safeInterval * 60_000L)
            .setPersisted(true)
            .build()
        return if (scheduler.schedule(jobInfo) == JobScheduler.RESULT_SUCCESS) {
            PageWatchStore.ScheduleState.ACTIVE
        } else {
            PageWatchStore.ScheduleState.SCHEDULE_FAILED
        }
    }

    @JvmStatic
    fun addWatch(context: Context, draft: PageWatchStore.Watch): PageWatchStore.Watch {
        val appCtx = context.applicationContext
        var saved: PageWatchStore.Watch? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            saved = coordinator.addWatch(backingStore(appCtx), draft, privacyPolicy(appCtx), schedulerPort(appCtx))
        }
        return saved!!
    }

    @JvmStatic
    fun setWatchEnabled(context: Context, watchId: String, enabled: Boolean): PageWatchStore.Watch? {
        val appCtx = context.applicationContext
        var updated: PageWatchStore.Watch? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            updated = coordinator.setWatchEnabled(backingStore(appCtx), watchId, enabled, privacyPolicy(appCtx), schedulerPort(appCtx))
        }
        return updated
    }

    @JvmStatic
    fun setWatchConsent(context: Context, watchId: String, consentGranted: Boolean): PageWatchStore.Watch? {
        val appCtx = context.applicationContext
        var updated: PageWatchStore.Watch? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            updated = coordinator.setWatchConsent(backingStore(appCtx), watchId, consentGranted, privacyPolicy(appCtx), schedulerPort(appCtx))
        }
        return updated
    }

    @JvmStatic
    fun removeWatch(context: Context, watchId: String): Boolean {
        val appCtx = context.applicationContext
        var removed = false
        ZeroHistoryCoordinator.SHARED.runExclusive {
            removed = coordinator.removeWatch(backingStore(appCtx), watchId, schedulerPort(appCtx))
        }
        return removed
    }

    /**
     * Delegates to [ZeroHistoryPolicy.setZeroHistory] so one privacy boundary owns
     * the preference toggle, wipe, watch pausing, and out-of-lock JobScheduler cancellation.
     */
    @JvmStatic
    fun setZeroHistory(context: Context, enabled: Boolean) {
        ZeroHistoryPolicy.setZeroHistory(context, enabled)
    }

    /**
     * Pauses all enabled watches in [PageWatchStore.WatchCoordinator] under
     * [ZeroHistoryCoordinator.SHARED] without performing JobScheduler IPC under lock.
     * Callers must cancel jobs via [cancelAll] after releasing the privacy lock.
     */
    @JvmStatic
    internal fun pauseAllWatchesLocked(context: Context) {
        val appCtx = context.applicationContext
        ZeroHistoryCoordinator.SHARED.runExclusive {
            coordinator.pauseAllForZeroHistory(backingStore(appCtx), NO_OP_SCHEDULER)
        }
    }

    @JvmStatic
    fun pauseAllWatchesForZeroHistory(context: Context) {
        val appCtx = context.applicationContext
        pauseAllWatchesLocked(appCtx)
        cancelAll(appCtx)
    }

    internal fun beginWatchCheck(context: Context, watchId: String, todayKey: String): PageWatchStore.CheckSnapshot {
        val appCtx = context.applicationContext
        var snapshot: PageWatchStore.CheckSnapshot? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            snapshot = coordinator.beginCheck(backingStore(appCtx), watchId, todayKey, privacyPolicy(appCtx), schedulerPort(appCtx))
        }
        return snapshot!!
    }

    internal fun commitWatchCheck(
        context: Context,
        snapshot: PageWatchStore.CheckSnapshot,
        rawOutcome: PageWatchStore.CheckOutcome,
        observedTitle: String,
        detail: String,
        todayKey: String,
        nowMs: Long
    ): PageWatchStore.CommitResult {
        val appCtx = context.applicationContext
        var result: PageWatchStore.CommitResult? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            result = coordinator.commitCheckResult(
                backingStore(appCtx), snapshot, rawOutcome, observedTitle, detail, todayKey, nowMs, privacyPolicy(appCtx))
        }
        return result!!
    }

    internal fun commitAndPublishWatchCheck(
        context: Context,
        snapshot: PageWatchStore.CheckSnapshot,
        rawOutcome: PageWatchStore.CheckOutcome,
        observedTitle: String,
        detail: String,
        todayKey: String,
        nowMs: Long,
        publisher: PageWatchStore.ResultPublisher
    ): PageWatchStore.CommitResult {
        val appCtx = context.applicationContext
        var result: PageWatchStore.CommitResult? = null
        ZeroHistoryCoordinator.SHARED.runExclusive {
            result = coordinator.commitAndPublish(
                backingStore(appCtx), snapshot, rawOutcome, observedTitle, detail, todayKey, nowMs,
                privacyPolicy(appCtx), publisher
            )
        }
        return result!!
    }

    internal fun publishWatchNoticeIfCurrent(
        context: Context,
        watchId: String,
        expectedGeneration: Long,
        action: Runnable
    ): Boolean {
        val appCtx = context.applicationContext
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            { !isZeroHistory(appCtx) },
            false
        ) {
            coordinator.publishWatchNoticeIfCurrent(
                backingStore(appCtx), watchId, expectedGeneration, privacyPolicy(appCtx), action
            )
        }
    }

    internal fun runIfBackgroundAllowed(context: Context, action: Runnable): Boolean {
        val appCtx = context.applicationContext
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            { !isZeroHistory(appCtx) },
            false
        ) {
            coordinator.runIfBackgroundAllowed(privacyPolicy(appCtx), action)
        }
    }

    @JvmStatic
    fun cancelWatch(context: Context, jobSlot: Int) {
        val scheduler = context.applicationContext.getSystemService(JobScheduler::class.java) ?: return
        scheduler.cancel(watchJobId(jobSlot))
    }

    /**
     * Cancels a watch-range JobScheduler job only if no persisted watch currently occupies its
     * slot, preventing a stale DELETED worker from cancelling a newly added watch that reused
     * the slot.
     */
    @JvmStatic
    fun cancelWatchJobIfUnoccupied(context: Context, jobId: Int): Boolean {
        if (jobId !in (WATCH_JOB_ID_BASE + 1)..WATCH_JOB_ID_MAX) return false
        val appCtx = context.applicationContext
        val slot = jobId - WATCH_JOB_ID_BASE
        var cancelled = false
        ZeroHistoryCoordinator.SHARED.runExclusive {
            cancelled = coordinator.runIfSlotUnoccupied(backingStore(appCtx), slot) {
                appCtx.getSystemService(JobScheduler::class.java)?.cancel(jobId)
            }
        }
        return cancelled
    }

    @JvmStatic
    fun cancelAllWatches(context: Context) {
        val scheduler = context.applicationContext.getSystemService(JobScheduler::class.java) ?: return
        scheduler.allPendingJobs
            .filter { it.id in WATCH_JOB_ID_BASE..WATCH_JOB_ID_MAX }
            .forEach { scheduler.cancel(it.id) }
    }

    @JvmStatic
    fun loadWatches(context: Context): List<PageWatchStore.Watch> {
        val appCtx = context.applicationContext
        val rawSet = appCtx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_WATCHES, emptySet()).orEmpty()
        return rawSet.mapNotNull { PageWatchStore.deserialize(it) }.sortedBy { it.jobSlot }
    }

    @JvmStatic
    fun saveWatches(context: Context, watches: List<PageWatchStore.Watch>) {
        saveWatchesCommit(context.applicationContext, watches)
    }

    private fun saveWatchesCommit(appCtx: Context, watches: List<PageWatchStore.Watch>) {
        val editor = appCtx.getSharedPreferences(WATCH_PREFS, Context.MODE_PRIVATE).edit()
        if (watches.isEmpty()) {
            // Remove only the watch entries key so unrelated keys (if any) are never wiped.
            editor.remove(KEY_WATCHES)
        } else {
            val encoded = watches.map { PageWatchStore.serialize(it) }.toSet()
            editor.putStringSet(KEY_WATCHES, encoded)
        }
        editor.commit()
    }

    /**
     * Atomically clears the watch store, cancels watch-range JobScheduler jobs (including any
     * orphaned watch jobs from corrupt entries, never cron jobs 43_000..44_999), and removes
     * [KEY_WATCHES] under [ZeroHistoryCoordinator.SHARED] -> [PageWatchStore.WatchCoordinator]
     * so a concurrently added watch can neither be wiped from prefs nor have its reused slot
     * cancelled by a late cancel call.
     */
    @JvmStatic
    fun clearAllWatches(context: Context) {
        val appCtx = context.applicationContext
        ZeroHistoryCoordinator.SHARED.runExclusive {
            coordinator.clearAll(backingStore(appCtx), schedulerPort(appCtx))
            cancelAllWatches(appCtx)
        }
    }

    @JvmStatic
    fun restoreAll(context: Context): Int {
        val appCtx = context.applicationContext
        var pausedForZeroHistory = false
        var restored = 0
        ZeroHistoryCoordinator.SHARED.runExclusive {
            if (isZeroHistory(appCtx)) {
                coordinator.pauseAllForZeroHistory(backingStore(appCtx), NO_OP_SCHEDULER)
                pausedForZeroHistory = true
                return@runExclusive
            }
            val store = AgentLearningStore(appCtx)
            val tasks = store.migrateMissingJobIds(CRON_JOB_ID_BASE, CRON_JOB_ID_MAX)
            val scheduler = appCtx.getSystemService(JobScheduler::class.java)
            for (task in tasks) {
                if (!task.enabled) {
                    if (task.jobId in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX) {
                        scheduler?.cancel(task.jobId)
                    }
                    continue
                }
                val state = scheduleWithJobIdLocked(appCtx, task.jobId, task.name, task.goal, task.intervalMinutes)
                store.updateScheduleState(task.id, task.jobId, state, "")
                if (state == AgentLearningStore.CronTask.STATE_SCHEDULED ||
                    state == AgentLearningStore.CronTask.STATE_REMINDER_ONLY) {
                    restored++
                }
            }
            restored += coordinator.restoreAll(backingStore(appCtx), privacyPolicy(appCtx), schedulerPort(appCtx))
        }
        if (pausedForZeroHistory) {
            cancelAll(appCtx)
        }
        return restored
    }

    @JvmStatic
    fun cancelAll(context: Context) {
        val scheduler = context.applicationContext.getSystemService(JobScheduler::class.java) ?: return
        scheduler.allPendingJobs
            .filter { it.id in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX || it.id in WATCH_JOB_ID_BASE..WATCH_JOB_ID_MAX }
            .forEach { scheduler.cancel(it.id) }
    }

    @JvmStatic
    fun scheduledCount(context: Context): Int {
        val scheduler = context.applicationContext.getSystemService(JobScheduler::class.java) ?: return 0
        return scheduler.allPendingJobs.count {
            it.id in CRON_JOB_ID_BASE..CRON_JOB_ID_MAX || it.id in WATCH_JOB_ID_BASE..WATCH_JOB_ID_MAX
        }
    }

    data class TitleFetch(val outcome: PageWatchStore.CheckOutcome, val title: String, val detail: String)

    /** Performs a single-resolution, IP-pinned, redirect-validated public HTTPS GET for HTML title. */
    internal fun fetchPublicTitlePinned(rawUrl: String): TitleFetch {
        return try {
            val prep = PinnedHttpsClient.openValidated(rawUrl, 8_000, 8_000, 3, true, null, null)
            val conn = prep.connection
            try {
                conn.requestMethod = "GET"
                conn.setRequestProperty("Accept", "text/html,text/plain;q=0.8")
                val code = conn.responseCode
                if (code !in 200..299) {
                    return TitleFetch(PageWatchStore.CheckOutcome.FAILED, "", "HTTP $code from ${prep.finalUrl}")
                }
                val contentType = conn.contentType.orEmpty().lowercase()
                if (contentType.isNotEmpty() && !contentType.contains("text/html") && !contentType.contains("text/plain")) {
                    return TitleFetch(PageWatchStore.CheckOutcome.UNSUPPORTED, "", "Non-HTML response ($contentType).")
                }
                val buf = StringBuilder()
                InputStreamReader(conn.inputStream, StandardCharsets.UTF_8).use { reader ->
                    val chunk = CharArray(2048)
                    while (buf.length < 32_768) {
                        val n = reader.read(chunk)
                        if (n < 0) break
                        buf.append(chunk, 0, n)
                    }
                }
                val matcher = TITLE_PATTERN.matcher(buf.toString())
                val title = if (matcher.find()) {
                    AgentMemory.sanitizeUntrustedText(
                        matcher.group(1)?.replace(Regex("\\s+"), " ")?.trim().orEmpty(),
                        120
                    )
                } else ""
                val redirNote = if (prep.redirects.isEmpty()) "" else " (via ${prep.redirects.size} redirect(s) to ${PrivacyEngine.hostOf(prep.finalUrl)})"
                TitleFetch(PageWatchStore.CheckOutcome.UNCHANGED, title, "HTTP $code$redirNote")
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            val msg = AgentAuditLog.redactSecrets(e.message ?: e.javaClass.simpleName)
            val blocked = msg.contains("Blocked", ignoreCase = true) || msg.contains("non-public", ignoreCase = true)
            TitleFetch(
                if (blocked) PageWatchStore.CheckOutcome.BLOCKED else PageWatchStore.CheckOutcome.FAILED,
                "",
                msg
            )
        }
    }
}

class CronBotJobService : JobService() {
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var stopped = false

    override fun onStartJob(params: JobParameters?): Boolean {
        val extras = params?.extras ?: return false
        if (CronBotScheduler.isZeroHistory(this)) {
            CronBotScheduler.pauseAllWatchesForZeroHistory(this)
            jobFinished(params, false)
            return false
        }

        stopped = false
        val kind = extras.getString(CronBotScheduler.EXTRA_KIND, CronBotScheduler.KIND_CRON)
        val name = extras.getString(CronBotScheduler.EXTRA_NAME, "Scheduled Bot")
        val goal = extras.getString(CronBotScheduler.EXTRA_GOAL, "").trim()
        val interval = extras.getInt(CronBotScheduler.EXTRA_INTERVAL, 360)
        val now = System.currentTimeMillis()

        worker.execute {
            if (stopped || CronBotScheduler.isZeroHistory(this)) {
                jobFinished(params, false)
                return@execute
            }
            val inbox = AgentInboxScreen.shared(this)
            if (kind == CronBotScheduler.KIND_WATCH) {
                handleWatchJob(extras.getString(CronBotScheduler.EXTRA_WATCH_ID, ""), params, inbox, now)
                return@execute
            }

            val store = AgentLearningStore(this)
            val task = store.findScheduleByJobId(params.jobId)
            if (task != null && !task.enabled) {
                jobFinished(params, false)
                return@execute
            }

            val isPublicUrlGoal = PrivacyEngine.isPublicHttpsUrl(goal)
            var canRun = false
            if (!stopped) {
                CronBotScheduler.runIfBackgroundAllowed(this) {
                    if (stopped) return@runIfBackgroundAllowed
                    if (task != null) {
                        val current = store.findScheduleByJobId(params.jobId)
                        if (current == null || current.id != task.id || !current.enabled) {
                            return@runIfBackgroundAllowed
                        }
                        store.recordScheduleRunState(
                            task.id,
                            AgentLearningStore.CronTask.RUN_RUNNING,
                            if (isPublicUrlGoal) {
                                "Running read-only HTTPS check"
                            } else {
                                "Queueing interactive goal for inbox approval"
                            },
                            false,
                            false,
                            now
                        )
                    }
                    canRun = true
                }
            }
            if (!canRun || stopped) {
                jobFinished(params, false)
                return@execute
            }

            var needsReschedule = false
            if (isPublicUrlGoal) {
                val res = CronBotScheduler.fetchPublicTitlePinned(goal)
                // Re-check stop & Zero History atomically under coordinator lock before persisting or notifying
                if (!stopped) {
                    CronBotScheduler.runIfBackgroundAllowed(this) {
                        if (stopped) return@runIfBackgroundAllowed
                        if (task != null) {
                            val current = store.findScheduleByJobId(params.jobId)
                            if (current == null || current.id != task.id || !current.enabled) {
                                return@runIfBackgroundAllowed
                            }
                        }
                        val finishMs = System.currentTimeMillis()
                        val summary = if (res.title.isEmpty()) res.detail else "${res.detail} — \"${res.title}\""
                        when (res.outcome) {
                            PageWatchStore.CheckOutcome.UNCHANGED,
                            PageWatchStore.CheckOutcome.INITIAL_BASELINE,
                            PageWatchStore.CheckOutcome.CHANGED -> {
                                if (task != null) {
                                    store.recordScheduleRunState(
                                        task.id,
                                        AgentLearningStore.CronTask.RUN_COMPLETED,
                                        summary,
                                        false,
                                        true,
                                        finishMs
                                    )
                                }
                                inbox.add(
                                    AgentInbox.Category.AUTOMATION,
                                    "Cron Bot check: $name",
                                    "Read-only check (every ${interval}m): $summary\n" +
                                        "Note: Interactive WebView actions require opening browserOS.",
                                    if (PrivacyEngine.isPublicHttpsUrl(goal)) goal else "",
                                    finishMs
                                )
                                postNotification(name, summary, params.jobId)
                            }
                            PageWatchStore.CheckOutcome.FAILED,
                            PageWatchStore.CheckOutcome.BLOCKED,
                            PageWatchStore.CheckOutcome.UNSUPPORTED -> {
                                val updated = if (task != null) {
                                    store.recordScheduleRunState(
                                        task.id,
                                        AgentLearningStore.CronTask.RUN_FAILED,
                                        summary,
                                        true,
                                        false,
                                        finishMs
                                    )
                                } else null
                                val retryEligible = isTransientCronFailure(res) &&
                                    updated != null &&
                                    updated.runAttempts < updated.maxRetries
                                needsReschedule = retryEligible
                                val retryNote = when {
                                    res.outcome == PageWatchStore.CheckOutcome.BLOCKED ->
                                        "Blocked by URL/network security policy (no retry)."
                                    res.outcome == PageWatchStore.CheckOutcome.UNSUPPORTED ->
                                        "Unsupported non-HTML response (no retry)."
                                    retryEligible ->
                                        "Transient failure; retry ${updated.runAttempts}/${updated.maxRetries} requested."
                                    updated != null && isTransientCronFailure(res) ->
                                        "Retry budget exhausted (${updated.runAttempts}/${updated.maxRetries})."
                                    else ->
                                        "Permanent HTTP client error (no retry)."
                                }
                                val cat = if (res.outcome == PageWatchStore.CheckOutcome.UNSUPPORTED) {
                                    AgentInbox.Category.UNSUPPORTED_TASK
                                } else {
                                    AgentInbox.Category.FAILED_TASK
                                }
                                inbox.add(
                                    cat,
                                    "Cron Bot check failed: $name",
                                    "Read-only check (every ${interval}m): $summary\n$retryNote\n" +
                                        "Note: Interactive WebView actions require opening browserOS.",
                                    if (PrivacyEngine.isPublicHttpsUrl(goal)) goal else "",
                                    finishMs
                                )
                                postNotification(name, "Check failed: $summary", params.jobId)
                            }
                            else -> {
                                if (task != null) {
                                    store.recordScheduleRunState(
                                        task.id,
                                        AgentLearningStore.CronTask.RUN_FAILED,
                                        "Skipped: ${res.outcome.name} $summary",
                                        false,
                                        false,
                                        finishMs
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                if (!stopped) {
                    CronBotScheduler.runIfBackgroundAllowed(this) {
                        if (stopped) return@runIfBackgroundAllowed
                        if (task != null) {
                            val current = store.findScheduleByJobId(params.jobId)
                            if (current == null || current.id != task.id || !current.enabled) {
                                return@runIfBackgroundAllowed
                            }
                        }
                        val recId = "cron-$now-${params.jobId}"
                        val detail = "Queued in Agent Inbox for explicit user approval (no unattended WebView execution)."
                        DevOsDb.get(this).savePendingApproval(
                            DevOsDb.PendingApprovalRecord(
                                recId, "Cron Bot: $name", "open_interactive_task", goal.take(500),
                                "", "", "", "Scheduled goal requires interactive review and foreground WebView.",
                                "pending", now
                            )
                        )
                        if (task != null) {
                            store.recordScheduleRunState(
                                task.id,
                                AgentLearningStore.CronTask.RUN_PENDING_APPROVAL,
                                detail,
                                false,
                                true,
                                now
                            )
                        }
                        inbox.add(
                            AgentInbox.Category.PENDING_APPROVAL,
                            "Approval needed: $name",
                            "Scheduled goal queued (not executed unattended):\n$goal\n\nOpen Agent Inbox to review.",
                            "", now
                        )
                        postNotification(name, "Open Agent Inbox to approve and run", params.jobId)
                    }
                }
            }
            jobFinished(params, needsReschedule && !stopped)
        }
        return true
    }

    private fun isTransientCronFailure(res: CronBotScheduler.TitleFetch): Boolean {
        if (res.outcome != PageWatchStore.CheckOutcome.FAILED) return false
        val detail = res.detail
        if (detail.startsWith("HTTP ")) {
            val code = detail.removePrefix("HTTP ").takeWhile { it.isDigit() }.toIntOrNull()
            if (code != null && code in 400..499 && code != 408 && code != 429) {
                return false
            }
        }
        return true
    }

    private fun handleWatchJob(
        watchId: String,
        params: JobParameters,
        inbox: AgentInbox,
        now: Long
    ) {
        val today = PageWatchStore.todayUtcKey(now)
        val snap = CronBotScheduler.beginWatchCheck(this, watchId, today)
        if (!snap.canProceed()) {
            when (snap.abortReason) {
                PageWatchStore.AbortReason.DELETED -> {
                    CronBotScheduler.cancelWatchJobIfUnoccupied(this, params.jobId)
                }
                PageWatchStore.AbortReason.DAILY_LIMIT_REACHED -> {
                    val w = snap.watch
                    if (w != null && !stopped) {
                        CronBotScheduler.publishWatchNoticeIfCurrent(this, w.id, snap.generation) {
                            val capped = PageWatchStore.evaluateCheck(
                                w, PageWatchStore.CheckOutcome.DAILY_LIMIT_REACHED, "", "", today, now)
                            inbox.add(AgentInbox.Category.AUTOMATION, "Watch cap reached: ${w.label}", capped.detail, w.url, now)
                        }
                    }
                }
                else -> Unit
            }
            jobFinished(params, false)
            return
        }

        val targetUrl = snap.watch!!.url
        val fetched = CronBotScheduler.fetchPublicTitlePinned(targetUrl)

        // Stop early if Android stopped the job while waiting on the network
        if (stopped) {
            jobFinished(params, false)
            return
        }

        // Atomically re-check privacy, existence, enabled, consent, generation, and daily cap — AND
        // publish inbox entry + notification inside the same coordinator lock!
        CronBotScheduler.commitAndPublishWatchCheck(
            this, snap, fetched.outcome, fetched.title, fetched.detail, today, now
        ) { evaluated ->
            if (stopped) return@commitAndPublishWatchCheck
            val label = evaluated.updated.label
            val url = evaluated.updated.url
            when (evaluated.outcome) {
                PageWatchStore.CheckOutcome.CHANGED -> {
                    inbox.add(AgentInbox.Category.WEBSITE_CHANGE, "Page changed: $label", evaluated.detail, url, now)
                    postNotification(label, evaluated.detail, params.jobId)
                }
                PageWatchStore.CheckOutcome.INITIAL_BASELINE -> {
                    inbox.add(AgentInbox.Category.AUTOMATION, "Watch baseline saved: $label", evaluated.detail, url, now)
                }
                PageWatchStore.CheckOutcome.FAILED, PageWatchStore.CheckOutcome.BLOCKED -> {
                    inbox.add(AgentInbox.Category.FAILED_TASK, "Watch failed: $label", evaluated.detail, url, now)
                    postNotification(label, "Check failed: ${evaluated.detail}", params.jobId)
                }
                PageWatchStore.CheckOutcome.UNSUPPORTED -> {
                    inbox.add(AgentInbox.Category.UNSUPPORTED_TASK, "Watch unsupported: $label", evaluated.detail, url, now)
                }
                else -> {
                    // UNCHANGED — keep inbox quiet (record persisted in watch.lastCheckedMs / checksToday)
                }
            }
        }
        jobFinished(params, false)
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        stopped = true
        return false
    }

    override fun onDestroy() {
        stopped = true
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun postNotification(name: String, detail: String, notifId: Int) {
        if (stopped || CronBotScheduler.isZeroHistory(this)) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CronBotScheduler.CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CronBotScheduler.CHANNEL_ID,
                    "Cron Bot & Page Watches",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Scheduled browserOS checks and pending approvals"
                }
            )
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = Intent(this, Browser::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPending = PendingIntent.getActivity(this, notifId, openIntent, piFlags)
        val notification = NotificationCompat.Builder(this, CronBotScheduler.CHANNEL_ID)
            .setSmallIcon(`in`.devos.browser.R.drawable.ic_browseros_mono)
            .setContentTitle("browserOS Watch: $name")
            .setContentText(detail.ifBlank { "Open Agent Inbox to review" })
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try {
            nm.notify(notifId, notification)
        } catch (_: SecurityException) {
        }
    }
}

class CronBotBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        val ctx = context ?: return
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON"
        ) {
            CronBotScheduler.restoreAll(ctx)
        }
    }
}
