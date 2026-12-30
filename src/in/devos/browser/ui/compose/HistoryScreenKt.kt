package `in`.devos.browser.ui.compose

import android.content.Context
import androidx.core.content.edit
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.storage.DevOsDb
import java.util.Calendar

private fun startOfDayMillis(cal: Calendar): Long {
    val copy = cal.clone() as Calendar
    copy.set(Calendar.HOUR_OF_DAY, 0)
    copy.set(Calendar.MINUTE, 0)
    copy.set(Calendar.SECOND, 0)
    copy.set(Calendar.MILLISECOND, 0)
    return copy.timeInMillis
}

internal fun historyBucketAt(tsMs: Long, nowMs: Long, hindi: Boolean): String {
    val today = Calendar.getInstance().apply { timeInMillis = nowMs }
    val todayStart = startOfDayMillis(today)
    val yesterdayCal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
    val yesterdayStart = startOfDayMillis(yesterdayCal)
    val weekCal = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -7) }
    val weekStart = startOfDayMillis(weekCal)
    return when {
        tsMs >= todayStart -> if (hindi) "आज" else "Today"
        tsMs >= yesterdayStart -> if (hindi) "कल" else "Yesterday"
        tsMs >= weekStart -> if (hindi) "पिछले 7 दिन" else "Last 7 Days"
        else -> if (hindi) "पुराना" else "Older"
    }
}

private fun historyBucket(tsMs: Long, hindi: Boolean): String =
    historyBucketAt(tsMs, System.currentTimeMillis(), hindi)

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
    val bp = remember { ctx.getSharedPreferences("devos_browser_prefs", Context.MODE_PRIVATE) }
    val noHistory = appPrefs.getBoolean("no_history_tracking", true)
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var selectedDomain by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showClearDialog by remember { mutableStateOf(false) }
    var expireDays by remember { mutableIntStateOf(bp.getInt("history_expire_days", 0)) }

    val rawEntries = remember(query, refreshTick) { db.searchHistory(query.trim(), 200) }
    val domains = remember(rawEntries) {
        rawEntries.map { PrivacyEngine.hostOf(it.url) }.filter { it.isNotBlank() }.distinct().take(12)
    }
    val entries = remember(rawEntries, selectedDomain) {
        if (selectedDomain.isBlank()) rawEntries
        else rawEntries.filter { PrivacyEngine.hostOf(it.url).equals(selectedDomain, ignoreCase = true) }
    }
    val grouped = remember(entries, hindi) {
        val map = LinkedHashMap<String, MutableList<DevOsDb.HistoryEntry>>()
        entries.forEach { e ->
            val label = historyBucket(e.visitedAt, hindi)
            map.getOrPut(label) { mutableListOf() }.add(e)
        }
        map.entries.toList()
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("History", "इतिहास"),
                subtitle = if (noHistory) t("Zero History Tracking ON", "ज़ीरो लॉग चालू है") else "${entries.size} saved",
                onBack = onBack,
                trailing = {
                    if (entries.isNotEmpty() || !noHistory) {
                        TextButton(onClick = { showClearDialog = true }) {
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
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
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

            if (domains.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedDomain.isEmpty(),
                        onClick = { selectedDomain = "" },
                        label = { Text(t("All Sites", "सभी साइटें")) }
                    )
                    domains.forEach { d ->
                        FilterChip(
                            selected = selectedDomain == d,
                            onClick = { selectedDomain = if (selectedDomain == d) "" else d },
                            label = { Text(d, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }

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
                    grouped.forEach { (bucket, rows) ->
                        item(key = "hdr_$bucket") {
                            Text(
                                text = "$bucket (${rows.size})",
                                color = c.textMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp, start = 4.dp)
                            )
                        }
                        items(rows, key = { it.id }) { entry ->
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

    if (showClearDialog) {
        val now = System.currentTimeMillis()
        val choices = listOf(
            t("Last hour", "पिछला घंटा") to (now - 3_600_000L),
            t("Last 24 hours", "पिछले 24 घंटे") to (now - 86_400_000L),
            t("Last 7 days", "पिछले 7 दिन") to (now - 7L * 86_400_000L),
            t("All history", "पूरा इतिहास") to 0L
        )
        AlertDialog(
            onDismissRequest = { showClearDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Clear Browsing History", "ब्राउज़िंग इतिहास साफ़ करें"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    choices.forEach { (label, since) ->
                        TextButton(
                            onClick = {
                                if (since == 0L) db.clearHistory() else db.deleteHistorySince(since)
                                refreshTick++
                                showClearDialog = false
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(label, color = if (since == 0L) BrandPalette.Red else c.text, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp), color = c.border)
                    Text(
                        t("Auto-expire history after:", "इतिहास स्वतः मिटाने की अवधि:"),
                        color = c.textMuted, fontSize = 12.sp
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        listOf(0 to t("Never", "कभी नहीं"), 7 to "7d", 30 to "30d", 90 to "90d").forEach { (days, label) ->
                            FilterChip(
                                selected = expireDays == days,
                                onClick = {
                                    expireDays = days
                                    bp.edit { putInt("history_expire_days", days) }
                                    if (days > 0) {
                                        db.pruneHistoryOlderThan(System.currentTimeMillis() - days * 86_400_000L)
                                        refreshTick++
                                    }
                                },
                                label = { Text(label, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showClearDialog = false }) { Text(t("Close", "बंद करें"), color = c.accent) }
            }
        )
    }
}
