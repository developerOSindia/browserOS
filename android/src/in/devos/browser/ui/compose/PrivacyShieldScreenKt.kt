package `in`.devos.browser.ui.compose

import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.Policy
import `in`.devos.browser.R
import `in`.devos.browser.privacy.FilterSubscriptionManager
import `in`.devos.browser.storage.DevOsDb

@Composable
fun PrivacyShieldComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    currentHost: String,
    adsBlocked: Int,
    popupsBlocked: Int,
    initialShield: Boolean,
    initialPopupBlock: Boolean,
    initialStrict: Boolean,
    initialAllowSite: Boolean,
    onBack: () -> Unit,
    onResetStats: () -> Unit,
    onApply: (Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val appPrefs = remember { ctx.getSharedPreferences("Browser", Context.MODE_PRIVATE) }

    fun t(en: String, hi: String) = if (hindi) hi else en

    var shield by remember { mutableStateOf(initialShield) }
    var popupBlock by remember { mutableStateOf(initialPopupBlock) }
    var strict by remember { mutableStateOf(initialStrict) }
    var allowSite by remember { mutableStateOf(initialAllowSite) }
    var noHistory by remember(guest) {
        mutableStateOf(if (guest) true else appPrefs.getBoolean("no_history_tracking", true))
    }
    var showDomainsDialog by remember { mutableStateOf(false) }
    var customDomains by remember { mutableStateOf(Policy.userBlockDomains().sorted()) }
    val subscriptions = remember { Policy.subscriptions() }
    val activeSubs = remember(showDomainsDialog) { subscriptions.allActive() }
    val subRulesCount = remember(activeSubs) { activeSubs.values.sumOf { it.domains.size } }
    val siteLevel = remember(currentHost, shield, strict, allowSite) {
        if (currentHost.isBlank()) null
        else if (allowSite || !shield) FilterSubscriptionManager.ProtectionLevel.OFF
        else if (strict) FilterSubscriptionManager.ProtectionLevel.STRICT
        else subscriptions.getSiteProtection(currentHost)
    }

    val heroColor by animateColorAsState(
        if (shield) BrandPalette.Emerald else BrandPalette.Orange,
        label = "shieldColor"
    )

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Privacy Shield", "प्राइवेसी शील्ड"),
                subtitle = when {
                    currentHost.isNotBlank() -> currentHost
                    guest -> t("Private session · Ephemeral & isolated", "निजी सत्र · अस्थायी व अलग")
                    else -> t("HaGeZi + Popup Guard + Zero History", "विज्ञापन, पॉपअप और ज़ीरो हिस्ट्री")
                },
                onBack = onBack,
                trailing = {
                    TextButton(onClick = onResetStats) {
                        Text(t("Reset", "रीसेट"), color = c.textMuted, fontSize = 12.sp)
                    }
                }
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    GlassCard(
                        borderColor = heroColor.copy(alpha = 0.45f),
                        backgroundColor = heroColor.copy(alpha = if (c.isDark) 0.11f else 0.08f)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TintedIconBadge(R.drawable.shield, heroColor, size = 46.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (shield) t("Shields Active", "सुरक्षा सक्रिय है") else t("Shields Paused", "सुरक्षा बंद है"),
                                    color = c.text,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = if (siteLevel != null) {
                                        t(
                                            "100,899+ domains · Site: ${siteLevel.name} · ${activeSubs.size} sub(s)",
                                            "100,899+ डोमेन · साइट: ${siteLevel.name}"
                                        )
                                    } else {
                                        t(
                                            "100,899+ domains · ${activeSubs.size} filter sub(s) · Zero telemetry",
                                            "100,899+ डोमेन · ज़ीरो ट्रैकिंग"
                                        )
                                    },
                                    color = c.textMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1
                                )
                            }
                            StatusPill(if (shield) "ON" else "OFF", heroColor)
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            StatTile(
                                value = adsBlocked.toString(),
                                label = t("Ads & Trackers", "विज्ञापन व ट्रैकर"),
                                color = BrandPalette.Red,
                                modifier = Modifier.weight(1f)
                            )
                            StatTile(
                                value = popupsBlocked.toString(),
                                label = t("Popups Blocked", "पॉपअप रोके गए"),
                                color = BrandPalette.Cyan,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // Sliding Apple-style Preset Control
                item {
                    val presetIdx = when {
                        shield && popupBlock && strict -> 1
                        !shield && !popupBlock -> 2
                        else -> 0
                    }
                    AppleSegmentedControl(
                        options = listOf(
                            t("Standard", "सामान्य"),
                            t("Strict", "सख्त"),
                            t("Off", "बंद")
                        ),
                        selectedIndex = presetIdx,
                        onSelect = { idx ->
                            when (idx) {
                                0 -> { shield = true; popupBlock = true; strict = false }
                                1 -> { shield = true; popupBlock = true; strict = true }
                                else -> { shield = false; popupBlock = false; strict = false }
                            }
                        },
                        height = 42.dp,
                        useBrandGradient = true
                    )
                }

                item {
                    ToggleRowCard(
                        iconRes = R.drawable.shield,
                        iconColor = BrandPalette.Red,
                        title = t("Ad & Tracker Blocking", "विज्ञापन व ट्रैकर रोकें"),
                        subtitle = t("HaGeZi Multi LIGHT + cosmetic ad CSS hiding", "विज्ञापन अनुरोध और बॉक्स छुपाता है"),
                        checked = shield,
                        onCheckedChange = { shield = it }
                    )
                }

                item {
                    ToggleRowCard(
                        iconRes = R.drawable.close,
                        iconColor = BrandPalette.Cyan,
                        title = t("Popup & Redirect Guard", "पॉपअप व रीडायरेक्ट सुरक्षा"),
                        subtitle = t("Blocks unsolicited window.open & ad redirect loops", "अनचाहे पॉपअप और लूप रोकता है"),
                        checked = popupBlock,
                        onCheckedChange = { popupBlock = it }
                    )
                }

                item {
                    ToggleRowCard(
                        iconRes = R.drawable.lock,
                        iconColor = BrandPalette.Orange,
                        title = t("Strict Script Blocking", "स्क्रिप्ट रोकथाम (सख्त)"),
                        subtitle = t("Disables JavaScript (may break video players)", "JavaScript बंद करता है"),
                        checked = strict,
                        onCheckedChange = { strict = it }
                    )
                }

                item {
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
                                        t("Private Session (No History Saved)", "निजी सत्र (कोई इतिहास नहीं)"),
                                        color = c.text,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        t(
                                            "This private session is already ephemeral and isolated. Global regular-browsing Zero Logs settings live in regular mode.",
                                            "यह निजी सत्र पहले से अस्थायी व अलग है। वैश्विक ज़ीरो लॉग सेटिंग्स सामान्य मोड में प्रबंधित होती हैं।"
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
                            iconRes = R.drawable.private_mode,
                            iconColor = BrandPalette.Emerald,
                            title = t("No History Tracking (Zero Logs)", "इतिहास ट्रैकिंग बंद रखें"),
                            subtitle = t("Never save history, closed tabs, or watch positions", "कोई लॉग या वॉच हिस्ट्री नहीं"),
                            checked = noHistory,
                            onCheckedChange = { noHistory = it }
                        )
                    }
                }

                if (!guest && currentHost.isNotBlank()) {
                    item {
                        ToggleRowCard(
                            iconRes = R.drawable.globe,
                            iconColor = BrandPalette.Orange,
                            title = t("Pause Shield on $currentHost", "$currentHost पर रोकें"),
                            subtitle = t("Allow ads on this site if layout breaks", "यदि साइट न खुले तो अनुमति दें"),
                            checked = allowSite,
                            onCheckedChange = { allowSite = it }
                        )
                    }
                }

                item {
                    GlassCard(onClick = { showDomainsDialog = true }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TintedIconBadge(R.drawable.plus, BrandPalette.Cyan)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(t("Custom Blocked Domains & Lists", "कस्टम ब्लॉक डोमेन व सूचियाँ"), color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                Text(
                                    t(
                                        "${customDomains.size} custom rule(s) · ${activeSubs.size} sub(s) ($subRulesCount rules)",
                                        "${customDomains.size} नियम सक्रिय · ${activeSubs.size} सूची"
                                    ),
                                    color = c.textMuted,
                                    fontSize = 12.sp
                                )
                            }
                            StatusPill(
                                if (guest) t("View", "देखें") else t("Manage", "प्रबंधित"),
                                BrandPalette.Cyan
                            )
                        }
                    }
                }
            }

            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                GradientActionButton(
                    text = t("Apply & Reload Tabs", "लागू करें व रीलोड करें"),
                    onClick = {
                        PrivateModeSettingsGuard.applyPrivacyShieldChanges(
                            ctx = ctx,
                            guest = guest,
                            noHistory = noHistory,
                            currentHost = currentHost,
                            shield = shield,
                            popupBlock = popupBlock,
                            strict = strict,
                            allowSite = allowSite,
                            onApply = PrivacyApplyCallback { s, p, st, allow ->
                                onApply(s, p, st, allow)
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showDomainsDialog) {
        var newDomain by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showDomainsDialog = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("Custom Blocked Domains", "कस्टम ब्लॉक डोमेन"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    if (activeSubs.isNotEmpty()) {
                        Text(
                            t("Active Filter Subscriptions (${activeSubs.size})", "सक्रिय फ़िल्टर सूचियाँ (${activeSubs.size})"),
                            color = c.cyanText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        activeSubs.values.forEach { snap ->
                            Text(
                                "• ${snap.subscriptionId} (v${snap.version}) · ${snap.domains.size} domains",
                                color = c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        HorizontalDivider(color = c.border, modifier = Modifier.padding(vertical = 4.dp))
                    }
                    if (guest) {
                        Text(
                            t(
                                "Custom blocklist rules are managed in regular mode so private sessions cannot change global filters.",
                                "कस्टम ब्लॉकलिस्ट नियम सामान्य मोड में प्रबंधित होते हैं ताकि निजी सत्र वैश्विक फ़िल्टर न बदल सके।"
                            ),
                            color = c.textMuted,
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    } else {
                        OutlinedTextField(
                            value = newDomain,
                            onValueChange = { newDomain = it },
                            singleLine = true,
                            placeholder = { Text("ads.example.com", color = c.textMuted) },
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                if (PrivateModeSettingsGuard.addCustomBlockDomainIfRegular(ctx, guest, newDomain)) {
                                    customDomains = Policy.userBlockDomains().sorted()
                                    newDomain = ""
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(t("Add Domain", "डोमेन जोड़ें")) }
                    }

                    customDomains.forEach { dom ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(dom, color = c.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (!guest) {
                                TextButton(onClick = {
                                    if (PrivateModeSettingsGuard.removeCustomBlockDomainIfRegular(ctx, guest, dom)) {
                                        customDomains = Policy.userBlockDomains().sorted()
                                    }
                                }) { Text(t("Remove", "हटाएँ"), color = BrandPalette.Red, fontSize = 12.sp) }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDomainsDialog = false }) {
                    Text(t("Done", "हो गया"), color = c.accent)
                }
            }
        )
    }
}

@Composable
private fun StatTile(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    val c = LocalBrowserOsColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(value, color = adaptiveTextColor(color, c.isDark), fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Text(label, color = c.textMuted, fontSize = 11.5.sp)
        }
    }
}
