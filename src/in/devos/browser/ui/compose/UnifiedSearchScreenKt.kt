package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.storage.DevOsDb

private data class SearchHit(
    val badge: String,
    val badgeColor: Color,
    val title: String,
    val subtitle: String,
    val action: () -> Unit
)

@Composable
fun UnifiedSearchComposeScreen(
    hindi: Boolean,
    guest: Boolean,
    openTabs: List<String>,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onSearchWeb: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val db = remember { DevOsDb.get(ctx) }
    val focusRequester = remember { FocusRequester() }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        try { focusRequester.requestFocus() } catch (_: Exception) {}
    }

    val noHistory = remember {
        ctx.getSharedPreferences("Browser", android.content.Context.MODE_PRIVATE)
            .getBoolean("no_history_tracking", true)
    }

    val hits = remember(query, openTabs, guest, noHistory) {
        val q = query.trim()
        val ql = q.lowercase()
        val list = mutableListOf<SearchHit>()
        if (q.isNotEmpty()) {
            list.add(
                SearchHit(
                    t("WEB", "वेब"),
                    BrandPalette.Orange,
                    t("Search web for \"$q\"", "वेब पर खोजें: \"$q\""),
                    t("Opens with your privacy search engine", "सक्रिय प्राइवेसी सर्च इंजन"),
                    { onSearchWeb(q) }
                )
            )
        }
        openTabs.filter { it.isNotBlank() && (ql.isEmpty() || it.lowercase().contains(ql)) }.forEach { u ->
            list.add(SearchHit(t("TAB", "टैब"), BrandPalette.Cyan, u, t("Open browser tab", "खुला टैब"), { onOpenUrl(u) }))
        }
        if (!guest) {
            db.searchKnowledge(q, 10).forEach { k ->
                list.add(
                    SearchHit(
                        k.kind.uppercase(),
                        BrandPalette.Emerald,
                        k.title,
                        k.url.ifBlank { k.body.replace('\n', ' ') },
                        { if (k.url.startsWith("https://")) onOpenUrl(k.url) }
                    )
                )
            }
            if (!noHistory) {
                db.searchHistory(q, 10).forEach { h ->
                    list.add(
                        SearchHit(
                            t("HISTORY", "इतिहास"),
                            c.textMuted,
                            h.title.ifBlank { h.url },
                            h.url,
                            { onOpenUrl(h.url) }
                        )
                    )
                }
            }
        }
        list
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Unified Search", "एकीकृत खोज"),
                subtitle = t("Tabs, notes, history & web in one place", "टैब, नोट्स, इतिहास व वेब"),
                onBack = onBack
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 10.dp)
                    .focusRequester(focusRequester),
                placeholder = { Text(t("Search everything…", "सब कुछ खोजें…"), color = c.textMuted, fontSize = 15.sp) },
                leadingIcon = { Icon(painterResource(R.drawable.search), contentDescription = null, tint = BrandPalette.Orange, modifier = Modifier.size(19.dp)) },
                singleLine = true,
                shape = RoundedCornerShape(24.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { if (query.isNotBlank()) onSearchWeb(query.trim()) }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = c.surface,
                    unfocusedContainerColor = c.surface,
                    focusedBorderColor = BrandPalette.Orange.copy(alpha = 0.7f),
                    unfocusedBorderColor = c.border,
                    focusedTextColor = c.text,
                    unfocusedTextColor = c.text
                )
            )

            if (hits.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    Text(t("Type a keyword or URL to search across tabs, notes, and the web.", "खोजने के लिए कुछ लिखें।"), color = c.textMuted, fontSize = 13.5.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(hits) { h ->
                        GlassCard(onClick = h.action) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(h.badge, h.badgeColor)
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(h.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(h.subtitle, color = c.textMuted, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
