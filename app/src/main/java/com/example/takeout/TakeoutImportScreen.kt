package com.example.takeout

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.documentfile.provider.DocumentFile
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import java.util.Locale

private enum class ReportFilter(val label: String) {
    ALL("All"),
    IMPORTED("Imported"),
    DUPLICATES("Duplicates"),
    FAILED("Failed")
}

/**
 * Flat, zero-neumorphic Google Takeout import screen.
 * Uses active theme tokens strictly (`LocalVaultColors.current` / `MaterialTheme.typography`)
 * so Pure Black, Midnight Dim, and Soft Light all render cleanly with 48.dp+ touch targets.
 */
@Composable
fun TakeoutImportScreen(
    job: TakeoutImportJobEntity?,
    entries: List<TakeoutImportEntryEntity>,
    isWorkActive: Boolean,
    selectedSources: List<TakeoutImportSource>,
    onAddSources: (List<TakeoutImportSource>) -> Unit,
    onRemoveSource: (String) -> Unit,
    onStartOrResume: () -> Unit,
    onPause: () -> Unit,
    onRetryFailed: () -> Unit,
    onResetReport: () -> Unit,
    onBack: () -> Unit,
    queueForCloudBackup: Boolean = false,
    onToggleQueueForCloudBackup: (Boolean) -> Unit = {},
    onCancel: () -> Unit = onPause,
    onViewLibrary: () -> Unit = onBack
) {
    val context = LocalContext.current
    val palette = LocalVaultColors.current
    val borderColor = if (palette.borderSubtle.alpha > 0.05f) {
        palette.borderSubtle
    } else {
        palette.mutedText.copy(alpha = 0.24f)
    }
    var reportFilter by remember { mutableStateOf(ReportFilter.ALL) }
    var showErrorLog by remember { mutableStateOf(false) }

    val running = isWorkActive || job?.status == TakeoutJobStatus.RUNNING
    val canResume = !running && job != null && (
        job.status == TakeoutJobStatus.PAUSED ||
            job.status == TakeoutJobStatus.FAILED ||
            job.status == TakeoutJobStatus.CANCELLED
        )
    val effectiveSources = remember(selectedSources, job?.sourcesJson) {
        if (selectedSources.isNotEmpty()) {
            selectedSources
        } else {
            TakeoutImportSource.decodeList(job?.sourcesJson.orEmpty())
        }
    }

    val coroutineScope = rememberCoroutineScope()
    val zipPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            val added = uris.map { uri ->
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                val docFile = runCatching {
                    DocumentFile.fromSingleUri(context, uri)
                }.getOrNull()
                val display = docFile?.name?.takeIf { it.isNotBlank() }
                    ?: uri.lastPathSegment?.substringAfterLast('/')
                    ?: "Takeout.zip"
                val sizeBytes = docFile?.length()?.coerceAtLeast(0L) ?: 0L
                TakeoutImportSource(
                    uriString = uri.toString(),
                    displayName = display,
                    kind = TakeoutSourceKind.ZIP,
                    sizeBytes = sizeBytes
                )
            }
            withContext(Dispatchers.Main) {
                onAddSources(added)
            }
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@rememberLauncherForActivityResult
        coroutineScope.launch(Dispatchers.IO) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val display = runCatching {
                DocumentFile.fromTreeUri(context, treeUri)?.name
            }.getOrNull()?.takeIf { it.isNotBlank() }
                ?: treeUri.lastPathSegment?.substringAfterLast('/')
                ?: "Takeout Folder"
            val source = TakeoutImportSource(
                uriString = treeUri.toString(),
                displayName = display,
                kind = TakeoutSourceKind.FOLDER
            )
            withContext(Dispatchers.Main) {
                onAddSources(listOf(source))
            }
        }
    }

    val filteredEntries = remember(entries, reportFilter) {
        when (reportFilter) {
            ReportFilter.ALL -> entries
            ReportFilter.IMPORTED -> entries.filter { it.status == TakeoutEntryStatus.IMPORTED }
            ReportFilter.DUPLICATES -> entries.filter { it.status == TakeoutEntryStatus.SKIPPED_DUPLICATE }
            ReportFilter.FAILED -> entries.filter { it.status == TakeoutEntryStatus.FAILED }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Flat Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .testTag("takeout_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = palette.text
                )
            }
            Text(
                text = "Google Takeout Import",
                style = MaterialTheme.typography.titleLarge,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // Source Picker Card
            item(key = "source_picker") {
                Surface(
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                    color = palette.cardColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedButton(
                                onClick = {
                                    zipPickerLauncher.launch(
                                        arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                                    )
                                },
                                enabled = !running,
                                border = BorderStroke(1.dp, palette.accent),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accent),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("takeout_pick_zips_button")
                            ) {
                                Icon(Icons.Outlined.FolderZip, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Add ZIPs", maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = { folderPickerLauncher.launch(null) },
                                enabled = !running,
                                border = BorderStroke(1.dp, borderColor),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("takeout_pick_folder_button")
                            ) {
                                Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Pick Folder", maxLines = 1)
                            }
                        }

                        if (effectiveSources.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                effectiveSources.forEach { src ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(palette.surfaceMuted)
                                            .padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (src.kind == TakeoutSourceKind.ZIP) {
                                                Icons.Outlined.FolderZip
                                            } else {
                                                Icons.Outlined.FolderOpen
                                            },
                                            contentDescription = null,
                                            tint = palette.accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = src.displayName,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            val subtitle = when {
                                                src.sizeBytes > 0L -> formatTakeoutBytes(src.sizeBytes)
                                                src.kind == TakeoutSourceKind.FOLDER -> "Folder (ZIPs or extracted photos)"
                                                else -> "ZIP archive"
                                            }
                                            Text(
                                                text = subtitle,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.mutedText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = { onRemoveSource(src.uriString) },
                                            enabled = !running,
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Remove ${src.displayName}",
                                                tint = palette.mutedText,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Optional cloud backup queue toggle (DEFAULT: OFF)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surfaceMuted)
                                .clickable(enabled = !running) { onToggleQueueForCloudBackup(!queueForCloudBackup) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Queue imported media for Cloud Backup",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.text
                                )
                                Text(
                                    text = if (queueForCloudBackup) {
                                        "Imported files will also be queued for Telegram upload"
                                    } else {
                                        "Off by default — files stay local on device"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.mutedText
                                )
                            }
                            Switch(
                                checked = queueForCloudBackup,
                                onCheckedChange = onToggleQueueForCloudBackup,
                                enabled = !running,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onAccent,
                                    checkedTrackColor = palette.accent,
                                    uncheckedThumbColor = palette.mutedText,
                                    uncheckedTrackColor = palette.cardColor
                                ),
                                modifier = Modifier.testTag("takeout_queue_cloud_backup_toggle")
                            )
                        }

                        // Primary action buttons
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (running) {
                                Surface(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                                    color = palette.surfaceMuted,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    border = BorderStroke(1.dp, borderColor),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                        .clickable(onClick = onPause)
                                        .testTag("takeout_pause_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                    ) {
                                        Icon(Icons.Outlined.PauseCircle, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Pause", style = MaterialTheme.typography.labelLarge, color = palette.text, maxLines = 1)
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                                    color = palette.errorTint,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                        .clickable(onClick = onCancel)
                                        .testTag("takeout_cancel_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                    ) {
                                        Icon(Icons.Outlined.Close, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Cancel", style = MaterialTheme.typography.labelLarge, color = palette.onAccent, maxLines = 1)
                                    }
                                }
                            } else {
                                val enabled = effectiveSources.isNotEmpty()
                                Surface(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                                    color = if (enabled) palette.accent else palette.surfaceMuted,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                        .clickable(enabled = enabled, onClick = onStartOrResume)
                                        .testTag("takeout_start_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                    ) {
                                        Icon(
                                            Icons.Outlined.PlayArrow,
                                            contentDescription = null,
                                            tint = if (enabled) palette.onAccent else palette.mutedText,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (canResume) "Resume Import" else "Start Import",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = if (enabled) palette.onAccent else palette.mutedText
                                        )
                                    }
                                }
                            }
                            if (!running && (job?.failedCount ?: 0) > 0) {
                                OutlinedButton(
                                    onClick = onRetryFailed,
                                    border = BorderStroke(1.dp, borderColor),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.text),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("takeout_retry_failed_button")
                                ) {
                                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Retry", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // Progress & Report Summary Card
            if (job != null) {
                item(key = "progress_summary") {
                    val processed = job.importedCount + job.duplicatesSkipped + job.failedCount
                    val total = job.totalEntriesDiscovered.coerceAtLeast(processed)
                    val progressFraction = if (total > 0) (processed.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

                    Surface(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                        color = palette.cardColor,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("takeout_report_summary_card")
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(16.dp)
                        ) {
                            val headerText = when {
                                running && job.totalArchives > 0 && job.currentArchiveIndex > 0 ->
                                    "${job.phase} • Archive ${job.currentArchiveIndex}/${job.totalArchives}"
                                running -> "${job.phase}…"
                                job.status == TakeoutJobStatus.COMPLETED -> "Import Complete"
                                else -> "Import Report • ${job.status}"
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = headerText,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (!running) {
                                    TextButton(
                                        onClick = onResetReport,
                                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                    ) {
                                        Text("Clear", color = palette.mutedText)
                                    }
                                }
                            }

                            if (total > 0) {
                                LinearProgressIndicator(
                                    progress = { progressFraction },
                                    color = palette.accent,
                                    trackColor = palette.surfaceMuted,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                )
                            }

                            if (!job.currentItemName.isNullOrBlank() && running) {
                                Text(
                                    text = job.currentItemName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            if (!job.lastError.isNullOrBlank() && !running) {
                                Text(
                                    text = job.lastError,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.errorTint
                                )
                            }

                            if (job.status == TakeoutJobStatus.COMPLETED) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TakeoutStatBox("Photos", job.photosImported.toString(), palette.accent, Modifier.weight(1f))
                                    TakeoutStatBox("Videos", job.videosImported.toString(), palette.accent, Modifier.weight(1f))
                                    TakeoutStatBox("Albums", job.albumsCreated.toString(), palette.text, Modifier.weight(1f))
                                }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TakeoutStatBox("Metadata", job.sidecarsMatched.toString(), palette.text, Modifier.weight(1f))
                                    TakeoutStatBox("Duplicates", job.duplicatesSkipped.toString(), palette.mutedText, Modifier.weight(1f))
                                    TakeoutStatBox("Failed", job.failedCount.toString(), if (job.failedCount > 0) palette.errorTint else palette.mutedText, Modifier.weight(1f))
                                }
                            } else {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    TakeoutStatBox("Imported", job.importedCount.toString(), palette.accent, Modifier.weight(1f))
                                    TakeoutStatBox("Duplicates", job.duplicatesSkipped.toString(), palette.mutedText, Modifier.weight(1f))
                                    TakeoutStatBox("Metadata", job.sidecarsMatched.toString(), palette.text, Modifier.weight(1f))
                                    TakeoutStatBox("Failed", job.failedCount.toString(), if (job.failedCount > 0) palette.errorTint else palette.mutedText, Modifier.weight(1f))
                                }
                            }

                            Text(
                                text = "Imported size: ${formatTakeoutBytes(job.bytesImported)} • Processed $processed / $total",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )

                            val failedEntries = remember(entries) {
                                entries.filter { it.status == TakeoutEntryStatus.FAILED }
                            }
                            if (!running && failedEntries.isNotEmpty()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.surfaceMuted)
                                        .clickable { showErrorLog = !showErrorLog }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("takeout_error_log_toggle")
                                ) {
                                    Text(
                                        text = "Errors & Skipped Log (${failedEntries.size})",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = palette.errorTint
                                    )
                                    Icon(
                                        imageVector = if (showErrorLog) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (showErrorLog) "Collapse error log" else "Expand error log",
                                        tint = palette.errorTint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                androidx.compose.animation.AnimatedVisibility(visible = showErrorLog) {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp)
                                    ) {
                                        failedEntries.take(25).forEach { err ->
                                            Text(
                                                text = "• ${err.displayName}: ${err.errorMessage ?: "Skipped"}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.errorTint
                                            )
                                        }
                                        if (failedEntries.size > 25) {
                                            Text(
                                                text = "…and ${failedEntries.size - 25} more (filter by Failed below)",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = palette.mutedText
                                            )
                                        }
                                    }
                                }
                            }

                            if (!running && job.status == TakeoutJobStatus.COMPLETED) {
                                Surface(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                                    color = palette.accent,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                        .clickable(onClick = onViewLibrary)
                                        .testTag("takeout_view_library_button")
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.PhotoLibrary,
                                            contentDescription = null,
                                            tint = palette.onAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "View Library",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = palette.onAccent
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Filter row for entry report
            if (entries.isNotEmpty()) {
                item(key = "report_filters") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        ReportFilter.entries.forEach { filter ->
                            val selected = filter == reportFilter
                            Surface(
                                shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                                color = if (selected) palette.accent else palette.cardColor,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                border = BorderStroke(1.dp, if (selected) palette.accent else borderColor),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp, minWidth = 64.dp)
                                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                    .clickable { reportFilter = filter }
                                    .testTag("takeout_filter_${filter.name.lowercase(Locale.ROOT)}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = filter.label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (selected) palette.onAccent else palette.text,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                items(
                    items = filteredEntries,
                    key = { it.entryKey },
                    contentType = { "takeout_entry" }
                ) { entry ->
                    TakeoutReportEntryRow(entry = entry, borderColor = borderColor)
                }
            }

            item(key = "bottom_spacer") {
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun TakeoutStatBox(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceMuted)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.mutedText,
            maxLines = 1
        )
    }
}

@Composable
private fun TakeoutReportEntryRow(
    entry: TakeoutImportEntryEntity,
    borderColor: Color
) {
    val palette = LocalVaultColors.current
    val (icon, tint, label) = when (entry.status) {
        TakeoutEntryStatus.IMPORTED -> Triple(Icons.Outlined.CheckCircle, palette.accent, "Imported")
        TakeoutEntryStatus.SKIPPED_DUPLICATE -> Triple(Icons.Outlined.ContentCopy, palette.mutedText, "Duplicate")
        else -> Triple(Icons.Outlined.ErrorOutline, palette.errorTint, "Failed")
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = palette.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = buildString {
                    append(label)
                    if (!entry.albumName.isNullOrBlank()) append(" • Album: ${entry.albumName}")
                    if (entry.sidecarMatched) append(" • Metadata")
                    if (!entry.errorMessage.isNullOrBlank()) append(" • ${entry.errorMessage}")
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (entry.status == TakeoutEntryStatus.FAILED) palette.errorTint else palette.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun formatTakeoutBytes(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = 1024.0
    val mb = kb * 1024.0
    val gb = mb * 1024.0
    return when {
        bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
        bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
        bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
        else -> "$bytes B"
    }
}
