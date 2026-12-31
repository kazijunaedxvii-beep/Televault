package com.example.gallery

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.audio.AudioBitrateEstimator
import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioTrackMeta
import com.example.audio.MusicQueueEngine
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.sync.SyncProgressState
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.SyncProgressBanner
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import java.io.File

/**
 * Filtered list of successfully cloud-backed-up files belonging to a single Overview storage
 * category ([HomeStorageCategory]). Strictly excludes local-only, unsynced, deleted, and vault items.
 */
@Composable
fun CloudCategoryFilesScreen(
    category: HomeStorageCategory,
    allFiles: List<CloudFileEntity>,
    syncState: SyncProgressState = SyncProgressState(),
    onRetrySync: () -> Unit = {},
    onBack: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onDownloadFile: (String) -> Unit = {},
    onShareFile: (CloudFileEntity) -> Unit = {},
    onShareMultiple: (List<String>) -> Unit = {},
    onDeleteFiles: (List<String>) -> Unit = {},
    onRequestThumb: (CloudFileEntity) -> Unit = {},
    audioTrackMetaMap: Map<String, AudioTrackMeta> = emptyMap()
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current

    val chartData = remember(allFiles) {
        HomeStorageChartCalculator.compute(allFiles)
    }
    val categorySlice = remember(chartData, category) {
        chartData.slices.firstOrNull { it.category == category }
    }
    val categoryFiles = remember(allFiles, category) {
        HomeStorageChartCalculator.filterCloudBackedUpCategory(allFiles, category)
            .sortedByDescending { it.uploadTimestamp }
    }
    val totalCategoryBytes = remember(categoryFiles) {
        categoryFiles.sumOf { it.fileSize.coerceAtLeast(0L) }
    }
    val accentColor = category.resolveColor()

    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingDeleteTargets by remember { mutableStateOf<List<CloudFileEntity>>(emptyList()) }
    val selectionMode = selectedIds.isNotEmpty()
    val selectionSummary = remember(categoryFiles, selectedIds) {
        MultiSelectLogic.computeSummary(
            visibleItems = categoryFiles,
            selectedIds = selectedIds,
            idOf = { it.internalId },
            sizeOf = { it.fileSize }
        )
    }

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag("cloud_category_screen_${category.name.lowercase()}")
    ) {
        if (selectionMode) {
            SharedMultiSelectBar(
                summary = selectionSummary,
                tagPrefix = "cloud_category",
                onClear = { selectedIds = emptySet() },
                onToggleSelectAll = {
                    selectedIds = MultiSelectLogic.toggleSelectAll(
                        visibleIds = categoryFiles.map { it.internalId },
                        selectedIds = selectedIds
                    )
                },
                onShareSelected = {
                    onShareMultiple(selectedIds.toList())
                    selectedIds = emptySet()
                },
                onDownloadSelected = {
                    selectedIds.forEach(onDownloadFile)
                    selectedIds = emptySet()
                },
                onDeleteSelected = {
                    pendingDeleteTargets = categoryFiles.filter { it.internalId in selectedIds }
                },
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
            )
        } else {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                NeuCircleButton(
                    onClick = onBack,
                    contentDescription = "Back",
                    size = 48.dp,
                    modifier = Modifier.testTag("cloud_category_back_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ChevronLeft,
                        contentDescription = null,
                        tint = colors.text,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = category.label,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Cloud backed up only",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }

        SyncProgressBanner(
            syncState = syncState,
            onRetrySync = onRetrySync,
            tagPrefix = "category_files_sync",
            showUpToDateConfirmation = false
        )

        // Summary stats card
        NeuCard(
            cornerRadius = 22.dp,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .testTag("cloud_category_summary_card")
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                CategoryStatTile(
                    label = "Files",
                    value = "${categoryFiles.size}",
                    modifier = Modifier.weight(1f)
                )
                CategoryStatTile(
                    label = "Cloud size",
                    value = HashUtils.formatBytes(totalCategoryBytes),
                    modifier = Modifier.weight(1f)
                )
                CategoryStatTile(
                    label = "Share",
                    value = "${categorySlice?.percentage ?: 0}%",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(14.dp))

        if (categoryFiles.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp)
                    .testTag("cloud_category_empty_state")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NeuIconWell(size = 64.dp, cornerRadius = 20.dp) {
                        Icon(
                            imageVector = Icons.Outlined.CloudDone,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(30.dp)
                        )
                    }
                    Text(
                        text = "No backed-up ${category.label.lowercase()} yet",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = colors.text,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Only files successfully synced to your cloud appear in this category.",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.sp,
                        color = colors.mutedText,
                        textAlign = TextAlign.Center
                    )
                }
            }
        } else {
            val categoryListState = rememberLazyListState()
            val categoryDragActive = remember { BooleanArray(1) }
            val orderedCategoryIds = remember(categoryFiles) { categoryFiles.map { it.internalId } }
            LazyColumn(
                state = categoryListState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .dragSelectForList(
                        listState = categoryListState,
                        orderedSelectableKeysProvider = { orderedCategoryIds },
                        selectedKeysProvider = { selectedIds },
                        isSelectionModeProvider = { selectionMode },
                        onSelectionChanged = { selectedIds = it },
                        onDragSelectActiveChanged = { categoryDragActive[0] = it },
                        resetKey = category.name,
                        bottomInsetDp = 28.dp,
                        checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                        checkboxHitZoneDp = 56.dp
                    )
                    .testTag("cloud_category_list")
            ) {
                items(
                    items = categoryFiles,
                    key = { it.internalId }
                ) { file ->
                    val isSelected = file.internalId in selectedIds
                    CloudCategoryFileRow(
                        file = file,
                        audioMeta = if (file.isAudio) audioTrackMetaMap[file.internalId] else null,
                        accentColor = accentColor,
                        selectionMode = selectionMode,
                        isSelected = isSelected,
                        onClick = {
                            if (selectionMode) {
                                selectedIds = MultiSelectLogic.toggleItem(selectedIds, file.internalId)
                            } else {
                                onOpenViewer(file.internalId)
                            }
                        },
                        onLongClick = {
                            if (!categoryDragActive[0]) {
                                selectedIds = selectedIds + file.internalId
                            }
                        },
                        onDownload = { onDownloadFile(file.internalId) },
                        onShare = { onShareFile(file) },
                        onDelete = { pendingDeleteTargets = listOf(file) },
                        onRequestThumb = { onRequestThumb(file) },
                        context = context
                    )
                }
            }
        }
    }

    if (pendingDeleteTargets.isNotEmpty()) {
        val totalBytes = pendingDeleteTargets.sumOf { it.fileSize.coerceAtLeast(0L) }
        val copy = MultiSelectLogic.buildDeleteConfirmation(
            count = pendingDeleteTargets.size,
            totalBytes = totalBytes,
            scope = DeleteCopyScope.VAULT_CLOUD,
            isTrash = true
        )
        BulkActionConfirmDialog(
            title = copy.title,
            message = copy.message,
            confirmLabel = copy.confirmLabel,
            isDestructive = true,
            onConfirm = {
                onDeleteFiles(pendingDeleteTargets.map { it.internalId })
                selectedIds = selectedIds - pendingDeleteTargets.map { it.internalId }.toSet()
                pendingDeleteTargets = emptyList()
            },
            onDismiss = { pendingDeleteTargets = emptyList() }
        )
    }
}

@Composable
private fun CategoryStatTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .neuPressed(
                shape = RoundedCornerShape(14.dp),
                fillColor = colors.surface,
                shadowOffset = 2.dp,
                blurRadius = 5.dp
            )
            .padding(horizontal = 8.dp, vertical = 10.dp)
    ) {
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 11.sp,
            color = colors.mutedText,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CloudCategoryFileRow(
    file: CloudFileEntity,
    audioMeta: AudioTrackMeta?,
    accentColor: androidx.compose.ui.graphics.Color,
    selectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onRequestThumb: () -> Unit,
    context: android.content.Context
) {
    val colors = TeleVaultTheme.colors
    val thumbPath = remember(audioMeta?.artworkPath, file.thumbnailLocalPath, file.localCachedPath, file.isImage) {
        audioMeta?.artworkPath?.takeIf { File(it).let { f -> f.exists() && f.length() > 0L } }
            ?: file.thumbnailLocalPath?.takeIf { File(it).let { f -> f.exists() && f.length() > 0L } }
            ?: if (file.isImage) {
                file.localCachedPath?.takeIf { File(it).let { f -> f.exists() && f.length() > 0L } }
            } else null
    }

    LaunchedEffect(file.internalId, thumbPath) {
        if (thumbPath == null && (file.isImage || file.isVideo || file.isAudio) && file.thumbnailFileId != null) {
            onRequestThumb()
        }
    }

    val icon = when {
        file.isImage -> Icons.Outlined.Image
        file.isVideo -> Icons.Outlined.Videocam
        file.isAudio -> Icons.Outlined.AudioFile
        file.isDedicatedDocument -> Icons.Outlined.Description
        else -> Icons.Outlined.InsertDriveFile
    }

    NeuCard(
        cornerRadius = 18.dp,
        contentPadding = PaddingValues(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("cloud_category_item_${file.internalId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) colors.accent else colors.mutedText,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(10.dp))
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colors.background)
            ) {
                if (thumbPath != null) {
                    val req = remember(thumbPath) {
                        ImageRequest.Builder(context)
                            .data(File(thumbPath))
                            .size(160)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = req,
                        contentDescription = file.originalFilename,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            val rowTitle = if (file.isAudio) {
                AudioMetadataNormalizer.cleanDisplayTitle(audioMeta?.title, file.originalFilename)
            } else {
                file.originalFilename
            }
            val rowArtist = if (file.isAudio) {
                AudioMetadataNormalizer.displayArtistOrNull(
                    AudioMetadataNormalizer.cleanDisplayArtist(
                        audioMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: audioMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                        file.originalFilename
                    )
                )
            } else null
            val rowSizeOrQuality = if (file.isAudio) {
                val fmt = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType)
                val kbpsText = audioMeta?.bitrateKbps?.takeIf { it > 0 }?.let { kbps ->
                    AudioBitrateEstimator.formatKbps(kbps, audioMeta.isBitrateEstimated)
                }
                listOfNotNull(fmt.takeIf { it.isNotBlank() }, kbpsText, HashUtils.formatBytes(file.fileSize))
                    .joinToString(" • ")
            } else {
                HashUtils.formatBytes(file.fileSize)
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = rowTitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!rowArtist.isNullOrBlank()) {
                    Text(
                        text = rowArtist,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = rowSizeOrQuality,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.Outlined.CloudDone,
                        contentDescription = "Backed up",
                        tint = colors.accent,
                        modifier = Modifier.size(13.dp)
                    )
                    val pathHint = file.relativePath?.substringBeforeLast('/', "")?.takeIf { it.isNotBlank() }
                    if (pathHint != null) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = colors.mutedText,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = pathHint,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 11.5.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            if (!selectionMode) {
                IconButton(
                    onClick = onDownload,
                    modifier = Modifier.testTag("cloud_category_download_${file.internalId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CloudDownload,
                        contentDescription = "Download ${file.originalFilename}",
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = onShare,
                    modifier = Modifier.testTag("cloud_category_share_${file.internalId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Share,
                        contentDescription = "Share ${file.originalFilename}",
                        tint = colors.mutedText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("cloud_category_delete_${file.internalId}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = "Delete ${file.originalFilename}",
                        tint = colors.errorTint,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}
