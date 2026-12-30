package `in`.devos.browser.ui.compose

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.agent.*

/**
 * Named AI Coworkers / Bot Team screen inspired by open-source local-first multi-bot apps
 * (suparagent, kwant, duskbot, DeepSeekBot/Tobs, gawkbot, 5dive) — adapted cleanly for
 * Android's sandboxed, zero-backend privacy architecture.
 */
@Composable
fun BotTeamComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    onBack: () -> Unit,
    onRunBot: (botId: String, initialGoal: String) -> Unit,
    onOpenWorkflows: () -> Unit,
    onOpenWatches: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val zeroHistory = remember {
        ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE).getBoolean("no_history_tracking", true)
    }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var tabIdx by remember { mutableIntStateOf(0) } // 0=Bots, 1=Missions, 2=Routines
    var refreshTick by remember { mutableIntStateOf(0) }
    var showCreateBot by remember { mutableStateOf(false) }
    var memoryBot by remember { mutableStateOf<AgentStudio.Profile?>(null) }

    val studio = remember(refreshTick, guest) { BotTeamPrefs.loadStudio(ctx, guest) }
    val bots = remember(studio) { studio.all().toList() }
    val memoryStore = remember(refreshTick, guest, zeroHistory) { BotTeamPrefs.loadMemoryStore(ctx, guest) }
    val missions = remember(refreshTick, guest, zeroHistory) { BotTeamPrefs.loadMissions(ctx, guest) }
    val watchCount = remember(refreshTick) { CronBotScheduler.loadWatches(ctx).count { it.enabled } }
    val activeJobCount = remember(refreshTick) { CronBotScheduler.scheduledCount(ctx) }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Bot Team", "बॉट टीम"),
                subtitle = t("Named AI coworkers, scoped memory & handoffs", "नाम वाले AI सहयोगी, मेमोरी व हैंडऑफ़"),
                onBack = onBack,
                trailing = {
                    if (tabIdx == 0 && !guest) {
                        Surface(
                            modifier = Modifier.height(34.dp).clip(CircleShape).clickable { showCreateBot = true },
                            shape = CircleShape,
                            color = Color.Transparent
                        ) {
                            Box(
                                modifier = Modifier.background(BrandPalette.BrandGradient).padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(t("+ Bot", "+ बॉट"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            )

            AppleSegmentedControl(
                options = listOf(
                    t("Bots (${bots.size})", "बॉट्स (${bots.size})"),
                    t("Missions (${missions.size})", "मिशन (${missions.size})"),
                    t("Routines", "रूटीन")
                ),
                selectedIndex = tabIdx,
                onSelect = { tabIdx = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                height = 36.dp,
                useBrandGradient = true
            )

            when (tabIdx) {
                0 -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            GlassCard(borderColor = BrandPalette.Cyan.copy(alpha = 0.35f)) {
                                Text(
                                    t(
                                        "Type @handle in Agent (e.g. @study quiz this page) to route tasks directly, or tap 'Hand off' on any report to pass sanitized evidence to another coworker with narrowed tool permissions.",
                                        "एजेंट में @handle (जैसे @study इस पेज पर क्विज़ बनाओ) लिखकर सीधे बॉट को काम दें, या किसी भी रिपोर्ट से सुरक्षित हैंडऑफ़ करें।"
                                    ),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                        itemsIndexed(bots, key = { _, p -> p.id }) { idx, bot ->
                            val memCount = memoryStore.listNotes(bot.id).size
                            val accent = if (bot.custom) BrandPalette.Orange else when (bot.id) {
                                "research", "coding" -> BrandPalette.Cyan
                                "study", "files" -> BrandPalette.Emerald
                                "shopping", "news" -> BrandPalette.Orange
                                else -> BrandPalette.Red
                            }
                            GlassCard(modifier = Modifier.appleAppear(idx)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier.size(40.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(bot.monogram, color = accent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(bot.name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            if (bot.custom) StatusPill("CUSTOM", BrandPalette.Orange)
                                        }
                                        Text("${bot.mentionTag()} · ${bot.role}", color = c.textMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.height(6.dp))
                                Text(
                                    buildString {
                                        append("${bot.allowedTools.size} tools · max ${bot.maxSteps} steps")
                                        if (bot.allowedDomains.isNotEmpty()) append(" · ${bot.allowedDomains.joinToString(",")}")
                                        if (bot.persistMemory) append(" · $memCount mem")
                                        else append(" · stateless")
                                    },
                                    color = c.cyanText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(
                                        onClick = {
                                            BotTeamPrefs.setDefaultBotId(ctx, guest, bot.id)
                                            onRunBot(bot.id, "")
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = accent),
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(vertical = 8.dp)
                                    ) { Text(t("Run", "चलाएँ"), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                                    OutlinedButton(
                                        onClick = { memoryBot = bot },
                                        modifier = Modifier.weight(1f),
                                        contentPadding = PaddingValues(vertical = 8.dp)
                                    ) { Text(t("Memory", "मेमोरी"), color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                                    if (bot.custom && !guest) {
                                        TextButton(onClick = {
                                            BotTeamPrefs.deleteCustomBot(ctx, false, bot.id)
                                            refreshTick++
                                            Toast.makeText(ctx, t("Deleted ${bot.mentionTag()}", "${bot.mentionTag()} हटाया"), Toast.LENGTH_SHORT).show()
                                        }) { Text(t("Del", "हटाएँ"), color = BrandPalette.Red, fontSize = 12.sp) }
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (guest || zeroHistory) {
                            item {
                                GlassCard(borderColor = BrandPalette.Orange.copy(alpha = 0.45f)) {
                                    Text(
                                        t(
                                            "Mission Board history is paused while Private Mode or Zero History Tracking is enabled.",
                                            "निजी मोड या ज़ीरो हिस्ट्री चालू होने पर मिशन इतिहास बंद है।"
                                        ),
                                        color = c.orangeText,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        } else if (missions.isEmpty()) {
                            item {
                                GlassCard {
                                    Text(t("No bot missions recorded yet", "अभी कोई मिशन नहीं है"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                    Spacer(Modifier.height(4.dp))
                                    Text(t("Run any coworker in Agent to track live status, handoffs & outcomes here.", "किसी भी बॉट को चलाएँ — उसकी स्थिति यहाँ दिखेगी।"), color = c.textMuted, fontSize = 12.sp)
                                }
                            }
                        } else {
                            item {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton(onClick = { BotTeamPrefs.clearMissions(ctx); refreshTick++ }) {
                                        Text(t("Clear Missions", "मिशन साफ़ करें"), color = BrandPalette.Red, fontSize = 12.sp)
                                    }
                                }
                            }
                            items(missions, key = { it.id }) { m ->
                                val stColor = when (m.status) {
                                    "completed" -> BrandPalette.Emerald
                                    "running", "awaiting_approval", "paused" -> BrandPalette.Orange
                                    "failed", "timed_out" -> BrandPalette.Red
                                    else -> BrandPalette.Cyan
                                }
                                GlassCard(onClick = { onRunBot(m.botId, m.goal) }) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusPill(m.status.uppercase(), stColor)
                                        Text("@${m.botId}", color = c.cyanText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        if (m.handoffFromBotId.isNotEmpty()) {
                                            Text("← @${m.handoffFromBotId}", color = c.orangeText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(m.goal, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    if (m.summary.isNotEmpty()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(m.summary, color = c.textMuted, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item {
                            GlassCard(borderColor = BrandPalette.Orange.copy(alpha = 0.4f)) {
                                Text(t("Android Architecture & Honest Limits", "Android सीमाएँ (स्पष्ट जानकारी)"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    t(
                                        "Unlike desktop Docker/VM agent tools (OpenMausBot, rakazo, 5dive), browserOS runs natively inside Android's sandbox with zero shell/VM access and no unattended background WebViews. Use Workflows for approval-gated steps and Page Watch for pinned read-only HTTPS title checks.",
                                        "डेस्कटॉप Docker/VM टूल्स के विपरीत, browserOS सुरक्षित Android सैंडबॉक्स में बिना शेल या बैकग्राउंड WebView के चलता है।"
                                    ),
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp
                                )
                            }
                        }
                        item {
                            GlassCard(onClick = onOpenWorkflows) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t("Automation Studio (Workflows)", "ऑटोमेशन स्टूडियो (वर्कफ़्लो)"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                        Text(t("Dry-run & approval-resumable multi-step templates", "ड्राई-रन व अनुमति वाले वर्कफ़्लो"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                    StatusPill("OPEN", BrandPalette.Cyan)
                                }
                            }
                        }
                        item {
                            GlassCard(onClick = onOpenWatches) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t("Page Watch & Cron Jobs", "पेज वॉच व क्रॉन जॉब्स"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                        Text(
                                            t("$watchCount enabled watch(es) · $activeJobCount OS JobScheduler job(s)", "$watchCount सक्रिय वॉच · $activeJobCount जॉब"),
                                            color = c.textMuted, fontSize = 12.sp
                                        )
                                    }
                                    StatusPill(if (zeroHistory) "PAUSED" else "ACTIVE", if (zeroHistory) BrandPalette.Orange else BrandPalette.Emerald)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    memoryBot?.let { bot ->
        var draftNote by remember(bot.id) { mutableStateOf("") }
        val notes = remember(bot.id, refreshTick, guest, zeroHistory) {
            BotTeamPrefs.loadMemoryStore(ctx, guest).listNotes(bot.id)
        }
        AlertDialog(
            onDismissRequest = { memoryBot = null },
            containerColor = c.surfaceElevated,
            title = { Text("${bot.name} (${bot.mentionTag()}) Memory", color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (guest || zeroHistory || !bot.persistMemory) {
                        Text(
                            t(
                                "Persistent memory is disabled for this coworker (Private Mode, Zero History, or stateless bot).",
                                "इस बॉट की स्थायी मेमोरी बंद है।"
                            ),
                            color = c.orangeText,
                            fontSize = 12.sp
                        )
                    } else {
                        OutlinedTextField(
                            value = draftNote,
                            onValueChange = { draftNote = it },
                            singleLine = false,
                            maxLines = 3,
                            label = { Text(t("Add scoped preference / fact", "इस बॉट के लिए नियम या तथ्य जोड़ें")) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val err = BotTeamPrefs.addBotNote(ctx, false, bot.id, draftNote)
                                if (err == null) {
                                    draftNote = ""
                                    refreshTick++
                                } else {
                                    Toast.makeText(ctx, err, Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = draftNote.isNotBlank(),
                            colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(t("Save to ${bot.mentionTag()}", "सहेजें"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                        if (notes.isEmpty()) {
                            Text(t("No saved memory entries yet.", "अभी कोई मेमोरी नहीं है।"), color = c.textMuted, fontSize = 12.sp)
                        } else {
                            notes.forEach { n ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = c.surface,
                                    border = BorderStroke(0.6.dp, c.border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(modifier = Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(n.text, color = c.text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                        TextButton(onClick = {
                                            BotTeamPrefs.removeBotNote(ctx, false, bot.id, n.id)
                                            refreshTick++
                                        }) { Text("×", color = BrandPalette.Red, fontSize = 16.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                if (!guest && !zeroHistory && bot.persistMemory && notes.isNotEmpty()) {
                    TextButton(onClick = { BotTeamPrefs.clearBotNotes(ctx, false, bot.id); refreshTick++ }) {
                        Text(t("Wipe", "मिटाएँ"), color = BrandPalette.Red)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { memoryBot = null }) { Text(t("Close", "बंद करें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (showCreateBot) {
        var handle by remember { mutableStateOf("") }
        var name by remember { mutableStateOf("") }
        var role by remember { mutableStateOf("") }
        var instructions by remember { mutableStateOf("") }
        var domains by remember { mutableStateOf("") }
        var maxStepsText by remember { mutableStateOf("8") }
        var persistMem by remember { mutableStateOf(true) }
        var errMsg by remember { mutableStateOf("") }
        val selectableTools = remember {
            listOf("search_web", "open_url", "read_page", "extract_links", "extract_table",
                "compare_pages", "summarize_content", "create_note", "save_article", "export_report",
                "list_tabs", "search_local_files", "get_download_status")
        }
        val chosenTools = remember { mutableStateListOf("read_page", "summarize_content", "create_note") }

        AlertDialog(
            onDismissRequest = { showCreateBot = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Create Custom Coworker", "नया बॉट बनाएँ"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    OutlinedTextField(value = handle, onValueChange = { handle = it; errMsg = "" }, singleLine = true, label = { Text(t("Handle (e.g. legal_reader)", "हैंडल")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = name, onValueChange = { name = it; errMsg = "" }, singleLine = true, label = { Text(t("Display Name", "नाम")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = role, onValueChange = { role = it }, singleLine = true, label = { Text(t("Short Role", "भूमिका")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = instructions, onValueChange = { instructions = it; errMsg = "" }, minLines = 2, maxLines = 4, label = { Text(t("Instructions (no scripts/bypasses)", "निर्देश")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = domains, onValueChange = { domains = it }, singleLine = true, label = { Text(t("Domain limit (optional, comma-sep)", "डोमेन सीमा (वैकल्पिक)")) }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = maxStepsText, onValueChange = { maxStepsText = it }, singleLine = true, label = { Text(t("Max steps (1–20)", "अधिकतम चरण")) }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = persistMem, onCheckedChange = { persistMem = it })
                        Text(t("Allow bot-scoped memory (when Zero History OFF)", "बॉट-मेमोरी अनुमति"), color = c.text, fontSize = 12.sp)
                    }
                    Text(t("Permitted safe tools:", "अनुमत टूल्स:"), color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    selectableTools.forEach { toolName ->
                        val checked = chosenTools.contains(toolName)
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                if (checked) chosenTools.remove(toolName) else chosenTools.add(toolName)
                            },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = checked, onCheckedChange = {
                                if (it && !checked) chosenTools.add(toolName) else if (!it) chosenTools.remove(toolName)
                            })
                            Text(toolName, color = c.text, fontSize = 12.sp)
                        }
                    }
                    if (errMsg.isNotEmpty()) {
                        Text(errMsg, color = BrandPalette.Red, fontSize = 11.5.sp)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showCreateBot = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    val domSet = domains.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    val steps = maxStepsText.trim().toIntOrNull() ?: 8
                    val profile = AgentStudio.Profile(
                        handle, name.trim(), role.trim().ifEmpty { "Custom browser coworker" }, "",
                        instructions.trim().ifEmpty { "Assist concisely using only permitted tools." },
                        steps, persistMem, AgentMode.COPILOT, domSet, true, *chosenTools.toTypedArray()
                    )
                    val err = BotTeamPrefs.saveCustomBot(ctx, false, profile)
                    if (err != null) {
                        errMsg = err
                    } else {
                        refreshTick++
                        showCreateBot = false
                        Toast.makeText(ctx, "Created ${profile.mentionTag()}", Toast.LENGTH_SHORT).show()
                    }
                }) { Text(t("Create", "बनाएँ"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}
