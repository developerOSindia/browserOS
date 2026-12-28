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
import `in`.devos.browser.ui.AgentInboxScreen

/**
 * First Kotlin module in browserOS — schedules Cron Bot tasks via Android's
 * battery-aware [JobScheduler] (zero wake locks, respects Doze).
 *
 * Java code calls [CronBotScheduler.schedule] and [CronBotScheduler.cancelAll]
 * directly with zero friction.
 */
object CronBotScheduler {
    private const val JOB_ID_BASE = 43_000
    internal const val EXTRA_NAME = "cron_name"
    internal const val EXTRA_GOAL = "cron_goal"
    internal const val EXTRA_INTERVAL = "cron_interval"
    internal const val CHANNEL_ID = "browseros_cron_bot"

    @JvmStatic
    fun jobIdFor(name: String, goal: String): String = "${name.trim()}|${goal.trim()}"

    @JvmStatic
    fun schedule(
        context: Context,
        id: String,
        name: String,
        goal: String,
        intervalMinutes: Int
    ): Boolean {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(JobScheduler::class.java) ?: return false
        val safeInterval = intervalMinutes.coerceAtLeast(15)
        val jobId = JOB_ID_BASE + (id.hashCode() and 0x7FFF)
        val extras = PersistableBundle().apply {
            putString(EXTRA_NAME, name.ifBlank { "Scheduled Bot" })
            putString(EXTRA_GOAL, goal)
            putInt(EXTRA_INTERVAL, safeInterval)
        }
        val component = ComponentName(appCtx, CronBotJobService::class.java)
        val builder = JobInfo.Builder(jobId, component)
            .setExtras(extras)
            .setPeriodic(safeInterval * 60_000L)
            .setPersisted(true)
        if (goal.startsWith("https://", ignoreCase = true)) {
            builder.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
        }
        return scheduler.schedule(builder.build()) == JobScheduler.RESULT_SUCCESS
    }

    @JvmStatic
    fun restoreAll(context: Context): Int {
        val appCtx = context.applicationContext
        val noHistory = appCtx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true)
        if (noHistory) {
            cancelAll(appCtx)
            return 0
        }
        val tasks = AgentLearningStore(appCtx).listSchedules()
        var restored = 0
        for (task in tasks) {
            if (!task.enabled) continue
            val id = jobIdFor(task.name, task.goal)
            if (schedule(appCtx, id, task.name, task.goal, task.intervalMinutes)) {
                restored++
            }
        }
        return restored
    }

    @JvmStatic
    fun cancelAll(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
        scheduler.allPendingJobs
            .filter { it.id in JOB_ID_BASE..(JOB_ID_BASE + 0x7FFF) }
            .forEach { scheduler.cancel(it.id) }
    }

    @JvmStatic
    fun scheduledCount(context: Context): Int {
        val scheduler = context.getSystemService(JobScheduler::class.java) ?: return 0
        return scheduler.allPendingJobs.count { it.id in JOB_ID_BASE..(JOB_ID_BASE + 0x7FFF) }
    }
}

class CronBotJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        val extras = params?.extras ?: return false
        val name = extras.getString(CronBotScheduler.EXTRA_NAME, "Scheduled Bot")
        val goal = extras.getString(CronBotScheduler.EXTRA_GOAL, "")
        val interval = extras.getInt(CronBotScheduler.EXTRA_INTERVAL, 360)
        val sourceUrl = if (goal.startsWith("https://", ignoreCase = true)) goal else ""

        AgentInboxScreen.shared().add(
            AgentInbox.Category.AUTOMATION,
            "Cron Bot due: $name",
            "Scheduled check (every ${interval}m) ready to run:\n$goal",
            sourceUrl,
            System.currentTimeMillis()
        )
        postNotification(name, goal, params.jobId)
        jobFinished(params, false)
        return false
    }

    override fun onStopJob(params: JobParameters?): Boolean = false

    private fun postNotification(name: String, goal: String, notifId: Int) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CronBotScheduler.CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CronBotScheduler.CHANNEL_ID,
                    "Cron Bot Reminders",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Scheduled browserOS Agent tasks added to Agent Inbox"
                }
            )
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val openIntent = Intent(this, Browser::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openPending = PendingIntent.getActivity(this, notifId, openIntent, piFlags)
        val notification = NotificationCompat.Builder(this, CronBotScheduler.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("Cron Bot: $name")
            .setContentText(goal.ifBlank { "Open Agent Inbox to run this scheduled task" })
            .setContentIntent(openPending)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try {
            nm.notify(notifId, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS denied — item is still delivered in Agent Inbox.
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
