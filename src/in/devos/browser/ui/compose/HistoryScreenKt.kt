package `in`.devos.browser.ui.compose

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.storage.DevOsDb

@Composable
fun HistoryComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val db = remember { DevOsDb.get(ctx) }
    val appPrefs = remember { ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE) }
    val noHistory = appPrefs.getBoolean("no_history_tracking", true)
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    val entries = remember(query, refreshTick) { db.searchHistory(query.trim(), 120) }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("History", "इतिहास"),
                subtitle = if (noHistory) t("Zero History Tracking ON", "ज़ीरो लॉग चालू है") else "${entries.size} saved",
                onBack = onBack,
                trailing = {
                    if (entries.isNotEmpty()) {
                        TextButton(onClick = { db.clearHistory(); refreshTick++ }) {
                            Text(t("Clear", "साफ़ करें"), color = BrandPalette.Red, fontSize = 12.sp)
                        }
                    }
                }
            )

            if (noHistory) {
                Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    GlassCard(
                        borderColor = BrandPalette.Emerald.copy(alpha = 0.45f),
                        backgroundColor = BrandPalette.Emerald.copy(alpha = 0.12f)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TintedIconBadge(R.drawable.shield, BrandPalette.Emerald)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("No History Is Being Recorded", "कोई इतिहास नहीं सहेजा जा रहा"), color = c.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(t("Disable 'No History Tracking' in Privacy Shield if you want visit logs.", "सेटिंग्स में कभी भी बदल सकते हैं।"), color = c.textMuted, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                placeholder = { Text(t("Search history…", "इतिहास खोजें…"), color = c.textMuted) },
                leadingIcon = { Icon(painterResource(R.drawable.search), contentDescription = null, tint = c.textMuted, modifier = Modifier.size(18.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.surface,
                    unfocusedContainerColor = c.surface,
                    focusedBorderColor = c.accent.copy(alpha = 0.6f),
                    unfocusedBorderColor = c.border,
                    focusedTextColor = c.text,
                    unfocusedTextColor = c.text
                )
            )

            if (entries.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(t("No history saved.", "कोई इतिहास नहीं।"), color = c.textMuted, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(entries, key = { it.id }) { entry ->
                        GlassCard(onClick = { onOpenUrl(entry.url) }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.globe, BrandPalette.Cyan, size = 34.dp)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(entry.title.ifBlank { entry.url }, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(entry.url, color = c.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { db.deleteHistory(entry.id); refreshTick++ }) {
                                    Icon(
                                        painter = painterResource(R.drawable.close),
                                        contentDescription = t("Delete history entry", "इतिहास प्रविष्टि हटाएँ"),
                                        tint = c.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
