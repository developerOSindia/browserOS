package `in`.devos.browser.ui.compose

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.AgentStudio
import `in`.devos.browser.agent.SkillRegistry
import `in`.devos.browser.ai.LocalModelManager
import `in`.devos.browser.extensions.runtime.ExtensionManager

private data class HubItem(
    val category: String,
    val title: String,
    val meta: String,
    val desc: String,
    val accent: Color,
    val route: String
)

@Composable
fun HubComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenModels: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenDevTools: () -> Unit,
    onRequestAction: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en

    val categories = listOf("All", "Extensions", "AI Models", "Skills", "Agents", "Themes", "Tools")
    var selectedCat by remember { mutableStateOf("All") }
    var query by remember { mutableStateOf("") }

    val allItems = remember(hindi) {
        val list = mutableListOf<HubItem>()
        ExtensionManager.get(ctx).registry.all().forEach { r ->
            list.add(
                HubItem(
                    "Extensions",
                    r.manifest.name,
                    "v${r.manifest.version} · ${r.manifest.license}" + if (r.enabled) " · ON" else " · OFF",
                    r.manifest.description,
                    BrandPalette.Red,
                    "extensions"
                )
            )
        }
        LocalModelManager.CATALOG.forEach { m ->
            list.add(
                HubItem(
                    "AI Models",
                    m.name,
                    "${m.sizeMb} MB · ${m.license}",
                    m.description(hindi),
                    BrandPalette.Orange,
                    "models"
                )
            )
        }
        SkillRegistry().all().forEach { s ->
            list.add(
                HubItem(
                    "Skills",
                    s.name,
                    "${s.allowedTools.size} tools · Declarative",
                    s.description,
                    BrandPalette.Cyan,
                    "agent"
                )
            )
        }
        AgentStudio().all().forEach { p ->
            list.add(
                HubItem(
                    "Agents",
                    p.name,
                    "max ${p.maxSteps} steps · ${p.allowedTools.size} tools",
                    p.role,
                    BrandPalette.Emerald,
                    "agent"
                )
            )
        }
        list.add(
            HubItem(
                "Themes",
                "AMOLED Black",
                "Built-in · #000000",
                "Pure black developerOS surface theme for OLED displays.",
                BrandPalette.Orange,
                "settings"
            )
        )
        list.add(
            HubItem(
                "Themes",
                "Graphite Dark",
                "Built-in · #1B1B1B",
                "High-contrast dark theme with Signal Red & Flame Orange accents.",
                BrandPalette.Red,
                "settings"
            )
        )
        list.add(
            HubItem(
                "Tools",
                "Developer Tools",
                "Built-in · Offline",
                "JSON formatter, SHA-256 hash, Base64 encode/decode & Regex tester.",
                BrandPalette.Cyan,
                "devtools"
            )
        )
        list
    }

    val filtered = remember(allItems, selectedCat, query) {
        val q = query.trim().lowercase()
        allItems.filter { item ->
            (selectedCat == "All" || item.category == selectedCat) &&
                (q.isEmpty() || (item.category + " " + item.title + " " + item.desc).lowercase().contains(q))
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("browserOS Hub", "browserOS हब"),
                subtitle = t("Free · No account · Real metadata only", "निःशुल्क · कोई खाता नहीं · वास्तविक मेटाडेटा"),
                onBack = onBack
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                placeholder = { Text(t("Search extensions, models & tools…", "एक्सटेंशन, मॉडल व टूल खोजें…"), color = c.textMuted, fontSize = 13.5.sp, maxLines = 1) },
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
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = selectedCat == cat,
                        onClick = { selectedCat = cat },
                        label = { Text(cat, fontSize = 12.sp) }
                    )
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(filtered) { idx, item ->
                    GlassCard(
                        modifier = Modifier.appleAppear(idx),
                        onClick = {
                        when (item.route) {
                            "models" -> onOpenModels()
                            "settings" -> onOpenSettings()
                            "devtools" -> onOpenDevTools()
                            else -> onRequestAction(item.route)
                        }
                    }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(item.category.uppercase(), item.accent)
                            Spacer(Modifier.width(8.dp))
                            Text(item.meta, color = c.textMuted, fontSize = 11.sp)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(item.title, color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(3.dp))
                        Text(item.desc, color = c.textMuted, fontSize = 12.5.sp, lineHeight = 18.sp)
                    }
                }
            }
        }
    }
}
