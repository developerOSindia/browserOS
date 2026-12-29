package `in`.devos.browser.ui.compose

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.agent.AgentInbox
import `in`.devos.browser.automation.WorkflowEngine
import `in`.devos.browser.privacy.PrivacyEngine
import `in`.devos.browser.storage.DevOsDb
import `in`.devos.browser.storage.ZeroHistoryPolicy
import `in`.devos.browser.ui.AgentInboxScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WorkflowStudioComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenInbox: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val scope = rememberCoroutineScope()
    val engine = remember { WorkflowEngine() }
    val templates = remember { WorkflowEngine.builtInTemplates() }
    val zeroHistory = remember { WorkflowLiveExecutor.isZeroHistory(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var dialogResult by remember { mutableStateOf<Pair<String, String>?>(null) }
    var runningWfId by remember { mutableStateOf<String?>(null) }

    fun execute(wf: WorkflowEngine.Workflow, dryRun: Boolean) {
        if (runningWfId != null) return
        runningWfId = wf.id
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                engine.run(
                    wf,
                    dryRun,
                    { _, _ -> false },
                    if (dryRun) null else WorkflowLiveExecutor.buildLiveExecutor(ctx)
                )
            }
            val sb = StringBuilder("${res.status.name}: ${res.message}\n")
            res.trace.forEach { sb.append("• ").append(it).append('\n') }
            val now = System.currentTimeMillis()
            var savedCheckpoint = false
            if (res.status == WorkflowEngine.RunResult.Status.PENDING_APPROVAL) {
                val bridge = AgentHostBridge.get()
                savedCheckpoint = DevOsDb.get(ctx).savePendingApprovalIfAllowed(
                    DevOsDb.PendingApprovalRecord(
                        "wf-${wf.id}-$now",
                        wf.name,
                        res.pendingAction,
                        res.pendingTarget,
                        PrivacyEngine.hostOf(res.pendingTarget),
                        bridge?.currentUrl().orEmpty(),
                        bridge?.lastObservationId().orEmpty(),
                        "Workflow step '${res.pendingStepId}' requires explicit user approval before continuing.",
                        "pending",
                        now,
                        wf.id,
                        res.pendingStepId,
                        res.pendingStepIndex,
                        WorkflowLiveExecutor.varsToJson(res.varsSnapshot),
                        now + WorkflowEngine.DEFAULT_APPROVAL_TTL_MS
                    )
                )
                if (savedCheckpoint) {
                    sb.append("\nSaved checkpoint to Agent Inbox. Open Inbox to Approve & Resume or Reject.")
                } else {
                    sb.append("\nZero History is ON: durable checkpoint approval cannot be persisted across screens or restarts.")
                }
            }
            val body = sb.toString().trim()
            val cat = when (res.status) {
                WorkflowEngine.RunResult.Status.PENDING_APPROVAL -> AgentInbox.Category.PENDING_APPROVAL
                WorkflowEngine.RunResult.Status.SIMULATED -> AgentInbox.Category.WORKFLOW_SIMULATION
                WorkflowEngine.RunResult.Status.UNSUPPORTED -> AgentInbox.Category.UNSUPPORTED_TASK
                WorkflowEngine.RunResult.Status.EXECUTED -> AgentInbox.Category.AUTOMATION
                else -> AgentInbox.Category.FAILED_TASK
            }
            ZeroHistoryPolicy.runIfHistoryAllowed(ctx) {
                AgentInboxScreen.shared(ctx).add(cat, "${wf.name} [${res.status.name}]", body, "", now)
            }
            runningWfId = null
            dialogResult = "${wf.name} → ${res.status.name}" to body
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Automation Studio", "ऑटोमेशन स्टूडियो"),
                subtitle = t("Declarative workflows · Approval checkpoints & resume", "अनुमति-नियंत्रित वर्कफ़्लो व रिज्यूम"),
                onBack = onBack
            )

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    GlassCard(modifier = Modifier.appleAppear(0), borderColor = BrandPalette.Orange.copy(alpha = 0.45f)) {
                        Text(
                            t(
                                "Dry Run validates steps without side effects. Run Live uses the permissioned browser bridge & local model, pauses at approval checkpoints, and lets you Approve & Resume (single-use, context-checked) or Reject from Agent Inbox.",
                                "ड्राई रन बिना बदलाव जाँच करता है। लाइव रन अनुमति बिंदुओं पर रुकता है और आप Agent Inbox से एक बार Approve & Resume या Reject कर सकते हैं।"
                            ),
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
                        if (zeroHistory) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                t(
                                    "Zero History is ON: durable checkpoints and saved workflow notes are disabled until turned off in Settings.",
                                    "ज़ीरो हिस्ट्री चालू है: स्थायी चेकपॉइंट व वर्कफ़्लो नोट्स बंद हैं।"
                                ),
                                color = c.orangeText,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }

                itemsIndexed(templates) { idx, wf ->
                    GlassCard(modifier = Modifier.appleAppear(idx + 1)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(wf.name, color = c.text, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            StatusPill("${wf.steps.size} STEPS", BrandPalette.Cyan)
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            t("Trigger: ${wf.trigger.name} · min interval ${wf.intervalMinutes}m", "ट्रिगर: ${wf.trigger.name} · ${wf.intervalMinutes}m"),
                            color = c.cyanText,
                            fontSize = 11.5.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        wf.steps.forEachIndexed { i, step ->
                            val condTag = if (step.condition == WorkflowEngine.Condition.ALWAYS) "" else " [if ${step.condition.name.lowercase()}]"
                            Text(
                                "${i + 1}. ${step.action.name}$condTag" + (if (step.requiresApproval) " [approval]" else "") + ": ${step.target}",
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { execute(wf, true) },
                                enabled = runningWfId == null,
                                colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                modifier = Modifier.weight(1f)
                            ) { Text(t("Dry Run", "ड्राई रन"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = { execute(wf, false) },
                                enabled = runningWfId == null,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    if (runningWfId == wf.id) t("Running…", "चल रहा…") else t("Run Live", "लाइव"),
                                    color = BrandPalette.Red, fontSize = 12.5.sp, fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    dialogResult?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { dialogResult = null },
            containerColor = c.surfaceElevated,
            title = { Text(title, color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(body, color = c.textMuted, fontSize = 13.sp, lineHeight = 19.sp)
                }
            },
            dismissButton = { TextButton(onClick = { dialogResult = null }) { Text(t("Close", "बंद करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    dialogResult = null
                    onOpenInbox()
                }) { Text(t("Open Inbox", "इनबॉक्स खोलें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}
