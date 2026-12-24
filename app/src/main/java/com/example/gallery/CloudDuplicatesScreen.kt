package com.example.gallery

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.backup.CloudDuplicateDeleteSummary
import com.example.backup.CloudDuplicateEntry
import com.example.backup.CloudDuplicateGroup
import com.example.backup.CloudDuplicateMatchKind
import com.example.backup.CloudDuplicateMediaFilter
import com.example.backup.CloudDuplicateScanPhase
import com.example.backup.CloudDuplicateScanState
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.TeleVaultTheme
import java.io.File
import java.util.Date

@Composable
fun CloudDuplicatesScreen(
    scanState: CloudDuplicateScanState,
    cloudFiles: List<CloudFileEntity>,
    onBack: () -> Unit,
    onStartScan: () -> Unit,
    onPauseScan: () -> Unit,
    onResumeScan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectExactExtras: () -> Unit,
    onClearSelection: () -> Unit,
    onConfirmDelete: () -> Unit,
    onDismissDeleteSummary: () -> Unit,
    onOpenCloudFile: (String) -> Unit,
    onRequestCloudThumb: (CloudFileEntity) -> Unit = {}
) {
    val palette = LocalVaultColors.current
    val cloudById = remember(cloudFiles) { cloudFiles.associateBy { it.internalId } }

    var activeTab by remember { mutableStateOf(CloudDuplicateMatchKind.EXACT) }
    var mediaFilter by remember { mutableStateOf(CloudDuplicateMediaFilter.ALL) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var compareGroup by remember { mutableStateOf<CloudDuplicateGroup?>(null) }

    val baseGroups = if (activeTab == CloudDuplicateMatchKind.EXACT) {
        scanState.exactGroups
    } else {
        scanState.similarGroups
    }

    val filteredGroups = remember(baseGroups, mediaFilter) {
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) baseGroups
        else baseGroups.filter { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    val exactCount = remember(scanState.exactGroups, mediaFilter) {
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) scanState.exactGroups.size
        else scanState.exactGroups.count { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    val similarCount = remember(scanState.similarGroups, mediaFilter) {
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) scanState.similarGroups.size
        else scanState.similarGroups.count { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        NeuHeader(
            title = "Cloud Duplicates",
            isSubScreen = true,
            onMenuOrBackClick = onBack,
            modifier = Modifier.testTag("cloud_duplicates_header")
        )

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            LazyColumn(
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = if (scanState.selectedCount > 0) 112.dp else 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.TopCenter)
                    .testTag("cloud_duplicates_list")
            ) {
                // Scope + Scan Controls Card
                item(key = "controls_card") {
                    CloudDuplicateControlsCard(
                        scanState = scanState,
                        onStartScan = onStartScan,
                        onPauseScan = onPauseScan,
                        onResumeScan = onResumeScan,
                        onCancelScan = onCancelScan,
                        onToggleWifiOnly = onToggleWifiOnly
                    )
                }

                // Exact / Similar strictly separated tabs
                item(key = "match_tabs") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("duplicate_match_tabs"),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        NeuChip(
                            label = "Exact ($exactCount)",
                            selected = activeTab == CloudDuplicateMatchKind.EXACT,
                            onClick = { activeTab = CloudDuplicateMatchKind.EXACT },
                            leadingIcon = Icons.Rounded.CloudDone,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tab_exact_duplicates")
                        )
                        NeuChip(
                            label = "Similar ($similarCount)",
                            selected = activeTab == CloudDuplicateMatchKind.SIMILAR,
                            onClick = { activeTab = CloudDuplicateMatchKind.SIMILAR },
                            leadingIcon = Icons.Rounded.CompareArrows,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("tab_similar_duplicates")
                        )
                    }
                }

                // Media type filter chips
                item(key = "media_filters") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .testTag("duplicate_media_filters"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CloudDuplicateMediaFilter.entries.forEach { filter ->
                            NeuChip(
                                label = filter.label,
                                selected = mediaFilter == filter,
                                onClick = { mediaFilter = filter },
                                leadingIcon = mediaFilterIcon(filter),
                                modifier = Modifier.testTag("filter_${filter.name.lowercase()}")
                            )
                        }
                    }
                }

                // Summary & Explicit Exact-Only Select Action (NEVER pre-selects Similar)
                if (activeTab == CloudDuplicateMatchKind.EXACT && filteredGroups.isNotEmpty()) {
                    item(key = "exact_action_bar") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Free up ${HashUtils.formatBytes(filteredGroups.sumOf { it.reclaimableBytes })}",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                            NeuPillButton(
                                onClick = onSelectExactExtras,
                                cornerRadius = 16.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("select_exact_extras_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.SelectAll,
                                    contentDescription = "Select extras and keep best",
                                    modifier = Modifier.size(16.dp),
                                    tint = palette.accent
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Select extras, keep best",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.accent
                                )
                            }
                        }
                    }
                } else if (activeTab == CloudDuplicateMatchKind.SIMILAR && filteredGroups.isNotEmpty()) {
                    item(key = "similar_safety_note") {
                        NeuCard(
                            pressed = true,
                            cornerRadius = 16.dp,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "Similar files are never auto-selected. Open and compare each copy before choosing what to remove.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                    }
                }

                // Error notice if present
                if (!scanState.errorMessage.isNullOrBlank()) {
                    item(key = "error_notice") {
                        NeuCard(
                            cornerRadius = 16.dp,
                            fillColor = palette.errorTint.copy(alpha = 0.08f),
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.testTag("duplicate_error_banner")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = "Error",
                                    tint = palette.errorTint,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = scanState.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.errorTint,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }

                // Empty state
                if (filteredGroups.isEmpty() && scanState.phase != CloudDuplicateScanPhase.SCANNING) {
                    item(key = "empty_state") {
                        NeuCard(
                            cornerRadius = 22.dp,
                            contentPadding = PaddingValues(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                NeuIconWell(size = 56.dp, cornerRadius = 18.dp) {
                                    Icon(
                                        imageVector = if (scanState.phase == CloudDuplicateScanPhase.COMPLETED) {
                                            Icons.Rounded.CheckCircle
                                        } else {
                                            Icons.Rounded.CloudDone
                                        },
                                        contentDescription = "Cloud duplicate status",
                                        tint = palette.accent,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Text(
                                    text = when {
                                        scanState.phase == CloudDuplicateScanPhase.IDLE ->
                                            "Ready to scan backed-up cloud files"
                                        scanState.phase == CloudDuplicateScanPhase.WAITING_FOR_WIFI ->
                                            "Waiting for Wi-Fi connection"
                                        activeTab == CloudDuplicateMatchKind.EXACT ->
                                            "No exact cloud duplicates found"
                                        else ->
                                            "No similar cloud files found"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = palette.textPrimary,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Only files already backed up to your Telegram channel are scanned. Device-only files are never touched.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }
                }

                // Duplicate Group Cards
                items(
                    items = filteredGroups,
                    key = { it.groupId }
                ) { group ->
                    CloudDuplicateGroupCard(
                        group = group,
                        selectedIds = scanState.selectedIds,
                        cloudById = cloudById,
                        onToggleSelect = onToggleSelect,
                        onCompare = { compareGroup = group },
                        onOpenFile = onOpenCloudFile,
                        onRequestCloudThumb = onRequestCloudThumb
                    )
                }
            }

            // Bottom Selection Action Bar
            androidx.compose.animation.AnimatedVisibility(
                visible = scanState.selectedCount > 0,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                NeuCard(
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .testTag("duplicate_selection_bar")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${scanState.selectedCount} selected",
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = HashUtils.formatBytes(scanState.selectedBytes),
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            NeuPillButton(
                                onClick = onClearSelection,
                                enabled = !scanState.isDeleting,
                                cornerRadius = 16.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("clear_duplicate_selection_button")
                            ) {
                                Text(
                                    text = "Clear",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary
                                )
                            }
                            NeuPillButton(
                                onClick = { showDeleteConfirm = true },
                                enabled = !scanState.isDeleting,
                                isAccent = true,
                                cornerRadius = 16.dp,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("delete_cloud_duplicates_button")
                            ) {
                                if (scanState.isDeleting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = palette.accent
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteForever,
                                        contentDescription = "Delete selected cloud duplicates",
                                        modifier = Modifier.size(18.dp),
                                        tint = palette.errorTint
                                    )
                                }
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Delete",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.errorTint,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Confirm Permanent Cloud Deletion Dialog
    if (showDeleteConfirm && scanState.selectedCount > 0) {
        NeuDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Delete from Telegram cloud?",
            modifier = Modifier.testTag("confirm_delete_cloud_duplicates_dialog")
        ) {
            Text(
                text = "You selected ${scanState.selectedCount} cloud file(s) totaling ${HashUtils.formatBytes(scanState.selectedBytes)}.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = "• Only Telegram-confirmed deletions are removed from TeleVault.\n" +
                    "• At least one copy is always kept in every group.\n" +
                    "• Telegram messages shared by any kept file are never deleted.\n" +
                    "• Device-only files are untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                NeuPillButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("cancel_delete_cloud_dialog_button")
                ) {
                    Text("Cancel", color = palette.textSecondary)
                }
                NeuPillButton(
                    onClick = {
                        showDeleteConfirm = false
                        onConfirmDelete()
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .testTag("confirm_delete_cloud_dialog_button")
                ) {
                    Text(
                        text = "Delete (${scanState.selectedCount})",
                        color = palette.errorTint,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }

    // Compare Group Dialog (supports Photos, Videos, Audio, Documents)
    compareGroup?.let { group ->
        CloudDuplicateCompareDialog(
            group = group,
            selectedIds = scanState.selectedIds,
            cloudById = cloudById,
            onDismiss = { compareGroup = null },
            onToggleSelect = onToggleSelect,
            onOpenFile = { id ->
                compareGroup = null
                onOpenCloudFile(id)
            }
        )
    }

    // Delete Result Summary Dialog
    scanState.lastDeleteSummary?.let { summary ->
        CloudDeleteSummaryDialog(
            summary = summary,
            onDismiss = onDismissDeleteSummary
        )
    }
}

@Composable
private fun CloudDuplicateControlsCard(
    scanState: CloudDuplicateScanState,
    onStartScan: () -> Unit,
    onPauseScan: () -> Unit,
    onResumeScan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit
) {
    val palette = LocalVaultColors.current
    val progress = if (scanState.totalCount > 0) {
        (scanState.scannedCount.toFloat() / scanState.totalCount.toFloat()).coerceIn(0f, 1f)
    } else 0f

    NeuCard(
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cloud_duplicate_controls_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cloud-only scan",
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.textPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Checks backed-up photos, videos, audio & documents. Rescans only new or changed files.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary
                    )
                }
                Spacer(Modifier.width(8.dp))
                NeuIconWell(size = 42.dp, cornerRadius = 14.dp) {
                    Icon(
                        imageVector = Icons.Rounded.CloudDone,
                        contentDescription = "Backed-up cloud scope",
                        tint = palette.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // Progress bar & telemetry while active/paused/completed
            if (scanState.phase == CloudDuplicateScanPhase.SCANNING ||
                scanState.phase == CloudDuplicateScanPhase.PAUSED ||
                scanState.phase == CloudDuplicateScanPhase.WAITING_FOR_WIFI ||
                scanState.totalCount > 0
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = scanState.stageLabel.ifBlank { scanState.phase.name.lowercase().replaceFirstChar { it.uppercase() } },
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (scanState.totalCount > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${scanState.scannedCount}/${scanState.totalCount}",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.textSecondary
                            )
                        }
                    }
                    NeuProgressBar(
                        progress = if (scanState.phase == CloudDuplicateScanPhase.COMPLETED) 1f else progress,
                        height = 8.dp,
                        indicatorColor = when (scanState.phase) {
                            CloudDuplicateScanPhase.PAUSED,
                            CloudDuplicateScanPhase.WAITING_FOR_WIFI -> palette.docsColor
                            CloudDuplicateScanPhase.ERROR -> palette.errorTint
                            else -> palette.accent
                        }
                    )
                    if (scanState.currentFileName.isNotBlank() && scanState.phase == CloudDuplicateScanPhase.SCANNING) {
                        Text(
                            text = scanState.currentFileName,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (scanState.skippedCachedCount > 0 || scanState.downloadedForHashCount > 0 || scanState.failedFingerprintCount > 0) {
                        Text(
                            text = buildString {
                                append("Cached: ${scanState.skippedCachedCount}")
                                if (scanState.downloadedForHashCount > 0) append(" • Hashed: ${scanState.downloadedForHashCount}")
                                if (scanState.failedFingerprintCount > 0) append(" • Skipped/failed: ${scanState.failedFingerprintCount}")
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }

            // Wi-Fi only row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Wifi,
                        contentDescription = "Wi-Fi only scan toggle",
                        tint = if (scanState.wifiOnly) palette.accent else palette.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Wi-Fi only (default)",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.textPrimary
                    )
                }
                NeuSwitch(
                    checked = scanState.wifiOnly,
                    onCheckedChange = onToggleWifiOnly,
                    contentDescription = "Scan on Wi-Fi only",
                    modifier = Modifier.testTag("wifi_only_scan_switch")
                )
            }

            // Action Buttons: Scan/Rescan, Pause, Resume, Cancel
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (scanState.phase) {
                    CloudDuplicateScanPhase.SCANNING -> {
                        NeuPillButton(
                            onClick = onPauseScan,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("pause_scan_button")
                        ) {
                            Icon(Icons.Rounded.Pause, contentDescription = "Pause scan", modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Pause")
                        }
                        NeuPillButton(
                            onClick = onCancelScan,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_scan_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel scan", modifier = Modifier.size(18.dp), tint = palette.errorTint)
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel", color = palette.errorTint)
                        }
                    }

                    CloudDuplicateScanPhase.PAUSED -> {
                        NeuPillButton(
                            onClick = onResumeScan,
                            isAccent = true,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("resume_scan_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Resume scan", modifier = Modifier.size(18.dp), tint = palette.accent)
                            Spacer(Modifier.width(6.dp))
                            Text("Resume", color = palette.accent, fontWeight = FontWeight.SemiBold)
                        }
                        NeuPillButton(
                            onClick = onCancelScan,
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_scan_button")
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = "Cancel scan", modifier = Modifier.size(18.dp), tint = palette.errorTint)
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel", color = palette.errorTint)
                        }
                    }

                    else -> {
                        NeuPillButton(
                            onClick = onStartScan,
                            isAccent = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("start_cloud_scan_button")
                        ) {
                            Icon(
                                imageVector = if (scanState.phase == CloudDuplicateScanPhase.COMPLETED) {
                                    Icons.Rounded.Refresh
                                } else {
                                    Icons.Rounded.PlayArrow
                                },
                                contentDescription = "Start cloud duplicate scan",
                                modifier = Modifier.size(18.dp),
                                tint = palette.accent
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = when (scanState.phase) {
                                    CloudDuplicateScanPhase.COMPLETED -> "Rescan changed files"
                                    CloudDuplicateScanPhase.WAITING_FOR_WIFI -> "Check Wi-Fi & retry"
                                    else -> "Scan cloud duplicates"
                                },
                                color = palette.accent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudDuplicateGroupCard(
    group: CloudDuplicateGroup,
    selectedIds: Set<String>,
    cloudById: Map<String, CloudFileEntity>,
    onToggleSelect: (String) -> Unit,
    onCompare: () -> Unit,
    onOpenFile: (String) -> Unit,
    onRequestCloudThumb: (CloudFileEntity) -> Unit
) {
    val palette = LocalVaultColors.current
    val bestId = group.items.firstOrNull()?.internalId

    NeuCard(
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("duplicate_group_${group.groupId}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (group.matchKind == CloudDuplicateMatchKind.EXACT) {
                                palette.accent.copy(alpha = 0.14f)
                            } else {
                                palette.docsColor.copy(alpha = 0.18f)
                            }
                        ) {
                            Text(
                                text = if (group.matchKind == CloudDuplicateMatchKind.EXACT) {
                                    "Exact 100%"
                                } else {
                                    "${group.similarityPercent}% similar"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (group.matchKind == CloudDuplicateMatchKind.EXACT) palette.accent else palette.docsColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            text = group.mediaFilter.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "${group.reason} • Free ${HashUtils.formatBytes(group.reclaimableBytes)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                NeuPillButton(
                    onClick = onCompare,
                    cornerRadius = 14.dp,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("compare_group_${group.groupId}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CompareArrows,
                        contentDescription = "Compare files in group",
                        modifier = Modifier.size(16.dp),
                        tint = palette.accent
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "Compare",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent
                    )
                }
            }

            group.items.forEach { entry ->
                val cloudEntity = cloudById[entry.internalId]
                LaunchedEffect(cloudEntity?.internalId, cloudEntity?.thumbnailLocalPath) {
                    if (cloudEntity != null && cloudEntity.thumbnailLocalPath.isNullOrBlank() &&
                        (cloudEntity.isImage || cloudEntity.isVideo)
                    ) {
                        onRequestCloudThumb(cloudEntity)
                    }
                }
                CloudDuplicateItemRow(
                    entry = entry,
                    isBest = entry.internalId == bestId,
                    isSelected = entry.internalId in selectedIds,
                    onToggleSelect = { onToggleSelect(entry.internalId) },
                    onOpen = { onOpenFile(entry.internalId) }
                )
            }
        }
    }
}

@Composable
private fun CloudDuplicateItemRow(
    entry: CloudDuplicateEntry,
    isBest: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onOpen: () -> Unit
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    val formattedDate = remember(entry.uploadTimestamp) {
        DateFormat.getMediumDateFormat(context).format(Date(entry.uploadTimestamp))
    }
    val thumbFile = remember(entry.thumbnailLocalPath) {
        entry.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isSelected) palette.accent.copy(alpha = 0.08f) else Color.Transparent
            )
            .border(
                width = if (isSelected) 1.dp else 0.5.dp,
                color = if (isSelected) palette.accent.copy(alpha = 0.5f) else palette.textSecondary.copy(alpha = 0.14f),
                shape = RoundedCornerShape(14.dp)
            )
            .minimumInteractiveComponentSize()
            .clickable { onToggleSelect() }
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("duplicate_item_${entry.internalId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Preview thumbnail or type icon
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surfaceMuted),
            contentAlignment = Alignment.Center
        ) {
            if (thumbFile != null && (entry.mediaFilter == CloudDuplicateMediaFilter.PHOTOS || entry.mediaFilter == CloudDuplicateMediaFilter.VIDEOS)) {
                AsyncImage(
                    model = thumbFile,
                    contentDescription = "Preview of ${entry.displayName}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = mediaFilterIcon(entry.mediaFilter),
                    contentDescription = entry.mediaFilter.label,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isBest) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "Best",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }
                if (entry.isSplitArchive) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.textSecondary.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "${entry.splitPartCount} parts",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }
            Text(
                text = buildString {
                    append(HashUtils.formatBytes(entry.sizeBytes))
                    append(" • ")
                    append(formattedDate)
                    if (entry.resolutionLabel.isNotBlank()) {
                        append(" • ")
                        append(entry.resolutionLabel)
                    } else if (entry.durationSeconds > 0) {
                        append(" • ")
                        append("${entry.durationSeconds}s")
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        IconButton(
            onClick = onOpen,
            modifier = Modifier.testTag("open_duplicate_${entry.internalId}")
        ) {
            Icon(
                imageVector = Icons.Rounded.OpenInNew,
                contentDescription = "Open ${entry.displayName}",
                tint = palette.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }

        // Selection circle (48dp touch target inherited from clickable row)
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (isSelected) palette.accent else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (isSelected) palette.accent else palette.textSecondary.copy(alpha = 0.45f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun CloudDuplicateCompareDialog(
    group: CloudDuplicateGroup,
    selectedIds: Set<String>,
    cloudById: Map<String, CloudFileEntity>,
    onDismiss: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onOpenFile: (String) -> Unit
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current

    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Compare ${group.mediaFilter.label}",
        modifier = Modifier.testTag("compare_cloud_duplicates_dialog")
    ) {
        Text(
            text = "${group.reason} (${group.similarityPercent}%)",
            style = MaterialTheme.typography.bodySmall,
            color = palette.textSecondary
        )
        Spacer(Modifier.height(10.dp))
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(group.items, key = { it.internalId }) { entry ->
                val isSelected = entry.internalId in selectedIds
                val thumb = entry.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                val dateLabel = DateFormat.getMediumDateFormat(context).format(Date(entry.uploadTimestamp))
                val entity = cloudById[entry.internalId]

                NeuCard(
                    pressed = isSelected,
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.surfaceMuted),
                            contentAlignment = Alignment.Center
                        ) {
                            if (thumb != null && (entry.mediaFilter == CloudDuplicateMediaFilter.PHOTOS || entry.mediaFilter == CloudDuplicateMediaFilter.VIDEOS)) {
                                AsyncImage(
                                    model = thumb,
                                    contentDescription = entry.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = mediaFilterIcon(entry.mediaFilter),
                                    contentDescription = entry.mediaFilter.label,
                                    tint = palette.accent,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = entry.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${HashUtils.formatBytes(entry.sizeBytes)} • $dateLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textSecondary
                            )
                            if (entry.resolutionLabel.isNotBlank() || entry.durationSeconds > 0 || entity?.mimeType?.isNotBlank() == true) {
                                Text(
                                    text = buildString {
                                        if (entry.resolutionLabel.isNotBlank()) append(entry.resolutionLabel)
                                        if (entry.durationSeconds > 0) {
                                            if (isNotEmpty()) append(" • ")
                                            append("${entry.durationSeconds}s")
                                        }
                                        if (entry.isSplitArchive) {
                                            if (isNotEmpty()) append(" • ")
                                            append("${entry.splitPartCount} parts")
                                        }
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NeuPillButton(
                            onClick = { onOpenFile(entry.internalId) },
                            cornerRadius = 14.dp,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Rounded.OpenInNew, contentDescription = "Open file", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Open")
                        }
                        NeuPillButton(
                            onClick = { onToggleSelect(entry.internalId) },
                            isSelected = isSelected,
                            cornerRadius = 14.dp,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(
                                text = if (isSelected) "Selected" else "Select",
                                color = if (isSelected) palette.errorTint else palette.accent,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        NeuPillButton(
            onClick = onDismiss,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
        ) {
            Text("Done")
        }
    }
}

@Composable
private fun CloudDeleteSummaryDialog(
    summary: CloudDuplicateDeleteSummary,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    NeuDialog(
        onDismissRequest = onDismiss,
        title = if (summary.failedItems.isEmpty()) "Deletion complete" else "Deletion report",
        modifier = Modifier.testTag("delete_summary_dialog")
    ) {
        Text(
            text = buildString {
                append("Deleted ${summary.deletedIds.size} file(s) (${HashUtils.formatBytes(summary.freedBytes)}) after Telegram confirmed removal.")
                if (summary.failedItems.isNotEmpty()) {
                    append("\n\nFailed: ${summary.failedItems.size} file(s) stayed in TeleVault because Telegram did not confirm deletion.")
                    summary.failedItems.values.distinct().take(3).forEach { reason ->
                        append("\n• $reason")
                    }
                }
                if (summary.skippedSharedMessageIds.isNotEmpty()) {
                    append("\n\nProtected: ${summary.skippedSharedMessageIds.size} entry(ies) share a Telegram message with a kept file and were not deleted.")
                }
                if (summary.protectedLastCopyIds.isNotEmpty()) {
                    append("\n\nKept: ${summary.protectedLastCopyIds.size} last-remaining copy(ies) were protected.")
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.textPrimary
        )
        Spacer(Modifier.height(16.dp))
        NeuPillButton(
            onClick = onDismiss,
            isAccent = true,
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("dismiss_delete_summary_button")
        ) {
            Text("OK", color = palette.accent, fontWeight = FontWeight.SemiBold)
        }
    }
}

private fun mediaFilterIcon(filter: CloudDuplicateMediaFilter): ImageVector = when (filter) {
    CloudDuplicateMediaFilter.ALL -> Icons.Rounded.CloudDone
    CloudDuplicateMediaFilter.PHOTOS -> Icons.Rounded.Image
    CloudDuplicateMediaFilter.VIDEOS -> Icons.Rounded.Videocam
    CloudDuplicateMediaFilter.AUDIO -> Icons.Rounded.Audiotrack
    CloudDuplicateMediaFilter.DOCUMENTS -> Icons.Rounded.Description
}
