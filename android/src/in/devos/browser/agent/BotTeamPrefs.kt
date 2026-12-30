package `in`.devos.browser.agent

import android.content.Context
import `in`.devos.browser.privacy.ZeroHistoryCoordinator
import `in`.devos.browser.storage.ZeroHistoryPolicy

/**
 * Local-first Android persistence for custom bots, per-bot scoped memory, and Mission Board records.
 * Strictly respects Private Mode and Zero History Tracking (never persists memories or missions
 * while Zero History is ON or in `:private`).
 */
object BotTeamPrefs {
    private const val PREFS = "browseros_bot_team_v1"
    private const val KEY_CUSTOM_BOTS = "custom_bots"
    private const val KEY_BOT_NOTES = "bot_notes"
    private const val KEY_MISSIONS = "missions"
    private const val KEY_DEFAULT_BOT = "default_bot_id"

    private val coordinator = BotMemoryStore.MemoryCoordinator()

    private fun isZeroHistory(ctx: Context): Boolean =
        ctx.applicationContext.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true)

    private fun privacyCheck(appCtx: Context): BotMemoryStore.MemoryCoordinator.PrivacyCheck =
        BotMemoryStore.MemoryCoordinator.PrivacyCheck { !isZeroHistory(appCtx) }

    private fun noteBackend(appCtx: Context): BotMemoryStore.MemoryCoordinator.NoteBackend =
        object : BotMemoryStore.MemoryCoordinator.NoteBackend {
            override fun loadNotes(): List<BotMemoryStore.Note> =
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getStringSet(KEY_BOT_NOTES, emptySet()).orEmpty()
                    .mapNotNull { BotMemoryStore.deserializeNote(it) }

            override fun saveNotes(notes: List<BotMemoryStore.Note>) {
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putStringSet(KEY_BOT_NOTES, notes.map { BotMemoryStore.serializeNote(it) }.toSet())
                    .commit()
            }
        }

    private fun missionBackend(appCtx: Context): BotMemoryStore.MemoryCoordinator.MissionBackend =
        object : BotMemoryStore.MemoryCoordinator.MissionBackend {
            override fun loadMissions(): List<BotMemoryStore.Mission> =
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getStringSet(KEY_MISSIONS, emptySet()).orEmpty()
                    .mapNotNull { BotMemoryStore.deserializeMission(it) }

            override fun saveMissions(missions: List<BotMemoryStore.Mission>) {
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().putStringSet(KEY_MISSIONS, missions.map { BotMemoryStore.serializeMission(it) }.toSet())
                    .commit()
            }
        }

    /** Delegates to [ZeroHistoryPolicy.setZeroHistory] so one privacy boundary owns toggles & wipes. */
    fun setZeroHistory(ctx: Context, enabled: Boolean) {
        ZeroHistoryPolicy.setZeroHistory(ctx, enabled)
    }

    fun loadStudio(ctx: Context, guest: Boolean): AgentStudio {
        val studio = AgentStudio()
        if (guest) return studio
        val raw = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getStringSet(KEY_CUSTOM_BOTS, emptySet()).orEmpty()
        for (line in raw) {
            val p = AgentStudio.deserializeCustom(line)
            if (p != null && AgentStudio.validateCustom(p, ToolRegistry(), studio.all()) == null) {
                studio.register(p)
            }
        }
        return studio
    }

    fun saveCustomBot(ctx: Context, guest: Boolean, profile: AgentStudio.Profile): String? {
        if (guest) return "Custom bots cannot be saved in Private Mode."
        val appCtx = ctx.applicationContext
        var error: String? = null
        coordinator.runExclusive {
            val studio = loadStudio(appCtx, false)
            val err = AgentStudio.validateCustom(profile, ToolRegistry(), studio.all())
            if (err != null) {
                error = err
                return@runExclusive
            }
            studio.register(profile)
            val encoded = studio.customOnly().map { AgentStudio.serializeCustom(it) }.toSet()
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_CUSTOM_BOTS, encoded).commit()
        }
        return error
    }

    fun deleteCustomBot(ctx: Context, guest: Boolean, id: String): Boolean {
        if (guest) return false
        val appCtx = ctx.applicationContext
        var deleted = false
        coordinator.runExclusive {
            val studio = loadStudio(appCtx, false)
            if (!studio.unregisterCustom(id)) return@runExclusive
            val encoded = studio.customOnly().map { AgentStudio.serializeCustom(it) }.toSet()
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putStringSet(KEY_CUSTOM_BOTS, encoded).commit()
            val key = AgentStudio.normalizeHandle(id)
            val kept = noteBackend(appCtx).loadNotes().filterNot { it.botId == key }
            noteBackend(appCtx).saveNotes(kept)
            deleted = true
        }
        return deleted
    }

    fun defaultBotId(ctx: Context): String =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_DEFAULT_BOT, "research") ?: "research"

    fun setDefaultBotId(ctx: Context, guest: Boolean, id: String) {
        if (guest) return
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_DEFAULT_BOT, AgentStudio.normalizeHandle(id)).commit()
    }

    fun loadMemoryStore(ctx: Context, guest: Boolean): BotMemoryStore {
        val store = BotMemoryStore()
        val appCtx = ctx.applicationContext
        if (guest) return store
        coordinator.runExclusive {
            if (isZeroHistory(appCtx)) return@runExclusive
            noteBackend(appCtx).loadNotes()
                .sortedBy { it.createdAtMs }
                .forEach { n ->
                    if (store.listNotes(n.botId).size < BotMemoryStore.MAX_NOTES_PER_BOT) {
                        store.addNote(n.botId, n.text, n.createdAtMs)
                    }
                }
            missionBackend(appCtx).loadMissions().forEach { store.upsertMission(it) }
        }
        return store
    }

    fun addBotNote(ctx: Context, guest: Boolean, botId: String, text: String): String? {
        if (guest) return "Paused while Private Mode or Zero History is ON."
        val appCtx = ctx.applicationContext
        var added: BotMemoryStore.Note? = null
        val allowed = ZeroHistoryPolicy.runIfHistoryAllowed(appCtx) {
            added = coordinator.addNote(noteBackend(appCtx), privacyCheck(appCtx), botId, text, System.currentTimeMillis())
        }
        return when {
            !allowed -> "Paused while Private Mode or Zero History is ON."
            added != null -> null
            isZeroHistory(appCtx) -> "Paused while Private Mode or Zero History is ON."
            else -> "Note is empty."
        }
    }

    fun removeBotNote(ctx: Context, guest: Boolean, botId: String, noteId: String) {
        if (guest) return
        coordinator.removeNote(noteBackend(ctx.applicationContext), botId, noteId)
    }

    fun clearBotNotes(ctx: Context, guest: Boolean, botId: String) {
        if (guest) return
        coordinator.clearBotNotes(noteBackend(ctx.applicationContext), botId)
    }

    fun recordMission(ctx: Context, guest: Boolean, mission: BotMemoryStore.Mission) {
        if (guest) return
        val appCtx = ctx.applicationContext
        ZeroHistoryPolicy.runIfHistoryAllowed(appCtx) {
            coordinator.recordMission(missionBackend(appCtx), privacyCheck(appCtx), mission)
        }
    }

    fun loadMissions(ctx: Context, guest: Boolean): List<BotMemoryStore.Mission> {
        val appCtx = ctx.applicationContext
        if (guest) return emptyList()
        var out: List<BotMemoryStore.Mission> = emptyList()
        coordinator.runExclusive {
            if (!isZeroHistory(appCtx)) {
                out = missionBackend(appCtx).loadMissions().sortedByDescending { it.updatedAtMs }
            }
        }
        return out
    }

    fun clearMissions(ctx: Context) {
        val appCtx = ctx.applicationContext
        coordinator.runExclusive {
            appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY_MISSIONS).commit()
        }
    }

    /** Clears bot memories & mission history when Zero History is enabled (keeps custom bot templates). */
    fun clearHistoryData(ctx: Context) {
        val appCtx = ctx.applicationContext
        ZeroHistoryCoordinator.SHARED.runExclusive {
            coordinator.runExclusive {
                appCtx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit().remove(KEY_BOT_NOTES).remove(KEY_MISSIONS).commit()
            }
        }
    }
}
