package `in`.devos.browser.ui.compose

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.McpClient
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.security.KeyStoreVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun McpComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("browseros_mcp_servers", Context.MODE_PRIVATE) }
    val vault = remember(guest) { if (guest) null else KeyStoreVault(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var refreshTick by remember { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<Pair<String, String>?>(null) }

    val servers = remember(refreshTick, guest) {
        if (guest) emptyList()
        else prefs.all.entries.map { it.key to it.value.toString() }.sortedBy { it.first.lowercase() }
    }

    fun testServer(name: String, url: String) {
        val token = vault?.getSecret("mcp_$name") ?: ""
        Toast.makeText(ctx, t("Connecting to $name…", "जोड़ रहे हैं: $name…"), Toast.LENGTH_SHORT).show()
        scope.launch(Dispatchers.IO) {
            val result = try {
                val tools = McpClient.listTools(McpClient.ServerConfig(name, url, token))
                if (tools == null || tools.length() == 0) {
                    t("MCP Connected", "MCP जुड़ गया") to t("Connected successfully. Server returned 0 tools.", "सफलतापूर्वक जुड़ा। 0 टूल्स मिले।")
                } else {
                    val sb = StringBuilder("${tools.length()} tool(s) discovered:\n\n")
                    for (i in 0 until tools.length()) {
                        val tool = tools.optJSONObject(i) ?: continue
                        sb.append("• ").append(tool.optString("name"))
                            .append("\n  ").append(tool.optString("description", "")).append("\n\n")
                    }
                    t("MCP Connected", "MCP जुड़ गया") to sb.toString().trim()
                }
            } catch (e: Exception) {
                t("Connection Failed", "कनेक्शन विफल") to (e.message ?: e.javaClass.simpleName)
            }
            scope.launch(Dispatchers.Main) { testResult = result }
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("MCP Servers", "MCP सर्वर"),
                subtitle = t("Opt-in HTTPS tool servers · Keystore auth", "ऑप्ट-इन HTTPS टूल सर्वर"),
                onBack = onBack,
                trailing = {
                    if (!guest) {
                        TextButton(onClick = { showAdd = true }) {
                            Text(t("+ Add", "+ जोड़ें"), color = c.orangeText, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            )

            if (servers.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    GlassCard(modifier = Modifier.appleAppear(0)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                            TintedIconBadge(R.drawable.plus, BrandPalette.Cyan, size = 48.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(t("No MCP servers configured", "अभी कोई MCP सर्वर नहीं"), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                t("Discovered tools are inspected first and never run without your permission.", "कोई भी टूल बिना अनुमति नहीं चलता।"),
                                color = c.textMuted, fontSize = 12.5.sp
                            )
                            if (!guest) {
                                Spacer(Modifier.height(14.dp))
                                GradientActionButton(t("Add HTTPS MCP Server", "MCP सर्वर जोड़ें"), onClick = { showAdd = true }, modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(servers, key = { _, it -> it.first }) { idx, (name, url) ->
                        GlassCard(modifier = Modifier.appleAppear(idx)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(name, color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                StatusPill("HTTPS", BrandPalette.Cyan)
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(url, color = c.cyanText, fontSize = 12.sp)
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = { testServer(name, url) },
                                    modifier = Modifier.weight(2f)
                                ) { Text(t("Test & List Tools", "जाँचें व टूल्स देखें"), fontSize = 12.5.sp) }
                                OutlinedButton(
                                    onClick = {
                                        prefs.edit().remove(name).apply()
                                        vault?.remove("mcp_$name")
                                        refreshTick++
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text(t("Remove", "हटाएँ"), color = BrandPalette.Red, fontSize = 12.5.sp) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        var name by remember { mutableStateOf("") }
        var url by remember { mutableStateOf("") }
        var token by remember { mutableStateOf("") }
        var error by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Add Remote MCP Server", "MCP सर्वर जोड़ें"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    OutlinedTextField(value = name, onValueChange = { name = it; error = "" }, singleLine = true, label = { Text(t("Server name", "सर्वर नाम")) })
                    OutlinedTextField(value = url, onValueChange = { url = it; error = "" }, singleLine = true, label = { Text("https://mcp.example.com/rpc") })
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        label = { Text(t("Optional Bearer token", "वैकल्पिक टोकन")) }
                    )
                    if (error.isNotEmpty()) Text(error, color = BrandPalette.Red, fontSize = 11.5.sp)
                }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    val n = name.trim()
                    val u = url.trim()
                    if (n.isEmpty()) { error = t("Enter server name", "नाम लिखें"); return@TextButton }
                    if (!PrivacyEngine.isPublicHttpsUrl(u)) { error = t("Public HTTPS URL required", "सार्वजनिक HTTPS URL आवश्यक"); return@TextButton }
                    prefs.edit().putString(n, u).apply()
                    if (token.isNotBlank()) vault?.putSecret("mcp_$n", token.trim()) else vault?.remove("mcp_$n")
                    showAdd = false
                    refreshTick++
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    testResult?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { testResult = null },
            containerColor = c.surfaceElevated,
            title = { Text(title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(body, color = c.textMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { testResult = null }) {
                    Text(t("OK", "ठीक है"), color = c.accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
