package `in`.devos.browser.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.CronBotScheduler
import `in`.devos.browser.engine.ItemComparison
import `in`.devos.browser.engine.PageWatchStore
import `in`.devos.browser.engine.TaskChecklist
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.storage.DevOsDb
import kotlinx.coroutines.launch

@Composable
fun KnowledgeComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val db = remember { DevOsDb.get(ctx) }
    val prefs = remember { ctx.getSharedPreferences("devos_workspace_prefs", Context.MODE_PRIVATE) }
    val appPrefs = remember { ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE) }
    val zeroHistory = remember { appPrefs.getBoolean("no_history_tracking", true) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    fun t(en: String, hi: String) = if (hindi) hi else en

    var tabIdx by remember { mutableIntStateOf(0) } // 0=Library, 1=Compare, 2=Checklists, 3=Watches
    var query by remember { mutableStateOf("") }
    var filterKind by remember { mutableStateOf("all") }
    var filterCollection by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showNewNote by remember { mutableStateOf(false) }
    var readingItem by remember { mutableStateOf<DevOsDb.KnowledgeItem?>(null) }

    // Compare selection
    val compareSelected = remember { mutableStateListOf<Long>() }
    var compareResult by remember { mutableStateOf<ItemComparison.Summary?>(null) }

    // Checklists
    var checklistGoalInput by remember { mutableStateOf("") }
    var checklists by remember {
        mutableStateOf(
            if (zeroHistory) emptyList()
            else prefs.getStringSet("checklists_v1", emptySet()).orEmpty()
                .mapNotNull { TaskChecklist.deserialize(it) }
                .sortedByDescending { it.createdAtMs }
        )
    }

    fun persistChecklists(next: List<TaskChecklist.Checklist>) {
        checklists = next
        if (!zeroHistory) {
            prefs.edit().putStringSet("checklists_v1", next.map { TaskChecklist.serialize(it) }.toSet()).apply()
        }
    }

    // Page Watches (single source of truth in CronBotScheduler)
    var watchUrl by remember { mutableStateOf("") }
    var watchLabel by remember { mutableStateOf("") }
    var watchMins by remember { mutableStateOf("360") }
    var watchConsent by remember { mutableStateOf(false) }
    var watchError by remember { mutableStateOf("") }
    var watches by remember { mutableStateOf(CronBotScheduler.loadWatches(ctx)) }

    fun refreshWatches() {
        watches = CronBotScheduler.loadWatches(ctx)
    }

    val allItems = remember(query, refreshTick) { db.searchKnowledge(query.trim(), 150) }
    val collections = remember(allItems) {
        allItems.flatMap { it.tags.split(",") }.map { it.trim() }.filter { it.isNotEmpty() }.distinct().sorted()
    }
    val itemsList = remember(allItems, filterKind, filterCollection) {
        allItems.filter {
            (filterKind == "all" || it.kind.equals(filterKind, ignoreCase = true)) &&
                (filterCollection.isEmpty() || it.tags.split(",").map { tag -> tag.trim() }.contains(filterCollection))
        }
    }

    fun copyText(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, t("Copied", "कॉपी हुआ"), Toast.LENGTH_SHORT).show()
    }

    AmbientScaffold {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
                ComposeTopBar(
                    title = t("Collections & Tasks", "कलेक्शन व कार्य"),
                    subtitle = t("Saved items, compare, checklists & watches", "सहेजे लेख, तुलना, चेकलिस्ट व वॉच"),
                    onBack = onBack,
                    trailing = {
                        if (tabIdx == 0) {
                            Surface(
                                modifier = Modifier.height(34.dp).clip(CircleShape).clickable { showNewNote = true },
                                shape = CircleShape,
                                color = Color.Transparent
                            ) {
                                Box(modifier = Modifier.background(BrandPalette.BrandGradient).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                                    Text(t("+ Note", "+ नोट"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                )

                AppleSegmentedControl(
                    options = listOf(
                        t("Library", "सहेजे"),
                        t("Compare", "तुलना"),
                        t("Lists", "सूची"),
                        t("Watch", "वॉच")
                    ),
                    selectedIndex = tabIdx,
                    onSelect = { tabIdx = it },
                    modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp),
                    height = 36.dp
                )

                when (tabIdx) {
                    0 -> {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 6.dp),
                            placeholder = { Text(t("Search articles, notes, collections…", "लेख, नोट्स व कलेक्शन खोजें…"), color = c.textMuted, fontSize = 14.sp) },
                            leadingIcon = { Icon(painterResource(R.drawable.search), contentDescription = null, tint = c.textMuted, modifier = Modifier.size(18.dp)) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = c.surface, unfocusedContainerColor = c.surface,
                                focusedBorderColor = c.accent.copy(alpha = 0.6f), unfocusedBorderColor = c.border,
                                focusedTextColor = c.text, unfocusedTextColor = c.text
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf("all" to t("All", "सभी"), "article" to t("Articles", "लेख"), "note" to t("Notes", "नोट्स"), "report" to t("Reports", "रिपोर्ट")).forEach { (k, lbl) ->
                                val sel = filterKind == k
                                FilterChip(selected = sel, onClick = { filterKind = k }, label = { Text(lbl, fontSize = 12.sp) })
                            }
                            collections.take(8).forEach { col ->
                                val sel = filterCollection == col
                                FilterChip(selected = sel, onClick = { filterCollection = if (sel) "" else col }, label = { Text("#$col", fontSize = 12.sp) })
                            }
                        }

                        if (itemsList.isNotEmpty() && filterCollection.isNotEmpty()) {
                            TextButton(
                                onClick = {
                                    val exportMd = buildString {
                                        append("# Collection: ").append(filterCollection).append("\n\n")
                                        itemsList.forEach {
                                            append("## ").append(it.title).append('\n')
                                            if (it.url.isNotEmpty()) append("Source: ").append(it.url).append('\n')
                                            append(it.body).append("\n\n")
                                        }
                                    }
                                    copyText("Collection $filterCollection", exportMd)
                                },
                                modifier = Modifier.padding(horizontal = 12.dp)
                            ) {
                                Text(t("Export #$filterCollection as Markdown", "#$filterCollection निर्यात करें"), color = c.cyanText, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        if (itemsList.isEmpty()) {
                            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                GlassCard {
                                    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        TintedIconBadge(R.drawable.book, BrandPalette.Cyan, size = 48.dp)
                                        Spacer(Modifier.height(10.dp))
                                        Text(t("Nothing saved here yet", "यहाँ अभी कुछ नहीं है"), color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                                        Spacer(Modifier.height(4.dp))
                                        Text(t("Save pages from Reader/Page Actions or tap '+ Note'.", "पेज सहेजें या '+ नोट' दबाएँ।"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(itemsList, key = { it.id }) { item ->
                                    val badgeColor = when (item.kind.lowercase()) {
                                        "article" -> BrandPalette.Emerald
                                        "report" -> BrandPalette.Orange
                                        else -> BrandPalette.Cyan
                                    }
                                    GlassCard(onClick = { readingItem = item }) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            StatusPill(item.kind.uppercase(), badgeColor)
                                            if (item.tags.isNotBlank()) {
                                                Spacer(Modifier.width(6.dp))
                                                Text("#${item.tags}", color = c.cyanText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            Spacer(Modifier.weight(1f))
                                            TextButton(onClick = {
                                                val backup = item
                                                db.deleteKnowledge(item.id)
                                                refreshTick++
                                                scope.launch {
                                                    val res = snackbarHostState.showSnackbar(
                                                        message = t("Deleted '${backup.title}'", "'${backup.title}' हटाया गया"),
                                                        actionLabel = t("Undo", "वापस लाएँ"),
                                                        duration = SnackbarDuration.Short
                                                    )
                                                    if (res == SnackbarResult.ActionPerformed) {
                                                        db.addKnowledge(backup.kind, backup.title, backup.url, backup.body, backup.tags)
                                                        refreshTick++
                                                    }
                                                }
                                            }) {
                                                Text(t("Delete", "हटाएँ"), color = c.textMuted, fontSize = 11.5.sp)
                                            }
                                        }
                                        Text(item.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Spacer(Modifier.height(3.dp))
                                        Text(item.body.replace('\n', ' ').trim(), color = c.textMuted, fontSize = 12.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
                            item {
                                GlassCard {
                                    Text(t("Select 2 or more saved items to compare", "तुलना के लिए 2 या अधिक सहेजे आइटम चुनें"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                    Spacer(Modifier.height(4.dp))
                                    Text(t("Shows source links, saved dates, detected fees, contacts, and labels missing fields honestly.", "स्रोत लिंक, दिनांक, शुल्क और अधूरी जानकारी स्पष्ट दिखती है।"), color = c.textMuted, fontSize = 12.sp)
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            val chosen = allItems.filter { compareSelected.contains(it.id) }.map {
                                                ItemComparison.Entry(it.title, it.url, it.body, it.tags, it.updatedAt)
                                            }
                                            compareResult = ItemComparison.compare(chosen)
                                        },
                                        enabled = compareSelected.size >= 2,
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(t("Compare (${compareSelected.size} selected)", "तुलना करें (${compareSelected.size})"), fontWeight = FontWeight.Bold) }
                                }
                            }
                            items(allItems, key = { "cmp-${it.id}" }) { item ->
                                val checked = compareSelected.contains(item.id)
                                GlassCard(onClick = {
                                    if (checked) compareSelected.remove(item.id) else compareSelected.add(item.id)
                                }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = checked, onCheckedChange = {
                                            if (it && !checked) compareSelected.add(item.id)
                                            else if (!it) compareSelected.remove(item.id)
                                        })
                                        Spacer(Modifier.width(6.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(item.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(item.url.ifBlank { t("No source link", "कोई लिंक नहीं") }, color = c.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                GlassCard {
                                    if (zeroHistory) {
                                        Text(t("Checklists are not persisted while Zero History Tracking is ON.", "ज़ीरो हिस्ट्री चालू होने पर चेकलिस्ट सहेजी नहीं जाती।"), color = c.orangeText, fontSize = 12.sp)
                                        Spacer(Modifier.height(6.dp))
                                    }
                                    OutlinedTextField(
                                        value = checklistGoalInput,
                                        onValueChange = { checklistGoalInput = it },
                                        singleLine = true,
                                        label = { Text(t("Goal (e.g. Renew passport, Compare phones)", "लक्ष्य लिखें")) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Button(
                                        onClick = {
                                            val g = checklistGoalInput.trim()
                                            if (g.isNotEmpty()) {
                                                val created = TaskChecklist.breakDownGoal(g, System.currentTimeMillis())
                                                persistChecklists(listOf(created) + checklists)
                                                checklistGoalInput = ""
                                            }
                                        },
                                        enabled = checklistGoalInput.isNotBlank(),
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(t("Create Starter Checklist", "चेकलिस्ट बनाएँ"), fontWeight = FontWeight.Bold) }
                                }
                            }
                            items(checklists, key = { it.id }) { cl ->
                                GlassCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(cl.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                        StatusPill("${cl.completedCount()}/${cl.items.size} (${cl.progressPercent()}%)", BrandPalette.Emerald)
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    cl.items.forEach { itItem ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().clickable {
                                                persistChecklists(checklists.map { old -> if (old.id == cl.id) TaskChecklist.toggleItem(old, itItem.id) else old })
                                            }.padding(vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(checked = itItem.completed, onCheckedChange = {
                                                persistChecklists(checklists.map { old -> if (old.id == cl.id) TaskChecklist.toggleItem(old, itItem.id) else old })
                                            })
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    itItem.text,
                                                    color = if (itItem.completed) c.textMuted else c.text,
                                                    fontSize = 12.5.sp,
                                                    textDecoration = if (itItem.completed) TextDecoration.LineThrough else TextDecoration.None
                                                )
                                                Text(
                                                    if (itItem.completed) t("DONE (user confirmed)", "पूर्ण")
                                                    else if (itItem.suggested) t("SUGGESTED (not yet done)", "सुझाव")
                                                    else t("USER TASK", "कार्य"),
                                                    color = if (itItem.completed) c.emeraldText else c.orangeText,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                    TextButton(onClick = { persistChecklists(checklists.filterNot { it.id == cl.id }) }) {
                                        Text(t("Remove List", "सूची हटाएँ"), color = BrandPalette.Red, fontSize = 11.5.sp)
                                    }
                                }
                            }
                        }
                    }

                    3 -> {
                        val todayKey = remember { PageWatchStore.todayUtcKey(System.currentTimeMillis()) }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            item {
                                GlassCard(borderColor = BrandPalette.Orange.copy(alpha = 0.4f)) {
                                    Text(t("Page Watch (Consent-Gated)", "पेज वॉच (अनुमति-आधारित)"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        t(
                                            "Runs pinned public HTTPS HTML <title> checks via JobScheduler (min 60m, max ${PageWatchStore.MAX_DAILY_CHECKS}/day enforced at runtime). First check records a baseline. While Zero History is ON, jobs are NOT scheduled and no reminders fire.",
                                            "JobScheduler सुरक्षित HTTPS शीर्षक जाँच करता है (न्यूनतम 60 मिनट, अधिकतम ${PageWatchStore.MAX_DAILY_CHECKS}/दिन)। पहली जाँच बेसलाइन है। ज़ीरो हिस्ट्री चालू होने पर कोई जॉब या रिमाइंडर नहीं चलता।"
                                        ),
                                        color = c.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    OutlinedTextField(value = watchLabel, onValueChange = { watchLabel = it }, singleLine = true, label = { Text(t("Name", "नाम")) }, modifier = Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(value = watchUrl, onValueChange = { watchUrl = it; watchError = "" }, singleLine = true, label = { Text("Public HTTPS URL") }, modifier = Modifier.fillMaxWidth())
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedTextField(value = watchMins, onValueChange = { watchMins = it }, singleLine = true, label = { Text(t("Interval (min ≥${PageWatchStore.MIN_INTERVAL_MINUTES})", "अंतराल (मिनट ≥${PageWatchStore.MIN_INTERVAL_MINUTES})")) }, modifier = Modifier.fillMaxWidth())
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                                        Checkbox(checked = watchConsent, onCheckedChange = { watchConsent = it; watchError = "" })
                                        Text(t("I consent to periodic HTTPS checks of this public URL.", "मैं इस सार्वजनिक लिंक की नियमित जाँच की अनुमति देता/देती हूँ।"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                    if (watchError.isNotEmpty()) {
                                        Text(watchError, color = BrandPalette.Red, fontSize = 11.5.sp)
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Button(
                                        onClick = {
                                            val cleanUrl = watchUrl.trim()
                                            val err = PageWatchStore.validateNewWatch(cleanUrl, watchConsent)
                                            if (err != null) {
                                                watchError = err
                                            } else {
                                                val mins = PageWatchStore.clampInterval(watchMins.trim().toIntOrNull() ?: 360)
                                                val lbl = watchLabel.trim().ifEmpty { PrivacyEngine.hostOf(cleanUrl) }
                                                val draft = PageWatchStore.Watch(
                                                    "w-${System.currentTimeMillis()}-${System.nanoTime() and 0xFFFF}", 1, lbl, cleanUrl, mins,
                                                    true, true, PageWatchStore.ScheduleState.DISABLED,
                                                    "", 0L, "", 0, ""
                                                )
                                                val saved = CronBotScheduler.addWatch(ctx, draft)
                                                refreshWatches()
                                                watchUrl = ""; watchLabel = ""; watchConsent = false
                                                Toast.makeText(ctx, saved.statusLabel(), Toast.LENGTH_LONG).show()
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                        modifier = Modifier.fillMaxWidth()
                                    ) { Text(t("Add Watch", "वॉच जोड़ें"), fontWeight = FontWeight.Bold) }
                                }
                            }
                            items(watches, key = { it.id }) { w ->
                                val statusColor = when (w.scheduleState) {
                                    PageWatchStore.ScheduleState.ACTIVE -> BrandPalette.Emerald
                                    PageWatchStore.ScheduleState.SCHEDULE_FAILED, PageWatchStore.ScheduleState.UNSUPPORTED_URL -> BrandPalette.Red
                                    else -> BrandPalette.Orange
                                }
                                val countToday = if (w.lastDayKey == todayKey) w.checksToday else 0
                                GlassCard {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(w.label, color = c.text, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("Job slot #${w.jobSlot} · ${countToday}/${w.maxChecksPerDay()} today", color = c.textMuted, fontSize = 10.5.sp)
                                        }
                                        Switch(
                                            checked = w.enabled,
                                            onCheckedChange = { enableNext ->
                                                val updated = CronBotScheduler.setWatchEnabled(ctx, w.id, enableNext)
                                                refreshWatches()
                                                if (updated != null) {
                                                    Toast.makeText(ctx, updated.statusLabel(), Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            modifier = Modifier.semantics {
                                                contentDescription = t("Enable watch ${w.label}", "${w.label} वॉच चालू करें")
                                            }
                                        )
                                        TextButton(onClick = {
                                            CronBotScheduler.removeWatch(ctx, w.id)
                                            refreshWatches()
                                        }) {
                                            Text(t("Remove", "हटाएँ"), color = BrandPalette.Red, fontSize = 11.5.sp)
                                        }
                                    }
                                    Text(w.url, color = c.cyanText, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Spacer(Modifier.height(3.dp))
                                    StatusPill(w.scheduleState.name, statusColor)
                                    Spacer(Modifier.height(2.dp))
                                    Text(w.statusLabel(), color = c.textMuted, fontSize = 11.sp)
                                    if (w.lastOutcome.isNotEmpty() || w.lastTitle.isNotEmpty()) {
                                        Text(
                                            buildString {
                                                if (w.lastOutcome.isNotEmpty()) append("Last: ").append(w.lastOutcome)
                                                if (w.lastTitle.isNotEmpty()) append(" · \"").append(w.lastTitle.take(60)).append("\"")
                                            },
                                            color = c.textMuted, fontSize = 10.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp))
        }
    }

    if (showNewNote) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var collection by remember { mutableStateOf(filterCollection) }
        AlertDialog(
            onDismissRequest = { showNewNote = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("New Note / Collection Item", "नया नोट"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true, label = { Text(t("Title", "शीर्षक")) })
                    OutlinedTextField(value = collection, onValueChange = { collection = it }, singleLine = true, label = { Text(t("Collection / project tag", "कलेक्शन टैग")) })
                    OutlinedTextField(value = body, onValueChange = { body = it }, minLines = 4, maxLines = 8, label = { Text(t("Note text", "विवरण")) })
                }
            },
            dismissButton = { TextButton(onClick = { showNewNote = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank() || body.isNotBlank()) {
                        db.addKnowledge("note", title.trim().ifEmpty { t("Untitled Note", "नोट") }, "", body.trim(), collection.trim().ifEmpty { "note" })
                        refreshTick++
                    }
                    showNewNote = false
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    compareResult?.let { cmp ->
        AlertDialog(
            onDismissRequest = { compareResult = null },
            containerColor = c.surfaceElevated,
            title = { Text(t("Comparison Summary", "तुलना सारांश"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(modifier = Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                    MiniMarkdownText(markdown = cmp.markdown, baseColor = c.text, fontSize = 13.sp, onOpenUrl = { u -> if (PrivacyEngine.isPublicHttpsUrl(u)) onOpenUrl(u) })
                }
            },
            dismissButton = {
                TextButton(onClick = { copyText("browserOS Comparison", cmp.markdown) }) { Text(t("Copy Markdown", "कॉपी करें"), color = c.cyanText) }
            },
            confirmButton = { TextButton(onClick = { compareResult = null }) { Text(t("Close", "बंद करें"), color = c.accent) } }
        )
    }

    readingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { readingItem = null },
            containerColor = c.surfaceElevated,
            title = { Text(item.title, color = c.text, fontWeight = FontWeight.Bold, maxLines = 2) },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (item.url.isNotBlank()) {
                        Text(item.url, color = c.cyanText, fontSize = 11.5.sp)
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(item.body, color = c.text, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { copyText(item.title, item.body) }) { Text(t("Copy", "कॉपी"), color = c.cyanText) }
            },
            confirmButton = {
                Row {
                    if (item.url.startsWith("https://")) {
                        TextButton(onClick = { readingItem = null; onOpenUrl(item.url) }) {
                            Text(t("Open URL", "खोलें"), color = c.orangeText, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(onClick = { readingItem = null }) { Text(t("Close", "बंद करें"), color = c.accent) }
                }
            }
        )
    }
}
