package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.connectivity.DeviceMeshRegistry
import `in`.devos.browser.engine.BrowserProfile

private data class ConnectivityEntry(
    val icon: Int,
    val accent: Color,
    val badge: String,
    val title: String,
    val subtitle: String,
    val detail: String
)

private val sharedMesh = DeviceMeshRegistry()

@Composable
fun ConnectivityComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit
) {
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en
    var selected by remember { mutableStateOf<ConnectivityEntry?>(null) }

    val profilesSummary = remember {
        BrowserProfile.defaults().joinToString("\n") { p ->
            "• ${p.displayName} — " + if (p.isolationLevel == BrowserProfile.IsolationLevel.PROCESS_ISOLATED)
                "Process-isolated (:private)" else "Logical only (shared cookies)"
        }
    }
    val profilesDetail = remember {
        BrowserProfile.defaults().joinToString("\n\n") { "${it.displayName}:\n${it.isolationDisclosure()}" }
    }

    val items = listOf(
        ConnectivityEntry(
            R.drawable.download,
            BrandPalette.Cyan,
            "ALPHA",
            t("browserOS Drop (LAN Transfer)", "browserOS ड्रॉप"),
            t("Approval-gated local transfer protocol with 6-digit PIN & SHA-256 verification.", "6-अंक PIN व SHA-256 सत्यापन वाला लोकल ट्रांसफर मॉडल।"),
            t("Status: Core protocol & safety gates implemented and JVM-tested (DropProtocol.java). Live mDNS/LAN HTTP server is not enabled yet.", "स्थिति: प्रोटोकॉल नियम लागू व परीक्षित।")
        ),
        ConnectivityEntry(
            R.drawable.reload,
            BrandPalette.Orange,
            "POLICY",
            t("WebDAV Backup & Sync Policy", "WebDAV बैकअप व सिंक"),
            t("Allowed: Bookmarks, Settings, Notes, Knowledge, Themes, Skills, Agents.\nExcluded: API Keys, Private History, Cookies, Passwords.", "API कुंजियाँ, निजी इतिहास और कुकीज़ कभी सिंक नहीं होतीं।"),
            t("Status: Selective manifest planner & conflict detection implemented (WebDavSyncPlan.java). Live WebDAV network client pending.", "स्थिति: सिंक नीति और कॉन्फ़्लिक्ट जाँच लागू।")
        ),
        ConnectivityEntry(
            R.drawable.globe,
            BrandPalette.Emerald,
            "${sharedMesh.listTrusted().size} PAIRED",
            t("Trusted Device Mesh", "विश्वसनीय डिवाइस मेश"),
            t("Manage paired phones, PCs, and self-hosted Ollama / llama.cpp endpoints.", "अपने फ़ोन, PC और लोकल AI सर्वर प्रबंधित करें।"),
            if (sharedMesh.listAll().isEmpty())
                t("No devices paired yet. Connect local Ollama or LM Studio endpoints from AI Chat → Provider.", "कोई डिवाइस जोड़ा नहीं गया है।")
            else
                t("${sharedMesh.listTrusted().size} trusted device(s) registered.", "${sharedMesh.listTrusted().size} विश्वसनीय डिवाइस।")
        ),
        ConnectivityEntry(
            R.drawable.private_mode,
            BrandPalette.Red,
            "HONEST",
            t("Browser Profiles & Isolation", "ब्राउज़र प्रोफ़ाइल व सुरक्षा"),
            profilesSummary,
            profilesDetail
        ),
        ConnectivityEntry(
            R.drawable.shield,
            c.textMuted,
            "NOT BUNDLED",
            t("Optional Modules (VPN / Torrent)", "वैकल्पिक नेटवर्क मॉड्यूल"),
            t("Excluded from the lightweight core APK to preserve speed, battery, and license clarity.", "कोर APK को हल्का रखने के लिए बंडल नहीं किया गया है।"),
            t("browserOS does not claim a free VPN service and does not bundle BitTorrent or custom root certificates.", "बेस APK में कोई VPN या टॉरेंट बंडल नहीं है।")
        )
    )

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Devices, Sync & Profiles", "डिवाइस, सिंक व प्रोफ़ाइल"),
                subtitle = t("Honest status for Drop, WebDAV, Mesh & isolation", "ड्रॉप, सिंक और अलगाव की स्पष्ट स्थिति"),
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items) { entry ->
                    GlassCard(onClick = { selected = entry }) {
                        Row(verticalAlignment = Alignment.Top) {
                            TintedIconBadge(entry.icon, entry.accent, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        entry.title,
                                        color = c.text,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    StatusPill(entry.badge, entry.accent)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(entry.subtitle, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }
        }
    }

    selected?.let { entry ->
        AlertDialog(
            onDismissRequest = { selected = null },
            containerColor = c.surfaceElevated,
            title = { Text(entry.title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(entry.detail, color = c.textMuted, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { selected = null }) {
                    Text(t("OK", "ठीक है"), color = c.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        )
    }
}
