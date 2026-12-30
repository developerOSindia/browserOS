package `in`.devos.browser.ui.compose

import android.content.Context
import androidx.core.content.edit
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.BuildConfig
import `in`.devos.browser.Policy
import `in`.devos.browser.R
import `in`.devos.browser.agent.BotTeamPrefs
import `in`.devos.browser.agent.CronBotScheduler
import `in`.devos.browser.ai.AiProvider
import `in`.devos.browser.engine.AccessibilityPrefs
import `in`.devos.browser.engine.PageWatchStore
import `in`.devos.browser.monetization.MonetizationManager
import `in`.devos.browser.privacy.FilterSubscriptionManager
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.privacy.SitePermissionPolicy
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.storage.ZeroHistoryPolicy
import `in`.devos.browser.ui.Theme as LegacyTheme
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun interface PrivacyApplyCallback {
    fun onApply(shield: Boolean, popupBlock: Boolean, strict: Boolean, allowSite: Boolean)
}

/**
 * Action-layer guard ensuring private-mode (guest) screens running in the main process
 * cannot mutate regular-browsing global privacy settings, blocklists, API keys, or history.
 */
object PrivateModeSettingsGuard {
    @JvmStatic
    fun canModifyGlobalPreferences(guest: Boolean): Boolean = !guest

    @JvmStatic
    fun canClearBrowsingData(guest: Boolean): Boolean = !guest

    @JvmStatic
    fun effectiveAllowSite(guest: Boolean, allowSite: Boolean): Boolean =
        if (guest) false else allowSite

    @JvmStatic
    fun setZeroHistoryIfRegular(ctx: Context, guest: Boolean, enabled: Boolean): Boolean {
        if (guest) return false
        ZeroHistoryPolicy.setZeroHistory(ctx, enabled)
        return true
    }

    @JvmStatic
    fun wipeAllHistoryIfRegular(ctx: Context, guest: Boolean): Boolean {
        if (guest) return false
        ZeroHistoryPolicy.wipeAllHistoryNow(ctx)
        return true
    }

    @JvmStatic
    fun clearBrowsingDataIfRegular(
        ctx: Context,
        guest: Boolean,
        onClearBrowsingData: Runnable
    ): Boolean {
        if (guest) return false
        ZeroHistoryPolicy.wipeAllHistoryNow(ctx)
        onClearBrowsingData.run()
        return true
    }

    @JvmStatic
    fun clearAiKeysIfRegular(ctx: Context, guest: Boolean): Boolean {
        if (guest) return false
        AiProvider(ctx, false).clearAllKeys()
        return true
    }

    @JvmStatic
    fun updateSiteProtectionIfRegular(
        guest: Boolean,
        host: String,
        level: FilterSubscriptionManager.ProtectionLevel
    ): Boolean {
        if (guest || host.isBlank()) return false
        Policy.subscriptions().setSiteProtection(host, level)
        return true
    }

    @JvmStatic
    fun addCustomBlockDomainIfRegular(ctx: Context, guest: Boolean, rawDomain: String): Boolean {
        if (guest) return false
        val d = rawDomain.trim().lowercase(Locale.ROOT)
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore("/")
        if (!Policy.isValidBlockDomain(d)) return false
        Policy.addUserBlockDomain(d)
        val customPrefs = ctx.getSharedPreferences("devos_custom_blocklist", Context.MODE_PRIVATE)
        val next = (customPrefs.getStringSet("domains", emptySet()) ?: emptySet()).toMutableSet()
        next.add(d)
        customPrefs.edit().putStringSet("domains", next).apply()
        return true
    }

    @JvmStatic
    fun removeCustomBlockDomainIfRegular(ctx: Context, guest: Boolean, domain: String): Boolean {
        if (guest) return false
        Policy.removeUserBlockDomain(domain)
        val customPrefs = ctx.getSharedPreferences("devos_custom_blocklist", Context.MODE_PRIVATE)
        val next = (customPrefs.getStringSet("domains", emptySet()) ?: emptySet()).toMutableSet()
        next.remove(domain)
        customPrefs.edit().putStringSet("domains", next).apply()
        return true
    }

    @JvmStatic
    fun applyPrivacyShieldChanges(
        ctx: Context,
        guest: Boolean,
        noHistory: Boolean,
        currentHost: String,
        shield: Boolean,
        popupBlock: Boolean,
        strict: Boolean,
        allowSite: Boolean,
        onApply: PrivacyApplyCallback
    ): Boolean {
        val effectiveAllow = effectiveAllowSite(guest, allowSite)
        val updatedGlobal = setZeroHistoryIfRegular(ctx, guest, noHistory)
        if (currentHost.isNotBlank()) {
            val nextLevel = when {
                effectiveAllow || !shield -> FilterSubscriptionManager.ProtectionLevel.OFF
                strict -> FilterSubscriptionManager.ProtectionLevel.STRICT
                else -> FilterSubscriptionManager.ProtectionLevel.BALANCED
            }
            updateSiteProtectionIfRegular(guest, currentHost, nextLevel)
        }
        onApply.onApply(shield, popupBlock, strict, effectiveAllow)
        return updatedGlobal
    }
}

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
    var toolbarClassicOrder by remember { mutableStateOf(bp.getBoolean("toolbar_classic_order", false)) }
    var simpleMode by remember { mutableStateOf(bp.getBoolean("simple_mode", false)) }
    var stripParams by remember { mutableStateOf(bp.getBoolean("strip_tracking", true)) }
    var persistTabs by remember { mutableStateOf(bp.getBoolean("persist_tabs", true)) }
    var noHistory by remember(guest) {
        mutableStateOf(if (guest) true else appPrefs.getBoolean("no_history_tracking", true))
    }
    var dataSaver by remember { mutableStateOf(appPrefs.getBoolean("data_saver", false)) }
    var textZoomPct by remember { mutableIntStateOf(appPrefs.getInt("text_zoom", 100)) }
    var highContrast by remember { mutableStateOf(bp.getBoolean("high_contrast", false)) }
    var extraSpacing by remember { mutableStateOf(bp.getBoolean("extra_spacing", false)) }
    var reducedMotion by remember { mutableStateOf(bp.getBoolean("reduced_motion", false)) }
    var activeProfile by remember { mutableStateOf(bp.getString("active_profile", "personal") ?: "personal") }
    var showProfilePicker by remember { mutableStateOf(false) }

    var showEnginePicker by remember { mutableStateOf(false) }
    var confirmClearKeys by remember { mutableStateOf(false) }
    var confirmClearData by remember { mutableStateOf(false) }

    val q = query.trim().lowercase(Locale.ROOT)
    fun matches(text: String) = q.isEmpty() || text.lowercase(Locale.ROOT).contains(q)

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Settings", "सेटिंग्स"),
                subtitle = if (guest) {
                    t("Private session · Global settings are read-only", "निजी सत्र · वैश्विक सेटिंग्स केवल पढ़ने योग्य")
                } else {
                    t("Themes, privacy, search & storage", "थीम, गोपनीयता, सर्च व स्टोरेज")
                },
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
                        if (guest) {
                            GlassCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.shield, BrandPalette.Cyan)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = t("Theme & Accent Color", "थीम और मुख्य रंग"),
                                            color = c.text,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = t(
                                                "Global appearance settings are managed in regular mode.",
                                                "वैश्विक थीम सेटिंग्स सामान्य मोड में प्रबंधित होती हैं।"
                                            ),
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                    StatusPill(t("Read-only", "केवल पढ़ें"), BrandPalette.Cyan)
                                }
                            }
                        } else {
                            GlassCard {
                                Text(
                                    text = t("Theme", "थीम"),
                                    color = c.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(10.dp))
                                val themeLabels = listOf(
                                    t("AMOLED", "AMOLED"),
                                    t("Dark", "डार्क"),
                                    t("Light", "लाइट")
                                )
                                val themeModes = listOf(
                                    LegacyTheme.MODE_AMOLED,
                                    LegacyTheme.MODE_DARK,
                                    LegacyTheme.MODE_LIGHT
                                )
                                AppleSegmentedControl(
                                    options = themeLabels,
                                    selectedIndex = themeModes.indexOf(themeMode).coerceAtLeast(0),
                                    onSelect = { idx ->
                                        if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                            onThemeChanged(themeModes[idx], accentIdx)
                                        }
                                    },
                                    height = 44.dp
                                )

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
                                                .clickable {
                                                    if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                                        onThemeChanged(themeMode, idx)
                                                    }
                                                }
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
                }

                if (matches("search engine duckduckgo brave google custom")) {
                    val isCustom = engineIdx == PrivacyEngine.SEARCH_ENGINES.size && PrivacyEngine.isValidSearchTemplate(customEngine)
                    val safeIdx = engineIdx.coerceIn(0, PrivacyEngine.SEARCH_ENGINES.lastIndex)
                    val engineName = if (isCustom) t("Custom Engine", "कस्टम इंजन") else PrivacyEngine.SEARCH_ENGINES[safeIdx][0]
                    item {
                        SectionLabel(t("Browsing", "ब्राउज़िंग"))
                        GlassCard(onClick = if (!guest) ({ showEnginePicker = true }) else null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.search, BrandPalette.Orange)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t("Search Engine", "सर्च इंजन"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(if (isCustom) customEngine else engineName, color = c.textMuted, fontSize = 12.sp, maxLines = 1)
                                }
                                StatusPill(
                                    if (guest) t("Read-only", "केवल पढ़ें") else t("Change", "बदलें"),
                                    BrandPalette.Cyan
                                )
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
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else t("Easier one-handed thumb reach while browsing", "एक हाथ से आसान ब्राउज़िंग"),
                            checked = bottomOmnibar,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    bottomOmnibar = it
                                    bp.edit().putBoolean("bottom_omnibar", it).apply()
                                }
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.home,
                            iconColor = BrandPalette.Cyan,
                            title = t("Bottom Toolbar: Home Center", "निचला टूलबार: होम मध्य में"),
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else if (toolbarClassicOrder) t("Order: Back · Forward · Home · Tabs · Menu", "क्रम: पीछे · आगे · होम · टैब · मेन्यू")
                                       else t("Order: Back · Forward · Menu · Tabs · Home", "क्रम: पीछे · आगे · मेन्यू · टैब · होम"),
                            checked = toolbarClassicOrder,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    toolbarClassicOrder = it
                                    bp.edit { putBoolean("toolbar_classic_order", it) }
                                }
                            }
                        )
                    }
                }

                if (matches("simple family parent mode easy safe beginner")) {
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.shield,
                            iconColor = BrandPalette.Emerald,
                            title = t("Simple / Family Mode", "सरल / परिवार मोड"),
                            subtitle = if (guest) {
                                t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                            } else {
                                t(
                                    "Calm 4-tile home screen with larger buttons & Check a Link. Reversible anytime; does not act as device-level parental blocking.",
                                    "बड़े बटन व लिंक जाँच के साथ सरल होम स्क्रीन। कभी भी बदल सकते हैं; यह अभिभावकीय लॉक नहीं है।"
                                )
                            },
                            checked = simpleMode,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    simpleMode = it
                                    bp.edit().putBoolean("simple_mode", it).apply()
                                }
                            }
                        )
                    }
                }

                if (matches("accessibility text size zoom font contrast spacing reduced motion animation reading comfort")) {
                    item {
                        SectionLabel(t("Accessibility & Reading Comfort", "सुगम्यता व पठन सुविधा"))
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    t("Webpage Text Size", "वेबपेज अक्षर आकार"),
                                    color = c.text,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusPill("$textZoomPct%", BrandPalette.Cyan)
                            }
                            Slider(
                                value = textZoomPct.toFloat(),
                                onValueChange = {
                                    if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                        val snapped = ((it / 5f).toInt() * 5).coerceIn(85, 180)
                                        textZoomPct = snapped
                                        appPrefs.edit().putInt("text_zoom", snapped).apply()
                                    }
                                },
                                enabled = !guest,
                                valueRange = 85f..180f,
                                steps = 18
                            )
                            Text(
                                t("Applied to browser tabs & Reader Mode (85%–180%).", "ब्राउज़र टैब व रीडर मोड पर लागू।"),
                                color = c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.shield,
                            iconColor = BrandPalette.Cyan,
                            title = t("High Contrast Borders & Text", "उच्च कॉन्ट्रास्ट"),
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else t("Stronger contrast in Reader Mode and labels without relying on color alone", "स्पष्ट रंग व बॉर्डर"),
                            checked = highContrast,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    highContrast = it
                                    bp.edit().putBoolean("high_contrast", it).apply()
                                }
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.book,
                            iconColor = BrandPalette.Orange,
                            title = t("Extra Line & Word Spacing", "अधिक लाइन अंतराल"),
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else t("Roomier reading layout inside Reader Mode", "रीडर मोड में पढ़ने में आसानी"),
                            checked = extraSpacing,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    extraSpacing = it
                                    bp.edit().putBoolean("extra_spacing", it).apply()
                                }
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.reload,
                            iconColor = BrandPalette.Emerald,
                            title = t("Reduce Motion & Animations", "कम एनीमेशन"),
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else t("Turns off entrance slides & pulses (also respects Android Reduce Motion)", "एनीमेशन कम करता है"),
                            checked = reducedMotion,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    reducedMotion = it
                                    bp.edit().putBoolean("reduced_motion", it).apply()
                                }
                            }
                        )
                    }
                }

                if (matches("profile personal work research study family export preferences")) {
                    item {
                        SectionLabel(t("Profiles & Preferences", "प्रोफ़ाइल व प्राथमिकताएँ"))
                        GlassCard(onClick = if (!guest) ({ showProfilePicker = true }) else null) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.globe, BrandPalette.Cyan)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(t("Active Profile", "सक्रिय प्रोफ़ाइल"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        if (guest) {
                                            t("Isolated private session. Regular profiles live in regular mode.", "अलग निजी सत्र। नियमित प्रोफ़ाइल सामान्य मोड में रहते हैं।")
                                        } else {
                                            AccessibilityPrefs.profileDisclosure(activeProfile)
                                        },
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                StatusPill(
                                    if (guest) t("PRIVATE", "निजी") else activeProfile.uppercase(Locale.ROOT),
                                    if (guest) BrandPalette.Cyan else BrandPalette.Orange
                                )
                            }
                        }
                    }
                    if (!guest) {
                        item {
                            GlassCard(onClick = {
                                val prefsObj = AccessibilityPrefs(
                                    textZoomPct, highContrast, extraSpacing, reducedMotion,
                                    0, 1.0f, "", simpleMode, dataSaver, activeProfile
                                )
                                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                cm?.setPrimaryClip(android.content.ClipData.newPlainText("browserOS Preferences", prefsObj.exportSummaryText()))
                                Toast.makeText(ctx, t("Preferences copied (no secrets included)", "प्राथमिकताएँ कॉपी हुईं"), Toast.LENGTH_SHORT).show()
                            }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.download, BrandPalette.Emerald)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(t("Export Saved Preferences", "प्राथमिकताएँ निर्यात करें"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text(t("Copies non-sensitive reading, accessibility & profile settings", "बिना किसी पासवर्ड या कुंजी के"), color = c.textMuted, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                    }
                }

                if (matches("data saver images uc fast")) {
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.download,
                            iconColor = BrandPalette.Emerald,
                            title = t("Data Saver (No Images)", "डेटा सेवर (बिना इमेज)"),
                            subtitle = if (guest) t("Managed in regular mode", "सामान्य मोड में प्रबंधित")
                                       else t("Browse faster by blocking images", "तेज़ ब्राउज़िंग व डेटा बचत"),
                            checked = dataSaver,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    dataSaver = it
                                    appPrefs.edit().putBoolean("data_saver", it).apply()
                                }
                            }
                        )
                    }
                }

                if (matches("history tracking zero logs privacy strip params restore tabs")) {
                    item {
                        SectionLabel(t("Privacy & Zero Tracking", "गोपनीयता व सुरक्षा"))
                        if (guest) {
                            GlassCard(
                                borderColor = BrandPalette.Cyan.copy(alpha = 0.45f),
                                backgroundColor = BrandPalette.Cyan.copy(alpha = if (c.isDark) 0.10f else 0.07f)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.private_mode, BrandPalette.Cyan)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            t("Private Session Is Ephemeral", "निजी सत्र अस्थायी है"),
                                            color = c.text,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            t(
                                                "Private mode runs in an isolated process and clears its own cookies, cache, and history on exit. Global regular-browsing Zero Logs settings live in regular mode so private sessions cannot change or wipe regular data.",
                                                "निजी मोड अलग प्रक्रिया में चलता है और बंद होने पर अपनी कुकीज़, कैश व इतिहास हटा देता है। नियमित ब्राउज़िंग की ज़ीरो लॉग सेटिंग्स सामान्य मोड में प्रबंधित होती हैं ताकि निजी सत्र आपका नियमित डेटा न बदल या मिटा सके।"
                                            ),
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    StatusPill(t("EPHEMERAL", "अस्थायी"), BrandPalette.Cyan)
                                }
                            }
                        } else {
                            ToggleRowCard(
                                iconRes = R.drawable.shield,
                                iconColor = BrandPalette.Emerald,
                                title = t("No History Tracking (Zero Logs)", "इतिहास ट्रैकिंग बंद रखें"),
                                subtitle = t("Never store browsing history, closed tabs, or watch positions", "कोई इतिहास या वॉच लॉग नहीं सहेजा जाता"),
                                checked = noHistory,
                                onCheckedChange = {
                                    if (PrivateModeSettingsGuard.setZeroHistoryIfRegular(ctx, guest, it)) {
                                        noHistory = it
                                    }
                                }
                            )
                        }
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.globe,
                            iconColor = BrandPalette.Cyan,
                            title = t("Strip Tracking Parameters", "ट्रैकिंग पैरामीटर हटाएँ"),
                            subtitle = if (guest) t("Global preference managed in regular mode", "वैश्विक सेटिंग सामान्य मोड में प्रबंधित")
                                       else t("Removes utm_*, fbclid, gclid from URLs automatically", "लिंक से ट्रैकिंग पैरामीटर हटाता है"),
                            checked = stripParams,
                            enabled = !guest,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    stripParams = it
                                    bp.edit().putBoolean("strip_tracking", it).apply()
                                }
                            }
                        )
                    }
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.reload,
                            iconColor = BrandPalette.Orange,
                            title = t("Restore Tabs on Startup", "स्टार्टअप पर टैब वापस लाएँ"),
                            subtitle = when {
                                guest -> t("Disabled in private mode; managed in regular mode", "निजी मोड में बंद; सामान्य मोड में प्रबंधित")
                                noHistory -> t("Paused while No History Tracking is ON", "जीरो लॉग चालू होने पर बंद")
                                else -> t("Reopen previous session tabs lazily", "पिछले टैब सुरक्षित रखें")
                            },
                            checked = !guest && persistTabs && !noHistory,
                            enabled = !guest && !noHistory,
                            onCheckedChange = {
                                if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                    persistTabs = it
                                    bp.edit().putBoolean("persist_tabs", it).apply()
                                }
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

                    if (guest) {
                        item {
                            GlassCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TintedIconBadge(R.drawable.lock, BrandPalette.Cyan)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            t("Regular Data Cleanup Unavailable", "नियमित डेटा सफ़ाई उपलब्ध नहीं"),
                                            color = c.text,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            t(
                                                "Closing this private session clears its isolated cookies, cache, and history. Clearing regular browsing data or saved AI API keys is only available in regular mode.",
                                                "यह निजी सत्र बंद करने पर इसकी अलग कुकीज़, कैश व इतिहास मिट जाता है। नियमित डेटा या AI कुंजियाँ केवल सामान्य मोड से साफ़ की जा सकती हैं।"
                                            ),
                                            color = c.textMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp
                                        )
                                    }
                                }
                            }
                        }
                    } else {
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

                if (matches("performance memory storage cache downloads models ram")) {
                    item {
                        SectionLabel(t("Performance & Storage", "प्रदर्शन और स्टोरेज"))
                        val rt = Runtime.getRuntime()
                        val usedMb = ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).coerceAtLeast(1L)
                        val maxMb = (rt.maxMemory() / (1024L * 1024L)).coerceAtLeast(usedMb)
                        val scope = rememberCoroutineScope()
                        var perfTick by remember { mutableIntStateOf(0) }
                        var metricsReady by remember { mutableStateOf(false) }
                        var clearingCache by remember { mutableStateOf(false) }
                        var cacheBytes by remember { mutableLongStateOf(0L) }
                        var dlBytes by remember { mutableLongStateOf(0L) }
                        var modelBytes by remember { mutableLongStateOf(0L) }
                        var availBytes by remember { mutableLongStateOf(0L) }
                        LaunchedEffect(perfTick, guest) {
                            if (guest) {
                                metricsReady = true
                                return@LaunchedEffect
                            }
                            val result = withContext(Dispatchers.IO) {
                                val cache = dirSizeBytes(ctx.cacheDir)
                                val dl = dirSizeBytes(java.io.File(ctx.filesDir, "video-library"))
                                val mdl = dirSizeBytes(java.io.File(ctx.filesDir, "local-models"))
                                val avail = try {
                                    android.os.StatFs(ctx.filesDir.absolutePath).availableBytes
                                } catch (_: Exception) { 0L }
                                longArrayOf(cache, dl, mdl, avail)
                            }
                            cacheBytes = result[0]
                            dlBytes = result[1]
                            modelBytes = result[2]
                            availBytes = result[3]
                            metricsReady = true
                        }
                        GlassCard {
                            Text(
                                t("Live Device Metrics", "लाइव डिवाइस आँकड़े"),
                                color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(6.dp))
                            if (guest) {
                                Text(
                                    t(
                                        "JVM Memory: ${usedMb} MB / ${maxMb} MB\nRegular-profile cache & download storage are hidden and protected in private mode.",
                                        "JVM मेमोरी: ${usedMb} MB / ${maxMb} MB\nनिजी मोड में सामान्य प्रोफ़ाइल का कैश व डाउनलोड स्टोरेज छिपा और सुरक्षित है।"
                                    ),
                                    color = c.textMuted, fontSize = 12.sp, lineHeight = 18.sp
                                )
                            } else if (!metricsReady) {
                                Text(
                                    t("Calculating storage usage…", "स्टोरेज उपयोग गिना जा रहा है…"),
                                    color = c.textMuted, fontSize = 12.sp
                                )
                            } else {
                                Text(
                                    t(
                                        "JVM Memory: ${usedMb} MB / ${maxMb} MB\n" +
                                        "Web Cache: ${android.text.format.Formatter.formatShortFileSize(ctx, cacheBytes)}\n" +
                                        "Downloads: ${android.text.format.Formatter.formatShortFileSize(ctx, dlBytes)}\n" +
                                        "AI Models: ${android.text.format.Formatter.formatShortFileSize(ctx, modelBytes)}\n" +
                                        "Available Storage: ${android.text.format.Formatter.formatShortFileSize(ctx, availBytes)}",
                                        "JVM मेमोरी: ${usedMb} MB / ${maxMb} MB\n" +
                                        "वेब कैश: ${android.text.format.Formatter.formatShortFileSize(ctx, cacheBytes)}\n" +
                                        "डाउनलोड: ${android.text.format.Formatter.formatShortFileSize(ctx, dlBytes)}\n" +
                                        "AI मॉडल: ${android.text.format.Formatter.formatShortFileSize(ctx, modelBytes)}\n" +
                                        "उपलब्ध स्टोरेज: ${android.text.format.Formatter.formatShortFileSize(ctx, availBytes)}"
                                    ),
                                    color = c.textMuted, fontSize = 12.sp, lineHeight = 18.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                OutlinedButton(
                                    enabled = !clearingCache,
                                    onClick = {
                                        if (PrivateModeSettingsGuard.canClearBrowsingData(guest)) {
                                            clearingCache = true
                                            scope.launch {
                                                withContext(Dispatchers.IO) { clearDirChildren(ctx.cacheDir) }
                                                clearingCache = false
                                                perfTick++
                                                Toast.makeText(ctx, t("Cache cleared", "कैश साफ़ किया गया"), Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                ) {
                                    Text(
                                        if (clearingCache) t("Clearing…", "साफ़ हो रहा है…") else t("Clear Cache", "कैश साफ़ करें"),
                                        color = c.cyanText, fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }

                if (matches("site permissions camera microphone location reset revoke")) {
                    item {
                        SectionLabel(t("Site Permissions", "साइट अनुमतियाँ"))
                        var permTick by remember { mutableIntStateOf(0) }
                        val permPrefs = remember { ctx.getSharedPreferences("devos_site_permissions", Context.MODE_PRIVATE) }
                        val savedGrants = remember(permTick, guest) {
                            if (guest) emptyList()
                            else SitePermissionPolicy().apply {
                                loadPersistent(permPrefs.getString("rules", "") ?: "")
                            }.listGrants(false)
                        }
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TintedIconBadge(R.drawable.lock, BrandPalette.Emerald)
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        t("Camera, Microphone & Location", "कैमरा, माइक व लोकेशन"),
                                        color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        if (guest) {
                                            t(
                                                "Private session rules live only in memory inside the private tab and are wiped when you exit.",
                                                "निजी सत्र के नियम केवल मेमोरी में रहते हैं और बाहर जाते ही मिट जाते हैं।"
                                            )
                                        } else {
                                            t(
                                                "Per-site permissions are requested only on HTTPS pages. Tap Revoke on any rule below or manage via the lock icon.",
                                                "अनुमतियाँ केवल HTTPS पेज पर माँगी जाती हैं। नीचे से किसी भी साइट का नियम हटाएँ।"
                                            )
                                        },
                                        color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp
                                    )
                                }
                            }
                            if (!guest) {
                                if (savedGrants.isEmpty()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        t("No saved site permissions yet.", "अभी कोई साइट अनुमति सहेजी नहीं है।"),
                                        color = c.textMuted, fontSize = 12.sp
                                    )
                                } else {
                                    Spacer(Modifier.height(8.dp))
                                    savedGrants.forEach { entry ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(entry.origin, color = c.text, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                                Text(
                                                    "${entry.type.label(hindi)} · ${entry.decision.name}",
                                                    color = if (entry.decision == SitePermissionPolicy.Decision.ALLOW) c.emeraldText else BrandPalette.Red,
                                                    fontSize = 11.5.sp
                                                )
                                            }
                                            TextButton(
                                                onClick = {
                                                    if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                                        val p = SitePermissionPolicy().apply {
                                                            loadPersistent(permPrefs.getString("rules", "") ?: "")
                                                        }
                                                        p.revokePermission(entry.origin, entry.type, false)
                                                        permPrefs.edit { putString("rules", p.serializePersistent()) }
                                                        permTick++
                                                        Toast.makeText(ctx, t("Permission revoked", "अनुमति हटाई गई"), Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            ) {
                                                Text(t("Revoke", "हटाएँ"), color = BrandPalette.Red, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    OutlinedButton(
                                        onClick = {
                                            if (PrivateModeSettingsGuard.canModifyGlobalPreferences(guest)) {
                                                permPrefs.edit { remove("rules") }
                                                permTick++
                                                Toast.makeText(ctx, t("Saved site permissions reset", "सहेजी गई अनुमतियाँ रीसेट हुईं"), Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Text(t("Reset All Site Permissions", "सभी साइट अनुमतियाँ रीसेट करें"), color = BrandPalette.Red, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }

                if (matches("about version build monetization free open license")) {
                    item {
                        SectionLabel(t("About browserOS", "browserOS के बारे में"))
                        GlassCard {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Image(
                                    painter = painterResource(R.drawable.browseros_icon),
                                    contentDescription = "browserOS",
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        buildAnnotatedString {
                                            withStyle(SpanStyle(color = if (c.isDark) Color.White else Color(0xFF26162A))) { append("browser") }
                                            withStyle(SpanStyle(color = if (c.isDark) Color(0xFFFF873D) else c.orangeText)) { append("OS") }
                                        },
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                    Text(
                                        "v${BuildConfig.VERSION_NAME} · ${t("A more helpful way to browse", "ब्राउज़ करने का एक बेहतर तरीका")}",
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
                                    )
                                    Text(
                                        MonetizationManager.statusSummary(ctx, hindi),
                                        color = c.textMuted,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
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

    if (!guest && showProfilePicker) {
        val options = listOf("personal", "work", "research", "study", "family")
        AlertDialog(
            onDismissRequest = { showProfilePicker = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Select Profile", "प्रोफ़ाइल चुनें"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(
                        t(
                            "Profiles separate bookmarks, notes, and reading preferences logically. Android WebView shares cookies across non-private profiles — use Private Mode for isolated sessions.",
                            "प्रोफ़ाइल बुकमार्क व प्राथमिकताओं को अलग रखते हैं। Android WebView कुकीज़ साझा करता है; अलग सत्र के लिए निजी मोड उपयोग करें।"
                        ),
                        color = c.textMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                    options.forEach { pid ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    activeProfile = pid
                                    bp.edit().putString("active_profile", pid).apply()
                                    showProfilePicker = false
                                }
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = activeProfile == pid, onClick = null)
                            Spacer(Modifier.width(8.dp))
                            Text(pid.replaceFirstChar { it.uppercaseChar() }, color = c.text, fontSize = 14.5.sp)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showProfilePicker = false }) { Text(t("Close", "बंद करें"), color = c.accent) }
            }
        )
    }

    if (!guest && showEnginePicker) {
        var draftCustom by remember { mutableStateOf(customEngine) }
        var customError by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showEnginePicker = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Search Engine", "सर्च इंजन"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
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
                        Text(t("Use Custom URL", "कस्टम URL चुनें"), color = c.cyanText, fontWeight = FontWeight.SemiBold)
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

    if (!guest && confirmClearKeys) {
        AlertDialog(
            onDismissRequest = { confirmClearKeys = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Clear AI API keys?", "AI कुंजियाँ हटाएँ?"), color = c.text) },
            text = {
                ScrollableDialogBody {
                    Text(t("Removes all Keystore-encrypted API keys from this device.", "सभी एन्क्रिप्टेड कुंजियाँ हटा दी जाएँगी।"), color = c.textMuted)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearKeys = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    if (PrivateModeSettingsGuard.clearAiKeysIfRegular(ctx, guest)) {
                        Toast.makeText(ctx, t("API keys cleared", "कुंजियाँ हटाई गईं"), Toast.LENGTH_SHORT).show()
                    }
                    confirmClearKeys = false
                }) { Text(t("Clear", "हटाएँ"), color = BrandPalette.Red, fontWeight = FontWeight.Bold) }
            }
        )
    }

    if (!guest && confirmClearData) {
        AlertDialog(
            onDismissRequest = { confirmClearData = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Clear browsing data?", "डेटा साफ़ करें?"), color = c.text) },
            text = {
                ScrollableDialogBody {
                    Text(t("Clears history, saved tabs, cookies, and watch positions.", "इतिहास, टैब, कुकीज़ और वॉच पोजीशन मिट जाएँगी।"), color = c.textMuted)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearData = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    if (PrivateModeSettingsGuard.clearBrowsingDataIfRegular(ctx, guest, Runnable { onClearBrowsingData() })) {
                        Toast.makeText(ctx, t("Browsing data cleared", "डेटा साफ़ हो गया"), Toast.LENGTH_SHORT).show()
                    }
                    confirmClearData = false
                }) { Text(t("Clear", "साफ़ करें"), color = BrandPalette.Red, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

private fun dirSizeBytes(dir: java.io.File?): Long {
    if (dir == null || !dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    var sum = 0L
    dir.listFiles()?.forEach { child ->
        sum += dirSizeBytes(child)
    }
    return sum
}

private fun clearDirChildren(dir: java.io.File?) {
    if (dir == null || !dir.isDirectory) return
    dir.listFiles()?.forEach { child ->
        if (child.isDirectory) clearDirChildren(child)
        child.delete()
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
                onCheckedChange = { if (enabled) onCheckedChange(it) },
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
