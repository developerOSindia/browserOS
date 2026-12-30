package `in`.devos.browser.ui.compose

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.text.format.Formatter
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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import `in`.devos.browser.ai.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun LocalModelsComposeScreen(
    hindi: Boolean,
    onBack: () -> Unit,
    onOpenChat: () -> Unit
) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    val c = LocalBrowserOsColors.current
    val scope = rememberCoroutineScope()
    val manager = remember { LocalModelManager(ctx) }
    val device = remember { DeviceCapabilityManager.inspect(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var filterMode by remember { mutableIntStateOf(0) }
    var liveStates by remember { mutableStateOf<Map<String, ModelDownloadService.Status>>(emptyMap()) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var loadingName by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<LocalModelManager.DownloadableModel?>(null) }
    var unverifiedTarget by remember { mutableStateOf<LocalModelManager.DownloadableModel?>(null) }

    DisposableEffect(Unit) {
        val listener = ModelDownloadService.Listener { snap ->
            liveStates = HashMap(snap)
            refreshTick++
        }
        ModelDownloadService.addListener(listener)
        onDispose { ModelDownloadService.removeListener(listener) }
    }

    fun requestNotifPermission() {
        if (Build.VERSION.SDK_INT >= 33 && activity != null &&
            activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            activity.requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 4202)
        }
    }

    fun activateModel(model: LocalModelManager.DownloadableModel) {
        val modelFile = manager.fileFor(model.filename)
        if (!modelFile.isFile) {
            Toast.makeText(ctx, t("Download the model first.", "पहले मॉडल डाउनलोड करें।"), Toast.LENGTH_SHORT).show()
            return
        }
        manager.activeModelId = model.id
        val ai = AiProvider(ctx, false)
        ai.selectedKind = AiProvider.Kind.LOCAL
        ai.setEndpoint(AiProvider.Kind.LOCAL, "embedded://${model.id}")
        ai.setModel(AiProvider.Kind.LOCAL, model.name)
        refreshTick++

        val runtime = EmbeddedLlamaRuntime.get()
        if (runtime.isModelLoaded && modelFile.absolutePath == runtime.loadedModelPath()) {
            onOpenChat()
            return
        }
        loadingName = model.name
        scope.launch(Dispatchers.IO) {
            val threads = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 4)
            val ctxSize = if (device.availRamMb >= 2400) 2048 else 1024
            val ok = runtime.loadModel(NativeInferenceRuntime.ModelConfig(modelFile.absolutePath, ctxSize, threads, false))
            scope.launch(Dispatchers.Main) {
                loadingName = null
                if (ok) {
                    onOpenChat()
                } else {
                    Toast.makeText(ctx, t("Could not load model — check free RAM", "मॉडल लोड नहीं हो सका"), Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val activeModel = remember(refreshTick) { manager.activeModel }
    val activeCount = ModelDownloadService.activeCount()
    val filteredModels = remember(filterMode, refreshTick, liveStates) {
        LocalModelManager.CATALOG.filter { m ->
            when (filterMode) {
                1 -> manager.isDownloaded(m) || manager.partialBytes(m) > 0
                2 -> m.sizeMb < 1000
                3 -> m.sizeMb in 1000..1700
                4 -> m.id.contains("coder") || m.id.contains("deepseek") || m.id.contains("phi") || m.id.contains("3b")
                else -> true
            }
        }
    }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = t("Local AI Models", "लोकल AI मॉडल"),
                subtitle = t("Offline · Background · 1-tap use", "ऑफ़लाइन · बैकग्राउंड · 1-टैप"),
                onBack = onBack,
                trailing = {
                    TextButton(onClick = {
                        if (activeCount > 0) {
                            ModelDownloadService.pauseAll(ctx)
                        } else {
                            requestNotifPermission()
                            val missing = LocalModelManager.CATALOG.filter { !manager.isDownloaded(it) && it.hasExpectedSha256() }.map { it.id }
                            val skippedUnverified = LocalModelManager.CATALOG.count { !manager.isDownloaded(it) && !it.hasExpectedSha256() }
                            if (missing.isEmpty()) {
                                val msg = if (skippedUnverified > 0) {
                                    t("Skipped $skippedUnverified model(s) lacking trusted SHA-256.", "$skippedUnverified मॉडल में विश्वसनीय SHA-256 नहीं है।")
                                } else {
                                    t("All models downloaded!", "सभी मॉडल डाउनलोड हैं!")
                                }
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            } else {
                                ModelDownloadService.enqueueAll(ctx, ArrayList(missing))
                                if (skippedUnverified > 0) {
                                    Toast.makeText(
                                        ctx,
                                        t("Skipped $skippedUnverified model(s) without trusted SHA-256.", "$skippedUnverified मॉडल बिना SHA-256 के छोड़े गए।"),
                                        Toast.LENGTH_LONG
                                    ).show()
                                }
                            }
                        }
                    }) {
                        Text(
                            if (activeCount > 0) t("Pause All", "सभी रोकें") else t("Get All", "सभी लें"),
                            color = c.cyanText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            )

            // 3 compact stat tiles
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DeviceStatPill("${device.availRamMb} MB", t("Free RAM", "खाली RAM"), BrandPalette.Cyan, Modifier.weight(1f))
                DeviceStatPill("${manager.freeStorageMb()} MB", t("Storage", "स्टोरेज"), BrandPalette.Orange, Modifier.weight(1f))
                DeviceStatPill(
                    activeModel?.name?.substringBefore(" ") ?: t("None", "नहीं"),
                    t("Active", "सक्रिय"),
                    BrandPalette.Emerald,
                    Modifier.weight(1f)
                )
            }

            // Filter Chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    t("All (${LocalModelManager.CATALOG.size})", "सभी (${LocalModelManager.CATALOG.size})"),
                    t("Ready / Saved", "तैयार / सहेजे"),
                    t("Fast <1GB", "तेज़ <1GB"),
                    t("Balanced", "संतुलित"),
                    t("Code / Reason", "कोड / तर्क")
                ).forEachIndexed { idx, label ->
                    val sel = filterMode == idx
                    Surface(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(CircleShape)
                            .clickable { filterMode = idx },
                        shape = CircleShape,
                        color = if (sel) Color.Transparent else c.surface,
                        border = if (sel) null else BorderStroke(1.dp, c.border)
                    ) {
                        Box(
                            modifier = Modifier
                                .then(if (sel) Modifier.background(BrandPalette.BrandGradient) else Modifier)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(label, color = if (sel) Color.White else c.textMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (activeCount > 0) {
                    item {
                        GlassCard(
                            borderColor = BrandPalette.Emerald.copy(alpha = 0.5f),
                            backgroundColor = BrandPalette.Emerald.copy(alpha = 0.14f)
                        ) {
                            Text(
                                "⬇ $activeCount download(s) running in background — safe to minimize browserOS",
                                color = c.emeraldText,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                items(filteredModels, key = { it.id }) { m ->
                    val done = manager.isDownloaded(m)
                    val verified = done && manager.isVerified(m)
                    val integrityRec = remember(done, refreshTick, liveStates) { if (done) manager.integrityRecord(m) else null }
                    val isActive = activeModel != null && activeModel.id == m.id
                    val partial = manager.partialBytes(m)
                    val st = liveStates[m.id]
                    val running = st != null && (st.state == ModelDownloadService.State.DOWNLOADING || st.state == ModelDownloadService.State.QUEUED)
                    val fits = device.availRamMb >= (m.sizeMb + 400L) && manager.freeStorageMb() >= (m.sizeMb + 250L)

                    val (tierText, tierColor) = when {
                        isActive && verified -> t("ACTIVE · VERIFIED", "सक्रिय · सत्यापित") to BrandPalette.Emerald
                        isActive -> t("ACTIVE · UNVERIFIED", "सक्रिय · असत्यापित") to BrandPalette.Orange
                        done && verified -> t("READY · VERIFIED", "तैयार · सत्यापित") to BrandPalette.Emerald
                        done && integrityRec?.status == ModelDownloadVerifier.IntegrityStatus.USER_IMPORTED -> t("USER IMPORTED", "उपयोगकर्ता फ़ाइल") to BrandPalette.Cyan
                        done -> t("UNVERIFIED", "असत्यापित") to BrandPalette.Orange
                        st?.state == ModelDownloadService.State.DOWNLOADING -> "DL · ${st.percent}%" to BrandPalette.Orange
                        st?.state == ModelDownloadService.State.QUEUED -> t("QUEUED", "कतार") to BrandPalette.Cyan
                        st?.state == ModelDownloadService.State.UNVERIFIED -> t("UNVERIFIED", "असत्यापित") to BrandPalette.Orange
                        st?.state == ModelDownloadService.State.ERROR -> t("FAILED", "विफल") to BrandPalette.Red
                        !m.hasExpectedSha256() -> t("NO SHA-256", "SHA-256 नहीं") to BrandPalette.Orange
                        partial > 0 -> t("PAUSED", "रुका") to BrandPalette.Orange
                        m.sizeMb <= 500 -> t("LIGHT · FAST", "हल्का") to BrandPalette.Emerald
                        m.sizeMb <= 1200 -> t("BALANCED", "संतुलित") to BrandPalette.Cyan
                        m.sizeMb <= 1800 -> "PRO" to BrandPalette.Orange
                        else -> "FLAGSHIP" to BrandPalette.Violet
                    }

                    GlassCard(
                        borderColor = when {
                            isActive -> BrandPalette.Emerald.copy(alpha = 0.55f)
                            running -> BrandPalette.Orange.copy(alpha = 0.55f)
                            else -> c.border
                        }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusPill(tierText, tierColor)
                            Spacer(Modifier.weight(1f))
                            Text(
                                "${m.sizeMb} MB" + if (!fits && !done) " · Low RAM" else "",
                                color = if (!fits && !done) c.orangeText else c.textMuted,
                                fontSize = 11.5.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(m.name, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(m.description(hindi), color = c.textMuted, fontSize = 12.sp, lineHeight = 16.sp)
                        val provenance = when {
                            done && verified && m.hasExpectedSha256() ->
                                "${manager.integritySummary(m)} · ${m.expectedSha256.take(8)}…"
                            !done && m.hasExpectedSha256() ->
                                "${manager.integritySummary(m)} · ${m.expectedSha256.take(8)}…"
                            else -> manager.integritySummary(m)
                        }
                        Text("${m.license} · ~${m.minRamBudgetMb} MB RAM · $provenance", color = c.textMuted.copy(alpha = 0.8f), fontSize = 11.sp)
                        if (!done && st?.state == ModelDownloadService.State.ERROR && st.message.isNotBlank()) {
                            Text(st.message, color = BrandPalette.Red, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        } else if (!done && st?.state == ModelDownloadService.State.UNVERIFIED && st.message.isNotBlank()) {
                            Text(st.message, color = c.orangeText, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        }

                        if (!done && (running || partial > 0)) {
                            Spacer(Modifier.height(8.dp))
                            val pct = if (running) st.percent
                            else ((partial * 100L) / (m.sizeMb * 1024L * 1024L).coerceAtLeast(1L)).toInt().coerceIn(0, 99)
                            LinearProgressIndicator(
                                progress = { pct / 100f },
                                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                                color = if (running) BrandPalette.Orange else BrandPalette.Cyan,
                                trackColor = c.surfaceElevated
                            )
                            val detail = if (st?.state == ModelDownloadService.State.DOWNLOADING) {
                                "${Formatter.formatShortFileSize(ctx, st.downloadedBytes)} / ${Formatter.formatShortFileSize(ctx, st.totalBytes)}" +
                                    if (st.bytesPerSec > 0) " · ${Formatter.formatShortFileSize(ctx, st.bytesPerSec)}/s" else ""
                            } else {
                                t("Saved ${Formatter.formatShortFileSize(ctx, partial)} / ~${m.sizeMb} MB", "सहेजा गया")
                            }
                            Text(detail, color = c.textMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))
                        }

                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                done -> {
                                    Surface(
                                        modifier = Modifier
                                            .weight(2.2f)
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { activateModel(m) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isActive) BrandPalette.Emerald else Color.Transparent
                                    ) {
                                        Box(
                                            modifier = if (isActive) Modifier else Modifier.background(BrandPalette.BrandGradient),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                if (isActive) t("✓ Active · Open Chat", "✓ सक्रिय · चैट") else t("▶ Use Model", "▶ उपयोग करें"),
                                                color = if (isActive) Color.Black else Color.White,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { deleteTarget = m },
                                        shape = RoundedCornerShape(12.dp),
                                        color = c.surfaceElevated
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(t("Delete", "हटाएँ"), color = c.textMuted, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                        }
                                    }
                                }
                                running -> {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { ModelDownloadService.pause(ctx, m.id) },
                                        shape = RoundedCornerShape(12.dp),
                                        color = c.surfaceElevated
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(t("Pause", "रोकें"), color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                                partial > 0 -> {
                                    Surface(
                                        modifier = Modifier
                                            .weight(2f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                requestNotifPermission()
                                                if (m.hasExpectedSha256()) ModelDownloadService.enqueue(ctx, m.id)
                                                else unverifiedTarget = m
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = BrandPalette.Orange.copy(alpha = 0.22f),
                                        border = BorderStroke(1.dp, BrandPalette.Orange.copy(alpha = 0.6f))
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(t("▶ Resume", "▶ जारी रखें"), color = c.orangeText, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { deleteTarget = m },
                                        shape = RoundedCornerShape(12.dp),
                                        color = c.surfaceElevated
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(t("Clear", "हटाएँ"), color = c.textMuted, fontSize = 12.5.sp)
                                        }
                                    }
                                }
                                else -> {
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable {
                                                requestNotifPermission()
                                                if (m.hasExpectedSha256()) ModelDownloadService.enqueue(ctx, m.id)
                                                else unverifiedTarget = m
                                            },
                                        shape = RoundedCornerShape(12.dp),
                                        color = c.surfaceElevated,
                                        border = BorderStroke(1.dp, c.border)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                if (m.hasExpectedSha256()) t("⬇ Download (${m.sizeMb} MB)", "⬇ डाउनलोड (${m.sizeMb} MB)")
                                                else t("⚠ Download Unverified (${m.sizeMb} MB)", "⚠ असत्यापित डाउनलोड (${m.sizeMb} MB)"),
                                                color = if (m.hasExpectedSha256()) c.text else c.orangeText,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    Text(
                        t(
                            "Stored in app-private local-models/ · Catalog downloads are verified by pinned SHA-256. Local imports remain separate and labeled USER_IMPORTED.",
                            "ऐप के निजी local-models/ फ़ोल्डर में सहेजा जाता है · कैटलॉग डाउनलोड पिन किए गए SHA-256 से सत्यापित होते हैं। लोकल इम्पोर्ट अलग रहते हैं और USER_IMPORTED चिह्नित होते हैं।"
                        ),
                        color = c.textMuted.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }

    loadingName?.let { nm ->
        AlertDialog(
            onDismissRequest = {},
            containerColor = c.surfaceElevated,
            title = { Text(t("Loading Model…", "मॉडल लोड हो रहा है…"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        CircularProgressIndicator(color = BrandPalette.Orange, modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                        Text(nm, color = c.textMuted, fontSize = 13.sp)
                    }
                }
            },
            confirmButton = {}
        )
    }

    deleteTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = c.surfaceElevated,
            title = { Text(t("Delete ${m.name}?", "मॉडल हटाएँ?"), color = c.text) },
            text = {
                ScrollableDialogBody {
                    Text(t("Removes downloaded weights from local storage.", "फ़ोन से मॉडल फ़ाइल हटाई जाएगी।"), color = c.textMuted)
                }
            },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    manager.deleteModel(m.filename)
                    refreshTick++
                    deleteTarget = null
                }) { Text(t("Delete", "हटाएँ"), color = BrandPalette.Red, fontWeight = FontWeight.Bold) }
            }
        )
    }

    unverifiedTarget?.let { m ->
        AlertDialog(
            onDismissRequest = { unverifiedTarget = null },
            containerColor = c.surfaceElevated,
            title = { Text(t("No Trusted SHA-256", "विश्वसनीय SHA-256 उपलब्ध नहीं"), color = c.text, fontWeight = FontWeight.Bold) },
            text = {
                ScrollableDialogBody {
                    Text(
                        t(
                            "${m.name} has no pinned upstream SHA-256 digest in browserOS. Downloading it will be labeled UNVERIFIED and cannot overwrite a verified model.",
                            "${m.name} के लिए browserOS में कोई विश्वसनीय SHA-256 नहीं है। डाउनलोड असत्यापित चिह्नित होगा।"
                        ),
                        color = c.textMuted,
                        fontSize = 13.sp
                    )
                }
            },
            dismissButton = { TextButton(onClick = { unverifiedTarget = null }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    ModelDownloadService.enqueue(ctx, m.id, true)
                    unverifiedTarget = null
                }) { Text(t("Download Unverified", "असत्यापित डाउनलोड"), color = BrandPalette.Orange, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

@Composable
private fun DeviceStatPill(value: String, label: String, color: Color, modifier: Modifier = Modifier) {
    val c = LocalBrowserOsColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = c.surface,
        border = BorderStroke(1.dp, c.border)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(value, color = adaptiveTextColor(color, c.isDark), fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, color = c.textMuted, fontSize = 10.5.sp, maxLines = 1)
        }
    }
}
