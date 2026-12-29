package `in`.devos.browser.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.*
import `in`.devos.browser.ai.AiProvider
import `in`.devos.browser.ai.DeviceCapabilityManager
import `in`.devos.browser.ai.EmbeddedLlamaRuntime
import `in`.devos.browser.ai.LocalModelManager
import `in`.devos.browser.ai.NativeInferenceRuntime
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.ui.AgentScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.lang.ref.WeakReference
import java.util.*

object AgentHostBridge {
    @Volatile
    private var ref: WeakReference<AgentScreen.Bridge>? = null

    @JvmStatic
    fun register(bridge: AgentScreen.Bridge?) {
        ref = if (bridge == null) null else WeakReference(bridge)
    }

    fun get(): AgentScreen.Bridge? = ref?.get()
}

@Composable
fun AgentComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    initialGoal: String = "",
    autoStart: Boolean = false,
    initialBotId: String = "",
    onBack: () -> Unit,
    onOpenModels: () -> Unit = {},
    onOpenBotTeam: () -> Unit = {}
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val scope = rememberCoroutineScope()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val listState = rememberLazyListState()
    val provider = remember(guest) { AiProvider(ctx, guest) }
    val modelMgr = remember { LocalModelManager(ctx) }
    val runtime = remember { EmbeddedLlamaRuntime.get() }
    val store = remember { AgentLearningStore(ctx) }
    val studio = remember(guest) { BotTeamPrefs.loadStudio(ctx, guest) }
    val runner = remember(hindi, guest) {
        AgentTaskRunner(ctx, hindi, guest, provider, runtime, store, mainHandler, scope)
    }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var activeBotId by remember(initialBotId) {
        val candidate = initialBotId.ifBlank { BotTeamPrefs.defaultBotId(ctx) }
        mutableStateOf(if (studio.get(candidate) != null) candidate else "research")
    }
    val activeBot = studio.get(activeBotId) ?: studio.get("research")!!
    var handoffReportItem by remember { mutableStateOf<AgentFeedItem?>(null) }

    var embeddedLoaded by remember { mutableStateOf(runtime.isModelLoaded) }
    var selectedKind by remember {
        mutableStateOf(if (runtime.isModelLoaded) AiProvider.Kind.LOCAL else provider.selectedKind)
    }
    var loadingModelName by remember { mutableStateOf<String?>(null) }

    val modes = remember { listOf(AgentMode.ASSISTANT, AgentMode.COPILOT, AgentMode.RESEARCH) }
    var modeIdx by remember { mutableIntStateOf(AgentMode.COPILOT.ordinal.coerceIn(0, 2)) }
    var goalInput by remember { mutableStateOf(if (autoStart) "" else initialGoal) }
    var autoStarted by remember { mutableStateOf(false) }

    var showOverflowMenu by remember { mutableStateOf(false) }
    var showProviderPicker by remember { mutableStateOf(false) }
    var showScopeDialog by remember { mutableStateOf(false) }
    var showCitations by remember { mutableStateOf(false) }
    var taskScope by remember {
        val activeUrl = AgentHostBridge.get()?.currentUrl().orEmpty()
        val host = if (PrivacyEngine.isPublicHttpsUrl(activeUrl)) PrivacyEngine.hostOf(activeUrl) else ""
        mutableStateOf(
            if (host.isNotEmpty()) TaskScopeConfig(domainsText = host, allowAnyDomain = false)
            else TaskScopeConfig(domainsText = "", allowAnyDomain = true)
        )
    }
    var configKind by remember { mutableStateOf<AiProvider.Kind?>(null) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var showTeachDialog by remember { mutableStateOf(false) }
    var showPlaybooksDialog by remember { mutableStateOf(false) }
    var showRecentDialog by remember { mutableStateOf(false) }
    var showCronDialog by remember { mutableStateOf(false) }

    val running = runner.isRunning
    val paused = runner.paused
    val reduceMotion = rememberReduceMotion()
    val zeroHistoryActive = remember(guest, running) { guest || runner.isZeroHistoryEnabled() }

    val engineDisplayName = remember(embeddedLoaded, selectedKind, loadingModelName) {
        if (loadingModelName != null) {
            t("Loading…", "लोड हो रहा…")
        } else if (selectedKind == AiProvider.Kind.LOCAL && embeddedLoaded) {
            val raw = runtime.loadedModelPath()?.let { File(it).name }
                ?: modelMgr.activeModel?.name ?: "On-Device AI"
            raw.replace(".gguf", "", ignoreCase = true)
                .replace("-instruct-q4_k_m", "", ignoreCase = true)
                .replace("-q4_k_m", "", ignoreCase = true)
                .replace("-", " ")
        } else if (selectedKind == AiProvider.Kind.LOCAL) {
            t("Local AI (pick model)", "लोकल AI (चुनें)")
        } else if (selectedKind == AiProvider.Kind.OFFLINE) {
            t("Offline Tools", "ऑफ़लाइन टूल्स")
        } else {
            selectedKind.label(hindi)
        }
    }
    val isOnDeviceLive = selectedKind == AiProvider.Kind.LOCAL && embeddedLoaded
    val isCloudProvider = remember(embeddedLoaded, selectedKind) { runner.isCloudProvider(selectedKind) }
    val liveDisclosure = remember(embeddedLoaded, selectedKind) { runner.disclosureFor(selectedKind) }

    fun copyToClipboard(label: String, text: String) {
        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, t("Copied", "कॉपी किया गया"), Toast.LENGTH_SHORT).show()
    }

    fun shareReport(text: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            ctx.startActivity(Intent.createChooser(i, t("Share report", "रिपोर्ट शेयर करें")))
        } catch (_: Exception) {}
    }

    fun loadDownloadedModel(model: LocalModelManager.DownloadableModel) {
        val modelFile = modelMgr.fileFor(model.filename)
        if (!modelFile.isFile) {
            Toast.makeText(ctx, t("Download this model first.", "पहले यह मॉडल डाउनलोड करें।"), Toast.LENGTH_SHORT).show()
            return
        }
        modelMgr.activeModelId = model.id
        provider.selectedKind = AiProvider.Kind.LOCAL
        provider.setEndpoint(AiProvider.Kind.LOCAL, "embedded://${model.id}")
        provider.setModel(AiProvider.Kind.LOCAL, model.name)
        if (runtime.isModelLoaded && modelFile.absolutePath == runtime.loadedModelPath()) {
            embeddedLoaded = true
            selectedKind = AiProvider.Kind.LOCAL
            return
        }
        loadingModelName = model.name
        scope.launch(Dispatchers.IO) {
            val dev = DeviceCapabilityManager.inspect(ctx)
            val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
            val ctxSize = if (dev.availRamMb >= 2400) 2048 else 1024
            val ok = runtime.loadModel(NativeInferenceRuntime.ModelConfig(modelFile.absolutePath, ctxSize, threads, false))
            scope.launch(Dispatchers.Main) {
                loadingModelName = null
                embeddedLoaded = ok && runtime.isModelLoaded
                if (embeddedLoaded) {
                    selectedKind = AiProvider.Kind.LOCAL
                    Toast.makeText(ctx, "${model.name} ready", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(ctx, t("Not enough free RAM to load model", "मॉडल लोड करने के लिए पर्याप्त RAM नहीं"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    fun triggerStart(rawGoal: String = goalInput, handoffPacket: AgentHandoff.WorkPacket? = null, botOverride: AgentStudio.Profile? = null) {
        val trimmed = rawGoal.trim()
        if (trimmed.isEmpty() || runner.isRunning) return
        if (loadingModelName != null) {
            Toast.makeText(
                ctx,
                t("Model is still loading — try again in a second.", "मॉडल लोड हो रहा है — कृपया एक क्षण प्रतीक्षा करें।"),
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val baseBot = botOverride ?: activeBot
        val route = if (handoffPacket == null) studio.parseMention(trimmed, baseBot) else AgentStudio.MentionRoute(baseBot, trimmed, false)
        val chosenBot = route.bot ?: baseBot
        val goal = route.cleanedGoal.ifBlank { trimmed }
        if (chosenBot.id != activeBotId) {
            activeBotId = chosenBot.id
            BotTeamPrefs.setDefaultBotId(ctx, guest, chosenBot.id)
        }
        goalInput = ""
        val chosenMode = if (route.mentioned) chosenBot.defaultMode else modes[modeIdx.coerceIn(0, modes.lastIndex)]
        val useEmbeddedNow = selectedKind == AiProvider.Kind.LOCAL && runtime.isModelLoaded
        val runEngineLabel = when {
            useEmbeddedNow -> engineDisplayName
            selectedKind == AiProvider.Kind.OFFLINE || (selectedKind.requiresKey() && provider.getApiKey(selectedKind).isEmpty()) ||
                (selectedKind == AiProvider.Kind.LOCAL && !runtime.isModelLoaded && provider.getEndpoint(selectedKind).startsWith("embedded://")) ->
                t("Offline Tools", "ऑफ़लाइन टूल्स")
            else -> selectedKind.label(hindi)
        }
        runner.startGoal(goal, chosenMode, selectedKind, runEngineLabel, taskScope, chosenBot, handoffPacket)
    }

    LaunchedEffect(running, paused) {
        if (!running) {
            runner.elapsedSec = 0
            return@LaunchedEffect
        }
        while (running) {
            delay(1000L)
            if (!paused) runner.elapsedSec++
        }
    }

    LaunchedEffect(runner.feed.size) {
        if (runner.feed.isNotEmpty()) {
            try { listState.animateScrollToItem(runner.feed.lastIndex) } catch (_: Exception) {}
        }
    }

    DisposableEffect(Unit) {
        onDispose { runner.cancel() }
    }

    LaunchedEffect(initialGoal, autoStart) {
        if (!autoStarted && autoStart && initialGoal.isNotBlank() && !guest) {
            autoStarted = true
            triggerStart(initialGoal)
        }
    }

    fun prepareJobDraft() {
        if (guest) {
            runner.pushItem(AgentFeedItem(kind = FeedKind.NOTICE, title = t("Private Mode", "निजी मोड"), body = t("Job profile is disabled in private mode.", "निजी मोड में जॉब प्रोफ़ाइल बंद है।"), accent = BrandPalette.Orange))
            return
        }
        val p = store.loadProfile()
        if (p.isEmpty) {
            showProfileDialog = true
            return
        }
        goalInput = "Read the open job listing page, compare requirements against my Job Profile, " +
            "draft a concise tailored cover letter & answers for common application fields, " +
            "and STOP for my explicit approval before any form submission.\n\n" + p.toPromptContext()
    }

    val stateLabel = when (runner.taskState) {
        null -> t("READY", "तैयार")
        AgentTaskState.OUTCOME_UNKNOWN -> t("Outcome unknown; review required", "परिणाम अज्ञात; समीक्षा आवश्यक")
        else -> runner.taskState!!.displayLabel()
    }
    val stateAccent = when (runner.taskState) {
        null -> if (isOnDeviceLive) BrandPalette.Emerald else BrandPalette.Cyan
        AgentTaskState.COMPLETED -> BrandPalette.Emerald
        AgentTaskState.RUNNING, AgentTaskState.QUEUED -> BrandPalette.Cyan
        AgentTaskState.PAUSED, AgentTaskState.AWAITING_APPROVAL,
        AgentTaskState.CANCELLED, AgentTaskState.TIMED_OUT,
        AgentTaskState.STEP_LIMIT_REACHED, AgentTaskState.OUTCOME_UNKNOWN -> BrandPalette.Orange
        AgentTaskState.FAILED -> BrandPalette.Red
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            // Minimal Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { runner.cancel(); onBack() },
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(painterResource(R.drawable.back), contentDescription = t("Back to browser", "ब्राउज़र पर लौटें"), tint = c.text, modifier = Modifier.size(21.dp))
                }

                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .clickable { showProviderPicker = true }
                        .semantics { contentDescription = t("Select AI model or provider: $engineDisplayName", "AI मॉडल या प्रदाता चुनें: $engineDisplayName") },
                    shape = CircleShape,
                    color = c.surface,
                    border = BorderStroke(
                        0.9.dp,
                        if (isOnDeviceLive) appleSpecularBorder(c.isDark, BrandPalette.Emerald)
                        else appleSpecularBorder(c.isDark)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        if (isOnDeviceLive || running) {
                            ApplePulseDot(color = if (running) BrandPalette.Orange else BrandPalette.Emerald, size = 6.dp)
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = "$engineDisplayName ▾",
                            color = c.text,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { showOverflowMenu = true },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(painterResource(R.drawable.menu), contentDescription = t("Agent menu", "एजेंट मेन्यू"), tint = c.textMuted, modifier = Modifier.size(19.dp))
                    }
                    DropdownMenu(
                        expanded = showOverflowMenu,
                        onDismissRequest = { showOverflowMenu = false }
                    ) {
                        DropdownMenuItem(text = { Text(t("Bot Team & Missions", "बॉट टीम व मिशन")) }, onClick = { showOverflowMenu = false; onOpenBotTeam() })
                        DropdownMenuItem(text = { Text(t("Job Profile", "जॉब प्रोफ़ाइल")) }, onClick = { showOverflowMenu = false; showProfileDialog = true })
                        DropdownMenuItem(text = { Text(t("Job Draft Prompt", "आवेदन ड्राफ़्ट")) }, onClick = { showOverflowMenu = false; prepareJobDraft() })
                        DropdownMenuItem(text = { Text(t("Teach Fact", "तथ्य सिखाएँ")) }, onClick = { showOverflowMenu = false; showTeachDialog = true })
                        DropdownMenuItem(text = { Text(t("Playbooks", "प्लेबुक")) }, onClick = { showOverflowMenu = false; showPlaybooksDialog = true })
                        DropdownMenuItem(
                            text = { Text(t("History & Bot Memory", "इतिहास व बॉट मेमोरी")) },
                            onClick = { showOverflowMenu = false; showRecentDialog = true }
                        )
                        DropdownMenuItem(text = { Text(t("Cron Bot [BETA]", "क्रॉन बॉट [BETA]")) }, onClick = { showOverflowMenu = false; showCronDialog = true })
                        DropdownMenuItem(text = { Text(t("Local AI Models", "लोकल AI मॉडल")) }, onClick = { showOverflowMenu = false; onOpenModels() })
                        if (runner.feed.isNotEmpty()) {
                            DropdownMenuItem(
                                text = { Text(t("New Session", "नया सत्र"), color = BrandPalette.Red) },
                                onClick = { showOverflowMenu = false; runner.resetSession() }
                            )
                        }
                    }
                }
            }

            // Mode Control
            AppleSegmentedControl(
                options = listOf(t("Ask", "पूछें"), t("Copilot", "कोपायलट"), t("Research", "शोध")),
                selectedIndex = modeIdx.coerceIn(0, 2),
                onSelect = { modeIdx = it },
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 6.dp),
                height = 36.dp,
                useBrandGradient = true
            )

            // Provider Data-Sharing, Private/Zero-History & Task Summary Strip
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 2.dp)
                    .semantics { contentDescription = t("Task summary and provider disclosure", "कार्य सारांश और प्रदाता सूचना") },
                shape = RoundedCornerShape(12.dp),
                color = c.surface.copy(alpha = 0.9f),
                border = BorderStroke(0.7.dp, if (isCloudProvider) BrandPalette.Orange.copy(alpha = 0.45f) else c.border)
            ) {
                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatusPill(stateLabel, stateAccent)
                        if (runner.pendingApproval != null) {
                            StatusPill(t("Approval Pending", "अनुमति लंबित"), BrandPalette.Orange)
                        }
                        Text(
                            runner.allowedScopeSummary.ifBlank { taskScope.shortSummary() },
                            color = c.cyanText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .clickable { showScopeDialog = true }
                                .padding(vertical = 2.dp)
                                .semantics { contentDescription = t("Edit allowed task scope", "अनुमत कार्य सीमा बदलें") }
                        )
                        if (runner.citations.isNotEmpty()) {
                            Text(
                                "${runner.citations.size} ${t("sources", "स्रोत")}",
                                color = c.cyanText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { showCitations = true }
                                    .padding(vertical = 2.dp)
                                    .semantics { contentDescription = t("View ${runner.citations.size} cited sources", "${runner.citations.size} स्रोत देखें") }
                            )
                        }
                    }
                    if (runner.activeGoal.isNotBlank()) {
                        Text(
                            t("Goal: ", "लक्ष्य: ") + runner.activeGoal,
                            color = c.text,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (running && runner.currentActionLabel.isNotBlank()) {
                        Text(
                            t("Now: ", "अभी: ") + runner.currentActionLabel,
                            color = c.cyanText,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        runner.providerDisclosure.ifBlank { liveDisclosure },
                        color = if (isCloudProvider) c.orangeText else c.textMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (guest || zeroHistoryActive) {
                        Text(
                            text = if (guest) {
                                t(
                                    "Private Mode: task history, bot memory, cross-tab browsing & downloads are paused.",
                                    "निजी मोड: कार्य इतिहास, बॉट मेमोरी, क्रॉस-टैब ब्राउज़िंग व डाउनलोड बंद हैं।"
                                )
                            } else {
                                t(
                                    "Zero History is ON: task history, bot memory & local DB saves are paused.",
                                    "ज़ीरो हिस्ट्री चालू है: कार्य इतिहास, बॉट मेमोरी व लोकल सेव बंद हैं।"
                                )
                            },
                            color = c.orangeText,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp
                        )
                    }
                    if (runner.stopReason.isNotBlank() && !running && runner.taskState != AgentTaskState.OUTCOME_UNKNOWN) {
                        Text(
                            t("Status reason: ", "कारण: ") + runner.stopReason,
                            color = c.orangeText,
                            fontSize = 11.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Main Timeline
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (runner.feed.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 36.dp, bottom = 20.dp, start = 12.dp, end = 12.dp)
                                .appleAppear(0),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier.size(56.dp).clip(CircleShape).background(BrandPalette.BrandGradient),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("✦", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(t("What should I browse?", "मैं आज क्या खोजूँ?"), color = c.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = when {
                                    isOnDeviceLive -> t("Private on-device model ready · Sensitive actions always ask", "ऑन-डिवाइस मॉडल तैयार · संवेदनशील कार्य हमेशा पूछेंगे")
                                    guest -> t("Private session — cross-tab browsing & local history paused", "निजी सत्र — इतिहास व क्रॉस-टैब बंद हैं")
                                    else -> t("Tap the model pill above to load Qwen3 / Llama locally or add a key", "ऊपर मॉडल पिल दबाकर लोकल मॉडल या API कुंजी चुनें")
                                },
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(20.dp))
                            val starters = listOf(
                                t("Research (3+ sources)", "शोध (3+ स्रोत)") to t("Research this topic across at least three distinct public HTTPS sources and produce a cited report with conflicts or gaps noted.", "कम से कम तीन अलग सार्वजनिक HTTPS स्रोतों से इस विषय पर शोध कर स्रोतों सहित रिपोर्ट दें।"),
                                t("Summarize tab", "पेज सारांश") to t("Read and summarize the current page in 5 concise bullet points.", "वर्तमान पेज का 5 बिंदुओं में सारांश दें।"),
                                t("Compare tabs", "टैब तुलना") to t("List and compare all my currently open browser tabs.", "मेरे सभी खुले टैब की तुलना करें।"),
                                t("Extract links", "लिंक निकालें") to t("Extract the main useful HTTPS links from the current page.", "इस पेज के मुख्य लिंक निकालें।"),
                                t("Observe page", "पेज देखें") to t("Observe the interactive controls and visible tables on the current page.", "इस पेज के बटन और तालिकाएँ देखें।"),
                                t("Check downloads", "डाउनलोड जाँचें") to t("Check the status of my downloads and offline files.", "मेरे डाउनलोड की स्थिति देखें।")
                            )
                            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                starters.chunked(2).forEach { pair ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        pair.forEach { (label, prompt) ->
                                            Surface(
                                                modifier = Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(14.dp)).clickable {
                                                    if (label.startsWith("Research") || label.startsWith("शोध")) {
                                                        modeIdx = 2
                                                        if (goalInput.isNotBlank()) {
                                                            triggerStart("Research \"${goalInput.trim()}\" across at least three distinct public HTTPS sources and produce a cited report.")
                                                        } else {
                                                            val curTitle = AgentHostBridge.get()?.currentTitle().orEmpty().trim()
                                                            if (curTitle.isNotEmpty()) {
                                                                triggerStart("Research \"$curTitle\" across at least three distinct public HTTPS sources and produce a cited report.")
                                                            } else {
                                                                goalInput = prompt
                                                            }
                                                        }
                                                    } else {
                                                        triggerStart(prompt)
                                                    }
                                                },
                                                shape = RoundedCornerShape(14.dp),
                                                color = c.surface,
                                                border = BorderStroke(0.75.dp, appleSpecularBorder(c.isDark))
                                            ) {
                                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
                                                    Text(label, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                items(runner.feed, key = { it.id }) { item ->
                    when (item.kind) {
                        FeedKind.USER -> {
                            Row(modifier = Modifier.fillMaxWidth().appleAppear(0), horizontalArrangement = Arrangement.End) {
                                Box(
                                    modifier = Modifier
                                        .widthIn(max = 296.dp)
                                        .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 6.dp))
                                        .background(BrandPalette.BrandGradient)
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(item.body, color = Color.White, fontSize = 14.5.sp, lineHeight = 20.sp)
                                }
                            }
                        }
                        FeedKind.STEP -> {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(if (reduceMotion) Modifier else Modifier.animateContentSize())
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { runner.toggleExpanded(item.id) }
                                    .semantics {
                                        contentDescription = t(
                                            "Step ${AgentActionParser.stripThinkTags(item.title)}, status ${item.statusBadge}",
                                            "चरण ${AgentActionParser.stripThinkTags(item.title)}, स्थिति ${item.statusBadge}"
                                        )
                                    },
                                shape = RoundedCornerShape(14.dp),
                                color = if (c.isDark) Color.White.copy(alpha = 0.045f) else Color.Black.copy(alpha = 0.035f),
                                border = BorderStroke(0.6.dp, item.accent.copy(alpha = 0.25f))
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = when (item.statusBadge) {
                                                "GUARD", "PAUSED" -> "⛨"
                                                "UNKNOWN" -> "?"
                                                "ERROR", "UNSUP" -> "!"
                                                else -> "✓"
                                            },
                                            color = item.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(AgentActionParser.stripThinkTags(item.title), color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(item.statusBadge, color = item.accent, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                        Text(if (item.expanded) "−" else "+", color = c.textMuted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    }
                                    if (reduceMotion) {
                                        if (item.expanded) {
                                            Text(AgentActionParser.stripThinkTags(item.body), color = c.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
                                        }
                                    } else {
                                        AnimatedVisibility(visible = item.expanded) {
                                            Text(AgentActionParser.stripThinkTags(item.body), color = c.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp, modifier = Modifier.padding(top = 6.dp))
                                        }
                                    }
                                }
                            }
                        }
                        FeedKind.NOTICE -> {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = item.accent.copy(alpha = 0.11f),
                                border = BorderStroke(0.7.dp, item.accent.copy(alpha = 0.35f))
                            ) {
                                Text(item.body, color = c.text, fontSize = 12.5.sp, lineHeight = 18.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                            }
                        }
                        FeedKind.REPORT -> {
                            Column(modifier = Modifier.fillMaxWidth().appleAppear(0)) {
                                Column(
                                    modifier = Modifier.padding(bottom = 5.dp, start = 4.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    if (item.statusBadge.isNotBlank()) {
                                        Text(item.statusBadge, color = c.textMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        Text(t("Copy", "कॉपी"), color = c.cyanText, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clickable { copyToClipboard("browserOS Agent", item.body) })
                                        Text(
                                            t("Hand off ↗", "हैंडऑफ़ ↗"),
                                            color = c.cyanText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            modifier = Modifier.clickable { handoffReportItem = item }
                                        )
                                        if (!guest) {
                                            Text(
                                                t("Save Note", "सहेजें"),
                                                color = c.emeraldText,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                modifier = Modifier.clickable {
                                                    val id = DevOsDb.get(ctx).addKnowledgeIfAllowed("note", "Agent Report", AgentHostBridge.get()?.currentUrl() ?: "", item.body, "agent")
                                                    if (id <= 0L) {
                                                        Toast.makeText(ctx, t("Disabled while Zero History is ON", "ज़ीरो हिस्ट्री चालू है"), Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(ctx, t("Saved to Knowledge Library", "नॉलेज में सहेजा गया"), Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            )
                                        }
                                        Text(t("Share", "शेयर"), color = c.orangeText, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.clickable { shareReport(item.body) })
                                        if (!guest) {
                                            Text(
                                                t("Save Skill", "स्किल सहेजें"),
                                                color = c.accent,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                modifier = Modifier.clickable {
                                                    val lastGoal = runner.feed.lastOrNull { it.kind == FeedKind.USER }?.body?.trim().orEmpty()
                                                    if (lastGoal.isNotEmpty()) {
                                                        val shortName = if (lastGoal.length > 32) lastGoal.take(32) + "…" else lastGoal
                                                        store.savePlaybook(shortName, lastGoal)
                                                        Toast.makeText(ctx, t("Saved to Playbooks", "प्लेबुक में सहेजा गया"), Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                                GlassCard(radius = 18.dp, borderColor = item.accent.copy(alpha = 0.28f)) {
                                    MiniMarkdownText(
                                        markdown = item.body,
                                        baseColor = c.text,
                                        fontSize = 14.sp,
                                        onOpenUrl = { url ->
                                            if (PrivacyEngine.isPublicHttpsUrl(url)) {
                                                AgentHostBridge.get()?.openUrl(url)
                                                onBack()
                                            }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                if (running) {
                    item(key = "live-status") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (reduceMotion) Modifier else Modifier.animateContentSize()),
                            shape = RoundedCornerShape(14.dp),
                            color = c.surface,
                            border = BorderStroke(0.75.dp, stateAccent.copy(alpha = 0.45f))
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                if (runner.activeGoal.isNotBlank()) {
                                    Text(
                                        t("Goal: ", "लक्ष्य: ") + runner.activeGoal,
                                        color = c.text,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AppleTypingDots(color = stateAccent)
                                    Text(
                                        text = (if (paused) t("Paused", "रुका") else AgentActionParser.stripThinkTags(runner.currentActionLabel.ifBlank { stateLabel })) + " · ${runner.elapsedSec}s",
                                        color = c.textMuted,
                                        fontSize = 12.sp,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (runner.pendingApproval != null) {
                                        StatusPill(t("APPROVAL", "अनुमति"), BrandPalette.Orange)
                                    }
                                }
                                if (runner.stopReason.isNotBlank() && paused) {
                                    Text(runner.stopReason, color = c.orangeText, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = { runner.togglePause() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .semantics {
                                                contentDescription = if (paused) t("Resume task", "कार्य जारी रखें") else t("Pause task", "कार्य रोकें")
                                            },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        border = BorderStroke(0.8.dp, c.cyanText.copy(alpha = 0.55f))
                                    ) {
                                        Text(
                                            text = if (paused) t("Resume", "जारी") else t("Pause", "रोकें"),
                                            color = c.cyanText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { runner.pause(); onBack() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .semantics { contentDescription = t("Pause agent and take over browser tab", "एजेंट रोकें और टैब स्वयं संभालें") },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        border = BorderStroke(0.8.dp, c.orangeText.copy(alpha = 0.55f))
                                    ) {
                                        Text(
                                            text = t("Take Over", "पेज खोलें"),
                                            color = c.orangeText,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                    OutlinedButton(
                                        onClick = { runner.cancel() },
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .semantics { contentDescription = t("Stop and cancel task", "कार्य रोकें और रद्द करें") },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        border = BorderStroke(0.8.dp, BrandPalette.Red.copy(alpha = 0.6f))
                                    ) {
                                        Text(
                                            t("■ Stop", "■ रोकें"),
                                            color = BrandPalette.Red,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Recovery card distinguishing what is known vs uncertain (never auto-retries ambiguous side effects)
                val recoveryState = runner.taskState
                if (!running && recoveryState != null && recoveryState in setOf(
                        AgentTaskState.OUTCOME_UNKNOWN,
                        AgentTaskState.FAILED,
                        AgentTaskState.CANCELLED,
                        AgentTaskState.TIMED_OUT,
                        AgentTaskState.STEP_LIMIT_REACHED
                    )
                ) {
                    val isUnknown = recoveryState == AgentTaskState.OUTCOME_UNKNOWN
                    item(key = "recovery-card") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics {
                                    contentDescription = if (isUnknown) {
                                        t("Outcome unknown; review required before taking further action", "परिणाम अज्ञात; अगली कार्रवाई से पहले समीक्षा आवश्यक")
                                    } else {
                                        t("Task recovery summary: ${recoveryState.displayLabel()}", "कार्य रिकवरी सारांश")
                                    }
                                },
                            shape = RoundedCornerShape(14.dp),
                            color = (if (isUnknown) BrandPalette.Orange else stateAccent).copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, (if (isUnknown) BrandPalette.Orange else stateAccent).copy(alpha = 0.45f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    text = if (isUnknown) {
                                        t("Outcome unknown; review required", "परिणाम अज्ञात; समीक्षा आवश्यक")
                                    } else {
                                        t("Recovery summary · ${recoveryState.displayLabel()}", "रिकवरी सारांश · ${recoveryState.displayLabel()}")
                                    },
                                    color = if (isUnknown) c.orangeText else c.text,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = t("Known completed: ", "ज्ञात पूर्ण चरण: ") +
                                        if (runner.completedStepCount > 0) {
                                            "${runner.completedStepCount}" +
                                                if (runner.lastCompletedStepLabel.isNotBlank()) " (last: ${runner.lastCompletedStepLabel})" else ""
                                        } else {
                                            t("No actions confirmed complete.", "किसी कार्य की पुष्टि नहीं हुई।")
                                        },
                                    color = c.text,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                                val uncertainText = when {
                                    isUnknown -> runner.uncertainOutcomeDetail.ifBlank {
                                        runner.stopReason.ifBlank {
                                            t("An action may or may not have completed on the page.", "संभव है कोई कार्य पेज पर अधूरा या पूरा हो गया हो।")
                                        }
                                    }
                                    runner.stopReason.isNotBlank() -> runner.stopReason
                                    else -> t("Remaining steps were not executed.", "शेष चरण निष्पादित नहीं हुए।")
                                }
                                Text(
                                    text = (if (isUnknown) t("Uncertain: ", "अनिश्चित: ") else t("Stopped / incomplete: ", "रुका / अधूरा: ")) + uncertainText,
                                    color = c.textMuted,
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp
                                )
                                if (isUnknown) {
                                    Text(
                                        text = t(
                                            "No automatic retry was performed to avoid duplicate actions. Open the browser tab to verify the current page state.",
                                            "दोहरी कार्रवाई से बचने के लिए कोई स्वतः पुनः प्रयास नहीं किया गया। वर्तमान पेज की जाँच के लिए टैब खोलें।"
                                        ),
                                        color = c.orangeText,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(
                                        onClick = { onBack() },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .semantics { contentDescription = t("Review active browser tab", "सक्रिय ब्राउज़र टैब की जाँच करें") }
                                    ) {
                                        Text(
                                            text = if (isUnknown) t("Review Tab", "टैब जाँचें") else t("Open Tab", "टैब खोलें"),
                                            color = c.cyanText,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Compact Coworker Switcher strip (@mention ready)
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(studio.all().toList(), key = { "bot-pill-${it.id}" }) { bot ->
                    val selected = bot.id == activeBot.id
                    Surface(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !running) {
                                activeBotId = bot.id
                                BotTeamPrefs.setDefaultBotId(ctx, guest, bot.id)
                            },
                        shape = CircleShape,
                        color = if (selected) BrandPalette.Orange.copy(alpha = 0.22f) else c.surface,
                        border = BorderStroke(0.75.dp, if (selected) BrandPalette.Orange else c.border)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                            Text(
                                bot.mentionTag(),
                                color = if (selected) c.orangeText else c.textMuted,
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                }
                item(key = "bot-team-link") {
                    Surface(
                        modifier = Modifier.height(30.dp).clip(CircleShape).clickable { onOpenBotTeam() },
                        shape = CircleShape,
                        color = BrandPalette.Cyan.copy(alpha = 0.14f),
                        border = BorderStroke(0.75.dp, BrandPalette.Cyan.copy(alpha = 0.45f))
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                            Text(t("Team ↗", "टीम ↗"), color = c.cyanText, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }

            // Floating Pill Composer
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(28.dp),
                color = c.surfaceElevated,
                border = BorderStroke(1.dp, if (c.isDark) Color(0x2BFFFFFF) else Color(0x1F000000)),
                shadowElevation = 6.dp
            ) {
                Row(
                    modifier = Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
                        if (goalInput.isEmpty()) {
                            Text(t("Give browserOS a task…", "browserOS को कोई कार्य दें…"), color = c.textMuted, fontSize = 15.sp)
                        }
                        BasicTextField(
                            value = goalInput,
                            onValueChange = { goalInput = it },
                            textStyle = TextStyle(color = c.text, fontSize = 15.sp, lineHeight = 20.sp),
                            cursorBrush = SolidColor(BrandPalette.Orange),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { if (!running && goalInput.isNotBlank()) triggerStart() }),
                            modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.Enter && !ev.isShiftPressed) {
                                    if (!running && goalInput.isNotBlank()) triggerStart()
                                    true
                                } else false
                            }
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (running) {
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(BrandPalette.Red.copy(alpha = 0.22f))
                                .clickable { runner.cancel() }
                                .semantics { contentDescription = t("Stop agent task", "एजेंट कार्य रोकें") },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("■", color = BrandPalette.Red, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        val canSend = goalInput.isNotBlank()
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape)
                                .then(if (canSend) Modifier.background(BrandPalette.BrandGradient) else Modifier.background(c.surface))
                                .clickable(enabled = canSend) { triggerStart() }
                                .semantics { contentDescription = t("Run agent task", "एजेंट कार्य चलाएँ") },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("↑", color = if (canSend) Color.White else c.textMuted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    // Bound Approval Dialog (exact tool, args, host, page URL, observation ID)
    runner.pendingApproval?.let { ui ->
        val req = ui.request
        AlertDialog(
            onDismissRequest = {},
            containerColor = c.surfaceElevated,
            title = { Text(t("Approve action? [${req.riskLevel}]", "अनुमति दें? [${req.riskLevel}]"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(
                        buildString {
                            append("Tool: ").append(req.toolName).append('\n')
                            append("Args: ").append(req.normalizedArgs).append('\n')
                            if (req.destinationUrl.isNotEmpty()) append("Destination URL: ").append(req.destinationUrl).append('\n')
                            else if (req.destinationHost.isNotEmpty()) append("Destination: ").append(req.destinationHost).append('\n')
                            if (req.pageUrl.isNotEmpty()) append("Page: ").append(req.pageUrl).append('\n')
                            if (req.observationId.isNotEmpty()) append("Observation: ").append(req.observationId).append('\n')
                            append("\n").append(req.reason)
                            if (req.outOfScopeApproval) {
                                append("\n\n").append(
                                    t(
                                        "One-time approval only: authorizes this exact action & destination and does NOT expand your task scope.",
                                        "केवल एक बार की अनुमति: यह केवल इसी कार्य और लिंक के लिए है, कार्य सीमा नहीं बढ़ती।"
                                    )
                                )
                            }
                            append("\n\n").append(t("Approval is revalidated right before execution.", "निष्पादन से पहले अनुमति की फिर से जाँच होती है।"))
                        },
                        color = c.textMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
            },
            dismissButton = { TextButton(onClick = { ui.onDecision(false) }) { Text(t("Deny", "अस्वीकार"), color = BrandPalette.Red) } },
            confirmButton = { TextButton(onClick = { ui.onDecision(true) }) { Text(t("Approve", "अनुमति दें"), color = c.emeraldText, fontWeight = FontWeight.Bold) } }
        )
    }

    handoffReportItem?.let { reportItem ->
        val fromBot = studio.get(reportItem.originBotId) ?: studio.get(reportItem.botId) ?: activeBot
        val targets = studio.all().filter { it.id != fromBot.id }
        AlertDialog(
            onDismissRequest = { handoffReportItem = null },
            containerColor = c.surfaceElevated,
            title = { Text(t("Hand off from ${fromBot.mentionTag()}", "${fromBot.mentionTag()} से हैंडऑफ़"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(
                        t(
                            "Passes sanitized evidence (marked untrusted) using this report's original scope & hop depth (${reportItem.originHandoffDepth}/${AgentHandoff.MAX_HANDOFF_DEPTH}), narrowed to the intersection of both coworkers.",
                            "सुरक्षित डेटा इस रिपोर्ट के मूल स्कोप व हॉप (${reportItem.originHandoffDepth}/${AgentHandoff.MAX_HANDOFF_DEPTH}) के साथ अगले बॉट को दिया जाता है।"
                        ),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    targets.forEach { targetBot ->
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                // Use the report's stored provenance — never the active runner or current taskScope!
                                val res = AgentHandoff.createPacket(
                                    fromBot,
                                    targetBot,
                                    "Continue from ${fromBot.name}'s report for: ${targetBot.role}",
                                    reportItem.body,
                                    reportItem.citationsSnapshot,
                                    reportItem.originHandoffDepth,
                                    reportItem.originAllowedDomainsOrNull(),
                                    reportItem.originHardDomains,
                                    reportItem.originAllowedTools
                                )
                                handoffReportItem = null
                                if (res.isOk) {
                                    triggerStart(res.packet.goal, res.packet, targetBot)
                                } else {
                                    Toast.makeText(ctx, res.error ?: "Handoff blocked", Toast.LENGTH_LONG).show()
                                }
                            },
                            color = c.surface,
                            border = BorderStroke(0.6.dp, c.border)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text("${targetBot.name} (${targetBot.mentionTag()})", color = c.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                Text(targetBot.role, color = c.textMuted, fontSize = 11.5.sp)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { handoffReportItem = null }) { Text(t("Cancel", "रद्द करें"), color = c.accent) }
            }
        )
    }

    if (showScopeDialog) {
        var domainsText by remember(showScopeDialog) { mutableStateOf(taskScope.domainsText) }
        var allowAny by remember(showScopeDialog) { mutableStateOf(taskScope.allowAnyDomain) }
        var allowRead by remember(showScopeDialog) { mutableStateOf(taskScope.allowRead) }
        var allowNav by remember(showScopeDialog) { mutableStateOf(taskScope.allowNavigate) }
        var allowWork by remember(showScopeDialog) { mutableStateOf(taskScope.allowWorkspace) }
        var allowAct by remember(showScopeDialog) { mutableStateOf(taskScope.allowInteractive) }
        var denyOut by remember(showScopeDialog) { mutableStateOf(taskScope.denyOutOfScope) }
        val parsedDomains = remember(domainsText) { PermissionGateway.parseAndValidateDomains(domainsText) }
        val scopeError = when {
            allowAny -> ""
            parsedDomains.hasErrors() -> t(
                "Invalid domain(s): ${parsedDomains.invalidEntries.joinToString(", ")} (use public hostnames like example.org).",
                "अमान्य डोमेन: ${parsedDomains.invalidEntries.joinToString(", ")}"
            )
            parsedDomains.validDomains.isEmpty() -> t(
                "Enter at least one valid public domain, or enable \"Allow any public HTTPS domain\".",
                "कम से कम एक वैध पब्लिक डोमेन दर्ज करें।"
            )
            else -> ""
        }
        AlertDialog(
            onDismissRequest = { showScopeDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Task Scope & Limits", "कार्य सीमा व नियम"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(
                        t(
                            "Enforced outside the AI model across reads, DOM observations, clicks, form fills, navigation, and redirects. One-time approvals never widen your task scope. Note: Android WebView does not support Chromium socket DNS-rebinding pinning; direct HTTPS tools use PinnedHttpsClient.",
                            "यह सीमा AI मॉडल के बाहर हर रीड, क्लिक, नेविगेशन और रीडायरेक्ट पर लागू होती है। WebView DNS सॉकेट पिनिंग समर्थित नहीं है।"
                        ),
                        color = c.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowAny, onCheckedChange = { allowAny = it })
                        Text(t("Allow any public HTTPS domain", "किसी भी पब्लिक HTTPS साइट की अनुमति"), color = c.text, fontSize = 12.5.sp)
                    }
                    if (!allowAny) {
                        OutlinedTextField(
                            value = domainsText,
                            onValueChange = { domainsText = it },
                            singleLine = true,
                            isError = scopeError.isNotEmpty(),
                            label = { Text(t("Allowed domains (comma-separated)", "अनुमत डोमेन")) },
                            placeholder = { Text("example.org, wikipedia.org") },
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (scopeError.isNotEmpty()) {
                            Text(scopeError, color = BrandPalette.Red, fontSize = 11.sp, lineHeight = 15.sp)
                        } else {
                            Text(
                                t("Normalized: ${parsedDomains.validDomains.joinToString(", ")}", "मानकीकृत: ${parsedDomains.validDomains.joinToString(", ")}"),
                                color = c.emeraldText, fontSize = 11.sp
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = denyOut, onCheckedChange = { denyOut = it })
                        Text(t("Strictly DENY out-of-scope (unchecked = ASK)", "सीमा के बाहर सीधे अस्वीकार करें"), color = c.text, fontSize = 12.5.sp)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(t("Permitted action categories:", "अनुमत कार्य श्रेणियाँ:"), color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowRead, onCheckedChange = { allowRead = it })
                        Text(t("Read, Observe & Extract", "पढ़ना व जानकारी निकालना"), color = c.text, fontSize = 12.5.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowNav, onCheckedChange = { allowNav = it })
                        Text(t("Navigate, Search & Tabs", "नेविगेशन, खोज व टैब"), color = c.text, fontSize = 12.5.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowWork, onCheckedChange = { allowWork = it })
                        Text(t("Save Notes, Articles & Reports", "नोट्स, लेख व रिपोर्ट सहेजना"), color = c.text, fontSize = 12.5.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = allowAct, onCheckedChange = { allowAct = it })
                        Text(t("Interactive Clicks, Forms & Downloads", "क्लिक, फ़ॉर्म व डाउनलोड"), color = c.text, fontSize = 12.5.sp)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showScopeDialog = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(
                    enabled = scopeError.isEmpty(),
                    onClick = {
                        val normalized = if (allowAny) "" else parsedDomains.validDomains.joinToString(", ")
                        taskScope = TaskScopeConfig(
                            domainsText = normalized,
                            allowAnyDomain = allowAny,
                            allowRead = allowRead,
                            allowNavigate = allowNav,
                            allowWorkspace = allowWork,
                            allowInteractive = allowAct,
                            denyOutOfScope = denyOut
                        )
                        showScopeDialog = false
                    }
                ) {
                    Text(
                        t("Apply Scope", "लागू करें"),
                        color = if (scopeError.isEmpty()) c.accent else c.textMuted,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        )
    }

    if (showCitations) {
        AlertDialog(
            onDismissRequest = { showCitations = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Collected Evidence", "संकलित प्रमाण"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    runner.citations.forEachIndexed { idx, cite ->
                        Text("${idx + 1}. ${cite.title.ifBlank { cite.url }}", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        Text(cite.url, color = c.cyanText, fontSize = 11.5.sp)
                        if (cite.excerpt.isNotBlank()) {
                            Text(cite.excerpt.take(220), color = c.textMuted, fontSize = 12.sp)
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showCitations = false }) { Text(t("Close", "बंद करें"), color = c.accent) } }
        )
    }

    if (showProviderPicker) {
        val installedModels = remember(showProviderPicker) { LocalModelManager.CATALOG.filter { modelMgr.isDownloaded(it) } }
        AlertDialog(
            onDismissRequest = { showProviderPicker = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Agent Brain", "एजेंट मॉडल"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 390.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    item {
                        Surface(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { showProviderPicker = false; onOpenModels() },
                            color = BrandPalette.Emerald.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, BrandPalette.Emerald.copy(alpha = 0.4f))
                        ) {
                            Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.assistant, BrandPalette.Emerald, size = 32.dp)
                                Spacer(Modifier.width(10.dp))
                                Column {
                                    Text(t("Open-Source Models (${LocalModelManager.CATALOG.size} GGUF)", "ओपन-सोर्स मॉडल (${LocalModelManager.CATALOG.size} GGUF)"), color = c.text, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                    Text(t("Qwen3 · Qwen2.5 · Llama 3.2 · DeepSeek-R1", "ऑफ़लाइन फ़ोन पर चलाएँ"), color = c.textMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    if (installedModels.isNotEmpty()) {
                        item {
                            Text(t("Downloaded — tap to load", "डाउनलोड किए गए — लोड करने के लिए टैप करें"), color = c.emeraldText, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp))
                        }
                        items(installedModels, key = { it.id }) { m ->
                            val active = embeddedLoaded && runtime.loadedModelPath()?.endsWith(m.filename) == true
                            Row(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(if (active) BrandPalette.Emerald.copy(alpha = 0.14f) else Color.Transparent)
                                    .clickable { showProviderPicker = false; loadDownloadedModel(m) }
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = active, onClick = null)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(m.name, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${m.sizeMb} MB · ${m.license}", color = c.textMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    item {
                        Column(modifier = Modifier.padding(top = 8.dp, bottom = 2.dp, start = 4.dp)) {
                            Text(t("Cloud / Local Servers (BYO Key)", "क्लाउड / लोकल सर्वर"), color = c.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Text(
                                t("Cloud providers receive your prompt and bounded page excerpts.", "क्लाउड प्रदाता को आपका प्रॉम्प्ट व सीमित पेज अंश भेजे जाते हैं।"),
                                color = c.orangeText,
                                fontSize = 10.5.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                    items(AiProvider.Kind.values().toList(), key = { it.name }) { k ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                showProviderPicker = false
                                if (k == AiProvider.Kind.OFFLINE || (k == AiProvider.Kind.LOCAL && runtime.isModelLoaded)) {
                                    provider.selectedKind = k
                                    selectedKind = k
                                } else {
                                    configKind = k
                                }
                            }.padding(vertical = 9.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = k == selectedKind && !(k == AiProvider.Kind.LOCAL && installedModels.isNotEmpty() && embeddedLoaded), onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(k.label(hindi), color = c.text, fontSize = 13.5.sp)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProviderPicker = false }) { Text(t("Close", "बंद करें"), color = c.accent) } }
        )
    }

    configKind?.let { kind ->
        var keyText by remember(kind) { mutableStateOf(provider.getApiKey(kind)) }
        var modelText by remember(kind) { mutableStateOf(provider.getModel(kind)) }
        var endpointText by remember(kind) { mutableStateOf(provider.getEndpoint(kind)) }
        var accountText by remember(kind) { mutableStateOf(provider.accountId) }
        AlertDialog(
            onDismissRequest = { configKind = null },
            containerColor = c.surfaceElevated,
            title = { Text(kind.label(hindi), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (kind == AiProvider.Kind.CLOUDFLARE) OutlinedTextField(value = accountText, onValueChange = { accountText = it }, singleLine = true, label = { Text("Account ID") })
                    if (kind.requiresKey()) OutlinedTextField(value = keyText, onValueChange = { keyText = it }, singleLine = true, visualTransformation = PasswordVisualTransformation(), label = { Text(t("API key (Keystore)", "API कुंजी")) })
                    if (kind == AiProvider.Kind.CUSTOM || kind == AiProvider.Kind.LOCAL || kind == AiProvider.Kind.LM_STUDIO || kind == AiProvider.Kind.OLLAMA) {
                        OutlinedTextField(value = endpointText, onValueChange = { endpointText = it }, singleLine = true, label = { Text("Endpoint URL") })
                    }
                    OutlinedTextField(value = modelText, onValueChange = { modelText = it }, singleLine = true, label = { Text("Model ID") })
                }
            },
            dismissButton = { TextButton(onClick = { configKind = null }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    if (kind.requiresKey()) provider.setApiKey(kind, keyText.trim())
                    if (kind == AiProvider.Kind.CLOUDFLARE) provider.accountId = accountText.trim()
                    if (endpointText.isNotBlank()) provider.setEndpoint(kind, endpointText.trim())
                    if (modelText.isNotBlank()) provider.setModel(kind, modelText.trim())
                    provider.selectedKind = kind
                    selectedKind = kind
                    embeddedLoaded = runtime.isModelLoaded
                    configKind = null
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (showProfileDialog) {
        val loaded = remember { store.loadProfile() }
        var fullName by remember { mutableStateOf(loaded.fullName) }
        var email by remember { mutableStateOf(loaded.email) }
        var role by remember { mutableStateOf(loaded.targetRole) }
        var skills by remember { mutableStateOf(loaded.skills) }
        var portfolio by remember { mutableStateOf(loaded.portfolioUrl) }
        AlertDialog(
            onDismissRequest = { showProfileDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Local Job Profile", "लोकल जॉब प्रोफ़ाइल"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (guest) Text(t("Job profile is disabled in private mode.", "निजी मोड में जॉब प्रोफ़ाइल बंद है।"), color = c.textMuted)
                    else {
                        OutlinedTextField(value = fullName, onValueChange = { fullName = it }, singleLine = true, label = { Text(t("Full name", "पूरा नाम")) })
                        OutlinedTextField(value = email, onValueChange = { email = it }, singleLine = true, label = { Text(t("Email", "ईमेल")) })
                        OutlinedTextField(value = role, onValueChange = { role = it }, singleLine = true, label = { Text(t("Target role", "लक्ष्य पद")) })
                        OutlinedTextField(value = skills, onValueChange = { skills = it }, singleLine = true, label = { Text(t("Skills", "कौशल")) })
                        OutlinedTextField(value = portfolio, onValueChange = { portfolio = it }, singleLine = true, label = { Text("GitHub / LinkedIn URL") })
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showProfileDialog = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                if (!guest) {
                    TextButton(onClick = {
                        val np = AgentLearningStore.JobProfile()
                        np.fullName = fullName.trim()
                        np.email = email.trim()
                        np.targetRole = role.trim()
                        np.skills = skills.trim()
                        np.portfolioUrl = portfolio.trim()
                        store.saveProfile(np)
                        runner.pushItem(AgentFeedItem(kind = FeedKind.NOTICE, title = "Saved", body = t("Job profile stored locally.", "जॉब प्रोफ़ाइल सहेजी गई।"), accent = BrandPalette.Emerald))
                        showProfileDialog = false
                    }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
                }
            }
        )
    }

    if (showTeachDialog) {
        var fact by remember { mutableStateOf("") }
        val existing = remember(showTeachDialog) { store.listFacts() }
        AlertDialog(
            onDismissRequest = { showTeachDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Teach Agent", "एजेंट को सिखाएँ"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (guest) Text(t("Disabled in private mode.", "निजी मोड में बंद है।"), color = c.textMuted)
                    else {
                        OutlinedTextField(value = fact, onValueChange = { fact = it }, placeholder = { Text(t("e.g. Prefer remote Android roles", "उदा. रिमोट Android जॉब")) })
                        if (existing.isNotEmpty()) Text(existing.take(6).joinToString("\n• ", prefix = "• "), color = c.textMuted, fontSize = 12.sp)
                    }
                }
            },
            dismissButton = {
                if (!guest) TextButton(onClick = { store.wipeAll(); showTeachDialog = false }) { Text(t("Forget All", "सब मिटाएँ"), color = BrandPalette.Red) }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!guest && fact.isNotBlank()) {
                        store.learnFact(fact.trim())
                        runner.pushItem(AgentFeedItem(kind = FeedKind.NOTICE, title = "Learned", body = fact.trim(), accent = BrandPalette.Emerald))
                    }
                    showTeachDialog = false
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (showPlaybooksDialog) {
        val list = remember(showPlaybooksDialog, guest) { if (guest) emptyList() else store.listPlaybooks() }
        AlertDialog(
            onDismissRequest = { showPlaybooksDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Reusable Playbooks", "प्लेबुक"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    TextButton(onClick = {
                        goalInput = "Read the current page, extract the top 5 key facts and useful links, and save a cited summary report."
                        showPlaybooksDialog = false
                    }) { Text(t("▶ Summarize current page", "▶ पेज का सारांश बनाएँ"), color = c.text) }
                    TextButton(onClick = { showPlaybooksDialog = false; prepareJobDraft() }) {
                        Text(t("▶ Extract job requirements & draft", "▶ जॉब आवश्यकताओं का मिलान"), color = c.text)
                    }
                    list.forEach { pb ->
                        TextButton(onClick = { goalInput = pb.goal; showPlaybooksDialog = false }) {
                            Text("▶ ${pb.name}", color = c.cyanText)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showPlaybooksDialog = false }) { Text(t("Close", "बंद करें"), color = c.accent) } }
        )
    }

    if (showRecentDialog) {
        val zeroHistory = remember(showRecentDialog) { runner.isZeroHistoryEnabled() }
        val itemsList = remember(showRecentDialog, guest, zeroHistory) { if (guest || zeroHistory) emptyList() else DevOsDb.get(ctx).listRecentAgentTasks(10) }
        val learnedCount = remember(showRecentDialog, guest) { if (guest) 0 else store.listFacts().size }
        val missionList = remember(showRecentDialog, guest, zeroHistory) { if (guest || zeroHistory) emptyList() else BotTeamPrefs.loadMissions(ctx, false) }
        AlertDialog(
            onDismissRequest = { showRecentDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Task History & Bot Memory", "कार्य इतिहास व बॉट मेमोरी"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (guest || zeroHistory) {
                        Text(
                            t(
                                "Task history and bot memory persistence are paused while Private Mode or Zero History Tracking is enabled.",
                                "निजी मोड या ज़ीरो हिस्ट्री चालू होने पर कार्य इतिहास और बॉट मेमोरी सहेजना बंद है।"
                            ),
                            color = c.textMuted,
                            fontSize = 13.sp,
                            lineHeight = 18.sp
                        )
                    } else if (itemsList.isEmpty()) {
                        Text(t("No saved tasks yet.", "अभी कोई सहेजा गया कार्य नहीं है।"), color = c.textMuted, fontSize = 13.sp)
                    } else {
                        itemsList.forEach { task ->
                            Surface(
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { goalInput = task.goal; showRecentDialog = false },
                                color = c.surface,
                                border = BorderStroke(0.6.dp, c.border)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(task.goal, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("${task.mode} · ${task.status}", color = c.textMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    if (!guest) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            t(
                                "Bot memory: $learnedCount learned fact(s) · ${missionList.size} saved mission(s)",
                                "बॉट मेमोरी: $learnedCount तथ्य · ${missionList.size} मिशन"
                            ),
                            color = c.textMuted,
                            fontSize = 11.5.sp
                        )
                        TextButton(
                            onClick = {
                                store.wipeAll()
                                BotTeamPrefs.clearBotNotes(ctx, false, activeBot.id)
                                BotTeamPrefs.clearMissions(ctx)
                                Toast.makeText(
                                    ctx,
                                    t("Cleared learned facts, bot notes & missions.", "सीखे गए तथ्य, बॉट नोट्स व मिशन मिटा दिए गए।"),
                                    Toast.LENGTH_SHORT
                                ).show()
                                showRecentDialog = false
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .semantics { contentDescription = t("Clear bot memory and saved missions", "बॉट मेमोरी और सहेजे गए मिशन मिटाएँ") }
                        ) {
                            Text(t("Clear Bot Memory & Missions", "बॉट मेमोरी व मिशन मिटाएँ"), color = BrandPalette.Red, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showRecentDialog = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("Close", "बंद करें"), color = c.accent) } }
        )
    }

    if (showCronDialog) {
        var name by remember { mutableStateOf("") }
        var goal by remember { mutableStateOf(if (guest) "" else (AgentHostBridge.get()?.currentUrl() ?: "")) }
        var mins by remember { mutableStateOf("360") }
        var schedules by remember(showCronDialog) { mutableStateOf(store.listSchedules().toList()) }
        var zeroHistory by remember(showCronDialog) { mutableStateOf(ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE).getBoolean("no_history_tracking", true)) }
        DisposableEffect(showCronDialog) {
            val prefs = ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
                if (key == "no_history_tracking" || key == null) {
                    zeroHistory = sp.getBoolean("no_history_tracking", true)
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            zeroHistory = prefs.getBoolean("no_history_tracking", true)
            onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        AlertDialog(
            onDismissRequest = { showCronDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Cron Bot [BETA]", "क्रॉन बॉट [BETA]"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (guest || zeroHistory) {
                        Text(t("Scheduled Cron Bot is paused while Private Mode or Zero History Tracking is enabled.", "निजी मोड या ज़ीरो हिस्ट्री चालू होने पर शेड्यूल बंद है।"), color = c.textMuted, fontSize = 13.sp)
                    } else {
                        val activeJobs = remember(showCronDialog, schedules) { CronBotScheduler.scheduledCount(ctx) }
                        Text(t("OS JobScheduler active jobs: $activeJobs", "सक्रिय जॉब: $activeJobs"), color = c.cyanText, fontSize = 12.sp)
                        Text(
                            t(
                                "Public HTTPS URLs run a safe read-only title check (SCHEDULED). Interactive goals queue as Pending Approval in Agent Inbox (REMINDER_ONLY — Android does not run headless WebViews in background).",
                                "पब्लिक HTTPS लिंक की सुरक्षित जाँच होती है (SCHEDULED)। इंटरैक्टिव कार्य Agent Inbox में अनुमति के लिए रखे जाते हैं (REMINDER_ONLY)।"
                            ),
                            color = c.textMuted, fontSize = 11.5.sp
                        )
                        OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(t("Bot name", "बॉट का नाम")) })
                        OutlinedTextField(value = goal, onValueChange = { goal = it }, singleLine = true, label = { Text(t("Goal / HTTPS URL", "लक्ष्य / URL")) })
                        OutlinedTextField(value = mins, onValueChange = { mins = it }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text(t("Interval (min ≥15)", "अंतराल (मिनट ≥15)")) })
                        if (schedules.isNotEmpty()) {
                            Spacer(Modifier.height(6.dp))
                            Text(t("Saved schedules", "सहेजे गए शेड्यूल"), color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            schedules.forEach { task ->
                                val stateColor = when (task.scheduleState) {
                                    AgentLearningStore.CronTask.STATE_SCHEDULED -> c.emeraldText
                                    AgentLearningStore.CronTask.STATE_REMINDER_ONLY -> c.orangeText
                                    AgentLearningStore.CronTask.STATE_FAILED -> BrandPalette.Red
                                    else -> c.textMuted
                                }
                                Surface(color = c.surface, shape = RoundedCornerShape(10.dp), border = BorderStroke(0.6.dp, c.border)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("${task.name} (#${task.jobId})", color = c.text, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text("${task.scheduleState} · ${task.intervalMinutes}m", color = stateColor, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                            if (task.lastRunState.isNotEmpty()) {
                                                val retryPart = if (task.runAttempts > 0 || task.lastRunState == AgentLearningStore.CronTask.RUN_FAILED) {
                                                    " · retry ${task.runAttempts}/${task.maxRetries}"
                                                } else ""
                                                Text(
                                                    "last run: ${task.lastRunState}$retryPart",
                                                    color = if (task.lastRunState == AgentLearningStore.CronTask.RUN_FAILED) BrandPalette.Red else c.textMuted,
                                                    fontSize = 10.sp
                                                )
                                            }
                                            if (task.lastRunDetail.isNotEmpty()) {
                                                Text(task.lastRunDetail, color = c.textMuted, fontSize = 9.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (task.goal.isNotEmpty()) {
                                                Text(task.goal, color = c.textMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        TextButton(onClick = {
                                            CronBotScheduler.setCronTaskEnabled(ctx, task.id, !task.enabled)
                                            schedules = store.listSchedules().toList()
                                        }) {
                                            Text(if (task.enabled) t("Off", "बंद") else t("On", "चालू"), fontSize = 11.sp, color = c.cyanText)
                                        }
                                        TextButton(onClick = {
                                            CronBotScheduler.removeCronTask(ctx, task.id)
                                            schedules = store.listSchedules().toList()
                                        }) {
                                            Text(t("Del", "हटाएँ"), fontSize = 11.sp, color = BrandPalette.Red)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            dismissButton = {
                if (!guest && !zeroHistory) {
                    TextButton(onClick = {
                        schedules.forEach { CronBotScheduler.removeCronTask(ctx, it.id) }
                        store.clearSchedules()
                        schedules = emptyList()
                        Toast.makeText(ctx, t("Cleared Cron Bot schedules", "क्रॉन बॉट शेड्यूल हटाए गए"), Toast.LENGTH_SHORT).show()
                        showCronDialog = false
                    }) { Text(t("Clear Cron", "क्रॉन हटाएँ"), color = BrandPalette.Red) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!guest && !zeroHistory) {
                        val safeMins = mins.trim().toIntOrNull()?.coerceAtLeast(15) ?: 360
                        val nm = name.trim().ifBlank { "Scheduled Bot" }
                        val gl = goal.trim()
                        val created = CronBotScheduler.scheduleTask(ctx, nm, gl, safeMins)
                        if (created != null) {
                            runner.pushItem(
                                AgentFeedItem(
                                    kind = FeedKind.NOTICE,
                                    title = "Cron Bot [${created.scheduleState}]",
                                    body = "${created.name} (#${created.jobId}) · every ${created.intervalMinutes}m" +
                                        if (created.statusNote.isNotEmpty()) " — ${created.statusNote}" else "",
                                    accent = if (created.scheduleState == AgentLearningStore.CronTask.STATE_FAILED) BrandPalette.Red else BrandPalette.Orange
                                )
                            )
                        } else {
                            Toast.makeText(ctx, t("Enter a goal or HTTPS URL first.", "पहले लक्ष्य या HTTPS URL लिखें।"), Toast.LENGTH_SHORT).show()
                        }
                    }
                    showCronDialog = false
                }) { Text(if (guest || zeroHistory) t("OK", "ठीक है") else t("Schedule", "शेड्यूल करें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}
