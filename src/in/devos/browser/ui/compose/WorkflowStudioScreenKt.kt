package `in`.devos.browser.ui.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.agent.AgentInbox
import `in`.devos.browser.automation.WorkflowEngine
import `in`.devos.browser.ui.AgentInboxScreen

@Composable
fun WorkflowStudioComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenInbox: () -> Unit
) {
    val c = LocalBrowserOsColors.current
    val engine = remember { WorkflowEngine() }
    val templates = remember { WorkflowEngine.builtInTemplates() }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var dialogResult by remember { mutableStateOf<Pair<String, String>?>(null) }

    fun execute(wf: WorkflowEngine.Workflow, dryRun: Boolean) {
        val res = engine.run(wf, dryRun, false, null)
        val sb = StringBuilder("${res.status.name}: ${res.message}\n")
        res.trace.forEach { sb.append("• ").append(it).append('\n') }
        val cat = when (res.status) {
            WorkflowEngine.RunResult.Status.PENDING_APPROVAL -> AgentInbox.Category.PENDING_APPROVAL
            WorkflowEngine.RunResult.Status.SIMULATED -> AgentInbox.Category.WORKFLOW_SIMULATION
            WorkflowEngine.RunResult.Status.UNSUPPORTED -> AgentInbox.Category.UNSUPPORTED_TASK
            WorkflowEngine.RunResult.Status.EXECUTED -> AgentInbox.Category.AUTOMATION
            else -> AgentInbox.Category.FAILED_TASK
        }
        AgentInboxScreen.shared().add(cat, "${wf.name} [${res.status.name}]", sb.toString().trim(), "", System.currentTimeMillis())
        dialogResult = "${wf.name} → ${res.status.name}" to sb.toString().trim()
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Automation Studio", "ऑटोमेशन स्टूडियो"),
                subtitle = t("Declarative workflows · Dry-run simulation", "ड्राई-रन सिमुलेशन व अनुमति जाँच"),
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
                                "Inspect templates with dry-run simulation and approval checkpoints. Live background workflow execution is not connected yet; no fake actions run.",
                                "ड्राई-रन सिमुलेशन और अनुमति जाँच के साथ टेम्पलेट देखें। लाइव पृष्ठभूमि निष्पादन अभी जुड़ा नहीं है।"
                            ),
                            color = c.textMuted,
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp
                        )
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
                            t("Trigger: ${wf.trigger.name} · max interval ${wf.intervalMinutes}m", "ट्रिगर: ${wf.trigger.name} · ${wf.intervalMinutes}m"),
                            color = c.cyanText,
                            fontSize = 11.5.sp
                        )
                        Spacer(Modifier.height(8.dp))
                        wf.steps.forEachIndexed { i, step ->
                            Text(
                                "${i + 1}. ${step.action.name}" + (if (step.requiresApproval) " [approval]" else "") + ": ${step.target}",
                                color = c.textMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { execute(wf, true) },
                                colors = ButtonDefaults.buttonColors(containerColor = BrandPalette.Orange),
                                modifier = Modifier.weight(1f)
                            ) { Text(t("Dry Run", "ड्राई रन"), fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = { execute(wf, false) },
                                modifier = Modifier.weight(1f)
                            ) { Text(t("Run Live", "लाइव"), color = BrandPalette.Red, fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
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
