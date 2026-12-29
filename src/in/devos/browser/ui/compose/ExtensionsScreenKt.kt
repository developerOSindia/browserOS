package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.extensions.api.ExtensionApiRegistry
import `in`.devos.browser.extensions.api.ExtensionPermission
import `in`.devos.browser.extensions.registry.ExtensionRegistry
import `in`.devos.browser.extensions.runtime.ExtensionManager
import `in`.devos.browser.privacy.PrivacyEngine

@Composable
fun ExtensionsComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    currentUrl: String,
    onBack: () -> Unit,
    onImportZip: () -> Unit,
    onRunExtensionAction: (String) -> Unit,
    onChanged: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val manager = remember { ExtensionManager.get(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var detailRecord by remember { mutableStateOf<ExtensionRegistry.Record?>(null) }
    var infoDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    val host = remember(currentUrl) { PrivacyEngine.hostOf(currentUrl) }
    val records = remember(query, refreshTick) {
        val q = query.trim().lowercase()
        manager.registry.all().filter { rec ->
            q.isEmpty() || "${rec.manifest.name} ${rec.manifest.description} ${rec.manifest.id}".lowercase().contains(q)
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Extensions", "एक्सटेंशन"),
                subtitle = if (host.isNotEmpty())
                    t("Active on $host: ${manager.toolbar.activeStyleCount(currentUrl, guest)}", "सक्रिय ($host): ${manager.toolbar.activeStyleCount(currentUrl, guest)}")
                else t("Built-in & local ZIP extensions", "बिल्ट-इन व लोकल ZIP एक्सटेंशन"),
                onBack = onBack,
                trailing = {
                    if (!guest) {
                        TextButton(onClick = onImportZip) {
                            Text(t("+ ZIP", "+ ZIP"), color = c.orangeText, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                placeholder = { Text(t("Search extensions…", "एक्सटेंशन खोजें…"), color = c.textMuted, fontSize = 13.5.sp, maxLines = 1) },
                leadingIcon = { Icon(painterResource(R.drawable.search), contentDescription = null, tint = c.textMuted, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.surface,
                    unfocusedContainerColor = c.surface,
                    focusedBorderColor = c.accent.copy(alpha = 0.6f),
                    unfocusedBorderColor = c.border,
                    focusedTextColor = c.text,
                    unfocusedTextColor = c.text
                )
            )

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val sb = StringBuilder()
                        ExtensionApiRegistry.APIS.forEach { e ->
                            sb.append("[").append(e.status).append("] ").append(e.name).append("\n  ").append(e.notes).append("\n\n")
                        }
                        infoDialog = t("API Compatibility Matrix", "API संगतता सूची") to sb.toString().trim()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(t("API Matrix", "API संगतता"), color = c.text, fontSize = 12.sp) }
                OutlinedButton(
                    onClick = {
                        val entries = manager.audit.list()
                        val body = if (entries.isEmpty()) t("No extension events recorded yet.", "अभी कोई घटना दर्ज नहीं है।")
                        else entries.take(25).joinToString("\n") { "• [${it.event}] ${it.extensionId}" + if (it.detail.isEmpty()) "" else " — ${it.detail}" }
                        infoDialog = t("Extension Audit Log", "एक्सटेंशन ऑडिट लॉग") to body
                    },
                    modifier = Modifier.weight(1f)
                ) { Text(t("Audit Log", "ऑडिट लॉग"), color = c.text, fontSize = 12.sp) }
            }

            if (guest) {
                Surface(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = BrandPalette.Orange.copy(alpha = 0.12f)
                ) {
                    Text(
                        t(
                            "Private mode: extension changes and ZIP imports are disabled so regular browsing settings stay isolated.",
                            "प्राइवेट मोड: सामान्य सेटिंग्स सुरक्षित रखने के लिए एक्सटेंशन बदलाव व ZIP इम्पोर्ट बंद हैं।"
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        color = c.text,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(records, key = { _, r -> r.manifest.id }) { idx, rec ->
                    GlassCard(modifier = Modifier.appleAppear(idx)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusPill(
                                        if (rec.builtIn) t("BUILT-IN", "बिल्ट-इन") else t("INSTALLED", "इंस्टॉल्ड"),
                                        if (rec.builtIn) BrandPalette.Cyan else BrandPalette.Orange
                                    )
                                    Text("v${rec.manifest.version}", color = c.textMuted, fontSize = 11.sp)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(rec.manifest.name, color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                                Text(rec.manifest.description, color = c.textMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                            Spacer(Modifier.width(8.dp))
                            Switch(
                                checked = rec.enabled,
                                enabled = !guest,
                                onCheckedChange = { on ->
                                    if (!guest) {
                                        manager.setEnabled(rec.manifest.id, on)
                                        onChanged()
                                        refreshTick++
                                    }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                                    checkedTrackColor = BrandPalette.Emerald
                                )
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { detailRecord = rec },
                                modifier = Modifier.weight(1f)
                            ) { Text(t("Details", "विवरण"), color = c.text, fontSize = 12.sp) }
                            if (rec.manifest.id == "browseros.privacy-shield" ||
                                rec.manifest.id == "browseros.web-clipper" ||
                                rec.manifest.id == "browseros.developer-tools"
                            ) {
                                Button(
                                    onClick = { onRunExtensionAction(rec.manifest.id) },
                                    colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                    modifier = Modifier.weight(1f)
                                ) { Text(t("Open", "खोलें"), fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }
    }

    detailRecord?.let { rec ->
        val sb = StringBuilder()
        sb.append("ID: ").append(rec.manifest.id).append("\n")
            .append("Version: ").append(rec.manifest.version).append("\n")
            .append("Author: ").append(rec.manifest.author).append(" · ").append(rec.manifest.license).append("\n")
            .append("Private mode: ").append(if (rec.manifest.privateBrowsing) "Allowed if opted in" else "Disabled").append("\n\n")
            .append("Permissions:\n")
        if (rec.manifest.permissions.isEmpty()) sb.append("• None")
        else rec.manifest.permissions.forEach { p ->
            val ep = ExtensionPermission.fromId(p)
            sb.append("• ").append(p).append(if (ep == null) "" else " — ${ep.description(hindi)}").append("\n")
        }
        AlertDialog(
            onDismissRequest = { detailRecord = null },
            containerColor = c.surfaceElevated,
            title = { Text(rec.manifest.name, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(sb.toString().trim(), color = c.textMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            dismissButton = if (!rec.builtIn) {
                {
                    TextButton(onClick = {
                        manager.uninstall(rec.manifest.id)
                        onChanged()
                        refreshTick++
                        detailRecord = null
                    }) { Text(t("Uninstall", "हटाएँ"), color = BrandPalette.Red) }
                }
            } else null,
            confirmButton = {
                TextButton(onClick = { detailRecord = null }) {
                    Text(t("Close", "बंद करें"), color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    infoDialog?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { infoDialog = null },
            containerColor = c.surfaceElevated,
            title = { Text(title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(body, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 18.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { infoDialog = null }) {
                    Text(t("OK", "ठीक है"), color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
