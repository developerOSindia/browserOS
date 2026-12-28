package `in`.devos.browser.ui.compose

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.storage.DevOsDb

@Composable
fun KnowledgeComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val db = remember { DevOsDb.get(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var filterKind by remember { mutableStateOf("all") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showNewNote by remember { mutableStateOf(false) }
    var readingItem by remember { mutableStateOf<DevOsDb.KnowledgeItem?>(null) }

    val itemsList = remember(query, filterKind, refreshTick) {
        db.searchKnowledge(query.trim(), 120).filter {
            filterKind == "all" || it.kind.equals(filterKind, ignoreCase = true)
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Knowledge", "नॉलेज लाइब्रेरी"),
                subtitle = t("Offline FTS4 notes, articles & reports", "ऑफ़लाइन लेख, नोट्स व रिपोर्ट"),
                onBack = onBack,
                trailing = {
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable { showNewNote = true },
                        shape = CircleShape,
                        color = Color.Transparent
                    ) {
                        Box(
                            modifier = Modifier.background(BrandPalette.BrandGradient).padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(t("+ Note", "+ नोट"), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp),
                placeholder = { Text(t("Search articles, notes, reports…", "लेख, नोट्स व रिपोर्ट खोजें…"), color = c.textMuted, fontSize = 14.sp) },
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

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "all" to t("All", "सभी"),
                    "article" to t("Articles", "लेख"),
                    "note" to t("Notes", "नोट्स"),
                    "report" to t("Reports", "रिपोर्ट")
                ).forEach { (k, label) ->
                    val sel = filterKind == k
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable { filterKind = k },
                        shape = CircleShape,
                        color = if (sel) c.accent.copy(alpha = 0.2f) else c.surface,
                        border = BorderStroke(1.dp, if (sel) c.accent else c.border)
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                            Text(label, color = if (sel) c.accent else c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (itemsList.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    GlassCard {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            TintedIconBadge(R.drawable.book, BrandPalette.Cyan, size = 48.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(t("Your Knowledge Library is empty", "नॉलेज लाइब्रेरी खाली है"), color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(t("Clip webpages offline, save Agent reports, or tap '+ Note' above.", "वेबपेज सहेजें या '+ नोट' दबाएँ।"), color = c.textMuted, fontSize = 12.sp)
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
                        val badgeColor = when (item.kind.lowercase()) {
                            "article" -> BrandPalette.Emerald
                            "report" -> BrandPalette.Orange
                            else -> BrandPalette.Cyan
                        }
                        GlassCard(onClick = { readingItem = item }) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusPill(item.kind.uppercase(), badgeColor)
                                Spacer(Modifier.weight(1f))
                                TextButton(onClick = { db.deleteKnowledge(item.id); refreshTick++ }) {
                                    Text(t("Delete", "हटाएँ"), color = c.textMuted, fontSize = 11.5.sp)
                                }
                            }
                            Text(item.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(3.dp))
                            Text(
                                item.body.replace('\n', ' ').trim(),
                                color = c.textMuted,
                                fontSize = 12.5.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewNote) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewNote = false },
            containerColor = c.surfaceElevated,
            title = { Text(t("New Note", "नया नोट"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, singleLine = true, label = { Text(t("Title", "शीर्षक")) })
                    OutlinedTextField(value = body, onValueChange = { body = it }, minLines = 4, maxLines = 8, label = { Text(t("Note text", "विवरण")) })
                }
            },
            dismissButton = { TextButton(onClick = { showNewNote = false }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    if (title.isNotBlank() || body.isNotBlank()) {
                        db.addKnowledge("note", title.trim().ifEmpty { t("Untitled Note", "नोट") }, "", body.trim(), "note")
                        refreshTick++
                    }
                    showNewNote = false
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }

    readingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { readingItem = null },
            containerColor = c.surfaceElevated,
            title = { Text(item.title, color = c.text, fontWeight = FontWeight.Bold, maxLines = 2) },
            text = {
                Column(modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    if (item.url.isNotBlank()) {
                        Text(item.url, color = BrandPalette.Cyan, fontSize = 11.5.sp)
                        Spacer(Modifier.height(8.dp))
                    }
                    Text(item.body, color = c.text, fontSize = 13.5.sp, lineHeight = 20.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText(item.title, item.body))
                    Toast.makeText(ctx, t("Copied", "कॉपी हुआ"), Toast.LENGTH_SHORT).show()
                }) { Text(t("Copy", "कॉपी"), color = BrandPalette.Cyan) }
            },
            confirmButton = {
                Row {
                    if (item.url.startsWith("https://")) {
                        TextButton(onClick = { readingItem = null; onOpenUrl(item.url) }) {
                            Text(t("Open URL", "खोलें"), color = BrandPalette.Orange, fontWeight = FontWeight.Bold)
                        }
                    }
                    TextButton(onClick = { readingItem = null }) { Text(t("Close", "बंद करें"), color = c.accent) }
                }
            }
        )
    }
}
