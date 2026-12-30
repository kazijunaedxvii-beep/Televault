package com.example.gallery

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import com.example.backup.BackupScanProgress
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.VirtualFolderEntity
import com.example.sync.SyncProgressState
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import kotlinx.coroutines.flow.StateFlow

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PhotosScreen(
    photos: List<CloudFileEntity>,
    recentlyViewed: List<CloudFileEntity> = emptyList(),
    folders: List<VirtualFolderEntity>,
    albums: List<PhotoAlbumEntity>,
    pendingUploads: List<PendingUploadEntity>,
    syncState: SyncProgressState,
    backupFolders: List<BackupFolderConfigEntity> = emptyList(),
    trackedBackupFiles: List<BackupTrackedFileEntity> = emptyList(),
    revokedFolderUris: Set<String> = emptySet(),
    backupScanProgress: BackupScanProgress = BackupScanProgress(),
    autoBackupEnabled: Boolean = false,
    backupPaused: Boolean = false,
    gridColumns: Int = 3,
    storageUsedPercent: Int = 62,
    storageDetailLabel: String? = null,
    onCycleGridColumns: () -> Unit,
    onSetGridColumns: (Int) -> Unit = {},
    onSyncNow: () -> Unit,
    onSelectPhotoFolder: (Uri) -> Unit = {},
    onOpenBackupDashboard: () -> Unit = {},
    onSwitchToDrive: () -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenVideos: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenUploadSheet: () -> Unit,
    onOpenSearch: (() -> Unit)? = null,
    onUploadMedia: (List<Uri>) -> Unit,
    onRequestThumb: (CloudFileEntity) -> Unit,
    onRequestThumbWithPriority: ((CloudFileEntity, Int) -> Unit)? = null,
    onCancelLookaheadCloudThumbs: () -> Unit = {},
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onRetainCloudThumbKeys: (Set<String>) -> Unit = {},
    onGalleryScrollingChanged: (Boolean) -> Unit = {},
    thumbnailReadyEvents: kotlinx.coroutines.flow.SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    onOpenViewer: (String) -> Unit,
    onMoveFiles: (List<String>, String?) -> Unit,
    onCopyFiles: (List<String>, String?) -> Unit = { _, _ -> },
    onCreateFolder: (String) -> Unit,
    onAssignAlbum: (List<String>, String) -> Unit,
    onCreateAlbumAndAssign: (String, List<String>) -> Unit,
    onDownloadOffline: (List<String>) -> Unit,
    onShareMultiple: (List<String>) -> Unit = {},
    onMoveToVault: (List<String>) -> Unit = {},
    onDeleteFiles: (List<String>) -> Unit,
    deviceMediaItems: List<DeviceMediaItem> = emptyList(),
    deviceAlbums: List<DeviceMediaAlbum> = emptyList(),
    galleryPermissionState: GalleryPermissionState = GalleryPermissionState.DENIED,
    isDeviceMediaLoading: Boolean = false,
    unifiedGalleryItems: List<UnifiedGalleryItem> = emptyList(),
    unifiedGalleryTimeline: UnifiedGalleryTimelineData? = null,
    galleryBackupOverlays: Map<String, GalleryTileBackupOverlay>? = null,
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    onRefreshGallery: () -> Unit = {},
    onGallerySelectionModeChanged: (Boolean) -> Unit = {},
    onOpenDeviceViewer: (DeviceMediaItem, String?) -> Unit = { _, _ -> },
    onOpenCloudAlbum: (String) -> Unit = {},
    onCreateCloudAlbum: (String) -> Unit = {},
    onDeleteCloudAlbum: (String) -> Unit = {},
    onShareDeviceItems: (List<DeviceMediaItem>) -> Unit = {},
    onShareUnifiedItems: (List<UnifiedGalleryItem>) -> Unit = { items ->
        onShareDeviceItems(items.mapNotNull { it.deviceItem })
    },
    onOptimisticallyDeleteDeviceItems: (List<String>) -> Unit = {},
    onRollbackDeletedDeviceItems: (List<String>) -> Unit = {},
    onOptimisticallyHideCloudFiles: (List<String>) -> Unit = {},
    onRollbackHiddenCloudFiles: (List<String>) -> Unit = {},
    onReportBrokenDeviceUri: (String) -> Unit = {},
    onNotifyUser: (String) -> Unit = {},
    onBack: (() -> Unit)? = null,
    peopleUiState: com.example.people.data.PeopleUiState = com.example.people.data.PeopleUiState(),
    selectedPersonPhotoKeys: Set<String> = emptySet(),
    onSelectPerson: (String?) -> Unit = {},
    onRenamePerson: (String, String?) -> Unit = { _, _ -> },
    onMergePeople: (String, String) -> Unit = { _, _ -> },
    onHidePerson: (String) -> Unit = {},
    onRemovePhotoFromPerson: (String, String) -> Unit = { _, _ -> },
    onRequestPeopleScan: () -> Unit = {}
) {
    val resolvedPhotosGalleryItems = remember(
        unifiedGalleryItems,
        deviceMediaItems,
        photos,
        trackedBackupFiles,
        pendingUploads
    ) {
        unifiedGalleryItems.ifEmpty {
            UnifiedGalleryMerger.merge(
                deviceItems = deviceMediaItems,
                cloudFiles = photos,
                trackedFiles = trackedBackupFiles,
                pendingUploads = pendingUploads
            )
        }
    }
    GooglePhotosGalleryScreen(
        deviceMediaItems = deviceMediaItems,
        deviceAlbums = deviceAlbums,
        permissionState = galleryPermissionState,
        isLoadingMedia = isDeviceMediaLoading,
        cloudAlbums = albums,
        cloudFiles = photos,
        pendingUploads = pendingUploads,
        trackedBackupFiles = trackedBackupFiles,
        unifiedGalleryItems = resolvedPhotosGalleryItems,
        unifiedGalleryTimeline = unifiedGalleryTimeline,
        galleryBackupOverlays = galleryBackupOverlays,
        uploadProgressFlow = uploadProgressFlow,
        syncState = syncState,
        autoBackupEnabled = autoBackupEnabled,
        backupPaused = backupPaused,
        onRefreshGallery = onRefreshGallery,
        onOpenDeviceViewer = onOpenDeviceViewer,
        onOpenCloudViewer = onOpenViewer,
        onRequestCloudThumb = onRequestThumb,
        onRequestCloudThumbWithPriority = onRequestThumbWithPriority,
        onCancelLookaheadCloudThumbs = onCancelLookaheadCloudThumbs,
        onCancelCloudThumb = onCancelCloudThumb,
        onRetainCloudThumbKeys = onRetainCloudThumbKeys,
        onGalleryScrollingChanged = onGalleryScrollingChanged,
        thumbnailReadyEvents = thumbnailReadyEvents,
        peekReadyThumbnailPath = peekReadyThumbnailPath,
        peekMicroThumbnailBytes = peekMicroThumbnailBytes,
        isThumbnailPermanentlyMissing = isThumbnailPermanentlyMissing,
        onOpenCloudAlbum = onOpenCloudAlbum,
        onCreateCloudAlbum = onCreateCloudAlbum,
        onDeleteCloudAlbum = onDeleteCloudAlbum,
        onUploadSelectedUris = onUploadMedia,
        onShareDeviceItems = onShareDeviceItems,
        onShareUnifiedItems = onShareUnifiedItems,
        onDownloadSelectedItems = { items ->
            val cloudIds = items.mapNotNull { if (it.deviceItem == null) it.cloudFile?.internalId else null }
            if (cloudIds.isNotEmpty()) {
                onDownloadOffline(cloudIds)
            } else {
                onNotifyUser("Selected media is already saved on this device")
            }
        },
        onDeleteCloudFiles = onDeleteFiles,
        onOptimisticallyDeleteDeviceItems = onOptimisticallyDeleteDeviceItems,
        onRollbackDeletedDeviceItems = onRollbackDeletedDeviceItems,
        onOptimisticallyHideCloudFiles = onOptimisticallyHideCloudFiles,
        onRollbackHiddenCloudFiles = onRollbackHiddenCloudFiles,
        onReportBrokenDeviceUri = onReportBrokenDeviceUri,
        onSelectionModeChanged = onGallerySelectionModeChanged,
        onOpenBackupDashboard = onOpenBackupDashboard,
        onOpenUploadMenu = onOpenUploadSheet,
        onOpenSearch = onOpenSearch,
        onOpenSettings = onOpenSettings,
        onSyncCloudNow = onSyncNow,
        onNotifyUser = onNotifyUser,
        onBackToHome = onBack ?: onSwitchToDrive,
        gridColumns = gridColumns,
        onGridColumnsChanged = onSetGridColumns,
        peopleUiState = peopleUiState,
        selectedPersonPhotoKeys = selectedPersonPhotoKeys,
        onSelectPerson = onSelectPerson,
        onRenamePerson = onRenamePerson,
        onMergePeople = onMergePeople,
        onHidePerson = onHidePerson,
        onRemovePhotoFromPerson = onRemovePhotoFromPerson,
        onRequestPeopleScan = onRequestPeopleScan,
        modifier = Modifier.fillMaxSize()
    )
}

@Composable
fun AlbumsScreen(
    albums: List<PhotoAlbumEntity>,
    allFiles: List<CloudFileEntity>,
    onBack: () -> Unit,
    onCreateAlbum: (String) -> Unit,
    onDeleteAlbum: (String) -> Unit,
    onOpenAlbum: (String) -> Unit
) {
    val colors = TeleVaultTheme.colors
    var showCreateDialog by remember { mutableStateOf(false) }
    val filesById = remember(allFiles) { allFiles.associateBy { it.internalId } }
    val filesByAlbumId = remember(allFiles) { allFiles.groupBy { it.albumId } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        NeuHeader(
            title = "Photo Albums",
            isSubScreen = true,
            onMenuOrBackClick = onBack,
            extraActions = {
                NeuCircleButton(
                    onClick = { showCreateDialog = true },
                    contentDescription = "Create album",
                    size = 48.dp,
                    modifier = Modifier.testTag("create_album_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        )

        Text(
            text = "${albums.size} synced album(s)",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = colors.mutedText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )

        if (albums.isEmpty()) {
            EmptyCloudState(
                title = "No Photo Albums Yet",
                subtitle = "Organize memories into albums synced with your Telegram channel index.",
                actionLabel = "Create First Album",
                onAction = { showCreateDialog = true },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = 96.dp)
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(160.dp),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 120.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                itemsIndexed(
                    items = albums,
                    key = { _, it -> it.albumId },
                    contentType = { _, _ -> "album_card" }
                ) { _, album ->
                    val itemsInAlbum = filesByAlbumId[album.albumId].orEmpty()
                    val cover = album.coverFileId?.let { filesById[it] } ?: itemsInAlbum.firstOrNull()
                    val coverFile = rememberVerifiedMediaFile(
                        identityKey = "${album.albumId}|${cover?.internalId}|${cover?.telegramChannelId}|${cover?.telegramMessageId}|${cover?.versionNumber}",
                        cover?.thumbnailLocalPath,
                        cover?.localCachedPath
                    )
                    val tileContext = LocalContext.current

                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        onClick = { onOpenAlbum(album.albumId) },
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("album_card_${album.albumId}")
                    ) {
                        val coverKey = remember(
                            album.albumId,
                            cover?.internalId,
                            cover?.telegramChannelId,
                            cover?.telegramMessageId,
                            cover?.versionNumber,
                            coverFile?.absolutePath,
                            coverFile?.lastModified(),
                            coverFile?.length()
                        ) {
                            if (coverFile != null && cover != null) {
                                MediaIdentityUtils.coilCacheKey("album_${album.albumId}", cover, coverFile)
                            } else null
                        }
                        val coverReq = remember(coverKey, coverFile, tileContext) {
                            if (coverFile != null && coverKey != null) {
                                ImageRequest.Builder(tileContext)
                                    .data(coverFile)
                                    .size(360, 360)
                                    .precision(Precision.INEXACT)
                                    .allowRgb565(true)
                                    .memoryCacheKey(coverKey)
                                    .diskCacheKey(coverKey)
                                    .placeholder(null)
                                    .error(null)
                                    .crossfade(false)
                                    .build()
                            } else null
                        }
                        CoverThumb(
                            model = coverReq,
                            cacheKey = coverKey,
                            contentDescription = album.name,
                            outerRadius = TeleVaultTheme.Radii.Thumbnail,
                            gap = 2.dp,
                            showShadow = coverReq != null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(4f / 3f)
                                .then(
                                    if (coverReq == null) {
                                        Modifier.neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    } else Modifier
                                ),
                            placeholder = {
                                Icon(
                                    Icons.Default.PhotoAlbum,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        )
                        Spacer(Modifier.height(10.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = album.name,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${itemsInAlbum.size} item(s)",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = colors.mutedText
                                )
                            }
                            NeuCircleButton(
                                onClick = { onDeleteAlbum(album.albumId) },
                                contentDescription = "Delete album",
                                size = 48.dp
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = colors.mutedText,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        var name by remember { mutableStateOf("") }
        NeuDialog(
            onDismissRequest = { showCreateDialog = false },
            title = "Create Photo Album"
        ) {
            NeuTextField(
                value = name,
                onValueChange = { name = it },
                placeholder = "Album Name",
                modifier = Modifier.testTag("new_album_name_input")
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showCreateDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        if (name.isNotBlank()) {
                            onCreateAlbum(name.trim())
                            showCreateDialog = false
                        }
                    },
                    isAccent = true,
                    enabled = name.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        "Create",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
fun AlbumDetailScreen(
    album: PhotoAlbumEntity?,
    files: List<CloudFileEntity>,
    onBack: () -> Unit,
    onUploadToAlbum: (List<Uri>) -> Unit,
    onRequestThumb: (CloudFileEntity) -> Unit,
    onOpenViewer: (String) -> Unit
) {
    val colors = TeleVaultTheme.colors
    val pickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isNotEmpty()) onUploadToAlbum(uris)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        NeuHeader(
            title = album?.name ?: "Album",
            isSubScreen = true,
            onMenuOrBackClick = onBack,
            extraActions = {
                NeuCircleButton(
                    onClick = {
                        pickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    contentDescription = "Add media to album",
                    size = 48.dp
                ) {
                    Icon(
                        Icons.Default.AddPhotoAlternate,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        )

        Text(
            text = "${files.size} photo(s)",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = colors.mutedText,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )

        if (files.isEmpty()) {
            EmptyCloudState(
                title = "Album is Empty",
                subtitle = "Upload new photos or long-press photos in the Photos tab to add them here.",
                actionLabel = "Add Photos",
                onAction = {
                    pickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            )
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                itemsIndexed(files, key = { _, it -> it.internalId }) { index, file ->
                    CloudMediaThumbnail(
                        file = file,
                        tileVariantIndex = index,
                        isSelected = false,
                        selectionMode = false,
                        onRequestThumb = { onRequestThumb(file) },
                        onClick = { onOpenViewer(file.internalId) }
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
fun PhotosScreenPreview() {
    val now = System.currentTimeMillis()
    val samplePhotos = listOf(
        CloudFileEntity("p1", -1001L, 1L, 1, null, "Alps_Sunrise.jpg", "image/jpeg", 4_200_000L, "h1", now, isFavorite = true),
        CloudFileEntity("p2", -1001L, 2L, 2, null, "Screenshot_2026.png", "image/png", 1_800_000L, "h2", now)
    )
    TeleVaultTheme {
        Box(modifier = Modifier.fillMaxSize()) {
            PhotosScreen(
                photos = samplePhotos,
                folders = emptyList(),
                albums = emptyList(),
                pendingUploads = emptyList(),
                syncState = SyncProgressState(),
                gridColumns = 3,
                storageUsedPercent = 62,
                storageDetailLabel = HashUtils.formatBytes(samplePhotos.sumOf { it.fileSize }),
                onCycleGridColumns = {},
                onSyncNow = {},
                onSwitchToDrive = {},
                onOpenAlbums = {},
                onOpenVideos = {},
                onOpenSettings = {},
                onOpenUploadSheet = {},
                onUploadMedia = {},
                onRequestThumb = {},
                onOpenViewer = {},
                onMoveFiles = { _, _ -> },
                onCreateFolder = {},
                onAssignAlbum = { _, _ -> },
                onCreateAlbumAndAssign = { _, _ -> },
                onDownloadOffline = {},
                onDeleteFiles = {}
            )
        }
    }
}
