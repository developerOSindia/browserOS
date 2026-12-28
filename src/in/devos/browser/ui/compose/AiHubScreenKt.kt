package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.AgentStudio
import `in`.devos.browser.agent.SkillRegistry
import `in`.devos.browser.ai.DeviceCapabilityManager
import `in`.devos.browser.ai.ResourceManager
import `in`.devos.browser.ui.LabFlags
import `in`.devos.browser.monetization.MonetizationManager

private data class AiHubItem(
    val icon: Int,
    val accent: Color,
    val badge: String,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit
)

@Composable
fun AiHubComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit,
    onRequestAction: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en

    var dialogTitle by remember { mutableStateOf<String?>(null) }
    var dialogBody by remember { mutableStateOf("") }
    var dialogActionLabel by remember { mutableStateOf<String?>(null) }
    var dialogAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showLabDialog by remember { mutableStateOf(false) }

    fun showInfo(title: String, body: String, cta: String? = null, action: (() -> Unit)? = null) {
        dialogTitle = title
        dialogBody = body
        dialogActionLabel = cta
        dialogAction = action
    }

    val entries = listOf(
        AiHubItem(
            R.drawable.assistant, BrandPalette.Emerald, "ON-DEVICE",
            t("Run AI on Phone (Qwen / Llama)", "फ़ोन पर AI चलाएँ"),
            t("Download GGUF models, manage storage & run offline", "मॉडल डाउनलोड करें और ऑफ़लाइन चलाएँ"),
            { onOpenRoute(ComposeHostActivity.ROUTE_MODELS) }
        ),
        AiHubItem(
            R.drawable.globe, BrandPalette.Cyan, "BETA",
            t("Autonomous Agent", "स्वायत्त एजेंट"),
            t("Research, summarize & run permission-gated tasks", "अनुमति-आधारित शोध व कार्य"),
            { onRequestAction("agent") }
        ),
        AiHubItem(
            R.drawable.assistant, BrandPalette.Orange, "CHAT",
            t("AI Chat", "AI चैट"),
            t("On-device streaming, page context or BYOK keys", "ऑन-डिवाइस चैट या अपनी API कुंजी"),
            { onOpenRoute(ComposeHostActivity.ROUTE_CHAT) }
        ),
        AiHubItem(
            R.drawable.plus, BrandPalette.Red, "OPT-IN",
            t("External Tools (MCP Servers)", "बाहरी टूल्स (MCP सर्वर)"),
            t("Connect HTTPS tool servers with Keystore auth", "HTTPS MCP सर्वर जोड़ें और जाँचें"),
            { onOpenRoute(ComposeHostActivity.ROUTE_MCP) }
        ),
        AiHubItem(
            R.drawable.reload, BrandPalette.Orange, "ALPHA",
            t("Automation Studio", "ऑटोमेशन स्टूडियो"),
            t("Declarative workflows with dry-run & approval gates", "ड्राई-रन व अनुमति वाले वर्कफ़्लो"),
            { onOpenRoute(ComposeHostActivity.ROUTE_WORKFLOWS) }
        ),
        AiHubItem(
            R.drawable.bookmark, BrandPalette.Cyan, "INBOX",
            t("Agent Inbox", "एजेंट इनबॉक्स"),
            t("Reports, briefings, alerts & pending approvals", "रिपोर्ट, अलर्ट व लंबित अनुमतियाँ"),
            { onOpenRoute(ComposeHostActivity.ROUTE_INBOX) }
        ),
        AiHubItem(
            R.drawable.globe, BrandPalette.Emerald, "SYNC",
            t("Devices, Sync & Profiles", "डिवाइस, सिंक व प्रोफ़ाइल"),
            t("Drop protocol, WebDAV policy, Mesh & isolation", "ड्रॉप, सिंक नीति व प्रोफ़ाइल"),
            { onOpenRoute(ComposeHostActivity.ROUTE_CONNECTIVITY) }
        ),
        AiHubItem(
            R.drawable.book, BrandPalette.Cyan, "FTS4",
            t("Knowledge Library", "नॉलेज लाइब्रेरी"),
            t("Search saved articles, notes & cited reports", "सहेजे लेख, नोट्स व रिपोर्ट खोजें"),
            { onOpenRoute(ComposeHostActivity.ROUTE_KNOWLEDGE) }
        ),
        AiHubItem(
            R.drawable.shield, BrandPalette.Orange, "PULSE",
            t("browserOS Pulse", "browserOS पल्स"),
            t("Live RAM, storage, battery, thermals & model tier", "RAM, स्टोरेज, बैटरी व मॉडल सुझाव"),
            {
                val p = DeviceCapabilityManager.inspect(ctx)
                showInfo(t("Device AI Capability", "डिवाइस AI क्षमता"), p.summaryText(hindi))
            }
        ),
        AiHubItem(
            R.drawable.book, BrandPalette.Emerald, "11 SKILLS",
            t("Built-in Declarative Skills", "बिल्ट-इन कौशल"),
            t("Explicit tool allowlists with zero arbitrary code", "सुरक्षित अनुमतियों वाले कौशल"),
            {
                val sb = StringBuilder()
                SkillRegistry().all().forEach { s ->
                    sb.append("• ").append(s.name).append(": ").append(s.description)
                        .append("\n  [").append(s.allowedTools.joinToString(", ")).append("]\n\n")
                }
                showInfo(t("Built-in Skills", "बिल्ट-इन कौशल"), sb.toString().trim())
            }
        ),
        AiHubItem(
            R.drawable.assistant, BrandPalette.Red, "8 AGENTS",
            t("Agent Studio Profiles", "एजेंट स्टूडियो"),
            t("Research, Study, Shopping, Coding, News & Files", "विशेषज्ञ एजेंट प्रोफ़ाइल"),
            {
                val sb = StringBuilder()
                AgentStudio().all().forEach { p ->
                    sb.append("• ").append(p.name).append(" (max ").append(p.maxSteps).append(" steps)\n  ")
                        .append(p.role).append("\n  Tools: ").append(p.allowedTools.joinToString(", ")).append("\n\n")
                }
                showInfo(t("browserOS Agent Studio", "एजेंट स्टूडियो"), sb.toString().trim(), t("Open Agent", "एजेंट खोलें")) {
                    onRequestAction("agent")
                }
            }
        ),
        AiHubItem(
            R.drawable.lock, BrandPalette.Cyan, "OFFLINE",
            t("Developer Tools", "डेवलपर टूल्स"),
            t("JSON formatter, SHA-256, Base64 & Regex tester", "ऑफ़लाइन डेवलपर उपयोगिताएँ"),
            { onOpenRoute(ComposeHostActivity.ROUTE_DEVTOOLS) }
        ),
        AiHubItem(
            R.drawable.shield, BrandPalette.Emerald, "SAFETY",
            t("Resource Manager", "रिसोर्स मैनेजर"),
            t("Eco / Balanced / Turbo budgets with thermal caps", "बैटरी व तापमान सुरक्षा"),
            {
                val p = DeviceCapabilityManager.inspect(ctx)
                val sb = StringBuilder()
                ResourceManager.Mode.values().forEach { m ->
                    val b = ResourceManager.computeBudget(
                        m, p.safeModelRamBudgetMb, p.cpuCores, p.batteryPct, p.charging,
                        p.isThermallyThrottled, p.lowMemory
                    )
                    sb.append("• ").append(m.label(hindi)).append(": ctx ").append(b.maxContextTokens)
                        .append(", threads ").append(b.maxThreads).append(", steps ").append(b.maxAgentSteps)
                        .append(if (b.allowInference) "" else " [PAUSED]").append("\n  ").append(b.reason).append("\n\n")
                }
                showInfo(t("Resource Budgets", "रिसोर्स बजट"), sb.toString().trim())
            }
        ),
        AiHubItem(
            R.drawable.search, BrandPalette.Orange, "LAB",
            t("Experimental Flags", "प्रयोगात्मक सुविधाएँ"),
            t("Optional opt-in flags (all OFF by default)", "सभी डिफ़ॉल्ट बंद"),
            { showLabDialog = true }
        ),
        AiHubItem(
            R.drawable.lock, BrandPalette.Cyan, "SETTINGS",
            t("Providers & Settings", "प्रदाता व सेटिंग्स"),
            t("Themes, search engines & Keystore credentials", "थीम, सर्च व एन्क्रिप्टेड कुंजियाँ"),
            { onOpenRoute(ComposeHostActivity.ROUTE_SETTINGS) }
        ),
        AiHubItem(
            R.drawable.shield, BrandPalette.Emerald, "FREE",
            t("Support browserOS", "browserOS का समर्थन करें"),
            MonetizationManager.statusSummary(ctx, hindi),
            {
                showInfo(
                    t("Support browserOS", "browserOS का समर्थन करें"),
                    t(
                        "browserOS (by developerOS) is 100% free, local-first, and privacy-respecting.\n\n• No mandatory accounts\n• No subscriptions or paywalls\n• No hidden tracking or ads\n• Bring your own AI keys or offline models",
                        "browserOS (developerOS) 100% निःशुल्क और लोकल-फ़र्स्ट है।\n\n• कोई अनिवार्य खाता नहीं\n• कोई विज्ञापन या ट्रैकिंग नहीं"
                    )
                )
            }
        )
    )

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("AI Workspace", "AI वर्कस्पेस"),
                subtitle = t("On-device AI, agents, MCP, skills & pulse", "ऑफ़लाइन AI, एजेंट, MCP व टूल्स"),
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(entries) { idx, item ->
                    GlassCard(
                        modifier = Modifier.appleAppear(idx),
                        onClick = item.onClick
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TintedIconBadge(item.icon, item.accent, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        item.title,
                                        color = c.text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    StatusPill(item.badge, item.accent)
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(item.subtitle, color = c.textMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    dialogTitle?.let { title ->
        AlertDialog(
            onDismissRequest = { dialogTitle = null },
            containerColor = c.surfaceElevated,
            title = { Text(title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(dialogBody, color = c.textMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            dismissButton = if (dialogActionLabel != null) {
                { TextButton(onClick = { dialogTitle = null }) { Text(t("Close", "बंद करें"), color = c.textMuted) } }
            } else null,
            confirmButton = {
                TextButton(onClick = {
                    val act = dialogAction
                    dialogTitle = null
                    act?.invoke()
                }) { Text(dialogActionLabel ?: t("OK", "ठीक है"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (showLabDialog) {
        val flags = listOf(
            LabFlags.FLAG_LOCAL_SERVER to t("Local AI Server", "स्थानीय AI सर्वर"),
            LabFlags.FLAG_DEVICE_MESH to t("Device Mesh / Bridge", "डिवाइस मेश / ब्रिज"),
            LabFlags.FLAG_MULTIMODAL to t("Multimodal / Voice / OCR", "मल्टीमॉडल / वॉइस / OCR"),
            LabFlags.FLAG_OFFLINE_ZIM to t("Offline Archive / ZIM", "ऑफ़लाइन आर्काइव / ZIM"),
            LabFlags.FLAG_FLOW_BUILDER to t("Flow Workflow Builder", "फ़्लो वर्कफ़्लो बिल्डर")
        )
        var refresh by remember { mutableIntStateOf(0) }
        AlertDialog(
            onDismissRequest = { showLabDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("browserOS Lab", "browserOS लैब"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    flags.forEach { (key, label) ->
                        val enabled = remember(refresh) { LabFlags.isEnabled(ctx, key) }
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Text(label, color = c.text, fontSize = 13.5.sp, modifier = Modifier.weight(1f))
                            androidx.compose.material3.Switch(
                                checked = enabled,
                                onCheckedChange = {
                                    LabFlags.toggle(ctx, key)
                                    refresh++
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLabDialog = false }) {
                    Text(t("Done", "हो गया"), color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
