package `in`.devos.browser.ui.compose

import android.app.DownloadManager
import android.content.ClipData
import android.content.Intent
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.core.content.FileProvider
import `in`.devos.browser.DownloadLibrary
import `in`.devos.browser.R
import `in`.devos.browser.engine.DownloadQueuePolicy
import kotlinx.coroutines.delay

@Composable
fun DownloadsComposeScreen(
    hindi: Boolean,
    initialSavedOnly: Boolean,
    onBack: () -> Unit,
    onPlayFile: (String, String) -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    val library = remember { DownloadLibrary.get(ctx) }
    fun t(en: String, hi: String) = if (hindi) hi else en

    var savedOnly by remember { mutableStateOf(initialSavedOnly) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFolder by remember { mutableStateOf("") }
    var activeCategory by remember { mutableStateOf<DownloadQueuePolicy.Category?>(null) }
    var statusFilter by remember { mutableStateOf("ALL") } // ALL, DOWNLOADING, PAUSED, FAILED, COMPLETED
    var tick by remember { mutableIntStateOf(0) }
    var selectedJob by remember { mutableStateOf<DownloadLibrary.Job?>(null) }
    var renameJob by remember { mutableStateOf<DownloadLibrary.Job?>(null) }

    LaunchedEffect(Unit) {
        while (true) {
            val hasActive = library.list().any { !it.complete() && (!it.paused || it.running) && !it.failed }
            delay(if (hasActive) 500L else 2500L)
            tick++
        }
    }

    val allJobs = remember(tick) { library.list() }
    val folders = remember(allJobs) {
        allJobs.map { it.collection }.filter { it.isNotBlank() }.distinct().sorted()
    }
    val visibleJobs = remember(allJobs, savedOnly, searchQuery, activeFolder, activeCategory, statusFilter) {
        allJobs.filter { job ->
            val catOk = activeCategory == null || DownloadQueuePolicy.classify(job.displayName, "") == activeCategory
            val stOk = when (statusFilter) {
                "DOWNLOADING" -> !job.complete() && !job.paused && !job.failed
                "PAUSED" -> !job.complete() && job.paused && !job.failed
                "FAILED" -> !job.complete() && job.failed
                "COMPLETED" -> job.complete()
                else -> true
            }
            (!savedOnly || job.complete()) &&
                catOk &&
                stOk &&
                (activeFolder.isBlank() || job.collection == activeFolder) &&
                (searchQuery.isBlank() || job.displayName.contains(searchQuery.trim(), ignoreCase = true))
        }
    }

    val activeCount = allJobs.count { !it.complete() && !it.paused && !it.failed }
    val pausedCount = allJobs.count { !it.complete() && (it.paused || it.failed) }
    val savedCount = allJobs.count { it.complete() }
    val totalSpeed = remember(tick) { library.totalSpeedBytesPerSec() }

    AmbientScaffold {
        Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding()) {
            ComposeTopBar(
                title = if (savedOnly) t("My Files", "मेरी फ़ाइलें") else t("Downloads", "डाउनलोड"),
                subtitle = t(
                    "$activeCount active · $savedCount saved · 6-thread",
                    "$activeCount सक्रिय · $savedCount ऑफ़लाइन · 6-थ्रेड"
                ),
                onBack = onBack,
                trailing = {
                    TextButton(onClick = {
                        try {
                            ctx.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS))
                        } catch (_: Exception) {
                            Toast.makeText(ctx, t("System downloads unavailable", "सिस्टम डाउनलोड उपलब्ध नहीं"), Toast.LENGTH_SHORT).show()
                        }
                    }) {
                        Text(t("System", "सिस्टम"), color = c.cyanText, fontSize = 12.sp)
                    }
                }
            )

            // Sliding Apple-style Segmented Tabs (All Downloads / My Files)
            AppleSegmentedControl(
                options = listOf(
                    t("All Downloads (${allJobs.size})", "सभी (${allJobs.size})"),
                    t("My Files ($savedCount)", "मेरी फ़ाइलें ($savedCount)")
                ),
                selectedIndex = if (savedOnly) 1 else 0,
                onSelect = { savedOnly = (it == 1) },
                modifier = Modifier.padding(horizontal = 16.dp),
                height = 42.dp
            )

            if (!savedOnly && (activeCount > 0 || pausedCount > 0)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val speedText = if (totalSpeed > 0L) {
                        "⚡ 6T · ${Formatter.formatShortFileSize(ctx, totalSpeed)}/s"
                    } else {
                        "⚡ 6T · ${t("Ready", "तैयार")}"
                    }
                    StatusPill(speedText, if (totalSpeed > 0L) BrandPalette.Emerald else BrandPalette.Cyan)
                    Spacer(Modifier.weight(1f))
                    if (activeCount > 0) {
                        OutlinedButton(
                            onClick = { library.pauseAll(); tick++ },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(t("Pause All", "सभी रोकें"), color = c.orangeText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (pausedCount > 0) {
                        OutlinedButton(
                            onClick = { library.resumeAll(); tick++ },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(t("Resume All", "सभी चलाएँ"), color = c.emeraldText, fontSize = 11.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Search + Folder Filter Chips
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                placeholder = { Text(t("Search videos & files…", "वीडियो व फ़ाइलें खोजें…"), color = c.textMuted, fontSize = 14.sp) },
                leadingIcon = {
                    Icon(painterResource(R.drawable.search), contentDescription = null, tint = c.textMuted, modifier = Modifier.size(18.dp))
                },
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

            if (!savedOnly) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        "ALL" to t("All", "सभी"),
                        "DOWNLOADING" to t("Downloading", "डाउनलोड"),
                        "PAUSED" to t("Paused", "रुके"),
                        "FAILED" to t("Failed", "विफल"),
                        "COMPLETED" to t("Completed", "पूर्ण")
                    ).forEach { (code, label) ->
                        FilterChip(
                            selected = statusFilter == code,
                            onClick = { statusFilter = code },
                            label = { Text(label, fontSize = 11.5.sp) }
                        )
                    }
                    DownloadQueuePolicy.Category.values().forEach { cat ->
                        FilterChip(
                            selected = activeCategory == cat,
                            onClick = { activeCategory = if (activeCategory == cat) null else cat },
                            label = { Text(cat.label(hindi), fontSize = 11.5.sp) }
                        )
                    }
                }
            }

            if (folders.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = activeFolder.isEmpty(),
                        onClick = { activeFolder = "" },
                        label = { Text(t("All Folders", "सभी फ़ोल्डर")) }
                    )
                    folders.forEach { folder ->
                        FilterChip(
                            selected = activeFolder == folder,
                            onClick = { activeFolder = folder },
                            label = { Text(folder) }
                        )
                    }
                }
            }

            if (visibleJobs.isEmpty()) {
                Box(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    GlassCard {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            TintedIconBadge(R.drawable.download, BrandPalette.Orange, size = 50.dp)
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = if (savedOnly) t("No offline videos yet", "अभी कोई ऑफ़लाइन वीडियो नहीं")
                                       else t("No downloads yet", "अभी कोई डाउनलोड नहीं"),
                                color = c.text,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = t("Tap '↓ Save' in the video player for 6-thread fast offline saving.", "6-थ्रेड तेज़ डाउनलोड के लिए वीडियो प्लेयर में '↓ Save' दबाएँ।"),
                                color = c.textMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(visibleJobs, key = { it.folder.absolutePath }) { job ->
                        DownloadItemCard(
                            job = job,
                            hindi = hindi,
                            onPrimary = {
                                when {
                                    job.complete() -> onPlayFile(job.file().absolutePath, job.displayName)
                                    job.paused || job.failed -> library.resume(job)
                                    else -> library.pause(job)
                                }
                                tick++
                            },
                            onOptions = { selectedJob = job }
                        )
                    }
                }
            }
        }
    }

    selectedJob?.let { job ->
        AlertDialog(
            onDismissRequest = { selectedJob = null },
            containerColor = c.surfaceElevated,
            title = { Text(job.displayName, color = c.text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                ScrollableDialogBody {
                    if (job.complete()) {
                        ActionMenuRow(t("Rename / Set Folder", "नाम बदलें / फ़ोल्डर")) {
                            renameJob = job
                            selectedJob = null
                        }
                        ActionMenuRow(t("Share Video File", "वीडियो शेयर करें")) {
                            try {
                                val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.savedfiles", job.file())
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "video/*"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    clipData = ClipData.newRawUri(job.displayName, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(share, job.displayName))
                            } catch (_: Exception) {
                                Toast.makeText(ctx, t("Unable to share file", "फ़ाइल शेयर नहीं हो सकी"), Toast.LENGTH_SHORT).show()
                            }
                            selectedJob = null
                        }
                    }
                    ActionMenuRow(t("Delete Permanently", "हमेशा के लिए हटाएँ"), isDestructive = true) {
                        try {
                            library.delete(job)
                            tick++
                        } catch (_: Exception) {}
                        selectedJob = null
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedJob = null }) { Text(t("Close", "बंद करें"), color = c.textMuted) }
            }
        )
    }

    renameJob?.let { job ->
        var newName by remember(job) { mutableStateOf(job.displayName) }
        var newFolder by remember(job) { mutableStateOf(job.collection) }
        AlertDialog(
            onDismissRequest = { renameJob = null },
            containerColor = c.surfaceElevated,
            title = { Text(t("Organize File", "फ़ाइल व्यवस्थित करें"), color = c.text) },
            text = {
                ScrollableDialogBody {
                    OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true, label = { Text(t("Display name", "नाम")) })
                    OutlinedTextField(value = newFolder, onValueChange = { newFolder = it }, singleLine = true, label = { Text(t("Folder (optional)", "फ़ोल्डर")) })
                }
            },
            dismissButton = { TextButton(onClick = { renameJob = null }) { Text(t("Cancel", "रद्द करें"), color = c.textMuted) } },
            confirmButton = {
                TextButton(onClick = {
                    try {
                        library.organize(job, newName, newFolder)
                        tick++
                        renameJob = null
                    } catch (e: Exception) {
                        Toast.makeText(ctx, e.message ?: "Invalid name", Toast.LENGTH_SHORT).show()
                    }
                }) { Text(t("Save", "सहेजें"), color = c.accent, fontWeight = FontWeight.Bold) }
            }
        )
    }
}

@Composable
private fun DownloadItemCard(
    job: DownloadLibrary.Job,
    hindi: Boolean,
    onPrimary: () -> Unit,
    onOptions: () -> Unit
) {
    val ctx = LocalContext.current
    val c = LocalBrowserOsColors.current
    fun t(en: String, hi: String) = if (hindi) hi else en
    val done = job.complete()
    val statusColor = when {
        done -> BrandPalette.Emerald
        job.failed -> BrandPalette.Red
        job.paused -> BrandPalette.Orange
        else -> BrandPalette.Cyan
    }
    val statusText = when {
        done -> t("OFFLINE", "ऑफ़लाइन")
        job.failed -> t("RETRY", "त्रुटि")
        job.paused -> t("PAUSED", "रुका है")
        else -> "${job.percent}% · ${job.activeThreads}T"
    }
    val detail = if (done) {
        Formatter.formatShortFileSize(ctx, job.file().length()) +
            if (job.collection.isNotBlank()) " · ${job.collection}" else ""
    } else {
        val eta = if (!job.paused && !job.failed && job.speedBytesPerSec > 0 && job.totalBytes > job.downloadedBytes) {
            val formatted = DownloadQueuePolicy.formatEta(job.totalBytes - job.downloadedBytes, job.speedBytesPerSec)
            if (formatted.isNotEmpty()) " · ETA $formatted" else ""
        } else ""
        val sp = if (!job.paused && !job.failed && job.speedBytesPerSec > 0) {
            " · ⚡ ${Formatter.formatShortFileSize(ctx, job.speedBytesPerSec)}/s"
        } else ""
        "${job.percent}%$sp$eta"
    }

    GlassCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TintedIconBadge(R.drawable.play, statusColor, size = 42.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(job.displayName, color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(statusText, statusColor)
                    Text(detail, color = c.textMuted, fontSize = 11.5.sp, maxLines = 1)
                }
            }
            TextButton(onClick = onOptions) {
                Text("⋮", color = c.textMuted, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (!done) {
            Spacer(Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { (job.percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(4.dp)),
                color = statusColor,
                trackColor = c.surfaceElevated
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            val actionLabel = when {
                done -> t("▶ Play Offline", "▶ चलाएँ")
                job.failed -> t("Retry", "फिर कोशिश")
                job.paused -> t("Resume", "जारी रखें")
                else -> t("Pause", "रोकें")
            }
            Surface(
                modifier = Modifier
                    .height(36.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onPrimary),
                shape = RoundedCornerShape(10.dp),
                color = if (done) BrandPalette.Emerald.copy(alpha = 0.2f) else c.surfaceElevated,
                border = BorderStroke(1.dp, if (done) BrandPalette.Emerald.copy(alpha = 0.5f) else c.border)
            ) {
                Box(modifier = Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = actionLabel,
                        color = if (done) c.emeraldText else c.text,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

@Composable
private fun ActionMenuRow(label: String, isDestructive: Boolean = false, onClick: () -> Unit) {
    val c = LocalBrowserOsColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (isDestructive) BrandPalette.Red.copy(alpha = 0.14f) else c.surface
    ) {
        Text(
            text = label,
            color = if (isDestructive) BrandPalette.Red else c.text,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        )
    }
}
