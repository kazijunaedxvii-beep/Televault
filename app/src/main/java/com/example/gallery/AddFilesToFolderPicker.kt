package com.example.gallery

import android.net.Uri
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.database.CloudFileEntity
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.RobotoLightFontFamily
import com.example.core.util.MediaIdentityUtils
import com.example.core.util.rememberVerifiedMediaFile
import com.example.storage.ThumbnailCacheKeyBuilder
import com.example.ui.theme.TeleVaultTheme
import java.util.Locale

enum class FolderPickerSourceFilter(val label: String) {
    ALL("All"),
    CLOUD("Cloud / Backed Up"),
    ON_DEVICE("On Device")
}

enum class FolderPickerMediaCategory(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    DOCUMENTS("Docs")
}

enum class FolderPickerSortOption(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    NAME_ASC("Name"),
    SIZE_DESC("Size")
}

/**
 * Lightweight picker item backed strictly by local Room index rows or MediaStore metadata.
 * Never triggers full-file downloads when browsing, filtering, sorting, or linking.
 */
@Immutable
data class FolderPickerItem(
    val stableKey: String,
    val displayName: String,
    val mimeType: String,
    val fileSize: Long,
    val timestampMs: Long,
    val isCloudBackedUp: Boolean,
    val isOnDevice: Boolean,
    val alreadyInFolder: Boolean,
    val cloudFile: CloudFileEntity? = null,
    val deviceItem: DeviceMediaItem? = null
) {
    val isVideo: Boolean
        get() = cloudFile?.isVideo ?: (deviceItem?.isVideo == true || mimeType.startsWith("video/", ignoreCase = true))

    val isPhoto: Boolean
        get() = cloudFile?.isImage ?: (!isVideo && mimeType.startsWith("image/", ignoreCase = true))

    val isAudio: Boolean
        get() = cloudFile?.isAudio ?: mimeType.startsWith("audio/", ignoreCase = true)

    val isDocument: Boolean
        get() = !isPhoto && !isVideo && !isAudio

    val durationSeconds: Long
        get() = when {
            cloudFile != null && cloudFile.durationSeconds > 0 -> cloudFile.durationSeconds.toLong()
            deviceItem != null && deviceItem.durationMs > 0L -> deviceItem.durationMs / 1000L
            else -> 0L
        }
}

private fun formatPickerDuration(totalSeconds: Long): String {
    if (totalSeconds <= 0L) return ""
    val h = totalSeconds / 3600L
    val m = (totalSeconds % 3600L) / 60L
    val s = totalSeconds % 60L
    return if (h > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.US, "%d:%02d", m, s)
    }
}

/**
 * Pure Kotlin builder/filter/sorter for the in-folder file picker (zero downloads, zero UI coupling).
 */
object FolderPickerDataBuilder {

    fun buildItems(
        cloudFiles: List<CloudFileEntity>,
        deviceItems: List<DeviceMediaItem>,
        targetFolderId: String
    ): List<FolderPickerItem> {
        val out = ArrayList<FolderPickerItem>(cloudFiles.size + deviceItems.size)
        val cloudKeys = HashSet<String>(cloudFiles.size * 2)

        for (cloud in cloudFiles) {
            if (cloud.isDeleted || cloud.isVaultLocked) continue
            val isBackedUp = cloud.isCloudBackedUp
            val hasLocal = !cloud.localCachedPath.isNullOrBlank() || !isBackedUp
            out.add(
                FolderPickerItem(
                    stableKey = "cloud_${cloud.internalId}",
                    displayName = cloud.originalFilename,
                    mimeType = cloud.mimeType,
                    fileSize = cloud.fileSize,
                    timestampMs = cloud.uploadTimestamp,
                    isCloudBackedUp = isBackedUp,
                    isOnDevice = hasLocal,
                    alreadyInFolder = cloud.folderId == targetFolderId,
                    cloudFile = cloud,
                    deviceItem = null
                )
            )
            val normName = cloud.originalFilename.trim().lowercase(Locale.ROOT)
            if (normName.isNotEmpty() && cloud.fileSize > 0L) {
                cloudKeys.add("$normName|${cloud.fileSize}")
            }
        }

        for (dev in deviceItems) {
            val normName = dev.displayName.trim().lowercase(Locale.ROOT)
            val dedupKey = "$normName|${dev.sizeBytes}"
            if (normName.isNotEmpty() && dev.sizeBytes > 0L && dedupKey in cloudKeys) {
                continue
            }
            out.add(
                FolderPickerItem(
                    stableKey = "device_${dev.uniqueKey}",
                    displayName = dev.displayName,
                    mimeType = dev.mimeType,
                    fileSize = dev.sizeBytes,
                    timestampMs = dev.sortTimestampMs,
                    isCloudBackedUp = false,
                    isOnDevice = true,
                    alreadyInFolder = false,
                    cloudFile = null,
                    deviceItem = dev
                )
            )
        }
        return out
    }

    fun filterAndSort(
        items: List<FolderPickerItem>,
        sourceFilter: FolderPickerSourceFilter,
        categoryFilter: FolderPickerMediaCategory,
        query: String,
        sortOption: FolderPickerSortOption
    ): List<FolderPickerItem> {
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)
        val filtered = items.filter { item ->
            val sourceOk = when (sourceFilter) {
                FolderPickerSourceFilter.ALL -> true
                FolderPickerSourceFilter.CLOUD -> item.isCloudBackedUp
                FolderPickerSourceFilter.ON_DEVICE -> item.isOnDevice
            }
            if (!sourceOk) return@filter false

            val categoryOk = when (categoryFilter) {
                FolderPickerMediaCategory.ALL -> true
                FolderPickerMediaCategory.PHOTOS -> item.isPhoto
                FolderPickerMediaCategory.VIDEOS -> item.isVideo
                FolderPickerMediaCategory.DOCUMENTS -> item.isDocument
            }
            if (!categoryOk) return@filter false

            if (trimmedQuery.isNotEmpty()) {
                item.displayName.lowercase(Locale.ROOT).contains(trimmedQuery)
            } else {
                true
            }
        }
        return when (sortOption) {
            FolderPickerSortOption.NEWEST -> filtered.sortedWith(
                compareByDescending<FolderPickerItem> { it.timestampMs }.thenBy { it.stableKey }
            )
            FolderPickerSortOption.OLDEST -> filtered.sortedWith(
                compareBy<FolderPickerItem> { it.timestampMs }.thenBy { it.stableKey }
            )
            FolderPickerSortOption.NAME_ASC -> filtered.sortedWith(
                compareBy<FolderPickerItem> { it.displayName.lowercase(Locale.ROOT) }.thenBy { it.stableKey }
            )
            FolderPickerSortOption.SIZE_DESC -> filtered.sortedWith(
                compareByDescending<FolderPickerItem> { it.fileSize }.thenBy { it.stableKey }
            )
        }
    }
}

/**
 * Full-height modal picker opened from inside any folder ("Add to [Folder Name]").
 * Shows ALL backed-up cloud files and on-device local files without downloading full originals.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddFilesToFolderPickerSheet(
    folderId: String,
    folderName: String,
    cloudFiles: List<CloudFileEntity>,
    deviceMediaItems: List<DeviceMediaItem>,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onAddSelected: (existingCloudIds: List<String>, deviceUrisToUpload: List<Uri>) -> Unit,
    onDismiss: () -> Unit,
    initialSourceFilter: FolderPickerSourceFilter = FolderPickerSourceFilter.ALL,
    cloudMediaOnlyMode: Boolean = false
) {
    val colors = TeleVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val gridState = rememberLazyGridState()

    var sourceFilter by remember(folderId, initialSourceFilter, cloudMediaOnlyMode) {
        mutableStateOf(if (cloudMediaOnlyMode) FolderPickerSourceFilter.CLOUD else initialSourceFilter)
    }
    var categoryFilter by remember(folderId, cloudMediaOnlyMode) {
        mutableStateOf(FolderPickerMediaCategory.ALL)
    }
    var sortOption by remember { mutableStateOf(FolderPickerSortOption.NEWEST) }
    var showSortMenu by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedKeys by remember(folderId) { mutableStateOf(setOf<String>()) }

    val allItems = remember(cloudFiles, deviceMediaItems, folderId, cloudMediaOnlyMode) {
        val raw = FolderPickerDataBuilder.buildItems(
            cloudFiles = cloudFiles,
            deviceItems = if (cloudMediaOnlyMode) emptyList() else deviceMediaItems,
            targetFolderId = folderId
        )
        if (cloudMediaOnlyMode) {
            raw.filter { it.isCloudBackedUp && (it.isPhoto || it.isVideo) }
        } else {
            raw
        }
    }
    val visibleItems = remember(allItems, sourceFilter, categoryFilter, searchQuery, sortOption) {
        FolderPickerDataBuilder.filterAndSort(allItems, sourceFilter, categoryFilter, searchQuery, sortOption)
    }
    val selectableVisible = remember(visibleItems) {
        visibleItems.filter { !it.alreadyInFolder }
    }
    val allItemsByKey = remember(allItems) { allItems.associateBy { it.stableKey } }
    val allVisibleSelected = selectableVisible.isNotEmpty() && selectableVisible.all { it.stableKey in selectedKeys }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .width(44.dp)
                    .height(5.dp)
                    .clip(CircleShape)
                    .background(colors.mutedText.copy(alpha = 0.35f))
            )
        },
        modifier = Modifier.testTag("folder_picker_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.92f)
                .navigationBarsPadding()
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
            ) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("folder_picker_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close picker",
                        tint = colors.text
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (cloudMediaOnlyMode) "Select from cloud" else "Add to $folderName",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (cloudMediaOnlyMode) {
                            "${allItems.count { it.isPhoto }} photos • ${allItems.count { it.isVideo }} videos → $folderName"
                        } else {
                            "${allItems.count { it.isCloudBackedUp }} cloud • ${allItems.count { it.isOnDevice }} on device"
                        },
                        fontFamily = RobotoLightFontFamily,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1
                    )
                }
                Box {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("folder_picker_sort_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FilterList,
                            contentDescription = "Sort files",
                            tint = colors.text
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        containerColor = colors.surface
                    ) {
                        FolderPickerSortOption.entries.forEach { opt ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = opt.label,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = if (sortOption == opt) FontWeight.Bold else FontWeight.Medium,
                                        color = if (sortOption == opt) colors.accent else colors.text
                                    )
                                },
                                onClick = {
                                    sortOption = opt
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Search box
            NeuTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search cloud & device files",
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("folder_picker_search_input")
            )

            // Source filter chips (hidden when launched strictly from "Select from cloud")
            if (!cloudMediaOnlyMode) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    FolderPickerSourceFilter.entries.forEach { filter ->
                        NeuChip(
                            label = filter.label,
                            selected = sourceFilter == filter,
                            onClick = { sourceFilter = filter },
                            modifier = Modifier.testTag("folder_picker_source_${filter.name.lowercase(Locale.ROOT)}")
                        )
                    }
                }
            }

            // Category filter row (All / Photos / Videos in cloud picker mode)
            val categoryChoices = remember(cloudMediaOnlyMode) {
                if (cloudMediaOnlyMode) {
                    listOf(
                        FolderPickerMediaCategory.ALL,
                        FolderPickerMediaCategory.PHOTOS,
                        FolderPickerMediaCategory.VIDEOS
                    )
                } else {
                    FolderPickerMediaCategory.entries
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                categoryChoices.forEach { cat ->
                    NeuChip(
                        label = cat.label,
                        selected = categoryFilter == cat,
                        onClick = { categoryFilter = cat },
                        modifier = Modifier.testTag("folder_picker_cat_${cat.name.lowercase(Locale.ROOT)}")
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "${visibleItems.size} file(s)",
                    fontFamily = RobotoLightFontFamily,
                    fontSize = 12.sp,
                    color = colors.mutedText
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (selectedKeys.isNotEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                            color = colors.surfaceMuted,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                .clickable { selectedKeys = emptySet() }
                                .testTag("folder_picker_clear_button")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "Clear",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontSize = 12.sp,
                                    color = colors.text
                                )
                            }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                        color = if (allVisibleSelected) colors.accent.copy(alpha = 0.16f) else colors.surfaceMuted,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                            .clickable(enabled = selectableVisible.isNotEmpty()) {
                                selectedKeys = if (allVisibleSelected) {
                                    selectedKeys - selectableVisible.map { it.stableKey }.toSet()
                                } else {
                                    selectedKeys + selectableVisible.map { it.stableKey }
                                }
                            }
                            .testTag("folder_picker_select_all_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (allVisibleSelected) "Deselect All" else "Select All",
                                fontFamily = RobotoBoldFontFamily,
                                fontSize = 12.sp,
                                color = if (allVisibleSelected) colors.accent else colors.text
                            )
                        }
                    }
                }
            }

            // Main Grid
            if (visibleItems.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(24.dp)
                ) {
                    Text(
                        text = if (searchQuery.isNotBlank()) "No matching files found" else "No files available in this filter",
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 15.sp,
                        color = colors.mutedText
                    )
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("folder_picker_grid")
                ) {
                    items(
                        items = visibleItems,
                        key = { it.stableKey },
                        contentType = { if (it.isPhoto || it.isVideo) "media_tile" else "doc_tile" }
                    ) { item ->
                        val isSelected = item.stableKey in selectedKeys
                        FolderPickerTile(
                            item = item,
                            isSelected = isSelected,
                            onRequestCloudThumb = onRequestCloudThumb,
                            onClick = {
                                if (!item.alreadyInFolder) {
                                    selectedKeys = if (isSelected) {
                                        selectedKeys - item.stableKey
                                    } else {
                                        selectedKeys + item.stableKey
                                    }
                                }
                            }
                        )
                    }
                }
            }

            // Sticky Bottom Bar
            Surface(
                color = colors.cardColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = BorderStroke(1.dp, colors.mutedText.copy(alpha = 0.16f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp)
                ) {
                    val chosen = remember(selectedKeys, allItemsByKey) {
                        selectedKeys.mapNotNull { allItemsByKey[it] }
                    }
                    val cloudCount = chosen.count { it.cloudFile != null }
                    val deviceCount = chosen.count { it.cloudFile == null && it.deviceItem != null }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (chosen.isEmpty()) "Select files to add" else "${chosen.size} selected",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.text
                        )
                        if (chosen.isNotEmpty()) {
                            Text(
                                text = buildString {
                                    if (cloudCount > 0) append("$cloudCount indexed")
                                    if (cloudCount > 0 && deviceCount > 0) append(" • ")
                                    if (deviceCount > 0) append("$deviceCount to upload")
                                },
                                fontFamily = RobotoLightFontFamily,
                                fontSize = 12.sp,
                                color = colors.mutedText
                            )
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    NeuPillButton(
                        onClick = {
                            val existingCloudIds = chosen.mapNotNull { it.cloudFile?.internalId }
                            val deviceUris = chosen.mapNotNull { item ->
                                if (item.cloudFile == null) item.deviceItem?.contentUri() else null
                            }
                            if (existingCloudIds.isNotEmpty() || deviceUris.isNotEmpty()) {
                                onAddSelected(existingCloudIds, deviceUris)
                            }
                        },
                        enabled = chosen.isNotEmpty(),
                        isAccent = true,
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("folder_picker_add_confirm_button")
                    ) {
                        Text(
                            text = if (cloudMediaOnlyMode) "Add to Folder" else "Add (${chosen.size})",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = if (chosen.isNotEmpty()) colors.onAccent else colors.mutedText
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderPickerTile(
    item: FolderPickerItem,
    isSelected: Boolean,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onClick: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val cloud = item.cloudFile
    val device = item.deviceItem

    val thumbFile = if (cloud != null) {
        rememberVerifiedMediaFile(
            identityKey = "${cloud.internalId}|${cloud.telegramMessageId}|${cloud.versionNumber}|${cloud.fileSize}",
            cloud.thumbnailLocalPath,
            if (!cloud.isClientEncrypted && (cloud.isImage || cloud.isVideo)) cloud.localCachedPath else null
        )
    } else null

    LaunchedEffect(cloud?.internalId, thumbFile?.absolutePath) {
        if (cloud != null && thumbFile == null && (cloud.isImage || cloud.isVideo) && !cloud.isClientEncrypted && cloud.isCloudBackedUp) {
            kotlinx.coroutines.delay(50L)
            onRequestCloudThumb(cloud)
        }
    }

    val imageModel = remember(
        thumbFile?.absolutePath,
        cloud?.internalId,
        cloud?.versionNumber,
        cloud?.sha256Hash,
        device?.uniqueKey,
        device?.dateModifiedSec,
        device?.sizeBytes,
        context
    ) {
        when {
            thumbFile != null && cloud != null -> {
                val cacheKey = MediaIdentityUtils.buildStableThumbnailCacheKey(cloud, 240)
                ImageRequest.Builder(context)
                    .data(thumbFile)
                    .size(220, 220)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .build()
            }
            device != null -> {
                val cacheKey = ThumbnailCacheKeyBuilder.buildMediaThumbKeyV2(
                    mediaType = if (device.isVideo) "VIDEO" else "PHOTO",
                    sourceType = "LOCAL",
                    stableUniqueId = "${device.uniqueKey}_${device.mediaStoreId}",
                    versionOrChecksum = "${device.dateModifiedSec}_${device.sizeBytes}",
                    sizeBucketPx = 240
                )
                ImageRequest.Builder(context)
                    .data(device.contentUri())
                    .size(220, 220)
                    .memoryCacheKey(cacheKey)
                    .diskCacheKey(cacheKey)
                    .crossfade(false)
                    .build()
            }
            else -> null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surfaceMuted)
            .border(
                width = if (isSelected) 2.5.dp else 1.dp,
                color = if (isSelected) colors.accent else colors.mutedText.copy(alpha = 0.14f),
                shape = RoundedCornerShape(12.dp)
            )
            .alpha(if (item.alreadyInFolder) 0.55f else 1f)
            .clickable(enabled = !item.alreadyInFolder, onClick = onClick)
            .testTag("folder_picker_tile_${item.stableKey}")
    ) {
        if (imageModel != null) {
            AsyncImage(
                model = imageModel,
                contentDescription = item.displayName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Column(
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
            ) {
                Icon(
                    imageVector = when {
                        item.isVideo -> Icons.Default.Movie
                        item.isAudio -> Icons.Default.MusicNote
                        item.isPhoto -> Icons.Default.Image
                        else -> Icons.Default.Description
                    },
                    contentDescription = item.displayName,
                    tint = colors.accent,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = item.displayName,
                    fontFamily = RobotoLightFontFamily,
                    fontSize = 10.sp,
                    color = colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Source badge (top-left): Cloud vs On Device
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(5.dp)
                .size(22.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.58f))
        ) {
            Icon(
                imageVector = if (item.isCloudBackedUp) Icons.Default.CloudDone else Icons.Default.PhoneAndroid,
                contentDescription = if (item.isCloudBackedUp) "Cloud backed up" else "On device",
                tint = Color.White,
                modifier = Modifier.size(13.dp)
            )
        }

        // Selected check or "Added" badge
        if (item.alreadyInFolder) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(vertical = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "Added",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 10.sp,
                    color = Color.White,
                    maxLines = 1
                )
            }
        } else if (isSelected) {
            Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Selected",
                tint = colors.accent,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(4.dp)
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(colors.onAccent)
            )
        }

        // Video play/duration badge (bottom-end)
        if (item.isVideo && !item.alreadyInFolder) {
            val durLabel = remember(item.durationSeconds) { formatPickerDuration(item.durationSeconds) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.68f))
                    .padding(horizontal = if (durLabel.isNotEmpty()) 5.dp else 3.dp, vertical = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(12.dp)
                )
                if (durLabel.isNotEmpty()) {
                    Text(
                        text = durLabel,
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 9.sp,
                        color = Color.White,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Non-blocking progress/cancel/summary/retry banner displayed in FilesScreen while a bulk
 * folder assignment runs in the ViewModel scope.
 */
@Composable
fun BulkFolderTransferBanner(
    state: BulkFolderTransferState,
    onCancel: () -> Unit,
    onRetryFailed: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val hasFailures = state.failedIds.isNotEmpty() && !state.isRunning
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = BorderStroke(
            width = 1.dp,
            color = if (hasFailures) colors.errorTint.copy(alpha = 0.5f) else colors.accent.copy(alpha = 0.35f)
        ),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("bulk_folder_transfer_banner")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = state.phaseLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = if (hasFailures) colors.errorTint else colors.text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                if (state.isRunning) {
                    NeuPillButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_folder_cancel_button")
                    ) {
                        Text("Cancel", fontFamily = RobotoBoldFontFamily, fontSize = 12.sp, color = colors.text)
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (hasFailures) {
                            NeuPillButton(
                                onClick = onRetryFailed,
                                isAccent = true,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_folder_retry_button")
                            ) {
                                Text("Retry Failed", fontFamily = RobotoBoldFontFamily, fontSize = 12.sp, color = colors.onAccent)
                            }
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss summary",
                                tint = colors.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            if (state.isRunning) {
                if (state.total > 0 && state.processed > 0) {
                    NeuProgressBar(
                        progress = (state.processed.toFloat() / state.total.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f),
                        height = 5.dp
                    )
                } else {
                    LinearProgressIndicator(
                        color = colors.accent,
                        trackColor = colors.surfaceMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                    )
                }
            }
        }
    }
}
