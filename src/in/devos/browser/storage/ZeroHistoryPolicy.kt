package `in`.devos.browser.storage

import android.content.Context
import `in`.devos.browser.agent.BotTeamPrefs
import `in`.devos.browser.agent.CronBotScheduler
import `in`.devos.browser.privacy.ZeroHistoryCoordinator
import `in`.devos.browser.ui.AgentInboxScreen
import java.util.function.Supplier

/**
 * Single Android privacy boundary for Zero History Tracking.
 *
 * Strict lock hierarchy:
 * 1. [ZeroHistoryCoordinator.SHARED] (outermost)
 * 2. Component locks (`DevOsDb`, `PageWatchStore.WatchCoordinator`,
 *    `BotMemoryStore.MemoryCoordinator`, `AgentInbox`)
 *
 * Preserves explicitly user-saved content when wiping history:
 * - Bookmarks (`bookmarks` table)
 * - Knowledge library (`knowledge` / `knowledge_fts`; auto-saved agent reports are gated at write time)
 * - Per-site settings (`site_settings` table)
 * - Custom bot templates (`BotTeamPrefs` custom bots & default bot ID)
 *
 * Wipes all browsing/agent history state atomically under the boundary lock:
 * - SQLite `history`, `tabs`, `agent_tasks`, `agent_audit`, `agent_inbox`, `pending_approvals`
 * - `PageWatchStore` active watch states (paused to `UNSCHEDULED_ZERO_HISTORY`, generation bumped)
 * - `BotTeamPrefs` per-bot notes and mission records
 * - `AgentInboxScreen` in-memory inbox items (clear epoch bumped; persistence detached & marked uninitialized when Zero History is enabled)
 * - `player_positions` SharedPreferences
 *
 * JobScheduler IPC (`cancelAll` / `restoreAll`) runs strictly outside the privacy lock.
 */
object ZeroHistoryPolicy {
    private const val BROWSER_PREFS = "Browser"
    private const val KEY_NO_HISTORY = "no_history_tracking"
    private const val PLAYER_POSITIONS_PREFS = "player_positions"

    @JvmStatic
    fun isZeroHistory(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_NO_HISTORY, true)

    @JvmStatic
    fun isHistoryAllowed(ctx: Context): Boolean = !isZeroHistory(ctx)

    @JvmStatic
    fun runIfHistoryAllowed(ctx: Context, action: Runnable): Boolean {
        val appCtx = ctx.applicationContext
        return ZeroHistoryCoordinator.SHARED.runIfHistoryAllowed(
            { isHistoryAllowed(appCtx) },
            action
        )
    }

    @JvmStatic
    fun <T> callIfHistoryAllowed(ctx: Context, fallback: T, action: Supplier<T>): T {
        val appCtx = ctx.applicationContext
        return ZeroHistoryCoordinator.SHARED.callIfHistoryAllowed(
            { isHistoryAllowed(appCtx) },
            fallback,
            action
        )
    }

    /**
     * Atomically commits `no_history_tracking = enabled` and, when enabling, wipes all
     * history/agent state under [ZeroHistoryCoordinator.SHARED].
     * Cancels or restores JobScheduler jobs after releasing the lock.
     */
    @JvmStatic
    fun setZeroHistory(ctx: Context, enabled: Boolean) {
        val appCtx = ctx.applicationContext
        ZeroHistoryCoordinator.SHARED.applyToggle(
            { next ->
                appCtx.getSharedPreferences(BROWSER_PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putBoolean(KEY_NO_HISTORY, next)
                    .commit()
            },
            enabled
        ) {
            wipeLocked(appCtx)
        }
        // Keep JobScheduler IPC strictly outside the privacy lock.
        if (enabled) {
            CronBotScheduler.cancelAll(appCtx)
        } else {
            CronBotScheduler.restoreAll(appCtx)
        }
    }

    /**
     * Wipes all history/agent state atomically under [ZeroHistoryCoordinator.SHARED]
     * (preserving bookmarks, saved knowledge, site settings, and custom bot templates),
     * then cancels scheduled Cron/Watch jobs outside the lock.
     */
    @JvmStatic
    fun wipeAllHistoryNow(ctx: Context) {
        val appCtx = ctx.applicationContext
        ZeroHistoryCoordinator.SHARED.runExclusive {
            wipeLocked(appCtx)
        }
        CronBotScheduler.cancelAll(appCtx)
    }

    private fun wipeLocked(appCtx: Context) {
        DevOsDb.get(appCtx).clearAllBrowsingData()
        CronBotScheduler.pauseAllWatchesLocked(appCtx)
        BotTeamPrefs.clearHistoryData(appCtx)
        AgentInboxScreen.clearLocked(isZeroHistory(appCtx))
        appCtx.getSharedPreferences(PLAYER_POSITIONS_PREFS, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }
}
