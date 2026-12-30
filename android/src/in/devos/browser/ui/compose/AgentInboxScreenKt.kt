package `in`.devos.browser.ui.compose

import android.widget.Toast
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.R
import `in`.devos.browser.agent.AgentInbox
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.ui.AgentInboxScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AgentInboxComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val inbox = remember { AgentInboxScreen.shared(ctx) }
    val db = remember { DevOsDb.get(ctx) }
    val scope = rememberCoroutineScope()
    val zeroHistory = remember { WorkflowLiveExecutor.isZeroHistory(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var query by remember { mutableStateOf("") }
    var refreshTick by remember { mutableIntStateOf(0) }
    var busyApprovalId by remember { mutableStateOf<String?>(null) }
    var resultDialog by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(zeroHistory) {
        if (!zeroHistory) {
            val recovered = withContext(Dispatchers.IO) {
                WorkflowLiveExecutor.recoverInterruptedApprovals(ctx)
            }
            if (recovered > 0) refreshTick++
        }
    }

    val itemsList = remember(query, refreshTick) { inbox.list(null, query.trim(), false) }
    val approvals = remember(refreshTick, zeroHistory) {
        if (zeroHistory) emptyList() else db.listAllApprovals(30)
    }
    val unread = remember(refreshTick) { inbox.unreadCount() }

    fun decide(rec: DevOsDb.PendingApprovalRecord, approve: Boolean) {
        if (busyApprovalId != null) return
        busyApprovalId = rec.id
        scope.launch {
            val (status, msg) = withContext(Dispatchers.IO) {
                WorkflowLiveExecutor.processApprovalDecision(ctx, rec, approve)
            }
            busyApprovalId = null
            refreshTick++
            resultDialog = "${rec.sourceName} → ${status.uppercase()}" to msg
            Toast.makeText(ctx, "${rec.sourceName}: ${status.uppercase()}", Toast.LENGTH_SHORT).show()
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Agent Inbox", "एजेंट इनबॉक्स"),
                subtitle = "$unread ${t("unread", "अपठित")} · ${approvals.count { it.status == "pending" }} ${t("pending", "लंबित")}",
                onBack = onBack,
                trailing = {
                    if (itemsList.isNotEmpty() || approvals.isNotEmpty()) {
                        TextButton(onClick = {
                            inbox.clear()
                            if (!zeroHistory) db.clearPendingApprovals()
                            refreshTick++
                        }) {
                            Text(t("Clear", "साफ़ करें"), color = BrandPalette.Red, fontSize = 12.sp)
                        }
                    }
                }
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                placeholder = { Text(t("Search reports, alerts & approvals…", "रिपोर्ट, अलर्ट व अनुमति खोजें…"), color = c.textMuted, fontSize = 14.sp) },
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

            if (zeroHistory) {
                GlassCard(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    borderColor = BrandPalette.Orange.copy(alpha = 0.4f)
                ) {
                    Text(
                        t(
                            "Zero History is ON: durable workflow checkpoints and approval queues are not saved across restarts.",
                            "ज़ीरो हिस्ट्री चालू है: स्थायी वर्कफ़्लो चेकपॉइंट व अनुमति कतार सहेजी नहीं जाती।"
                        ),
                        color = c.orangeText,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            if (itemsList.isEmpty() && approvals.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                    GlassCard {
                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            TintedIconBadge(R.drawable.news, BrandPalette.Orange, size = 48.dp)
                            Spacer(Modifier.height(10.dp))
                            Text(t("All caught up!", "सब पढ़ लिया!"), color = c.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(4.dp))
                            Text(t("Workflow approvals, Page Watch alerts, and Agent reports appear here.", "वर्कफ़्लो अनुमति, वॉच अलर्ट और एजेंट रिपोर्ट यहाँ दिखेंगी।"), color = c.textMuted, fontSize = 12.sp)
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (approvals.isNotEmpty() && query.isBlank()) {
                        item(key = "hdr-approvals") {
                            Text(
                                t("WORKFLOW APPROVALS", "वर्कफ़्लो अनुमतियाँ"),
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() }
                            )
                        }
                        items(approvals, key = { "apr-${it.id}" }) { rec ->
                            val now = System.currentTimeMillis()
                            val visuallyExpired = rec.status == "pending" && rec.expiresAt > 0L && now > rec.expiresAt
                            val displayStatus = if (visuallyExpired) "expired" else rec.status
                            val statusLabel = when (displayStatus) {
                                "pending" -> t("PENDING", "लंबित")
                                "running" -> t("RUNNING", "चल रहा है")
                                "completed" -> t("COMPLETED", "पूर्ण")
                                "approved" -> t("APPROVED", "स्वीकृत")
                                "rejected" -> t("REJECTED", "अस्वीकृत")
                                "expired" -> t("EXPIRED", "समाप्त")
                                "stale" -> t("STALE", "अमान्य (बदल गया)")
                                "interrupted" -> t("INTERRUPTED", "बाधित (शुरू नहीं हुआ)")
                                "outcome_unknown" -> t("OUTCOME UNKNOWN · REVIEW REQUIRED", "परिणाम अज्ञात · समीक्षा आवश्यक")
                                "cancelled" -> t("CANCELLED", "रद्द")
                                "failed" -> t("FAILED", "विफल")
                                else -> displayStatus.uppercase()
                            }
                            val stColor = when (displayStatus) {
                                "pending", "interrupted", "expired", "stale" -> BrandPalette.Orange
                                "completed", "approved" -> BrandPalette.Emerald
                                "running" -> BrandPalette.Cyan
                                else -> BrandPalette.Red
                            }
                            val statusExplain = when (displayStatus) {
                                "outcome_unknown" -> t(
                                    "Process stopped during execution. Action may have partially completed — do not blindly retry.",
                                    "निष्पादन के दौरान प्रक्रिया रुक गई। दोबारा चलाने से पहले जाँच करें।"
                                )
                                "interrupted" -> t(
                                    "Interrupted before execution started. No action ran.",
                                    "शुरू होने से पहले बाधित। कोई कार्य नहीं चला।"
                                )
                                "expired" -> t(
                                    "Approval expired before execution. Re-run workflow for fresh review.",
                                    "समय समाप्त। नई अनुमति के लिए वर्कफ़्लो फिर चलाएँ।"
                                )
                                "stale" -> t(
                                    "Page, observation, step, or target changed since approval. Re-run for fresh review.",
                                    "संदर्भ बदल गया। नई अनुमति के लिए वर्कफ़्लो फिर चलाएँ।"
                                )
                                "rejected" -> t("Rejected by user. No action ran.", "उपयोगकर्ता द्वारा अस्वीकृत।")
                                else -> ""
                            }
                            GlassCard(borderColor = stColor.copy(alpha = 0.38f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    StatusPill(statusLabel, stColor)
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        rec.sourceName,
                                        color = c.text,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    buildString {
                                        if (rec.stepId.isNotEmpty()) append("Step ").append(rec.stepId).append(" · ")
                                        append(rec.toolName)
                                        if (rec.argsJson.isNotEmpty()) append(": ").append(rec.argsJson)
                                    },
                                    color = c.cyanText,
                                    fontSize = 12.sp,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (rec.destinationHost.isNotEmpty() || rec.pageUrl.isNotEmpty() || rec.observationId.isNotEmpty()) {
                                    Text(
                                        buildString {
                                            if (rec.destinationHost.isNotEmpty()) append("Dest: ").append(rec.destinationHost)
                                            else if (rec.pageUrl.isNotEmpty()) append("Page: ").append(rec.pageUrl)
                                            if (rec.observationId.isNotEmpty()) append(" · Obs: ").append(rec.observationId)
                                        },
                                        color = c.textMuted,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(rec.reason, color = c.textMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                                if (rec.outcomeNote.isNotEmpty() || statusExplain.isNotEmpty()) {
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        rec.outcomeNote.ifBlank { statusExplain },
                                        color = if (displayStatus == "outcome_unknown" || displayStatus == "failed") BrandPalette.Red else c.orangeText,
                                        fontSize = 11.5.sp,
                                        lineHeight = 16.sp
                                    )
                                }
                                if (displayStatus == "pending") {
                                    Spacer(Modifier.height(8.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = { decide(rec, true) },
                                            enabled = busyApprovalId == null,
                                            colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Emerald),
                                            modifier = Modifier.weight(1f).semantics {
                                                contentDescription = t("Approve and resume ${rec.sourceName}", "${rec.sourceName} को अनुमति दें")
                                            }
                                        ) {
                                            Text(
                                                if (busyApprovalId == rec.id) t("Working…", "प्रक्रिया…")
                                                else if (rec.workflowId.isNotEmpty()) t("Approve & Resume", "अनुमति व जारी")
                                                else t("Dismiss (Manual)", "बंद करें"),
                                                color = androidx.compose.ui.graphics.Color.White,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { decide(rec, false) },
                                            enabled = busyApprovalId == null,
                                            modifier = Modifier.weight(1f).semantics {
                                                contentDescription = t("Reject ${rec.sourceName}", "${rec.sourceName} अस्वीकार करें")
                                            }
                                        ) {
                                            Text(t("Reject", "अस्वीकार"), color = BrandPalette.Red, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (itemsList.isNotEmpty()) {
                        item(key = "hdr-feed") {
                            Text(
                                t("ACTIVITY & ALERTS", "गतिविधि व अलर्ट"),
                                color = c.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.8.sp,
                                modifier = Modifier.padding(start = 4.dp, top = 6.dp)
                            )
                        }
                        items(itemsList, key = { it.id }) { item ->
                            val catColor = when (item.category) {
                                AgentInbox.Category.FAILED_TASK, AgentInbox.Category.UNSUPPORTED_TASK -> BrandPalette.Red
                                AgentInbox.Category.PENDING_APPROVAL -> BrandPalette.Orange
                                AgentInbox.Category.AUTOMATION, AgentInbox.Category.WEBSITE_CHANGE -> BrandPalette.Cyan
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
                                Text(item.body, color = c.textMuted, fontSize = 12.5.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }

    resultDialog?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { resultDialog = null },
            containerColor = c.surfaceElevated,
            title = { Text(title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(body, color = c.textMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { resultDialog = null }) { Text(t("OK", "ठीक है"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}
