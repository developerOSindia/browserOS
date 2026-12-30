package `in`.devos.browser.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.regex.Pattern

@Composable
fun DevToolsComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en

    var input by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var regexPattern by remember { mutableStateOf("") }
    var showRegex by remember { mutableStateOf(false) }

    fun formatJson(raw: String): String = try {
        val tr = raw.trim()
        when {
            tr.startsWith("{") -> JSONObject(tr).toString(2)
            tr.startsWith("[") -> JSONArray(tr).toString(2)
            else -> "Invalid JSON: must start with { or ["
        }
    } catch (e: Exception) { "JSON Error: ${e.message}" }

    fun sha256(raw: String): String = try {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(StandardCharsets.UTF_8))
        bytes.joinToString("") { "%02x".format(it) }
    } catch (e: Exception) { "Hash Error: ${e.message}" }

    fun decodeB64(raw: String): String = try {
        String(Base64.decode(raw.trim(), Base64.DEFAULT), StandardCharsets.UTF_8)
    } catch (e: Exception) { "Base64 Error: ${e.message}" }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Developer Tools", "डेवलपर टूल्स"),
                subtitle = t("Offline JSON, SHA-256, Base64 & Regex", "ऑफ़लाइन JSON, SHA-256, Base64 व Regex"),
                onBack = onBack,
                trailing = {
                    if (output.isNotEmpty()) {
                        TextButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText("browserOS DevTools", output))
                            Toast.makeText(ctx, t("Copied", "कॉपी हुआ"), Toast.LENGTH_SHORT).show()
                        }) { Text(t("Copy", "कॉपी"), color = c.cyanText, fontSize = 12.sp, fontWeight = FontWeight.Bold) }
                    }
                }
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 4,
                    maxLines = 8,
                    placeholder = { Text(t("Paste JSON, text, Base64, or sample string…", "JSON, टेक्स्ट या Base64 पेस्ट करें…"), color = c.textMuted) },
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = c.surface,
                        unfocusedContainerColor = c.surface,
                        focusedBorderColor = BrandPalette.Cyan.copy(alpha = 0.7f),
                        unfocusedBorderColor = c.border,
                        focusedTextColor = c.text,
                        unfocusedTextColor = c.text
                    )
                )

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolPill("JSON", Modifier.weight(1f)) { output = formatJson(input) }
                    ToolPill("SHA-256", Modifier.weight(1f)) { output = sha256(input) }
                    ToolPill("B64 +", Modifier.weight(1f)) {
                        output = Base64.encodeToString(input.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToolPill("B64 −", Modifier.weight(1f)) { output = decodeB64(input) }
                    ToolPill("Regex", Modifier.weight(1f)) { showRegex = true }
                    ToolPill(t("Clear", "साफ़"), Modifier.weight(1f)) { input = ""; output = "" }
                }

                if (output.isNotEmpty()) {
                    GlassCard {
                        StatusPill(t("Output", "परिणाम"), BrandPalette.Emerald)
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = output,
                            color = c.text,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp
                        )
                    }
                }
            }
        }
    }

    if (showRegex) {
        AlertDialog(
            onDismissRequest = { showRegex = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Regex Tester", "Regex टेस्टर"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    OutlinedTextField(
                        value = regexPattern,
                        onValueChange = { regexPattern = it },
                        singleLine = true,
                        label = { Text(t("Pattern (e.g. \\d+)", "पैटर्न")) }
                    )
                }
            },
            dismissButton = { TextButton(onClick = { showRegex = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    output = try {
                        val m = Pattern.compile(regexPattern).matcher(input)
                        val found = mutableListOf<String>()
                        while (m.find() && found.size < 30) found.add(m.group())
                        if (found.isEmpty()) "No matches found" else "Matches (${found.size}):\n" + found.joinToString("\n• ", prefix = "• ")
                    } catch (e: Exception) { "Regex Error: ${e.message}" }
                    showRegex = false
                }) { Text(t("Test", "जाँचें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

@Composable
private fun ToolPill(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = LocalBrowserOsColors.current
    Surface(
        modifier = modifier
            .height(42.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = c.surfaceElevated,
        border = BorderStroke(1.dp, c.border)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(label, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
