package com.example.gallery

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectBoundsRegistry
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForGrid
import com.example.ui.selection.dragSelectForGroupedList
import com.example.ui.selection.dragSelectForList
import com.example.ui.selection.registerDragSelectBounds
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.DuplicateCategory
import com.example.backup.SimilarPhotoGroup
import com.example.core.util.FastDateFormatter
import com.example.core.util.HashUtils
import com.example.core.util.pressScale
import com.example.core.util.rememberVerifiedMediaFile
import com.example.audio.AudioBitrateEstimator
import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioTrackMeta
import com.example.audio.MusicQueueEngine
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.database.VirtualFolderEntity
import com.example.search.SearchCategory
import com.example.search.SearchFilterQuery
import com.example.search.SmartSearchEngine
import com.example.storage.StorageAnalyticsSummary
import com.example.storage.TransferMetricsFormatter
import com.example.ui.theme.FolderColorPalette
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

internal fun formatHomeMosaicDateLabel(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis()
): String = FastDateFormatter.formatHomeMosaicDateLabel(timestampMs, nowMs)

private enum class DatePreset(val label: String, val deltaMs: Long?) {
    ALL("Any Date", null),
    WEEK("7 Days", 7L * 86_400_000L),
    MONTH("30 Days", 30L * 86_400_000L),
    YEAR("1 Year", 365L * 86_400_000L)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SmartSearchScreen(
    allFiles: List<CloudFileEntity>,
    folders: List<VirtualFolderEntity>,
    onBack: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onEnrichFile: (String) -> Unit,
    onDownloadFile: (String) -> Unit = {},
    onShareMultiple: (List<String>) -> Unit = {},
    onDeleteFiles: (List<String>) -> Unit = {},
    onRequestThumb: (CloudFileEntity) -> Unit = {},
    audioTrackMetaMap: Map<String, AudioTrackMeta> = emptyMap()
) {
    val palette = LocalVaultColors.current
    var queryText by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(SearchCategory.ALL) }
    var selectedFolderId by remember { mutableStateOf<String?>(null) }
    var datePreset by remember { mutableStateOf(DatePreset.ALL) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    var pendingDeleteTargets by remember { mutableStateOf<List<CloudFileEntity>>(emptyList()) }
    val selectionMode = selectedIds.isNotEmpty()

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    val syncSmallResults = remember(allFiles, folders, queryText, category, selectedFolderId, datePreset, audioTrackMetaMap) {
        if (allFiles.size <= 150) {
            val now = System.currentTimeMillis()
            SmartSearchEngine.filterFiles(
                files = allFiles,
                folders = folders,
                query = SearchFilterQuery(
                    text = queryText,
                    category = category,
                    folderId = selectedFolderId,
                    dateFromMillis = datePreset.deltaMs?.let { now - it }
                ),
                extraTextById = { file ->
                    audioTrackMetaMap[file.internalId]?.let { meta ->
                        listOfNotNull(meta.title, meta.artist, meta.album, meta.albumArtist).joinToString(" ")
                    }
                }
            )
        } else {
            null
        }
    }
    var asyncLargeResults by remember { mutableStateOf<List<CloudFileEntity>>(emptyList()) }
    LaunchedEffect(allFiles, folders, queryText, category, selectedFolderId, datePreset, audioTrackMetaMap) {
        if (allFiles.size <= 150) return@LaunchedEffect
        if (queryText.isNotEmpty()) {
            delay(80L)
        }
        val computed = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            SmartSearchEngine.filterFiles(
                files = allFiles,
                folders = folders,
                query = SearchFilterQuery(
                    text = queryText,
                    category = category,
                    folderId = selectedFolderId,
                    dateFromMillis = datePreset.deltaMs?.let { now - it }
                ),
                extraTextById = { file ->
                    audioTrackMetaMap[file.internalId]?.let { meta ->
                        listOfNotNull(meta.title, meta.artist, meta.album, meta.albumArtist).joinToString(" ")
                    }
                }
            )
        }
        asyncLargeResults = computed
    }
    val results = syncSmallResults ?: asyncLargeResults
    val matchingFolders = remember(folders, queryText, selectedFolderId) {
        val q = queryText.trim()
        if (q.isNotEmpty() && selectedFolderId == null) {
            folders.filter { it.name.contains(q, ignoreCase = true) }
        } else {
            emptyList()
        }
    }
    val visibleMetadataResults = results
    val selectionSummary = remember(results, selectedIds) {
        MultiSelectLogic.computeSummary(
            visibleItems = results,
            selectedIds = selectedIds,
            idOf = { it.internalId },
            sizeOf = { it.fileSize }
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            if (selectionMode) {
                SharedMultiSelectBar(
                    summary = selectionSummary,
                    tagPrefix = "smart_search",
                    onClear = { selectedIds = emptySet() },
                    onToggleSelectAll = {
                        selectedIds = MultiSelectLogic.toggleSelectAll(
                            visibleIds = results.map { it.internalId },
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
                        pendingDeleteTargets = results.filter { it.internalId in selectedIds }
                    }
                )
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    NeuCircleButton(
                        onClick = onBack,
                        contentDescription = "Back",
                        size = 48.dp
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = palette.accent)
                    }
                    Text(
                        text = "Smart Search",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    val totalMatchCount = visibleMetadataResults.size + matchingFolders.size
                    Text(
                        text = "$totalMatchCount found",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            NeuTextField(
                value = queryText,
                onValueChange = { queryText = it },
                placeholder = "Search filenames, folders, type, or camera metadata...",
                leadingIcon = {
                    Icon(Icons.Default.Search, contentDescription = null, tint = palette.mutedText)
                },
                trailingIcon = {
                    if (queryText.isNotEmpty()) {
                        IconButton(
                            onClick = { queryText = "" },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Clear query", tint = palette.mutedText)
                        }
                    }
                },
                modifier = Modifier.testTag("smart_search_input")
            )
        }

        // Categories
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            SearchCategory.entries.forEach { cat ->
                NeuChip(
                    label = cat.label,
                    selected = cat == category,
                    onClick = { category = cat }
                )
            }
        }

        // Date & Folder filter chips
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            DatePreset.entries.forEach { preset ->
                NeuChip(
                    label = preset.label,
                    selected = preset == datePreset,
                    onClick = { datePreset = preset }
                )
            }
            if (folders.isNotEmpty()) {
                NeuChip(
                    label = "All Folders",
                    selected = selectedFolderId == null,
                    onClick = { selectedFolderId = null }
                )
                folders.forEach { f ->
                    val selected = selectedFolderId == f.folderId
                    NeuChip(
                        label = f.name,
                        selected = selected,
                        leadingIcon = FolderColorPalette.resolveFolderIcon(f.colorId),
                        leadingIconTint = FolderColorPalette.resolveIconColor(
                            colorId = f.colorId,
                            defaultColor = palette.accent,
                            isDarkTheme = palette.isDark
                        ),
                        onClick = { selectedFolderId = if (selected) null else f.folderId }
                    )
                }
            }
        }

        if (visibleMetadataResults.isEmpty() && matchingFolders.isEmpty()) {
            EmptyCloudState(
                title = "No Results",
                subtitle = "Try another filename, folder, file type, or clear active filters.",
                modifier = Modifier
                    .weight(1f)
                    .navigationBarsPadding()
            )
        } else {
            val searchSession = rememberEntranceSession("smart_search_results")
            val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            val searchListState = rememberLazyListState()
            val searchDragActive = remember { BooleanArray(1) }
            val orderedSearchIds = remember(visibleMetadataResults) { visibleMetadataResults.map { it.internalId } }
            LazyColumn(
                state = searchListState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp + navBottomPadding),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .dragSelectForList(
                        listState = searchListState,
                        orderedSelectableKeysProvider = { orderedSearchIds },
                        selectedKeysProvider = { selectedIds },
                        isSelectionModeProvider = { selectionMode },
                        onSelectionChanged = { selectedIds = it },
                        onDragSelectActiveChanged = { searchDragActive[0] = it },
                        isSelectableKey = { !it.startsWith("search_folder_") },
                        resetKey = "${queryText}_${category.name}_${selectedFolderId.orEmpty()}_${datePreset.name}",
                        bottomInsetDp = 32.dp + navBottomPadding,
                        checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                        checkboxHitZoneDp = 56.dp
                    )
            ) {
                items(
                    items = matchingFolders,
                    key = { "search_folder_${it.folderId}" },
                    contentType = { "search_folder" }
                ) { folder ->
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .clickable { selectedFolderId = folder.folderId }
                            .testTag("smart_search_folder_${folder.folderId}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 48.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = FolderColorPalette.resolveFolderIcon(folder.colorId),
                                    contentDescription = null,
                                    tint = FolderColorPalette.resolveIconColor(
                                        colorId = folder.colorId,
                                        defaultColor = palette.accent,
                                        isDarkTheme = palette.isDark
                                    ),
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = folder.name,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Folder",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    color = palette.mutedText
                                )
                            }
                        }
                    }
                }
                itemsIndexed(
                    items = visibleMetadataResults,
                    key = { _, it -> it.internalId },
                    contentType = { _, _ -> "search_file" }
                ) { idx, file ->
                    val rowContext = LocalContext.current
                    val audioMeta = if (file.isAudio) audioTrackMetaMap[file.internalId] else null
                    val thumbFile = rememberVerifiedMediaFile(
                        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}|${file.isClientEncrypted}|${audioMeta?.artworkPath.orEmpty()}",
                        audioMeta?.artworkPath,
                        file.thumbnailLocalPath,
                        if (!file.isClientEncrypted && (file.isImage || file.isVideo)) file.localCachedPath else null
                    )
                    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbFile?.absolutePath) {
                        if (thumbFile == null && (file.isImage || file.isVideo || file.isAudio) && !file.isClientEncrypted) {
                            onRequestThumb(file)
                        }
                    }
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "sr_${file.internalId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = searchSession
                        )
                    } else Modifier
                    val isSelected = file.internalId in selectedIds
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = MultiSelectLogic.toggleItem(selectedIds, file.internalId)
                                    } else {
                                        onOpenViewer(file.internalId)
                                    }
                                },
                                onLongClick = {
                                    if (!searchDragActive[0]) {
                                        selectedIds = selectedIds + file.internalId
                                    }
                                }
                            )
                            .pressScale()
                            .testTag("smart_search_item_${file.internalId}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (selectionMode) {
                                Checkbox(
                                    checked = isSelected,
                                    onCheckedChange = {
                                        selectedIds = MultiSelectLogic.toggleItem(selectedIds, file.internalId)
                                    },
                                    colors = CheckboxDefaults.colors(checkedColor = palette.accent)
                                )
                                Spacer(Modifier.width(4.dp))
                            }
                            if (thumbFile != null) {
                                val thumbKey = remember(
                                    file.internalId,
                                    file.telegramChannelId,
                                    file.telegramMessageId,
                                    file.versionNumber,
                                    file.fileSize,
                                    file.sha256Hash,
                                    thumbFile.absolutePath,
                                    thumbFile.lastModified(),
                                    thumbFile.length()
                                ) {
                                    com.example.core.util.MediaIdentityUtils.coilCacheKey("search_thumb", file, thumbFile)
                                }
                                val thumbRequest = remember(thumbKey, rowContext) {
                                    ImageRequest.Builder(rowContext)
                                        .data(thumbFile)
                                        .size(160, 160)
                                        .memoryCacheKey(thumbKey)
                                        .diskCacheKey(thumbKey)
                                        .placeholder(null)
                                        .error(null)
                                        .crossfade(false)
                                        .build()
                                }
                                CoverThumb(
                                    model = thumbRequest,
                                    cacheKey = thumbKey,
                                    contentDescription = file.originalFilename,
                                    outerRadius = TeleVaultTheme.Radii.Thumbnail,
                                    gap = 2.dp,
                                    showShadow = true,
                                    modifier = Modifier.size(48.dp),
                                    placeholder = {
                                        Icon(fileTypeIcon(file.mimeType), null, tint = palette.accent)
                                    },
                                    badge = if (file.isVideo) {
                                        {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .size(18.dp)
                                                    .clip(CircleShape)
                                                    .background(palette.background.copy(alpha = 0.85f))
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = palette.text,
                                                    modifier = Modifier.size(11.dp)
                                                )
                                            }
                                        }
                                    } else null
                                )
                            } else {
                                NeuIconWell(size = 48.dp) {
                                    Icon(fileTypeIcon(file.mimeType), null, tint = palette.accent)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            val displayTitle = if (file.isAudio) {
                                AudioMetadataNormalizer.cleanDisplayTitle(audioMeta?.title, file.originalFilename)
                            } else {
                                file.originalFilename
                            }
                            val displayAudioArtist = if (file.isAudio) {
                                AudioMetadataNormalizer.displayArtistOrNull(
                                    AudioMetadataNormalizer.cleanDisplayArtist(
                                        audioMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                            ?: audioMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                                        file.originalFilename
                                    )
                                )
                            } else null
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = displayTitle,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (!displayAudioArtist.isNullOrBlank()) {
                                    Text(
                                        text = displayAudioArtist,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.sp,
                                        color = palette.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val detail = if (file.isAudio) {
                                    val formatLabel = MusicQueueEngine.inferAudioFormatLabel(
                                        file.originalFilename,
                                        file.mimeType
                                    )
                                    val durSec = ((audioMeta?.durationMs ?: (file.durationSeconds * 1000L)) / 1000L).toInt()
                                    val bitrateText = audioMeta?.bitrateKbps?.takeIf { it > 0 }?.let { kbps ->
                                        AudioBitrateEstimator.formatKbps(kbps, audioMeta.isBitrateEstimated)
                                    }
                                    listOfNotNull(
                                        formatLabel.takeIf { it.isNotBlank() },
                                        bitrateText,
                                        if (durSec > 0) HashUtils.formatDuration(durSec) else null,
                                        HashUtils.formatBytes(file.fileSize)
                                    ).joinToString(" • ")
                                } else {
                                    listOfNotNull(
                                        HashUtils.formatBytes(file.fileSize),
                                        file.exifSummary
                                    ).joinToString(" • ")
                                }
                                Text(
                                    text = detail,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.mutedText,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!selectionMode) {
                                IconButton(
                                    onClick = { onDownloadFile(file.internalId) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("smart_search_download_${file.internalId}")
                                ) {
                                    Icon(Icons.Outlined.CloudDownload, contentDescription = "Download ${file.originalFilename}", tint = palette.accent)
                                }
                                IconButton(
                                    onClick = { onEnrichFile(file.internalId) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = "Scan file metadata", tint = palette.accent)
                                }
                                IconButton(
                                    onClick = { pendingDeleteTargets = listOf(file) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("smart_search_delete_${file.internalId}")
                                ) {
                                    Icon(Icons.Outlined.Delete, contentDescription = "Delete ${file.originalFilename}", tint = palette.errorTint)
                                }
                            }
                        }
                    }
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

private enum class TransferFilterChip(val label: String) {
    ALL("All"),
    ACTIVE("Active"),
    QUEUED("Queued"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

@Composable
fun TransfersScreen(
    pendingUploads: List<PendingUploadEntity>,
    transferRecords: List<TransferRecordEntity>,
    onBack: () -> Unit,
    onRetryUpload: (String) -> Unit,
    onCancelUpload: (String) -> Unit,
    onCancelTransfer: (String) -> Unit = { id ->
        if (id.startsWith("up_")) onCancelUpload(id.removePrefix("up_"))
    },
    onRetryTransfer: (String) -> Unit = { id ->
        if (id.startsWith("up_")) onRetryUpload(id.removePrefix("up_"))
    },
    onRetryAllFailed: () -> Unit = {},
    onClearCompleted: () -> Unit
) {
    val palette = LocalVaultColors.current
    var selectedFilter by remember { mutableStateOf(TransferFilterChip.ALL) }

    val recordMap = remember(transferRecords) {
        transferRecords.associateBy { it.transferId }
    }
    val overallStats = remember(pendingUploads, transferRecords) {
        TransferMetricsFormatter.computeOverallStats(pendingUploads, transferRecords)
    }
    val pendingUploadIds = remember(pendingUploads) {
        pendingUploads.map { "up_${it.uploadId}" }.toSet()
    }

    val filteredPendingUploads = remember(pendingUploads, selectedFilter) {
        when (selectedFilter) {
            TransferFilterChip.ALL -> pendingUploads
            TransferFilterChip.ACTIVE -> pendingUploads.filter { it.status == SyncStatus.UPLOADING.name }
            TransferFilterChip.QUEUED -> pendingUploads.filter { it.status == SyncStatus.PENDING.name }
            TransferFilterChip.FAILED -> pendingUploads.filter { it.status == SyncStatus.FAILED.name }
            TransferFilterChip.COMPLETED,
            TransferFilterChip.CANCELLED -> emptyList()
        }
    }

    val nonPendingRecords = remember(transferRecords, pendingUploadIds, selectedFilter) {
        transferRecords
            .filter { rec ->
                !(rec.direction == TransferDirection.UPLOAD.name && rec.transferId in pendingUploadIds)
            }
            .filter { rec ->
                when (selectedFilter) {
                    TransferFilterChip.ALL -> true
                    TransferFilterChip.ACTIVE -> rec.status == TransferStatus.ACTIVE.name
                    TransferFilterChip.QUEUED -> rec.status == TransferStatus.PENDING.name || rec.status == TransferStatus.PAUSED.name
                    TransferFilterChip.COMPLETED -> rec.status == TransferStatus.COMPLETED.name
                    TransferFilterChip.FAILED -> rec.status == TransferStatus.FAILED.name
                    TransferFilterChip.CANCELLED -> rec.status == TransferStatus.CANCELLED.name
                }
            }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp,
                modifier = Modifier.testTag("transfers_back_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = palette.accent)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Transfer Manager",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${overallStats.activeCount} active • ${overallStats.queuedCount} queued • ${overallStats.completedCount} done",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (overallStats.failedCount > 0) {
                NeuChip(
                    label = "Retry All",
                    selected = false,
                    onClick = onRetryAllFailed,
                    modifier = Modifier.testTag("transfers_retry_all_button")
                )
            }
            NeuChip(
                label = "Clear Done",
                selected = false,
                onClick = onClearCompleted,
                modifier = Modifier.testTag("transfers_clear_done_button")
            )
        }

        // Status filter chips
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 4.dp)
        ) {
            TransferFilterChip.entries.forEach { chip ->
                val count = when (chip) {
                    TransferFilterChip.ALL -> pendingUploads.size + transferRecords.count {
                        !(it.direction == TransferDirection.UPLOAD.name && it.transferId in pendingUploadIds)
                    }
                    TransferFilterChip.ACTIVE -> overallStats.activeCount
                    TransferFilterChip.QUEUED -> overallStats.queuedCount
                    TransferFilterChip.COMPLETED -> overallStats.completedCount
                    TransferFilterChip.FAILED -> overallStats.failedCount
                    TransferFilterChip.CANCELLED -> overallStats.cancelledCount
                }
                val selected = selectedFilter == chip
                NeuChip(
                    label = "${chip.label} ($count)",
                    selected = selected,
                    onClick = { selectedFilter = chip },
                    modifier = Modifier.testTag("transfer_filter_${chip.name.lowercase()}")
                )
            }
        }

        val transfersSession = rememberEntranceSession("transfers_list")
        val historySession = rememberEntranceSession("transfers_history")

        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            if (overallStats.hasInFlightTransfers || overallStats.totalActiveBytes > 0L) {
                item(key = "overall_transfer_stats") {
                    OverallTransferProgressCard(stats = overallStats)
                }
            }

            if (filteredPendingUploads.isNotEmpty()) {
                item(key = "uploads_section_header") {
                    Text(
                        text = "Uploads (${filteredPendingUploads.size})",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.text
                    )
                }
                itemsIndexed(filteredPendingUploads, key = { _, it -> "pending_${it.uploadId}" }) { idx, item ->
                    val rec = recordMap["up_${item.uploadId}"]
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "tr_p_${item.uploadId}",
                            offsetY = TeleVaultMotion.HomeCardRiseDp,
                            startScale = TeleVaultMotion.HomeCardStartScale,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.HomeCardStaggerMs),
                            sessionTracker = transfersSession
                        )
                    } else Modifier
                    Box(modifier = enterMod) {
                        UploadProgressCard(
                            item = item,
                            speedBytesPerSec = rec?.speedBytesPerSec ?: 0L,
                            onRetry = { onRetryUpload(item.uploadId) },
                            onCancel = { onCancelUpload(item.uploadId) }
                        )
                    }
                }
            }

            if (nonPendingRecords.isNotEmpty()) {
                item(key = "transfers_history_header") {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Downloads & Transfer History (${nonPendingRecords.size})",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.text
                    )
                }
                itemsIndexed(nonPendingRecords, key = { _, it -> it.transferId }) { idx, rec ->
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "tr_h_${rec.transferId}",
                            offsetY = TeleVaultMotion.HomeCardRiseDp,
                            startScale = TeleVaultMotion.HomeCardStartScale,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.HomeCardStaggerMs),
                            sessionTracker = historySession
                        )
                    } else Modifier
                    Box(modifier = enterMod) {
                        TransferItemCard(
                            record = rec,
                            onCancel = { onCancelTransfer(rec.transferId) },
                            onRetry = { onRetryTransfer(rec.transferId) }
                        )
                    }
                }
            }

            if (filteredPendingUploads.isEmpty() && nonPendingRecords.isEmpty()) {
                item(key = "empty_transfers") {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .padding(24.dp)
                    ) {
                        Text(
                            text = "No ${selectedFilter.label.lowercase()} transfers.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.mutedText
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DuplicatesScreen(
    scanState: DeviceDuplicateScanState,
    onBack: () -> Unit,
    onStartScan: () -> Unit,
    onCancelScan: () -> Unit,
    onToggleSelect: (String) -> Unit,
    onSelectExtras: () -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSafItems: suspend (List<DeviceDuplicateItem>) -> Unit,
    onMediaStoreDeleted: (List<DeviceDuplicateItem>) -> Unit,
    onNotifyUser: (String) -> Unit,
    onDeleteCloudItems: suspend (List<DeviceDuplicateItem>) -> Unit = {},
    cloudFiles: List<CloudFileEntity> = emptyList(),
    onRequestCloudThumb: (CloudFileEntity) -> Unit = {}
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloudFileById = remember(cloudFiles) { cloudFiles.associateBy { it.internalId } }

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var activeCategory by remember { mutableStateOf(DuplicateCategory.EXACT) }
    var compareTarget by remember { mutableStateOf<Pair<String, List<DeviceDuplicateItem>>?>(null) }
    var pendingMediaItems by remember { mutableStateOf<List<DeviceDuplicateItem>>(emptyList()) }
    var pendingSafItems by remember { mutableStateOf<List<DeviceDuplicateItem>>(emptyList()) }

    val mediaDeleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val mediaSnapshot = pendingMediaItems
        val safSnapshot = pendingSafItems
        pendingMediaItems = emptyList()
        pendingSafItems = emptyList()
        if (result.resultCode == Activity.RESULT_OK) {
            if (mediaSnapshot.isNotEmpty()) {
                onMediaStoreDeleted(mediaSnapshot)
            }
            if (safSnapshot.isNotEmpty()) {
                scope.launch { onDeleteSafItems(safSnapshot) }
            }
        } else {
            onNotifyUser("Duplicate deletion cancelled. No files were deleted.")
        }
    }

    fun executeDelete(selected: List<DeviceDuplicateItem>) {
        if (selected.isEmpty()) return
        val cloudItems = selected.filter { it.sourceType == DeviceDuplicateSourceType.CLOUD }
        val mediaItems = selected.filter { it.sourceType == DeviceDuplicateSourceType.MEDIASTORE }
        val safItems = selected.filter { it.sourceType == DeviceDuplicateSourceType.SAF }

        if (cloudItems.isNotEmpty()) {
            scope.launch { onDeleteCloudItems(cloudItems) }
        }

        if (mediaItems.isNotEmpty()) {
            val mediaUris = mediaItems.map { Uri.parse(it.uriString) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingMediaItems = mediaItems
                pendingSafItems = safItems
                runCatching {
                    val pi = MediaStore.createDeleteRequest(context.contentResolver, mediaUris)
                    mediaDeleteLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }.onFailure { err ->
                    pendingMediaItems = emptyList()
                    pendingSafItems = emptyList()
                    onNotifyUser(err.message ?: "Unable to request media deletion permission")
                }
            } else {
                scope.launch {
                    val deletedMedia = mutableListOf<DeviceDuplicateItem>()
                    var recoverableRequest: RecoverableSecurityException? = null
                    withContext(Dispatchers.IO) {
                        for (item in mediaItems) {
                            try {
                                val rows = context.contentResolver.delete(Uri.parse(item.uriString), null, null)
                                if (rows > 0) deletedMedia.add(item)
                            } catch (se: SecurityException) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && se is RecoverableSecurityException) {
                                    recoverableRequest = se
                                    break
                                }
                            }
                        }
                    }
                    if (safItems.isNotEmpty()) {
                        onDeleteSafItems(safItems)
                    }
                    if (deletedMedia.isNotEmpty()) {
                        onMediaStoreDeleted(deletedMedia)
                    }
                    if (recoverableRequest != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        pendingMediaItems = mediaItems.filterNot { it in deletedMedia }
                        pendingSafItems = emptyList()
                        mediaDeleteLauncher.launch(
                            IntentSenderRequest.Builder(recoverableRequest.userAction.actionIntent.intentSender).build()
                        )
                    }
                }
            }
        } else if (safItems.isNotEmpty()) {
            scope.launch { onDeleteSafItems(safItems) }
        }
    }

    val isScanning = scanState.phase == DeviceDuplicateScanPhase.SCANNING
    val selectedList = scanState.selectedItems

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp,
                modifier = Modifier.testTag("duplicates_back_button")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = palette.accent)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Duplicates",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val headerSub = when {
                    isScanning && scanState.totalCandidates > 0 ->
                        "${scanState.scanStageLabel.ifBlank { "Scanning" }} ${scanState.scannedCandidates}/${scanState.totalCandidates}"
                    isScanning -> scanState.scanStageLabel.ifBlank { "Scanning local & cloud files…" }
                    scanState.totalDuplicateFiles > 0 ->
                        "${scanState.totalGroupsCount} groups • ${scanState.totalDuplicateFiles} duplicates • ${HashUtils.formatBytes(scanState.totalRecoverableBytes)}"
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED && !scanState.hasSelectedFolders ->
                        "Grant photo access or select folders"
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED ->
                        "No duplicates found"
                    else -> "Cloud & local SHA-256, visual & media scan"
                }
                Text(
                    text = headerSub,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isScanning) {
                NeuChip(
                    label = "Cancel",
                    selected = false,
                    onClick = onCancelScan,
                    modifier = Modifier.testTag("duplicates_cancel_button")
                )
            } else {
                NeuCircleButton(
                    onClick = onStartScan,
                    contentDescription = "Scan for duplicates",
                    size = 48.dp,
                    modifier = Modifier.testTag("duplicates_scan_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, tint = palette.accent)
                }
            }
        }

        // Summary stats card when duplicates exist
        if (!isScanning && scanState.totalGroupsCount > 0) {
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .testTag("duplicates_summary_card")
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Text("Groups", fontFamily = RobotoBoldFontFamily, fontSize = 11.sp, color = palette.mutedText)
                        Text("${scanState.totalGroupsCount}", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.text)
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("Duplicates", fontFamily = RobotoBoldFontFamily, fontSize = 11.sp, color = palette.mutedText)
                        Text("${scanState.totalDuplicateFiles}", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.text)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("Recoverable", fontFamily = RobotoBoldFontFamily, fontSize = 11.sp, color = palette.mutedText)
                        Text(HashUtils.formatBytes(scanState.totalRecoverableBytes), fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = palette.accent)
                    }
                }
            }
        }

        // Three clear categories: Exact Duplicates, Similar Photos (>=80%), Potential
        if (!isScanning && (scanState.phase == DeviceDuplicateScanPhase.COMPLETED || scanState.totalGroupsCount > 0)) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .testTag("duplicates_category_tabs")
            ) {
                NeuChip(
                    label = "Exact (${scanState.groups.size})",
                    selected = activeCategory == DuplicateCategory.EXACT,
                    onClick = { activeCategory = DuplicateCategory.EXACT },
                    modifier = Modifier.testTag("duplicates_tab_exact")
                )
                NeuChip(
                    label = "Similar (${scanState.similarGroups.size})",
                    selected = activeCategory == DuplicateCategory.SIMILAR,
                    onClick = { activeCategory = DuplicateCategory.SIMILAR },
                    modifier = Modifier.testTag("duplicates_tab_similar")
                )
                NeuChip(
                    label = "Potential (${scanState.potentialGroups.size})",
                    selected = activeCategory == DuplicateCategory.POTENTIAL,
                    onClick = { activeCategory = DuplicateCategory.POTENTIAL },
                    modifier = Modifier.testTag("duplicates_tab_potential")
                )
            }
        }

        if (isScanning) {
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                val progress = if (scanState.totalCandidates > 0) {
                    (scanState.scannedCandidates.toFloat() / scanState.totalCandidates.toFloat()).coerceIn(0f, 1f)
                } else null
                if (progress != null) {
                    NeuProgressBar(
                        progress = progress,
                        height = 8.dp
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .neuPressed(shape = CircleShape)
                            .clip(CircleShape)
                    ) {
                        LinearProgressIndicator(
                            color = palette.accent,
                            trackColor = Color.Transparent,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        scanState.currentFileName.isNotBlank() && scanState.scanStageLabel.isNotBlank() ->
                            "${scanState.scanStageLabel} (${scanState.currentFileName})"
                        scanState.scanStageLabel.isNotBlank() -> scanState.scanStageLabel
                        else -> "Comparing SHA-256 hashes & visual similarity…"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (scanState.totalGroupsCount > 0 && !isScanning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                if (activeCategory == DuplicateCategory.EXACT && scanState.groups.isNotEmpty()) {
                    NeuPillButton(
                        onClick = if (selectedList.isEmpty()) onSelectExtras else onClearSelection,
                        modifier = Modifier.testTag("duplicates_selection_toggle_button")
                    ) {
                        Text(
                            text = if (selectedList.isEmpty()) "Select all, keep best" else "Clear Selection",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                            fontSize = 12.sp
                        )
                    }
                } else if (selectedList.isNotEmpty()) {
                    NeuPillButton(
                        onClick = onClearSelection,
                        modifier = Modifier.testTag("duplicates_selection_toggle_button")
                    ) {
                        Text(
                            text = "Clear (${selectedList.size})",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.text,
                            fontSize = 12.sp
                        )
                    }
                } else {
                    Text(
                        text = "Review before deleting",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                }
                Spacer(Modifier.weight(1f))
                val deleteEnabled = selectedList.isNotEmpty() && !scanState.isDeleting
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .neuRaised(
                            shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                            fillColor = if (deleteEnabled) palette.errorTint else palette.surface
                        )
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                        .clickable(enabled = deleteEnabled) { showDeleteConfirm = true }
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                        .testTag("duplicates_delete_selected_button")
                ) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = null,
                        tint = if (deleteEnabled) palette.onAccent else palette.mutedText,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (selectedList.isEmpty()) {
                            "Delete"
                        } else {
                            "Delete (${selectedList.size} • ${HashUtils.formatBytes(scanState.selectedBytes)})"
                        },
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (deleteEnabled) palette.onAccent else palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (scanState.errorMessage != null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                    .padding(12.dp)
            ) {
                Text(
                    text = scanState.errorMessage,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.errorTint
                )
            }
        }

        val activeListEmpty = when (activeCategory) {
            DuplicateCategory.EXACT -> scanState.groups.isEmpty()
            DuplicateCategory.SIMILAR -> scanState.similarGroups.isEmpty()
            DuplicateCategory.POTENTIAL -> scanState.potentialGroups.isEmpty()
        }

        when {
            !isScanning && activeListEmpty -> {
                val (emptyTitle, emptySubtitle, actionLabel) = when {
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED && !scanState.hasSelectedFolders ->
                        Triple(
                            "Access Photos or Folders",
                            "Grant gallery photo permission, choose backup folders, or connect Telegram cloud to scan for duplicates.",
                            "Scan Again"
                        )
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED && activeCategory == DuplicateCategory.EXACT ->
                        Triple(
                            "No Exact Duplicates",
                            "No identical files share matching SHA-256 content across your local or cloud storage.",
                            "Scan Again"
                        )
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED && activeCategory == DuplicateCategory.SIMILAR ->
                        Triple(
                            "No Similar Photos Found",
                            "Perceptual hashing (80%+ similarity) did not find bursts, resized copies, or near-identical edits.",
                            "Scan Again"
                        )
                    scanState.phase == DeviceDuplicateScanPhase.COMPLETED && activeCategory == DuplicateCategory.POTENTIAL ->
                        Triple(
                            "No Potential Duplicates",
                            "No matching video, audio, document, archive, or APK candidates require review.",
                            "Scan Again"
                        )
                    scanState.phase == DeviceDuplicateScanPhase.CANCELLED ->
                        Triple(
                            "Scan Cancelled",
                            "Tap below to rescan your photos and backup folders.",
                            "Scan Now"
                        )
                    else ->
                        Triple(
                            "Find Exact & Similar Photos",
                            "Detects identical SHA-256 duplicates plus visually similar bursts, resized copies, and edited shots safely.",
                            "Scan Now"
                        )
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(24.dp)
                ) {
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(24.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 64.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = Icons.Outlined.FileCopy,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(30.dp)
                                )
                            }
                            Spacer(Modifier.height(14.dp))
                            Text(
                                text = emptyTitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = palette.text,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = emptySubtitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = palette.mutedText,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(18.dp))
                            NeuPillButton(
                                onClick = onStartScan,
                                isAccent = true,
                                modifier = Modifier.testTag("duplicates_empty_scan_button")
                            ) {
                                Text(actionLabel, fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.onAccent)
                            }
                        }
                    }
                }
            }

            activeCategory == DuplicateCategory.EXACT -> {
                val dupExactSession = rememberEntranceSession("duplicates_exact")
                val dupExactListState = rememberLazyListState()
                val dupExactBounds = remember { DragSelectBoundsRegistry() }
                val orderedExactKeys = remember(scanState.groups) {
                    scanState.groups.flatMap { g -> g.items.map { it.key } }
                }
                LazyColumn(
                    state = dupExactListState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .dragSelectForGroupedList(
                            listState = dupExactListState,
                            boundsRegistry = dupExactBounds,
                            orderedSelectableKeysProvider = { orderedExactKeys },
                            selectedKeysProvider = { scanState.selectedKeys },
                            onToggleKey = onToggleSelect,
                            resetKey = "exact_${scanState.groups.size}",
                            bottomInsetDp = 32.dp
                        )
                        .testTag("duplicates_exact_list")
                ) {
                    itemsIndexed(
                        items = scanState.groups,
                        key = { _, it -> "${it.sha256Hash}_${it.fileSize}" }
                    ) { idx, group ->
                        val unselectedInGroup = group.items.count { it.key !in scanState.selectedKeys }
                        val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                            Modifier.teleVaultEnter(
                                entranceKey = "dup_${group.sha256Hash}_${group.fileSize}",
                                offsetY = TeleVaultMotion.HomeCardRiseDp,
                                startScale = TeleVaultMotion.HomeCardStartScale,
                                delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.HomeCardStaggerMs),
                                sessionTracker = dupExactSession
                            )
                        } else Modifier
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(enterMod)
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${group.items.size} identical copies • ${HashUtils.formatBytes(group.fileSize)} each",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = palette.text,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "SHA-256 exact match • ${HashUtils.formatBytes(group.reclaimableBytes)} reclaimable",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = palette.mutedText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (group.items.any { it.isImage }) {
                                        NeuChip(
                                            label = "Compare",
                                            selected = false,
                                            onClick = { compareTarget = "Exact Duplicate (${group.items.size})" to group.items },
                                            modifier = Modifier.testTag("duplicate_compare_${group.sha256Hash.take(8)}")
                                        )
                                    }
                                }

                                group.items.forEachIndexed { idx, item ->
                                    key(item.key) {
                                        val checked = item.key in scanState.selectedKeys
                                        val canSelect = DeviceDuplicateLogic.canSelectItem(group, item.key, scanState.selectedKeys)
                                        val isProtectedLastCopy = !checked && unselectedInGroup <= 1
                                        DuplicateGroupItemRow(
                                            item = item,
                                            cloudFile = item.cloudInternalId?.let { cloudFileById[it] },
                                            onRequestCloudThumb = onRequestCloudThumb,
                                            indexInGroup = idx,
                                            checked = checked,
                                            canSelect = canSelect,
                                            isProtectedLastCopy = isProtectedLastCopy,
                                            bestBadgeLabel = "Best / Original",
                                            onToggle = {
                                                if (checked || canSelect) {
                                                    onToggleSelect(item.key)
                                                } else {
                                                    onNotifyUser("At least one copy in each group must be kept.")
                                                }
                                            },
                                            onCompare = {
                                                compareTarget = "Exact Duplicate (${group.items.size})" to group.items
                                            },
                                            boundsModifier = Modifier.registerDragSelectBounds(dupExactBounds, item.key)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            activeCategory == DuplicateCategory.SIMILAR -> {
                val dupSimilarListState = rememberLazyListState()
                val dupSimilarBounds = remember { DragSelectBoundsRegistry() }
                val orderedSimilarKeys = remember(scanState.similarGroups) {
                    scanState.similarGroups.flatMap { g -> g.items.map { it.key } }
                }
                LazyColumn(
                    state = dupSimilarListState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .dragSelectForGroupedList(
                            listState = dupSimilarListState,
                            boundsRegistry = dupSimilarBounds,
                            orderedSelectableKeysProvider = { orderedSimilarKeys },
                            selectedKeysProvider = { scanState.selectedKeys },
                            onToggleKey = onToggleSelect,
                            resetKey = "similar_${scanState.similarGroups.size}",
                            bottomInsetDp = 32.dp
                        )
                        .testTag("duplicates_similar_list")
                ) {
                    item {
                        Text(
                            text = "Similar photos are never auto-selected. Compare resolution and framing before deleting.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    items(
                        items = scanState.similarGroups,
                        key = { it.groupId }
                    ) { group ->
                        val unselectedInGroup = group.items.count { it.key !in scanState.selectedKeys }
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${group.items.size} similar photos • ${group.averageSimilarityPercent}% match",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = palette.text,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "Up to ${HashUtils.formatBytes(group.reclaimableBytes)} reclaimable • highest resolution kept first",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = palette.mutedText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    NeuChip(
                                        label = "Compare",
                                        selected = false,
                                        onClick = {
                                            compareTarget = "${group.averageSimilarityPercent}% Similar (${group.items.size})" to group.items
                                        },
                                        modifier = Modifier.testTag("similar_compare_${group.groupId}")
                                    )
                                }

                                group.items.forEachIndexed { idx, item ->
                                    key(item.key) {
                                        val checked = item.key in scanState.selectedKeys
                                        val canSelect = DeviceDuplicateLogic.canSelectSimilarItem(group, item.key, scanState.selectedKeys)
                                        val isProtectedLastCopy = !checked && unselectedInGroup <= 1
                                        DuplicateGroupItemRow(
                                            item = item,
                                            cloudFile = item.cloudInternalId?.let { cloudFileById[it] },
                                            onRequestCloudThumb = onRequestCloudThumb,
                                            indexInGroup = idx,
                                            checked = checked,
                                            canSelect = canSelect,
                                            isProtectedLastCopy = isProtectedLastCopy,
                                            bestBadgeLabel = "Best Quality",
                                            onToggle = {
                                                if (checked || canSelect) {
                                                    onToggleSelect(item.key)
                                                } else {
                                                    onNotifyUser("At least one photo in each group must be kept.")
                                                }
                                            },
                                            onCompare = {
                                                compareTarget = "${group.averageSimilarityPercent}% Similar (${group.items.size})" to group.items
                                            },
                                            boundsModifier = Modifier.registerDragSelectBounds(dupSimilarBounds, item.key)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            else -> {
                val dupPotentialListState = rememberLazyListState()
                val dupPotentialBounds = remember { DragSelectBoundsRegistry() }
                val orderedPotentialKeys = remember(scanState.potentialGroups) {
                    scanState.potentialGroups.flatMap { g -> g.items.map { it.key } }
                }
                LazyColumn(
                    state = dupPotentialListState,
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .dragSelectForGroupedList(
                            listState = dupPotentialListState,
                            boundsRegistry = dupPotentialBounds,
                            orderedSelectableKeysProvider = { orderedPotentialKeys },
                            selectedKeysProvider = { scanState.selectedKeys },
                            onToggleKey = onToggleSelect,
                            resetKey = "potential_${scanState.potentialGroups.size}",
                            bottomInsetDp = 32.dp
                        )
                        .testTag("duplicates_potential_list")
                ) {
                    item {
                        Text(
                            text = "Potential duplicates are never auto-selected. Review details before deleting.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        )
                    }
                    items(
                        items = scanState.potentialGroups,
                        key = { it.groupId }
                    ) { group ->
                        val unselectedInGroup = group.items.count { it.key !in scanState.selectedKeys }
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    Text(
                                        text = "${group.items.size} ${group.fileTypeLabel} items • ${HashUtils.formatBytes(group.reclaimableBytes)} reclaimable",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = group.reason,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = palette.mutedText,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                group.items.forEachIndexed { idx, item ->
                                    key(item.key) {
                                        val checked = item.key in scanState.selectedKeys
                                        val canSelect = DeviceDuplicateLogic.canSelectPotentialItem(group, item.key, scanState.selectedKeys)
                                        val isProtectedLastCopy = !checked && unselectedInGroup <= 1
                                        DuplicateGroupItemRow(
                                            item = item,
                                            cloudFile = item.cloudInternalId?.let { cloudFileById[it] },
                                            onRequestCloudThumb = onRequestCloudThumb,
                                            indexInGroup = idx,
                                            checked = checked,
                                            canSelect = canSelect,
                                            isProtectedLastCopy = isProtectedLastCopy,
                                            bestBadgeLabel = "Recommended Keep",
                                            onToggle = {
                                                if (checked || canSelect) {
                                                    onToggleSelect(item.key)
                                                } else {
                                                    onNotifyUser("At least one copy in each group must be kept.")
                                                }
                                            },
                                            onCompare = {
                                                if (group.items.any { it.isImage }) {
                                                    compareTarget = "Potential Duplicate (${group.items.size})" to group.items
                                                }
                                            },
                                            boundsModifier = Modifier.registerDragSelectBounds(dupPotentialBounds, item.key)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    compareTarget?.let { (title, itemsToCompare) ->
        DuplicateCompareDialog(
            title = title,
            items = itemsToCompare,
            cloudFileById = cloudFileById,
            onRequestCloudThumb = onRequestCloudThumb,
            selectedKeys = scanState.selectedKeys,
            onToggleSelect = { key ->
                val exact = scanState.groups.find { g -> g.items.any { it.key == key } }
                val sim = scanState.similarGroups.find { g -> g.items.any { it.key == key } }
                val pot = scanState.potentialGroups.find { g -> g.items.any { it.key == key } }
                val allowedInExact = exact == null || DeviceDuplicateLogic.canSelectItem(exact, key, scanState.selectedKeys)
                val allowedInSimilar = sim == null || DeviceDuplicateLogic.canSelectSimilarItem(sim, key, scanState.selectedKeys)
                val allowedInPot = pot == null || DeviceDuplicateLogic.canSelectPotentialItem(pot, key, scanState.selectedKeys)
                val canToggleOn = (key in scanState.selectedKeys) || ((exact != null || sim != null || pot != null) && allowedInExact && allowedInSimilar && allowedInPot)
                if (canToggleOn) onToggleSelect(key) else onNotifyUser("At least one copy must be kept.")
            },
            onDismiss = { compareTarget = null }
        )
    }

    if (showDeleteConfirm && selectedList.isNotEmpty()) {
        val cloudCount = selectedList.count { it.sourceType == DeviceDuplicateSourceType.CLOUD }
        val localCount = selectedList.size - cloudCount
        val confirmSubtitle = when {
            cloudCount > 0 && localCount > 0 ->
                "$localCount local file(s) will be deleted and $cloudCount cloud duplicate(s) moved to Recycle Bin (${HashUtils.formatBytes(scanState.selectedBytes)})."
            cloudCount > 0 ->
                "$cloudCount selected cloud duplicate(s) totaling ${HashUtils.formatBytes(scanState.selectedBytes)} will be moved to Recycle Bin."
            else ->
                "$localCount selected local file(s) totaling ${HashUtils.formatBytes(scanState.selectedBytes)} will be deleted from this device."
        }
        val safetyNote = if (cloudCount > 0) {
            "At least one copy in every group is kept. Cloud duplicates can be restored from Recycle Bin."
        } else {
            "At least one copy in every group is kept, and your Telegram cloud backups will NOT be deleted."
        }
        NeuDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Delete ${selectedList.size} selected file(s)?"
        ) {
            Text(
                text = confirmSubtitle,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.text
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = safetyNote,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.mutedText)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                        .background(palette.errorTint)
                        .clickable {
                            showDeleteConfirm = false
                            executeDelete(selectedList)
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .testTag("confirm_delete_duplicates_button")
                ) {
                    Text(
                        text = if (cloudCount > 0 && localCount == 0) "Delete Cloud Copies" else "Delete Selected",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.onAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun resolveDuplicatePreviewData(
    item: DeviceDuplicateItem,
    cloudFile: CloudFileEntity?,
    sizePx: Int
): Pair<Any?, String?> {
    val fileCandidates = listOfNotNull(
        cloudFile?.localCachedPath,
        cloudFile?.thumbnailLocalPath,
        item.localFilePath,
        item.thumbnailPath
    )
    for (path in fileCandidates) {
        if (path.isNotBlank()) {
            val f = File(path)
            if (f.exists() && f.length() > 0L) {
                return f to "file://${f.absolutePath}|${f.length()}|${f.lastModified()}|$sizePx"
            }
        }
    }
    if (item.sourceType == DeviceDuplicateSourceType.MEDIASTORE && item.uriString.isNotBlank()) {
        val parsedUri = runCatching { Uri.parse(item.uriString) }.getOrNull()
        val mediaId = parsedUri?.let { runCatching { ContentUris.parseId(it) }.getOrNull() }
        if (mediaId != null && mediaId > 0L) {
            val req = DeviceMediaThumbnailRequest(
                uniqueKey = item.key,
                mediaStoreId = mediaId,
                contentUriString = item.uriString,
                isVideo = item.isVideo,
                dateModifiedSec = (item.dateModifiedMs / 1000L).coerceAtLeast(0L),
                sizeBytes = item.sizeBytes,
                widthPx = sizePx,
                heightPx = sizePx
            )
            return req to "ms|${item.key}|${item.dateModifiedMs}|${item.sizeBytes}|$sizePx"
        }
        if (parsedUri != null) {
            return parsedUri to "uri|${item.uriString}|$sizePx"
        }
    }
    if (item.uriString.isNotBlank() && !item.uriString.startsWith("cloud://")) {
        val parsedUri = runCatching { Uri.parse(item.uriString) }.getOrNull()
        if (parsedUri != null) {
            return parsedUri to "uri|${item.uriString}|$sizePx"
        }
    }
    return null to null
}

@Composable
private fun DuplicateGroupItemRow(
    item: DeviceDuplicateItem,
    cloudFile: CloudFileEntity?,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    indexInGroup: Int,
    checked: Boolean,
    canSelect: Boolean,
    isProtectedLastCopy: Boolean,
    bestBadgeLabel: String,
    onToggle: () -> Unit,
    onCompare: () -> Unit,
    boundsModifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    val (previewData, previewCacheKey) = remember(
        item.key,
        item.uriString,
        item.localFilePath,
        item.thumbnailPath,
        cloudFile?.localCachedPath,
        cloudFile?.thumbnailLocalPath
    ) {
        resolveDuplicatePreviewData(item, cloudFile, 240)
    }

    LaunchedEffect(cloudFile?.internalId, cloudFile?.thumbnailLocalPath, cloudFile?.localCachedPath) {
        if (cloudFile != null && previewData == null && (item.isImage || item.isVideo)) {
            onRequestCloudThumb(cloudFile)
        }
    }

    var thumbFailed by remember(item.key, previewCacheKey) { mutableStateOf(false) }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(boundsModifier)
            .then(
                if (checked) {
                    Modifier.neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                } else {
                    Modifier.background(palette.surfaceMuted.copy(alpha = 0.45f), RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                }
            )
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(onClick = onToggle)
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("duplicate_item_${item.displayName}")
    ) {
        Checkbox(
            checked = checked,
            enabled = checked || canSelect,
            colors = CheckboxDefaults.colors(
                checkedColor = palette.accent,
                uncheckedColor = palette.mutedText,
                checkmarkColor = palette.onAccent
            ),
            onCheckedChange = { onToggle() }
        )
        val showPreviewThumb = !thumbFailed && previewData != null && (item.isImage || item.isVideo)
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                .clickable(onClick = onCompare)
        ) {
            if (showPreviewThumb) {
                val thumbRequest = remember(item.key, previewCacheKey) {
                    ImageRequest.Builder(context)
                        .data(previewData)
                        .memoryCacheKey(previewCacheKey)
                        .diskCacheKey(previewCacheKey)
                        .size(240, 240)
                        .crossfade(false)
                        .build()
                }
                CoverThumb(
                    model = thumbRequest,
                    cacheKey = previewCacheKey ?: item.key,
                    contentDescription = item.displayName,
                    outerRadius = TeleVaultTheme.Radii.Thumbnail,
                    gap = 0.dp,
                    showShadow = false,
                    onError = { thumbFailed = true },
                    modifier = Modifier.fillMaxSize(),
                    placeholder = {
                        Icon(
                            imageVector = fileTypeIcon(item.mimeType),
                            contentDescription = item.displayName,
                            tint = palette.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    badge = if (item.mimeType.startsWith("video/", ignoreCase = true)) {
                        {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .background(palette.surface.copy(alpha = 0.85f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Video",
                                    tint = palette.text,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    } else null
                )
            } else {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(palette.surfaceMuted)
                ) {
                    Icon(
                        imageVector = fileTypeIcon(item.mimeType),
                        contentDescription = item.displayName,
                        tint = palette.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.displayName,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val detailParts = buildList {
                add(item.fileTypeLabel)
                if (item.width > 0 && item.height > 0) add(item.resolutionLabel)
                add(HashUtils.formatBytes(item.sizeBytes))
                add(item.backupStatusLabel)
                if (item.folderName.isNotBlank() && item.folderName != "Cloud") add(item.folderName)
            }.joinToString(" • ")
            Text(
                text = detailParts,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val dateText = if (item.dateModifiedMs > 0L) {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                    .format(Date(item.dateModifiedMs))
            } else {
                "Unknown date"
            }
            Text(
                text = buildString {
                    append(dateText)
                    when {
                        checked -> append(" • Selected to delete")
                        isProtectedLastCopy -> append(" • Kept")
                        indexInGroup == 0 -> append(" • $bestBadgeLabel")
                    }
                },
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = when {
                    checked -> palette.errorTint
                    isProtectedLastCopy || indexInGroup == 0 -> palette.accent
                    else -> palette.mutedText
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(4.dp))
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        if (item.isBackedUp) palette.accent.copy(alpha = 0.14f)
                        else palette.mutedText.copy(alpha = 0.14f)
                    )
                    .padding(horizontal = 7.dp, vertical = 2.dp)
                    .testTag("duplicate_backup_status_${item.displayName}")
            ) {
                Text(
                    text = if (item.isBackedUp) "Backed up" else "Not backed up",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = if (item.isBackedUp) palette.accent else palette.mutedText,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun DuplicateCompareDialog(
    title: String,
    items: List<DeviceDuplicateItem>,
    cloudFileById: Map<String, CloudFileEntity>,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    selectedKeys: Set<String>,
    onToggleSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            items.forEachIndexed { idx, item ->
                key(item.key) {
                    val isSelected = item.key in selectedKeys
                    val cloudFile = item.cloudInternalId?.let { cloudFileById[it] }
                    val (previewData, previewCacheKey) = remember(
                        item.key,
                        item.uriString,
                        item.localFilePath,
                        item.thumbnailPath,
                        cloudFile?.localCachedPath,
                        cloudFile?.thumbnailLocalPath
                    ) {
                        resolveDuplicatePreviewData(item, cloudFile, 480)
                    }
                    LaunchedEffect(cloudFile?.internalId, cloudFile?.thumbnailLocalPath, cloudFile?.localCachedPath) {
                        if (cloudFile != null && previewData == null && (item.isImage || item.isVideo)) {
                            onRequestCloudThumb(cloudFile)
                        }
                    }
                    var thumbFailed by remember(item.key, previewCacheKey) { mutableStateOf(false) }

                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .width(180.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surfaceMuted.copy(alpha = 0.55f))
                            .padding(8.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                                .background(palette.background)
                        ) {
                            if (!thumbFailed && previewData != null && (item.isImage || item.isVideo)) {
                                val req = remember(item.key, previewCacheKey) {
                                    ImageRequest.Builder(context)
                                        .data(previewData)
                                        .memoryCacheKey(previewCacheKey)
                                        .diskCacheKey(previewCacheKey)
                                        .size(480, 480)
                                        .crossfade(false)
                                        .build()
                                }
                                AsyncImage(
                                    model = req,
                                    contentDescription = item.displayName,
                                    contentScale = ContentScale.Crop,
                                    onError = { thumbFailed = true },
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = fileTypeIcon(item.mimeType),
                                    contentDescription = item.displayName,
                                    tint = palette.accent,
                                    modifier = Modifier.size(36.dp)
                                )
                            }
                        }
                    Text(
                        text = if (idx == 0) "Best Quality • Original" else "Copy #${idx + 1}",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (idx == 0) palette.accent else palette.mutedText
                    )
                    Text(
                        text = item.displayName,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${item.resolutionLabel} • ${HashUtils.formatBytes(item.sizeBytes)}",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.mutedText,
                        maxLines = 1
                    )
                    Text(
                        text = item.folderName,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        color = palette.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(
                                if (item.isBackedUp) palette.accent.copy(alpha = 0.14f)
                                else palette.mutedText.copy(alpha = 0.14f)
                            )
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = if (item.isBackedUp) "Backed up" else "Not backed up",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            color = if (item.isBackedUp) palette.accent else palette.mutedText,
                            maxLines = 1
                        )
                    }
                    NeuPillButton(
                        onClick = { onToggleSelect(item.key) },
                        isAccent = isSelected,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("compare_toggle_${item.displayName}")
                    ) {
                        Text(
                            text = if (isSelected) "Marked to delete" else "Keep this photo",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = if (isSelected) palette.onAccent else palette.text,
                            maxLines = 1
                        )
                    }
                }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        NeuPillButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Done", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RecycleBinScreen(
    deletedFiles: List<CloudFileEntity>,
    onBack: () -> Unit,
    onRestoreFiles: (List<String>) -> Unit,
    onPermanentDelete: (List<String>) -> Unit,
    onEmptyBin: () -> Unit,
    onRequestCloudThumb: (CloudFileEntity) -> Unit = {}
) {
    val palette = LocalVaultColors.current
    val context = LocalContext.current
    var showEmptyConfirm by remember { mutableStateOf(false) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var previewFile by remember { mutableStateOf<CloudFileEntity?>(null) }
    val isSelectionMode = selectedIds.isNotEmpty()

    BackHandler(enabled = isSelectionMode || previewFile != null) {
        if (previewFile != null) {
            previewFile = null
        } else {
            selectedIds = emptySet()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .testTag("recycle_bin_screen")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = {
                    if (isSelectionMode) selectedIds = emptySet() else onBack()
                },
                contentDescription = if (isSelectionMode) "Close selection" else "Back",
                size = 48.dp,
                modifier = Modifier.testTag("recycle_bin_back_button")
            ) {
                Icon(
                    imageVector = if (isSelectionMode) Icons.Default.Close else Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = palette.accent
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isSelectionMode) "${selectedIds.size} selected" else "Trash",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${deletedFiles.size} ${if (deletedFiles.size == 1) "item" else "items"}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = palette.mutedText,
                    modifier = Modifier.testTag("recycle_bin_count_subtitle")
                )
            }
            if (deletedFiles.isNotEmpty()) {
                if (isSelectionMode) {
                    NeuChip(
                        label = if (selectedIds.size == deletedFiles.size) "Deselect" else "All",
                        selected = false,
                        onClick = {
                            selectedIds = if (selectedIds.size == deletedFiles.size) {
                                emptySet()
                            } else {
                                deletedFiles.map { it.internalId }.toSet()
                            }
                        },
                        modifier = Modifier.testTag("recycle_bin_select_all_button")
                    )
                    NeuChip(
                        label = "Restore",
                        selected = true,
                        onClick = {
                            val targets = selectedIds.toList()
                            selectedIds = emptySet()
                            onRestoreFiles(targets)
                        },
                        modifier = Modifier.testTag("recycle_bin_restore_selected_button")
                    )
                    NeuChip(
                        label = "Delete",
                        selected = false,
                        onClick = { showBatchDeleteConfirm = true },
                        modifier = Modifier.testTag("recycle_bin_delete_selected_button")
                    )
                } else {
                    NeuChip(
                        label = "Select",
                        selected = false,
                        onClick = {
                            if (deletedFiles.isNotEmpty()) selectedIds = setOf(deletedFiles.first().internalId)
                        },
                        modifier = Modifier.testTag("recycle_bin_select_mode_button")
                    )
                    NeuChip(
                        label = "Empty",
                        selected = false,
                        onClick = { showEmptyConfirm = true },
                        modifier = Modifier.testTag("recycle_bin_empty_button")
                    )
                }
            }
        }

        if (deletedFiles.isEmpty()) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 32.dp)
                    .testTag("recycle_bin_empty_state")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(164.dp)
                        .neuRaised(
                            shape = CircleShape,
                            fillColor = palette.surface,
                            shadowOffset = TeleVaultTheme.Shadows.PieOuterOffset,
                            blurRadius = TeleVaultTheme.Shadows.PieOuterBlur
                        )
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(110.dp)
                            .neuPressed(
                                shape = CircleShape,
                                fillColor = palette.surface,
                                shadowOffset = TeleVaultTheme.Shadows.PieTrackOffset,
                                blurRadius = TeleVaultTheme.Shadows.PieTrackBlur
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = "Trash is empty",
                            tint = palette.accent,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }
                Spacer(Modifier.height(28.dp))
                Text(
                    text = "Trash is empty",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "Deleted files stay here until you remove them for good.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 14.5.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp
                )
            }
        } else {
            val trashGridState = rememberLazyGridState()
            val trashDragActive = remember { BooleanArray(1) }
            val orderedTrashIds = remember(deletedFiles) { deletedFiles.map { it.internalId } }
            LazyVerticalGrid(
                state = trashGridState,
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 32.dp),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .dragSelectForGrid(
                        gridState = trashGridState,
                        orderedSelectableKeysProvider = { orderedTrashIds },
                        selectedKeysProvider = { selectedIds },
                        isSelectionModeProvider = { isSelectionMode },
                        onSelectionChanged = { selectedIds = it },
                        onDragSelectActiveChanged = { trashDragActive[0] = it },
                        bottomInsetDp = 32.dp,
                        checkboxCorner = DragSelectCheckboxCorner.TOP_END,
                        checkboxHitZoneDp = 44.dp,
                        enableHorizontalSwipeInSelectionMode = true
                    )
                    .testTag("recycle_bin_grid")
            ) {
                itemsIndexed(deletedFiles, key = { _, it -> it.internalId }) { _, file ->
                    val isSelected = file.internalId in selectedIds
                    val thumbFile = rememberVerifiedMediaFile(
                        identityKey = "${file.internalId}|${file.versionNumber}|${file.fileSize}",
                        file.thumbnailLocalPath,
                        if (file.isImage || file.isVideo) file.localCachedPath else null
                    )
                    LaunchedEffect(file.internalId, thumbFile?.absolutePath) {
                        if (thumbFile == null && (file.isImage || file.isVideo)) {
                            onRequestCloudThumb(file)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(if (isSelected) 8.dp else 4.dp))
                            .background(if (isSelected) palette.accent.copy(alpha = 0.25f) else palette.surfaceMuted)
                            .combinedClickable(
                                onClick = {
                                    if (isSelectionMode) {
                                        selectedIds = if (isSelected) selectedIds - file.internalId else selectedIds + file.internalId
                                    } else {
                                        previewFile = file
                                    }
                                },
                                onLongClick = {
                                    if (!trashDragActive[0]) {
                                        selectedIds = if (isSelected) selectedIds - file.internalId else selectedIds + file.internalId
                                    }
                                }
                            )
                            .testTag("trash_tile_${file.originalFilename}")
                    ) {
                        var thumbLoadFailed by remember(file.internalId, thumbFile?.absolutePath) {
                            mutableStateOf(false)
                        }
                        if (thumbFile != null && !thumbLoadFailed && (file.isImage || file.isVideo)) {
                            AsyncImage(
                                model = ImageRequest.Builder(context)
                                    .data(thumbFile)
                                    .crossfade(false)
                                    .size(360, 360)
                                    .build(),
                                contentDescription = file.originalFilename,
                                contentScale = ContentScale.Crop,
                                onError = { thumbLoadFailed = true },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(6.dp)
                            ) {
                                Icon(
                                    imageVector = fileTypeIcon(file.mimeType),
                                    contentDescription = file.originalFilename,
                                    tint = palette.accent,
                                    modifier = Modifier.size(28.dp)
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = file.originalFilename,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        if (file.isVideo) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(palette.surface.copy(alpha = 0.85f))
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = "Video",
                                    tint = palette.text,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }

                        if (isSelected) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(4.dp)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(palette.accent)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Selected",
                                    tint = palette.onAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    previewFile?.let { target ->
        val previewThumb = rememberVerifiedMediaFile(
            identityKey = "prev_${target.internalId}|${target.versionNumber}",
            target.thumbnailLocalPath,
            target.localCachedPath
        )
        NeuDialog(
            onDismissRequest = { previewFile = null },
            title = "Trash Preview"
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                if (previewThumb != null && (target.isImage || target.isVideo)) {
                    AsyncImage(
                        model = ImageRequest.Builder(context)
                            .data(previewThumb)
                            .crossfade(false)
                            .size(720, 720)
                            .build(),
                        contentDescription = target.originalFilename,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                            .background(palette.background)
                    )
                } else {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                            .background(palette.surfaceMuted)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                imageVector = fileTypeIcon(target.mimeType),
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(40.dp)
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = target.originalFilename,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Text(
                    text = target.originalFilename,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val details = buildList {
                    add(HashUtils.formatBytes(target.fileSize))
                    if (target.mediaWidth > 0 && target.mediaHeight > 0) {
                        add("${target.mediaWidth}×${target.mediaHeight}")
                    }
                    if (target.durationSeconds > 0) {
                        val m = target.durationSeconds / 60
                        val s = target.durationSeconds % 60
                        add("%d:%02d".format(m, s))
                    }
                    target.deletedAt?.let {
                        add("Trashed ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))}")
                    }
                }.joinToString(" • ")

                Text(
                    text = details,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText
                )

                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuPillButton(
                        onClick = {
                            val id = target.internalId
                            previewFile = null
                            onRestoreFiles(listOf(id))
                        },
                        isAccent = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trash_preview_restore_button")
                    ) {
                        Icon(Icons.Default.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Restore", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold)
                    }
                    NeuPillButton(
                        onClick = {
                            val id = target.internalId
                            previewFile = null
                            onPermanentDelete(listOf(id))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("trash_preview_delete_button")
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = null, tint = palette.errorTint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Delete", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.errorTint)
                    }
                }
            }
        }
    }

    if (showBatchDeleteConfirm) {
        NeuDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = "Delete ${selectedIds.size} item(s) forever?"
        ) {
            Text(
                text = "This permanently removes the selected ${selectedIds.size} file(s) and their Telegram messages. This cannot be undone.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showBatchDeleteConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.mutedText)
                }
                NeuPillButton(
                    onClick = {
                        val targets = selectedIds.toList()
                        selectedIds = emptySet()
                        showBatchDeleteConfirm = false
                        onPermanentDelete(targets)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Delete Forever", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.errorTint)
                }
            }
        }
    }

    if (showEmptyConfirm) {
        NeuDialog(
            onDismissRequest = { showEmptyConfirm = false },
            title = "Empty Recycle Bin?"
        ) {
            Text(
                text = "This permanently deletes all ${deletedFiles.size} file(s) and their Telegram channel messages. This cannot be undone.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showEmptyConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.mutedText)
                }
                NeuPillButton(
                    onClick = {
                        onEmptyBin()
                        showEmptyConfirm = false
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Delete Forever", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.errorTint)
                }
            }
        }
    }
}

@Composable
fun AnalyticsScreen(
    summary: StorageAnalyticsSummary,
    onBack: () -> Unit,
    onOpenDuplicates: () -> Unit,
    onClearCache: () -> Unit,
    onOpenViewer: (String) -> Unit = {}
) {
    val palette = LocalVaultColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = palette.accent)
            }
            Text(
                text = "Storage",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text,
                modifier = Modifier.weight(1f)
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp)
        ) {
            val analyticsSession = rememberEntranceSession("analytics_cards")
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "an_0",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(0, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = analyticsSession
                    )
            ) {
                Text(
                    text = "Total Indexed Telegram Content",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${HashUtils.formatBytes(summary.totalIndexedBytes)} • ${summary.totalIndexedFiles} file(s)",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Note: Telegram channels do not impose a fixed storage quota bar, so usage reflects actual files indexed inside your channel.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
            }

            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "an_1",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(1, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = analyticsSession
                    )
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Used Space by Category",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.text
                    )
                    val maxBytes = summary.totalIndexedBytes.coerceAtLeast(1L)
                    AnalyticsBarRow("Photos (${summary.photoCount})", summary.photoBytes, maxBytes, palette.accent)
                    AnalyticsBarRow("Videos (${summary.videoCount})", summary.videoBytes, maxBytes, palette.videosColor)
                    AnalyticsBarRow("Documents (${summary.documentCount})", summary.documentBytes, maxBytes, palette.docsColor)
                    AnalyticsBarRow("Others (${summary.othersCount})", summary.othersBytes, maxBytes, palette.othersColor)
                    AnalyticsBarRow("Private Vault (${summary.vaultCount})", summary.vaultBytes, maxBytes, palette.accent)
                    AnalyticsBarRow("Recycle Bin (${summary.recycleBinCount})", summary.recycleBinBytes, maxBytes, palette.mutedText)
                }
            }

            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "an_2",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(2, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = analyticsSession
                    )
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Largest Files",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.text
                    )
                    if (summary.largestFiles.isEmpty()) {
                        Text(
                            text = "No backed-up files indexed yet.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText
                        )
                    } else {
                        summary.largestFiles.forEach { file ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    .clickable { onOpenViewer(file.internalId) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = fileTypeIcon(file.mimeType),
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.originalFilename,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = HashUtils.formatBytes(file.fileSize),
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = palette.mutedText
                                    )
                                }
                            }
                        }
                    }
                }
            }

            NeuCard(cornerRadius = TeleVaultTheme.Radii.Card, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Device Cache & Transfers",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = palette.text
                    )
                    Text(
                        text = "Offline pinned files: ${summary.offlinePinnedCount} (${HashUtils.formatBytes(summary.offlinePinnedBytes)})",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                    Text(
                        text = "Total device cache on disk: ${HashUtils.formatBytes(summary.localCacheBytes)}",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                    Text(
                        text = "Completed transfers: ${summary.completedUploadsCount} uploads • ${summary.completedDownloadsCount} downloads",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 6.dp)
                    ) {
                        NeuPillButton(
                            onClick = onClearCache,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Clear Cache", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        NeuPillButton(
                            onClick = onOpenDuplicates,
                            isAccent = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Duplicates (${summary.duplicateGroupsCount})", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.onAccent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnalyticsBarRow(
    label: String,
    bytes: Long,
    totalBytes: Long,
    indicatorColor: Color
) {
    val palette = LocalVaultColors.current
    val ratio = (bytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
    Column {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.text
            )
            Text(
                text = HashUtils.formatBytes(bytes),
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.mutedText
            )
        }
        Spacer(Modifier.height(4.dp))
        NeuProgressBar(
            progress = ratio,
            height = 7.dp,
            indicatorColor = indicatorColor
        )
    }
}

@Composable
fun OfflineManagerScreen(
    offlineFiles: List<CloudFileEntity>,
    onBack: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onRemoveLocalCopyOnly: (String) -> Unit
) {
    val palette = LocalVaultColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, tint = palette.accent)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Offline Files",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text
                )
                Text(
                    text = "${offlineFiles.size} file(s) • ${HashUtils.formatBytes(offlineFiles.sumOf { it.fileSize })}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText
                )
            }
        }

        if (offlineFiles.isEmpty()) {
            EmptyCloudState(
                title = "No Offline Files Pinned",
                subtitle = "Download any file or folder offline from Drive or Photos to access it without internet.",
                modifier = Modifier.weight(1f)
            )
        } else {
            val offlineSession = rememberEntranceSession("offline_manager_list")
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
            ) {
                itemsIndexed(offlineFiles, key = { _, it -> it.internalId }) { idx, file ->
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "off_${file.internalId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = offlineSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        onClick = { onOpenViewer(file.internalId) },
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 44.dp) {
                                Icon(Icons.Default.OfflinePin, null, tint = palette.accent)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.originalFilename,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = HashUtils.formatBytes(file.fileSize),
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.mutedText
                                )
                            }
                            IconButton(
                                onClick = { onRemoveLocalCopyOnly(file.internalId) },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.CloudOff, contentDescription = "Remove local copy only", tint = palette.mutedText)
                            }
                        }
                    }
                }
            }
        }
    }
}
