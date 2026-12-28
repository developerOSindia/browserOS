package `in`.devos.browser.ui.compose

import android.content.Context
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.BuildConfig
import `in`.devos.browser.R
import `in`.devos.browser.ai.AiProvider
import `in`.devos.browser.monetization.MonetizationManager
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.ui.Theme as LegacyTheme
import java.util.Locale

@Composable
fun SettingsComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    themeMode: Int,
    accentIdx: Int,
    onBack: () -> Unit,
    onThemeChanged: (Int, Int) -> Unit,
    onClearBrowsingData: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val bp = remember { ctx.getSharedPreferences("devos_browser_prefs", Context.MODE_PRIVATE) }
    val appPrefs = remember { ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE) }

    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var engineIdx by remember { mutableIntStateOf(bp.getInt("search_engine", 0)) }
    var customEngine by remember { mutableStateOf(bp.getString("custom_search_url", "") ?: "") }
    var bottomOmnibar by remember { mutableStateOf(bp.getBoolean("bottom_omnibar", false)) }
    var stripParams by remember { mutableStateOf(bp.getBoolean("strip_tracking", true)) }
    var persistTabs by remember { mutableStateOf(bp.getBoolean("persist_tabs", true)) }
    var noHistory by remember { mutableStateOf(appPrefs.getBoolean("no_history_tracking", true)) }
    var dataSaver by remember { mutableStateOf(appPrefs.getBoolean("data_saver", false)) }

    var showEnginePicker by remember { mutableStateOf(false) }
    var confirmClearKeys by remember { mutableStateOf(false) }
    var confirmClearData by remember { mutableStateOf(false) }

    val q = query.trim().lowercase(Locale.ROOT)
    fun matches(text: String) = q.isEmpty() || text.lowercase(Locale.ROOT).contains(q)

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Settings", "सेटिंग्स"),
                subtitle = t("Themes, privacy, search & storage", "थीम, गोपनीयता, सर्च व स्टोरेज"),
                onBack = onBack
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
                placeholder = { Text(t("Search settings…", "सेटिंग्स खोजें…"), color = c.textMuted, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.search),
                        contentDescription = null,
                        tint = c.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                },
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

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (matches("theme appearance amoled dark light accent color")) {
                    item {
                        SectionLabel(t("Appearance", "रूप और रंग"))
                        GlassCard {
                            Text(
                                text = t("Theme", "थीम"),
                                color = c.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                val themes = listOf(
                                    LegacyTheme.MODE_AMOLED to t("AMOLED", "AMOLED"),
                                    LegacyTheme.MODE_DARK to t("Dark", "डार्क"),
                                    LegacyTheme.MODE_LIGHT to t("Light", "लाइट")
                                )
                                themes.forEach { (mode, label) ->
                                    val selected = themeMode == mode
                                    val bg by animateColorAsState(
                                        if (selected) c.accent.copy(alpha = 0.18f) else c.surfaceElevated,
                                        label = "themeChipBg"
                                    )
                                    val border = if (selected) c.accent else c.border
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(44.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { onThemeChanged(mode, accentIdx) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = bg,
                                        border = BorderStroke(if (selected) 1.5.dp else 1.dp, border)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = label,
                                                color = if (selected) c.accent else c.text,
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(Modifier.height(16.dp))
                            Text(
                                text = t("Accent Color", "मुख्य रंग"),
                                color = c.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                BrandPalette.Accents.forEachIndexed { idx, swatch ->
                                    val sel = accentIdx == idx
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .background(swatch)
                                            .border(
                                                width = if (sel) 3.dp else 1.dp,
                                                color = if (sel) c.text else Color.Transparent,
                                                shape = CircleShape
                                            )
                                            .clickable { onThemeChanged(themeMode, idx) }
                                    )
                                }
                                Spacer(Modifier.weight(1f))
                                Text(
                                    text = (if (hindi) BrandPalette.AccentNamesHi else BrandPalette.AccentNamesEn)[accentIdx.coerceIn(0, 3)],
                                    color = c.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }

                if (matches("search engine duckduckgo brave google custom")) {
                    val isCustom = engineIdx == PrivacyEngine.SEARCH_ENGINES.size && PrivacyEngine.isValidSearchTemplate(customEngine)
                    val safeIdx = engineIdx.coerceIn(0, PrivacyEngine.SEARCH_ENGINES.lastIndex)
                    val engineName = if (isCustom) t("Custom Engine", "कस्टम इंजन") else PrivacyEngine.SEARCH_ENGINES[safeIdx][0]
                    item {
                        SectionLabel(t("Browsing", "ब्राउज़िंग"))
                        GlassCard(onClick = { showEnginePicker = true }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.search, BrandPalette.Orange)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t("Search Engine", "सर्च इंजन"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(if (isCustom) customEngine else engineName, color = c.textMuted, fontSize = 12.sp, maxLines = 1)
                                }
                                StatusPill(t("Change", "बदलें"), BrandPalette.Cyan)
                            }
                        }
                    }
                }

                if (matches("address bar omnibar bottom top one hand thumb")) {
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.globe,
                            iconColor = BrandPalette.Orange,
                            title = t("Bottom Address Bar", "नीचे एड्रेस बार"),
                            subtitle = t("Easier one-handed thumb reach while browsing", "एक हाथ से आसान ब्राउज़िंग"),
                            checked = bottomOmnibar,
                            onCheckedChange = {
                                bottomOmnibar = it
                                bp.edit().putBoolean("bottom_omnibar", it).apply()
                            }
                        )
                    }
                }

                if (matches("data saver images uc fast")) {
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.download,
                            iconColor = BrandPalette.Emerald,
                            title = t("Data Saver (No Images)", "डेटा सेवर (बिना इमेज)"),
                            subtitle = t("UC-style fast browsing by blocking images", "तेज़ ब्राउज़िंग व डेटा बचत"),
                            checked = dataSaver,
                            onCheckedChange = {
                                dataSaver = it
                                appPrefs.edit().putBoolean("data_saver", it).apply()
                            }
                        )
                    }
                }

                if (matches("history tracking zero logs privacy strip params restore tabs")) {
                    item {
                        SectionLabel(t("Privacy & Zero Tracking", "गोपनीयता व सुरक्षा"))
                        ToggleRowCard(
                            iconRes = R.drawable.shield,
                            iconColor = BrandPalette.Emerald,
                            title = t("No History Tracking (Zero Logs)", "इतिहास ट्रैकिंग बंद रखें"),
                            subtitle = t("Never store browsing history, closed tabs, or watch positions", "कोई इतिहास या वॉच लॉग नहीं सहेजा जाता"),
                            checked = noHistory,
                            onCheckedChange = {
                                noHistory = it
                                appPrefs.edit().putBoolean("no_history_tracking", it).apply()
                                if (it) {
                                    DevOsDb.get(ctx).clearHistory()
                                    DevOsDb.get(ctx).replaceTabs(emptyList())
                                    ctx.getSharedPreferences("player_positions", Context.MODE_PRIVATE).edit().clear().apply()
                                }
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.globe,
                            iconColor = BrandPalette.Cyan,
                            title = t("Strip Tracking Parameters", "ट्रैकिंग पैरामीटर हटाएँ"),
                            subtitle = t("Removes utm_*, fbclid, gclid from URLs automatically", "लिंक से ट्रैकिंग पैरामीटर हटाता है"),
                            checked = stripParams,
                            onCheckedChange = {
                                stripParams = it
                                bp.edit().putBoolean("strip_tracking", it).apply()
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.reload,
                            iconColor = BrandPalette.Orange,
                            title = t("Restore Tabs on Startup", "स्टार्टअप पर टैब वापस लाएँ"),
                            subtitle = if (noHistory) t("Paused while No History Tracking is ON", "जीरो लॉग चालू होने पर बंद")
                                       else t("Reopen previous session tabs lazily", "पिछले टैब सुरक्षित रखें"),
                            checked = persistTabs && !noHistory,
                            enabled = !noHistory,
                            onCheckedChange = {
                                persistTabs = it
                                bp.edit().putBoolean("persist_tabs", it).apply()
                            }
                        )
                    }
                }

                if (matches("ai keys tokens usage clear browsing data")) {
                    item {
                        SectionLabel(t("AI & Storage", "AI व स्टोरेज"))
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.assistant, BrandPalette.Cyan)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t("AI Usage (This Session)", "AI उपयोग (इस सत्र में)"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "${AiProvider.totalRequests.get()} requests · ${AiProvider.totalTokens.get()} tokens",
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                StatusPill(t("Local", "लोकल"), BrandPalette.Emerald)
                            }
                        }
                    }

                    if (!guest) {
                        item {
                            GlassCard(onClick = { confirmClearKeys = true }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.lock, BrandPalette.Orange)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t("Clear Saved AI API Keys", "सहेजी गई AI कुंजियाँ हटाएँ"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text(t("Wipes all Android Keystore-encrypted API keys", "सभी एन्क्रिप्टेड कुंजियाँ हटाएँ"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        item {
                            GlassCard(onClick = { confirmClearData = true }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.close, BrandPalette.Red)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t("Clear Browsing Data", "ब्राउज़िंग डेटा साफ़ करें"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text(t("History, saved tabs, cookies & watch positions", "इतिहास, टैब और कुकीज़ हटाएँ"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                if (matches("about version build monetization free open license")) {
                    item {
                        SectionLabel(t("About browserOS", "browserOS के बारे में"))
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("browserOS ${BuildConfig.VERSION_NAME}", color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        MonetizationManager.statusSummary(ctx, hindi),
                                        color = c.textMuted,
                                        fontSize = 12.sp
                                    )
                                }
                                StatusPill(t("Free", "मुफ़्त"), BrandPalette.Emerald)
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                    }
                }
            }
        }
    }

    if (showEnginePicker) {
        var draftCustom by remember { mutableStateOf(customEngine) }
        var customError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEnginePicker = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Search Engine", "सर्च इंजन"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    PrivacyEngine.SEARCH_ENGINES.forEachIndexed { idx, row ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    engineIdx = idx
                                    bp.edit().putInt("search_engine", idx).apply()
                                    showEnginePicker = false
                                }
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = engineIdx == idx, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(row[0], color = c.text, fontSize = 14.5.sp)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(t("Custom HTTPS Template", "कस्टम HTTPS टेम्पलेट"), color = c.textMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = draftCustom,
                        onValueChange = { draftCustom = it; customError = "" },
                        singleLine = true,
                        placeholder = { Text("https://kagi.com/search?q={query}", color = c.textMuted, fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (customError.isNotEmpty()) {
                        Text(customError, color = BrandPalette.Red, fontSize = 11.sp)
                    }
                    TextButton(onClick = {
                        val trimmed = draftCustom.trim()
                        if (PrivacyEngine.isValidSearchTemplate(trimmed)) {
                            customEngine = trimmed
                            engineIdx = PrivacyEngine.SEARCH_ENGINES.size
                            bp.edit()
                                .putString("custom_search_url", trimmed)
                                .putInt("search_engine", engineIdx)
                                .apply()
                            showEnginePicker = false
                        } else {
                            customError = t("Must be public HTTPS URL containing {query}", "सार्वजनिक HTTPS URL जिसमें {query} हो")
                        }
                    }) {
                        Text(t("Use Custom URL", "कस्टम URL चुनें"), color = BrandPalette.Cyan, fontWeight = FontWeight.SemiBold)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showEnginePicker = false }) {
                    Text(t("Close", "बंद करें"), color = c.accent)
                }
            }
        )
    }

    if (confirmClearKeys) {
        AlertDialog(
            onDismissRequest = { confirmClearKeys = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Clear AI API keys?", "AI कुंजियाँ हटाएँ?"), color = c.text) },
            text = { Text(t("Removes all Keystore-encrypted API keys from this device.", "सभी एन्क्रिप्टेड कुंजियाँ हटा दी जाएँगी।"), color = c.textMuted) },
            dismissButton = { TextButton(onClick = { confirmClearKeys = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    AiProvider(ctx, false).clearAllKeys()
                    Toast.makeText(ctx, t("API keys cleared", "कुंजियाँ हटाई गईं"), Toast.LENGTH_SHORT).show()
                    confirmClearKeys = false
                }) { Text(t("Clear", "हटाएँ"), color = BrandPalette.Red, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Clear browsing data?", "डेटा साफ़ करें?"), color = c.text) },
            text = { Text(t("Clears history, saved tabs, cookies, and watch positions.", "इतिहास, टैब, कुकीज़ और वॉच पोजीशन मिट जाएँगी।"), color = c.textMuted) },
            dismissButton = { TextButton(onClick = { confirmClearData = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    DevOsDb.get(ctx).clearAllBrowsingData()
                    ctx.getSharedPreferences("player_positions", Context.MODE_PRIVATE).edit().clear().apply()
                    onClearBrowsingData()
                    Toast.makeText(ctx, t("Browsing data cleared", "डेटा साफ़ हो गया"), Toast.LENGTH_SHORT).show()
                    confirmClearData = false
                }) { Text(t("Clear", "साफ़ करें"), color = BrandPalette.Red, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    val c = LocalBrowserOsColors.current
    Text(
        text = text.uppercase(Locale.ROOT),
        color = c.textMuted,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 0.8.sp,
        modifier = Modifier.padding(start = 4.dp, top = 8.dp, bottom = 6.dp)
    )
}

@Composable
fun ToggleRowCard(
    iconRes: Int,
    iconColor: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val c = LocalBrowserOsColors.current
    GlassCard(onClick = if (enabled) ({ onCheckedChange(!checked) }) else null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TintedIconBadge(iconRes, iconColor)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = if (enabled) c.text else c.textMuted, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = BrandPalette.Emerald,
                    uncheckedThumbColor = c.textMuted,
                    uncheckedTrackColor = c.surfaceElevated
                )
            )
        }
    }
}
