package com.example.gallery

import android.text.format.DateFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Audiotrack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CompareArrows
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.backup.CloudDuplicateDeleteSummary
import com.example.backup.CloudDuplicateEntry
import com.example.backup.CloudDuplicateGroup
import com.example.backup.CloudDuplicateMediaFilter
import com.example.backup.CloudDuplicateScanPhase
import com.example.backup.CloudDuplicateScanStage
import com.example.backup.CloudDuplicateScanState
import com.example.backup.DuplicateConfidenceTier
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.ui.selection.DragSelectBoundsRegistry
import com.example.ui.selection.dragSelectForGroupedList
import com.example.ui.selection.registerDragSelectBounds
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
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
    onRequestCloudThumb: (CloudFileEntity) -> Unit = {},
    onStartExactVerification: () -> Unit = onStartScan,
    onKeepCopy: (groupId: String, internalId: String) -> Unit = { _, _ -> },
    onSelectGroupExtras: (groupId: String) -> Unit = {},
    onDeselectGroup: (groupId: String) -> Unit = {}
) {
    val palette = LocalVaultColors.current
    val cloudById = remember(cloudFiles) { cloudFiles.associateBy { it.internalId } }

    var activeTier by remember { mutableStateOf(DuplicateConfidenceTier.CONFIRMED_EXACT) }
    var mediaFilter by remember { mutableStateOf(CloudDuplicateMediaFilter.ALL) }
    var mediaMenuExpanded by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var compareGroup by remember { mutableStateOf<CloudDuplicateGroup?>(null) }
    val expandedGroupIds = remember { mutableStateMapOf<String, Boolean>() }

    val baseGroups = when (activeTier) {
        DuplicateConfidenceTier.CONFIRMED_EXACT -> scanState.exactGroups
        DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL -> scanState.highConfidenceVisualGroups
        DuplicateConfidenceTier.POSSIBLE_SIMILAR -> scanState.possibleSimilarGroups
    }

    val filteredGroups = remember(baseGroups, mediaFilter) {
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) baseGroups
        else baseGroups.filter { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    val exactCount = remember(scanState.exactGroups, mediaFilter) {
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) scanState.exactGroups.size
        else scanState.exactGroups.count { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    val highConfCount = remember(scanState.similarGroups, mediaFilter) {
        val list = scanState.highConfidenceVisualGroups
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) list.size
        else list.count { g -> g.items.any { it.mediaFilter == mediaFilter } }
    }

    val possibleCount = remember(scanState.similarGroups, mediaFilter) {
        val list = scanState.possibleSimilarGroups
        if (mediaFilter == CloudDuplicateMediaFilter.ALL) list.size
        else list.count { g -> g.items.any { it.mediaFilter == mediaFilter } }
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
            val dupListState = rememberLazyListState()
            val dupBounds = remember { DragSelectBoundsRegistry() }
            LazyColumn(
                state = dupListState,
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = if (scanState.selectedCount > 0) 116.dp else 28.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .align(Alignment.TopCenter)
                    .dragSelectForGroupedList(
                        listState = dupListState,
                        boundsRegistry = dupBounds,
                        orderedSelectableKeysProvider = {
                            filteredGroups.flatMap { g ->
                                if (expandedGroupIds[g.groupId] ?: true) {
                                    g.items.map { it.internalId }
                                } else {
                                    emptyList()
                                }
                            }
                        },
                        selectedKeysProvider = { scanState.selectedIds },
                        onToggleKey = onToggleSelect,
                        resetKey = "${activeTier.name}_${mediaFilter.name}_${filteredGroups.size}",
                        bottomInsetDp = if (scanState.selectedCount > 0) 116.dp else 28.dp
                    )
                    .testTag("cloud_duplicates_list")
            ) {
                // Scan status, progress, Wi-Fi checkbox & primary button card
                item(key = "controls_card") {
                    CloudDuplicateControlsCard(
                        scanState = scanState,
                        onStartScan = onStartScan,
                        onStartExactVerification = onStartExactVerification,
                        onPauseScan = onPauseScan,
                        onResumeScan = onResumeScan,
                        onCancelScan = onCancelScan,
                        onToggleWifiOnly = onToggleWifiOnly
                    )
                }

                // Shared Channel or Permission Warning
                if (!scanState.canDeleteInChannel || !scanState.sharedChannelWarning.isNullOrBlank()) {
                    item(key = "channel_safety_warning") {
                        NeuCard(
                            cornerRadius = 16.dp,
                            fillColor = palette.docsColor.copy(alpha = 0.09f),
                            contentPadding = PaddingValues(12.dp),
                            modifier = Modifier.testTag("channel_safety_warning_banner")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = "Channel safety warning",
                                    tint = palette.docsColor,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = if (!scanState.canDeleteInChannel) {
                                        "Your Telegram account lacks message-deletion permission in this channel. Scanning works, but cloud deletion is disabled."
                                    } else {
                                        scanState.sharedChannelWarning.orEmpty()
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary
                                )
                            }
                        }
                    }
                }

                // 3-way Segmented Control: Exact | High-Conf. | Similar
                item(key = "match_tabs") {
                    DuplicateTierSegmentedControl(
                        activeTier = activeTier,
                        exactCount = exactCount,
                        highConfCount = highConfCount,
                        possibleCount = possibleCount,
                        onSelectTier = { activeTier = it }
                    )
                }

                // Media Filter Dropdown Pill ("All files ⌄")
                item(key = "media_filters") {
                    DuplicateMediaFilterDropdown(
                        selectedFilter = mediaFilter,
                        expanded = mediaMenuExpanded,
                        onToggleExpanded = { mediaMenuExpanded = !mediaMenuExpanded },
                        onDismiss = { mediaMenuExpanded = false },
                        onSelectFilter = {
                            mediaFilter = it
                            mediaMenuExpanded = false
                        }
                    )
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

                // Main Content: spacious empty card OR tier action bar + group cards
                if (filteredGroups.isEmpty() && scanState.phase != CloudDuplicateScanPhase.SCANNING) {
                    item(key = "empty_state") {
                        NeuCard(
                            cornerRadius = 24.dp,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 48.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 380.dp)
                                .testTag("cloud_duplicates_empty_card")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 284.dp)
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(64.dp)
                                            .clip(CircleShape)
                                            .background(palette.accent)
                                    ) {
                                        Icon(
                                            imageVector = when (scanState.phase) {
                                                CloudDuplicateScanPhase.WAITING_FOR_WIFI -> Icons.Rounded.Wifi
                                                CloudDuplicateScanPhase.IDLE -> Icons.Rounded.CloudDone
                                                else -> Icons.Rounded.Check
                                            },
                                            contentDescription = "Cloud duplicate status",
                                            tint = palette.onAccent,
                                            modifier = Modifier.size(32.dp)
                                        )
                                    }
                                    Text(
                                        text = when {
                                            scanState.phase == CloudDuplicateScanPhase.IDLE ->
                                                "Ready to scan backed-up cloud files"
                                            scanState.phase == CloudDuplicateScanPhase.WAITING_FOR_WIFI ->
                                                "Waiting for Wi-Fi connection"
                                            activeTier == DuplicateConfidenceTier.CONFIRMED_EXACT ->
                                                "No confirmed exact duplicates found"
                                            activeTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL ->
                                                "No high-confidence visual duplicates found"
                                            else ->
                                                "No possible similar files found"
                                        },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        color = palette.textPrimary,
                                        textAlign = TextAlign.Center
                                    )
                                    if (activeTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL) {
                                        Text(
                                            text = "High-confidence visual matches are never auto-selected.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                    } else if (activeTier == DuplicateConfidenceTier.POSSIBLE_SIMILAR) {
                                        Text(
                                            text = "Similar files are never auto-selected.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textSecondary,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (activeTier == DuplicateConfidenceTier.CONFIRMED_EXACT && filteredGroups.isNotEmpty()) {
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
                    } else if (activeTier != DuplicateConfidenceTier.CONFIRMED_EXACT) {
                        item(key = "similar_safety_note") {
                            NeuCard(
                                pressed = true,
                                cornerRadius = 16.dp,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = if (activeTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL) {
                                        "High-confidence visual matches are never auto-selected. Review thumbnails and dimensions before choosing."
                                    } else {
                                        "Similar files are never auto-selected. Open and compare each copy before choosing what to remove."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textSecondary
                                )
                            }
                        }
                    }

                    // Expandable Duplicate Group Cards
                    items(
                        items = filteredGroups,
                        key = { it.groupId }
                    ) { group ->
                        val expanded = expandedGroupIds[group.groupId] ?: true
                        CloudDuplicateGroupCard(
                            group = group,
                            expanded = expanded,
                            onToggleExpanded = { expandedGroupIds[group.groupId] = !expanded },
                            selectedIds = scanState.selectedIds,
                            keptOverrideId = scanState.keptOverridesByGroupId[group.groupId],
                            cloudById = cloudById,
                            onToggleSelect = onToggleSelect,
                            onKeepCopy = { id -> onKeepCopy(group.groupId, id) },
                            onSelectGroupExtras = { onSelectGroupExtras(group.groupId) },
                            onDeselectGroup = { onDeselectGroup(group.groupId) },
                            onCompare = { compareGroup = group },
                            onOpenFile = onOpenCloudFile,
                            onRequestCloudThumb = onRequestCloudThumb,
                            boundsRegistry = dupBounds
                        )
                    }
                }

                // Detailed telemetry dashboard placed below main content card
                if (scanState.totalCloudFiles > 0 || scanState.exactGroups.isNotEmpty() || scanState.similarGroups.isNotEmpty()) {
                    item(key = "summary_dashboard") {
                        CloudDuplicateSummaryDashboard(scanState = scanState)
                    }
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
                                    text = "Deselect all",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = palette.textSecondary
                                )
                            }
                            NeuPillButton(
                                onClick = { showDeleteConfirm = true },
                                enabled = !scanState.isDeleting && scanState.canDeleteInChannel,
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
                                        color = palette.errorTint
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

    // Explicit Review & Permanent Telegram Cloud Deletion Confirmation Dialog
    if (showDeleteConfirm && scanState.selectedCount > 0) {
        val selectedEntries = scanState.selectedEntries
        NeuDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Review & delete from Telegram?",
            modifier = Modifier.testTag("confirm_delete_cloud_duplicates_dialog")
        ) {
            Text(
                text = "You selected ${scanState.selectedCount} cloud file(s) totaling ${HashUtils.formatBytes(scanState.selectedBytes)}.",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textPrimary,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))
            // Scrollable exact cloud locations preview
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 160.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(palette.surfaceMuted.copy(alpha = 0.6f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                items(selectedEntries.take(50), key = { it.internalId }) { entry ->
                    Column {
                        Text(
                            text = "${entry.displayName} (${HashUtils.formatBytes(entry.sizeBytes)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${entry.cloudLocationLabel} • ${entry.confidenceTier.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (selectedEntries.size > 50) {
                    item {
                        Text(
                            text = "…and ${selectedEntries.size - 50} more selected file(s).",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textSecondary
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = "• Only Telegram-confirmed deletions are removed from TeleVault.\n" +
                    "• At least one kept copy is always protected in every group.\n" +
                    "• Messages shared by any kept file are never deleted.\n" +
                    "• Deleting removes Telegram channel messages; Telegram manages internal deduplicated media blobs on its servers.\n" +
                    "• Device-only files are untouched.",
                style = MaterialTheme.typography.bodySmall,
                color = palette.textSecondary
            )
            if (!scanState.sharedChannelWarning.isNullOrBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "⚠ ${scanState.sharedChannelWarning}",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.docsColor,
                    fontWeight = FontWeight.SemiBold
                )
            }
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

    // Compare Group Dialog
    compareGroup?.let { group ->
        CloudDuplicateCompareDialog(
            group = group,
            selectedIds = scanState.selectedIds,
            keptId = scanState.keptOverridesByGroupId[group.groupId] ?: group.items.firstOrNull()?.internalId,
            cloudById = cloudById,
            onDismiss = { compareGroup = null },
            onToggleSelect = onToggleSelect,
            onKeepCopy = { id -> onKeepCopy(group.groupId, id) },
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
private fun CloudDuplicateSummaryDashboard(scanState: CloudDuplicateScanState) {
    val palette = LocalVaultColors.current
    NeuCard(
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("cloud_duplicate_summary_dashboard")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricCell("Cloud Photos", "${scanState.totalCloudPhotos}", Modifier.weight(1f))
                MetricCell("Indexed", "${scanState.totalIndexedCount}", Modifier.weight(1f))
                MetricCell("Scanned", "${scanState.scannedCount}", Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricCell("Exact", "${scanState.exactGroupCount} (${scanState.exactExtraCount})", Modifier.weight(1f))
                MetricCell("High-Conf.", "${scanState.highConfidenceGroupCount} (${scanState.highConfidenceExtraCount})", Modifier.weight(1f))
                MetricCell("Similar", "${scanState.possibleSimilarGroupCount} (${scanState.possibleSimilarExtraCount})", Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                MetricCell("Verified Reclaim", HashUtils.formatBytes(scanState.verifiedReclaimableBytes), Modifier.weight(1f))
                MetricCell("Potential", HashUtils.formatBytes(scanState.potentialReclaimableBytes), Modifier.weight(1f))
                MetricCell(
                    "Bandwidth",
                    HashUtils.formatBytes(scanState.bytesDownloadedForScan),
                    Modifier.weight(1f)
                )
            }
            if (scanState.scanDurationMs > 0L) {
                Text(
                    text = "Last scan: ${formatScanDuration(scanState.scanDurationMs)} • Full-res skipped: ${scanState.fullResDownloadsSkippedCount}",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textSecondary
                )
            }
        }
    }
}

@Composable
private fun MetricCell(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = LocalVaultColors.current
    Column(modifier = modifier.padding(end = 4.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge,
            color = palette.textPrimary,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun DuplicateTierSegmentedControl(
    activeTier: DuplicateConfidenceTier,
    exactCount: Int,
    highConfCount: Int,
    possibleCount: Int,
    onSelectTier: (DuplicateConfidenceTier) -> Unit
) {
    val palette = LocalVaultColors.current
    val containerShape = RoundedCornerShape(18.dp)
    val segments = listOf(
        Triple(DuplicateConfidenceTier.CONFIRMED_EXACT, "Exact $exactCount", "tab_exact_duplicates"),
        Triple(DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL, "High-Conf. $highConfCount", "tab_high_confidence_duplicates"),
        Triple(DuplicateConfidenceTier.POSSIBLE_SIMILAR, "Similar $possibleCount", "tab_similar_duplicates")
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .neuPressed(shape = containerShape)
            .clip(containerShape)
            .padding(4.dp)
            .testTag("duplicate_match_tabs"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        segments.forEach { (tier, label, tag) ->
            val selected = activeTier == tier
            val pillShape = RoundedCornerShape(14.dp)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .minimumInteractiveComponentSize()
                    .then(
                        if (selected) {
                            Modifier.neuRaised(
                                shape = pillShape,
                                fillColor = palette.surfaceElevated
                            )
                        } else {
                            Modifier
                        }
                    )
                    .clip(pillShape)
                    .clickable(role = Role.Tab) { onSelectTier(tier) }
                    .padding(horizontal = 8.dp, vertical = 10.dp)
                    .testTag(tag)
            ) {
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 13.sp,
                    color = if (selected) palette.accent else palette.textPrimary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun DuplicateMediaFilterDropdown(
    selectedFilter: CloudDuplicateMediaFilter,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onDismiss: () -> Unit,
    onSelectFilter: (CloudDuplicateMediaFilter) -> Unit
) {
    val palette = LocalVaultColors.current
    val activeLabel = if (selectedFilter == CloudDuplicateMediaFilter.ALL) {
        "All files"
    } else {
        selectedFilter.label
    }
    Box(modifier = Modifier.fillMaxWidth()) {
        NeuCard(
            cornerRadius = 18.dp,
            onClick = onToggleExpanded,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("duplicate_media_filters")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = activeLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "Collapse file filter" else "Expand file filter",
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismiss,
            modifier = Modifier.background(palette.surfaceElevated)
        ) {
            CloudDuplicateMediaFilter.entries.forEach { filter ->
                val isSelected = selectedFilter == filter
                val itemLabel = if (filter == CloudDuplicateMediaFilter.ALL) "All files" else filter.label
                DropdownMenuItem(
                    text = {
                        Text(
                            text = itemLabel,
                            color = if (isSelected) palette.accent else palette.textPrimary,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = mediaFilterIcon(filter),
                            contentDescription = null,
                            tint = if (isSelected) palette.accent else palette.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = if (isSelected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Selected",
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    } else null,
                    onClick = { onSelectFilter(filter) },
                    modifier = Modifier.testTag("filter_${filter.name.lowercase()}")
                )
            }
        }
    }
}

@Composable
private fun CloudDuplicateControlsCard(
    scanState: CloudDuplicateScanState,
    onStartScan: () -> Unit,
    onStartExactVerification: () -> Unit,
    onPauseScan: () -> Unit,
    onResumeScan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleWifiOnly: (Boolean) -> Unit
) {
    val palette = LocalVaultColors.current
    val overallProgress = when {
        scanState.phase == CloudDuplicateScanPhase.COMPLETED -> 1f
        scanState.totalCount > 0 ->
            (scanState.scannedCount.toFloat() / scanState.totalCount.toFloat()).coerceIn(0f, 1f)
        scanState.phase == CloudDuplicateScanPhase.SCANNING ->
            scanState.stageProgress.coerceIn(0f, 1f)
        else -> 0f
    }

    val statusText = when {
        scanState.phase == CloudDuplicateScanPhase.COMPLETED && scanState.scanDurationMs > 0L ->
            "Scan complete in ${formatScanDuration(scanState.scanDurationMs)}"
        scanState.phase == CloudDuplicateScanPhase.COMPLETED ->
            scanState.stageLabel.ifBlank { "Scan complete" }
        scanState.phase == CloudDuplicateScanPhase.IDLE ->
            "Ready to scan"
        else ->
            scanState.stageLabel.ifBlank { scanState.scanStage.label }
    }

    NeuCard(
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(18.dp),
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
                Text(
                    text = statusText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (scanState.totalCount > 0) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "${scanState.scannedCount}/${scanState.totalCount}",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.textPrimary,
                        maxLines = 1
                    )
                }
            }

            NeuProgressBar(
                progress = overallProgress,
                height = 8.dp,
                indicatorColor = when (scanState.phase) {
                    CloudDuplicateScanPhase.PAUSED,
                    CloudDuplicateScanPhase.WAITING_FOR_WIFI -> palette.docsColor
                    CloudDuplicateScanPhase.ERROR -> palette.errorTint
                    else -> palette.accent
                }
            )

            if (scanState.phase == CloudDuplicateScanPhase.SCANNING && scanState.currentFileName.isNotBlank()) {
                Text(
                    text = scanState.currentFileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Wi-Fi only checkbox row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .toggleable(
                        value = scanState.wifiOnly,
                        role = Role.Checkbox,
                        onValueChange = onToggleWifiOnly
                    )
                    .testTag("wifi_only_scan_switch"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Wi-Fi only (default)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(24.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (scanState.wifiOnly) palette.accent else Color.Transparent)
                        .border(
                            width = 2.dp,
                            color = if (scanState.wifiOnly) palette.accent else palette.textSecondary.copy(alpha = 0.55f),
                            shape = RoundedCornerShape(6.dp)
                        )
                ) {
                    if (scanState.wifiOnly) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Scan on Wi-Fi only",
                            tint = palette.onAccent,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // Primary Action Buttons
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
                                .heightIn(min = 50.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("pause_scan_button")
                        ) {
                            Icon(
                                Icons.Rounded.Pause,
                                contentDescription = "Pause scan",
                                modifier = Modifier.size(18.dp),
                                tint = palette.textPrimary
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Pause", color = palette.textPrimary, fontWeight = FontWeight.SemiBold)
                        }
                        NeuPillButton(
                            onClick = onCancelScan,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_scan_button")
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Cancel scan",
                                modifier = Modifier.size(18.dp),
                                tint = palette.errorTint
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel", color = palette.errorTint, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    CloudDuplicateScanPhase.PAUSED -> {
                        NeuPillButton(
                            onClick = onResumeScan,
                            isAccent = true,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("resume_scan_button")
                        ) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = "Resume scan",
                                modifier = Modifier.size(18.dp),
                                tint = palette.onAccent
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Resume", color = palette.onAccent, fontWeight = FontWeight.Bold)
                        }
                        NeuPillButton(
                            onClick = onCancelScan,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 50.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("cancel_scan_button")
                        ) {
                            Icon(
                                Icons.Rounded.Close,
                                contentDescription = "Cancel scan",
                                modifier = Modifier.size(18.dp),
                                tint = palette.errorTint
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Cancel", color = palette.errorTint, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    else -> {
                        NeuPillButton(
                            onClick = onStartScan,
                            isAccent = true,
                            cornerRadius = 28.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("start_cloud_scan_button")
                        ) {
                            Text(
                                text = when (scanState.phase) {
                                    CloudDuplicateScanPhase.COMPLETED -> "Scan again"
                                    CloudDuplicateScanPhase.WAITING_FOR_WIFI -> "Check Wi-Fi & retry"
                                    else -> "Scan cloud duplicates"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                color = palette.onAccent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            // Explicit opt-in SHA-256 verification strictly for legacy same-size collisions
            if (scanState.phase != CloudDuplicateScanPhase.SCANNING && scanState.exactVerificationPendingCount > 0) {
                NeuPillButton(
                    onClick = onStartExactVerification,
                    cornerRadius = 14.dp,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("verify_exact_sha256_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.VerifiedUser,
                        contentDescription = "Verify exact SHA-256 hashes",
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Verify SHA-256 (${scanState.exactVerificationPendingCount} same-size file(s))",
                        style = MaterialTheme.typography.labelMedium,
                        color = palette.accent
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudDuplicateGroupCard(
    group: CloudDuplicateGroup,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    selectedIds: Set<String>,
    keptOverrideId: String?,
    cloudById: Map<String, CloudFileEntity>,
    onToggleSelect: (String) -> Unit,
    onKeepCopy: (String) -> Unit,
    onSelectGroupExtras: () -> Unit,
    onDeselectGroup: () -> Unit,
    onCompare: () -> Unit,
    onOpenFile: (String) -> Unit,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    boundsRegistry: DragSelectBoundsRegistry? = null
) {
    val palette = LocalVaultColors.current
    val keepId = keptOverrideId?.takeIf { id -> group.items.any { it.internalId == id } }
        ?: group.items.firstOrNull()?.internalId
    val selectedInGroup = group.items.count { it.internalId in selectedIds }

    val badgeColor = when (group.confidenceTier) {
        DuplicateConfidenceTier.CONFIRMED_EXACT -> palette.accent
        DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL -> palette.docsColor
        DuplicateConfidenceTier.POSSIBLE_SIMILAR -> palette.textSecondary
    }
    val badgeText = when (group.confidenceTier) {
        DuplicateConfidenceTier.CONFIRMED_EXACT -> if (group.isVerifiedExact) "Exact 100%" else "Hash match"
        DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL -> "High ${group.similarityPercent}%"
        DuplicateConfidenceTier.POSSIBLE_SIMILAR -> "Similar ${group.similarityPercent}%"
    }

    NeuCard(
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("duplicate_group_${group.groupId}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleExpanded() },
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
                            color = badgeColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = badgeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = badgeColor,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            text = "${group.items.size} copies • ${group.mediaFilter.label}",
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onCompare,
                        modifier = Modifier.testTag("compare_group_${group.groupId}")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CompareArrows,
                            contentDescription = "Compare files in group",
                            modifier = Modifier.size(18.dp),
                            tint = palette.accent
                        )
                    }
                    IconButton(
                        onClick = onToggleExpanded,
                        modifier = Modifier.testTag("expand_group_${group.groupId}")
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (expanded) "Collapse group" else "Expand group",
                            tint = palette.textSecondary
                        )
                    }
                }
            }

            if (expanded) {
                // Per-group explicit controls
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    NeuPillButton(
                        onClick = onSelectGroupExtras,
                        cornerRadius = 12.dp,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("select_group_extras_${group.groupId}")
                    ) {
                        Text(
                            text = "Select duplicates",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.accent
                        )
                    }
                    if (selectedInGroup > 0) {
                        NeuPillButton(
                            onClick = onDeselectGroup,
                            cornerRadius = 12.dp,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("deselect_group_${group.groupId}")
                        ) {
                            Text(
                                text = "Deselect ($selectedInGroup)",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary
                            )
                        }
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
                    val rowBoundsModifier = if (boundsRegistry != null) {
                        Modifier.registerDragSelectBounds(boundsRegistry, entry.internalId)
                    } else {
                        Modifier
                    }
                    CloudDuplicateItemRow(
                        entry = entry,
                        isKept = entry.internalId == keepId,
                        isSelected = entry.internalId in selectedIds,
                        onToggleSelect = { onToggleSelect(entry.internalId) },
                        onKeepCopy = { onKeepCopy(entry.internalId) },
                        onOpen = { onOpenFile(entry.internalId) },
                        boundsModifier = rowBoundsModifier
                    )
                }
            }
        }
    }
}

@Composable
private fun CloudDuplicateItemRow(
    entry: CloudDuplicateEntry,
    isKept: Boolean,
    isSelected: Boolean,
    onToggleSelect: () -> Unit,
    onKeepCopy: () -> Unit,
    onOpen: () -> Unit,
    boundsModifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    val formattedDate = remember(entry.uploadTimestamp) {
        DateFormat.getMediumDateFormat(context).format(Date(entry.uploadTimestamp))
    }
    val thumbFile = remember(entry.thumbnailLocalPath) {
        entry.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }
    val thumbRequest = remember(thumbFile?.absolutePath, thumbFile?.lastModified()) {
        thumbFile?.let { file ->
            ImageRequest.Builder(context)
                .data(file)
                .size(128, 128)
                .precision(Precision.INEXACT)
                .crossfade(false)
                .build()
        }
    }

    Row(
        modifier = boundsModifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                when {
                    isSelected -> palette.errorTint.copy(alpha = 0.08f)
                    isKept -> palette.accent.copy(alpha = 0.06f)
                    else -> Color.Transparent
                }
            )
            .border(
                width = if (isSelected || isKept) 1.dp else 0.5.dp,
                color = when {
                    isSelected -> palette.errorTint.copy(alpha = 0.45f)
                    isKept -> palette.accent.copy(alpha = 0.35f)
                    else -> palette.textSecondary.copy(alpha = 0.14f)
                },
                shape = RoundedCornerShape(14.dp)
            )
            .minimumInteractiveComponentSize()
            .clickable { onToggleSelect() }
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("duplicate_item_${entry.internalId}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Lightweight bounded thumbnail preview (never full-res)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(palette.surfaceMuted),
            contentAlignment = Alignment.Center
        ) {
            if (thumbRequest != null && (entry.mediaFilter == CloudDuplicateMediaFilter.PHOTOS || entry.mediaFilter == CloudDuplicateMediaFilter.VIDEOS)) {
                AsyncImage(
                    model = thumbRequest,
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
                if (isKept) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = palette.accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "Keep",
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
            Text(
                text = entry.cloudLocationLabel,
                style = MaterialTheme.typography.labelSmall,
                color = palette.textSecondary.copy(alpha = 0.8f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (!isKept) {
            IconButton(
                onClick = onKeepCopy,
                modifier = Modifier.testTag("keep_duplicate_${entry.internalId}")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = "Keep this copy",
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
            }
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

        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (isSelected) palette.errorTint else Color.Transparent)
                .border(
                    width = 1.5.dp,
                    color = if (isSelected) palette.errorTint else palette.textSecondary.copy(alpha = 0.45f),
                    shape = CircleShape
                ),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected for deletion",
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
    keptId: String?,
    cloudById: Map<String, CloudFileEntity>,
    onDismiss: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onKeepCopy: (String) -> Unit,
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
            text = "${group.confidenceTier.label} • ${group.similarityPercent}%",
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
                val isKept = entry.internalId == keptId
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
                                    model = ImageRequest.Builder(context)
                                        .data(thumb)
                                        .size(160, 160)
                                        .precision(Precision.INEXACT)
                                        .crossfade(false)
                                        .build(),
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
                            Text(
                                text = buildString {
                                    append(entry.cloudLocationLabel)
                                    if (entry.resolutionLabel.isNotBlank()) append(" • ${entry.resolutionLabel}")
                                    if (entry.durationSeconds > 0) append(" • ${entry.durationSeconds}s")
                                    if (entity?.mimeType?.isNotBlank() == true) append(" • ${entity.mimeType}")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        NeuPillButton(
                            onClick = { onKeepCopy(entry.internalId) },
                            isSelected = isKept,
                            cornerRadius = 14.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(if (isKept) "Kept" else "Keep", color = palette.accent, style = MaterialTheme.typography.labelSmall)
                        }
                        NeuPillButton(
                            onClick = { onOpenFile(entry.internalId) },
                            cornerRadius = 14.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text("Open", style = MaterialTheme.typography.labelSmall)
                        }
                        NeuPillButton(
                            onClick = { onToggleSelect(entry.internalId) },
                            isSelected = isSelected,
                            cornerRadius = 14.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(
                                text = if (isSelected) "Selected" else "Select",
                                color = if (isSelected) palette.errorTint else palette.textPrimary,
                                style = MaterialTheme.typography.labelSmall,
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
        title = if (summary.failedItems.isEmpty() && summary.permissionDeniedError == null) {
            "Deletion complete"
        } else {
            "Deletion report"
        },
        modifier = Modifier.testTag("delete_summary_dialog")
    ) {
        Text(
            text = buildString {
                if (!summary.permissionDeniedError.isNullOrBlank()) {
                    append(summary.permissionDeniedError)
                    append("\n\nNo files were deleted.")
                } else {
                    append("Deleted ${summary.deletedIds.size} file(s) (${HashUtils.formatBytes(summary.freedBytes)}) after Telegram confirmed removal.")
                }
                if (summary.alreadyDeletedOnCloudIds.isNotEmpty()) {
                    append("\n\nAlready removed on Telegram: ${summary.alreadyDeletedOnCloudIds.size} stale entry(ies) cleaned from local index.")
                }
                if (summary.failedItems.isNotEmpty() && summary.permissionDeniedError.isNullOrBlank()) {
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
            Text("OK", color = palette.onAccent, fontWeight = FontWeight.SemiBold)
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

private fun formatScanDuration(durationMs: Long): String {
    val totalSec = (durationMs / 1000L).coerceAtLeast(0L)
    return if (totalSec >= 60L) "${totalSec / 60L}m ${totalSec % 60L}s"
    else "${totalSec}.${(durationMs % 1000L) / 100L}s"
}
