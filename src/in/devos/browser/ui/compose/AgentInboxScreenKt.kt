package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.AgentInbox
import `in`.devos.browser.ui.AgentInboxScreen

@Composable
fun AgentInboxComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val c = LocalBrowserOsColors.current
    val inbox = remember { AgentInboxScreen.shared() }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    val itemsList = remember(query, refreshTick) { inbox.list(null, query.trim(), false) }
    val unread = remember(refreshTick) { inbox.unreadCount() }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Agent Inbox", "एजेंट इनबॉक्स"),
                subtitle = "$unread ${t("unread", "अपठित")}",
                onBack = onBack,
                trailing = {
                    if (itemsList.isNotEmpty()) {
                        TextButton(onClick = { inbox.clear(); refreshTick++ }) {
                            Text(t("Clear", "साफ़ करें"), color = BrandPalette.Red, fontSize = 12.sp)
                        }
                    }
                }
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                placeholder = { Text(t("Search reports, alerts & Cron Bot…", "रिपोर्ट व अलर्ट खोजें…"), color = c.textMuted, fontSize = 14.sp) },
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

            if (itemsList.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    GlassCard {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            TintedIconBadge(R.drawable.news, BrandPalette.Orange, size = 48.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(t("All caught up!", "सब पढ़ लिया!"), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(t("Cron Bot reminders, Agent reports, and workflow simulations appear here.", "क्रॉन बॉट और एजेंट रिपोर्ट यहाँ दिखेंगी।"), color = c.textMuted, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(itemsList, key = { it.id }) { item ->
                        val catColor = when (item.category) {
                            AgentInbox.Category.FAILED_TASK -> BrandPalette.Red
                            AgentInbox.Category.PENDING_APPROVAL -> BrandPalette.Orange
                            AgentInbox.Category.AUTOMATION -> BrandPalette.Cyan
                            else -> BrandPalette.Emerald
                        }
                        GlassCard(onClick = {
                            inbox.markRead(item.id)
                            refreshTick++
                            if (item.sourceUrl.startsWith("https://")) onOpenUrl(item.sourceUrl)
                        }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(item.category.name.replace('_', ' '), catColor)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { inbox.archive(item.id); refreshTick++ }) {
                                    Text(t("Archive", "हटाएँ"), color = c.textMuted, fontSize = 11.5.sp)
                                }
                            }
                            Text(
                                item.title,
                                color = c.text,
                                fontSize = 14.5.sp,
                                fontWeight = if (!item.read) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(item.body, color = c.textMuted, fontSize = 12.5.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
