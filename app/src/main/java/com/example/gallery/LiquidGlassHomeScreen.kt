package com.example.gallery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.Archive
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PictureAsPdf
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Slideshow
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.TableChart
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material.icons.rounded.VideoCall
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.transfer.LocalTransferOriginTracker
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.audio.AudioPlaybackState
import com.example.audio.AudioTrackMeta
import com.example.backup.BackupScanProgress
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.FreeSpaceCandidate
import com.example.backup.FreeSpaceSummary
import com.example.core.prefs.AppSettings
import com.example.core.util.CloudFileClassifier
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.FastDateFormatter
import com.example.core.util.HashUtils
import com.example.core.util.LiquidGlassSkeletonList
import com.example.core.util.OthersSubfolder
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.sync.SyncProgressState
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.LiquidGlassBackdrop
import com.example.ui.theme.NeuBottomNavBar
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuNavDestination
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProfileAvatar
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.rememberTeleVaultRipple
import com.example.ui.theme.teleVaultEnter
import com.example.viewer.DocumentParsers
import com.example.viewer.DocumentViewerKind
import kotlinx.coroutines.flow.StateFlow

enum class LiquidHomeTab(val label: String) {
    GALLERY("Gallery"),
    FILES("Files"),
    MUSIC("Music"),
    OVERVIEW("Overview")
}

private fun LiquidHomeTab.toNavDestination(): NeuNavDestination = when (this) {
    LiquidHomeTab.GALLERY -> NeuNavDestination.GALLERY
    LiquidHomeTab.FILES -> NeuNavDestination.FILES
    LiquidHomeTab.MUSIC -> NeuNavDestination.MUSIC
    LiquidHomeTab.OVERVIEW -> NeuNavDestination.OVERVIEW
}

private fun NeuNavDestination.toHomeTab(): LiquidHomeTab = when (this) {
    NeuNavDestination.GALLERY -> LiquidHomeTab.GALLERY
    NeuNavDestination.FILES -> LiquidHomeTab.FILES
    NeuNavDestination.MUSIC -> LiquidHomeTab.MUSIC
    NeuNavDestination.OVERVIEW -> LiquidHomeTab.OVERVIEW
}

internal fun formatLiquidFileSubtitle(
    file: CloudFileEntity,
    nowMs: Long = System.currentTimeMillis()
): String {
    val sizeText = HashUtils.formatBytes(file.fileSize)
    val dateText = formatRelativeFileDate(file.uploadTimestamp, nowMs)
    return "$sizeText, $dateText"
}

internal fun formatRelativeFileDate(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis()
): String = FastDateFormatter.formatRelativeFileDate(timestampMs, nowMs)

private fun liquidFileLineIcon(file: CloudFileEntity): ImageVector {
    return when (DocumentParsers.detectViewerKind(file.mimeType, file.originalFilename)) {
        DocumentViewerKind.IMAGE -> Icons.Outlined.Image
        DocumentViewerKind.VIDEO -> Icons.Outlined.Videocam
        DocumentViewerKind.AUDIO -> Icons.Outlined.MusicNote
        DocumentViewerKind.PDF -> Icons.Outlined.PictureAsPdf
        DocumentViewerKind.EXCEL,
        DocumentViewerKind.CSV -> Icons.Outlined.TableChart
        DocumentViewerKind.POWERPOINT -> Icons.Outlined.Slideshow
        DocumentViewerKind.EPUB -> Icons.AutoMirrored.Outlined.MenuBook
        DocumentViewerKind.ZIP -> Icons.Outlined.Archive
        DocumentViewerKind.WORD,
        DocumentViewerKind.RTF,
        DocumentViewerKind.TEXT -> Icons.Outlined.Description
        DocumentViewerKind.UNSUPPORTED -> Icons.Outlined.GridView
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    allFiles: List<CloudFileEntity>,
    folders: List<VirtualFolderEntity> = emptyList(),
    pendingUploads: List<PendingUploadEntity> = emptyList(),
    user: TelegramUserInfo? = null,
    profilePhotoPath: String? = null,
    selectedChannelTitle: String? = null,
    isDarkTheme: Boolean = false,
    isInitialSyncing: Boolean = false,
    onToggleTheme: () -> Unit = {},
    onOpenViewer: (String) -> Unit,
    onOpenCloudPhotoViewer: (String) -> Unit = onOpenViewer,
    onDownloadFile: (String) -> Unit = {},
    onDownloadFilesOffline: (List<String>) -> Unit = { ids -> ids.forEach(onDownloadFile) },
    onShareFile: (CloudFileEntity) -> Unit = {},
    onShareMultiple: (List<String>) -> Unit = {},
    onRenameFile: (String, String) -> Unit = { _, _ -> },
    onDeleteFile: (String) -> Unit = {},
    onDeleteFiles: (List<String>) -> Unit = { ids -> ids.forEach(onDeleteFile) },
    onMoveFiles: (List<String>, String?) -> Unit = { _, _ -> },
    onToggleFavorite: (String) -> Unit = {},
    onUploadUris: (List<Uri>) -> Unit = {},
    onUploadFolder: (Uri) -> Unit = {},
    onCreateFolder: (String) -> Unit = {},
    onOpenMyFiles: () -> Unit = {},
    onOpenVault: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenBackupDashboard: () -> Unit = {},
    onOpenTransfers: () -> Unit = {},
    onOpenMusicPlayer: () -> Unit = {},
    onOpenNowPlaying: () -> Unit = onOpenMusicPlayer,
    onBottomNavVisibleChanged: (Boolean) -> Unit = {},
    onSwitchChannel: () -> Unit = {},
    onOpenSearch: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenUploadSheet: () -> Unit = {},
    onRequestThumb: (CloudFileEntity) -> Unit = {},
    onRequestThumbWithPriority: ((CloudFileEntity, Int) -> Unit)? = null,
    onCancelLookaheadCloudThumbs: () -> Unit = {},
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onRetainCloudThumbKeys: (Set<String>) -> Unit = {},
    onGalleryScrollingChanged: (Boolean) -> Unit = {},
    onGallerySelectionModeChanged: (Boolean) -> Unit = {},
    thumbnailReadyEvents: kotlinx.coroutines.flow.SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    audioPlaybackState: AudioPlaybackState = AudioPlaybackState(),
    audioListStatus: AudioListStatus? = null,
    audioTrackMetaMap: Map<String, AudioTrackMeta>? = null,
    onPlayAudioTrack: (CloudFileEntity, List<CloudFileEntity>) -> Unit = { _, _ -> },
    onPrefetchAudioMetadata: (List<CloudFileEntity>) -> Unit = {},
    deviceMediaItems: List<DeviceMediaItem> = emptyList(),
    deviceAlbums: List<DeviceMediaAlbum> = emptyList(),
    galleryPermissionState: GalleryPermissionState = GalleryPermissionState.DENIED,
    isDeviceMediaLoading: Boolean = false,
    cloudAlbums: List<PhotoAlbumEntity> = emptyList(),
    unifiedGalleryItems: List<UnifiedGalleryItem> = emptyList(),
    unifiedGalleryTimeline: UnifiedGalleryTimelineData? = null,
    galleryBackupOverlays: Map<String, GalleryTileBackupOverlay>? = null,
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    syncState: SyncProgressState = SyncProgressState(),
    autoBackupEnabled: Boolean = false,
    backupPaused: Boolean = false,
    onRefreshGallery: () -> Unit = {},
    onOpenDeviceViewer: (DeviceMediaItem, String?) -> Unit = { _, _ -> },
    onOpenCloudAlbum: (String) -> Unit = {},
    onCreateCloudAlbum: (String) -> Unit = {},
    onDeleteCloudAlbum: (String) -> Unit = {},
    onShareDeviceItems: (List<DeviceMediaItem>) -> Unit = {},
    onShareUnifiedItems: (List<UnifiedGalleryItem>) -> Unit = { items ->
        onShareDeviceItems(items.mapNotNull { it.deviceItem })
    },
    onDownloadSelectedGalleryItems: (List<UnifiedGalleryItem>) -> Unit = {},
    onOptimisticallyDeleteDeviceItems: (List<String>) -> Unit = {},
    onRollbackDeletedDeviceItems: (List<String>) -> Unit = {},
    onOptimisticallyHideCloudFiles: (List<String>) -> Unit = {},
    onRollbackHiddenCloudFiles: (List<String>) -> Unit = {},
    onReportBrokenDeviceUri: (String) -> Unit = {},
    onSyncCloudNow: () -> Unit = {},
    newGalleryItemKeys: Set<String> = emptySet(),
    onRetryGallerySync: () -> Unit = onSyncCloudNow,
    onNotifyUser: (String) -> Unit = {},
    settings: AppSettings = AppSettings(),
    vaultFilesCount: Int = 0,
    isVaultUnlocked: Boolean = false,
    backupFolders: List<BackupFolderConfigEntity> = emptyList(),
    revokedFolderUris: Set<String> = emptySet(),
    trackedBackupFiles: List<BackupTrackedFileEntity> = emptyList(),
    backupScanProgress: BackupScanProgress = BackupScanProgress(),
    freeSpaceSummary: FreeSpaceSummary = FreeSpaceSummary(),
    onOpenStorage: () -> Unit = {},
    onOpenStorageCategory: (HomeStorageCategory) -> Unit = {},
    duplicateScanState: DeviceDuplicateScanState = DeviceDuplicateScanState(),
    onOpenDuplicates: () -> Unit = {},
    onSetAutoBackup: (Boolean) -> Unit = {},
    onToggleMediaBucket: (String, Boolean) -> Unit = { _, _ -> },
    onAddBackupFolder: (Uri) -> Unit = {},
    onRemoveBackupFolder: (String) -> Unit = {},
    onFreeSpaceMediaStoreDeleted: (Int, Long) -> Unit = { _, _ -> },
    onFreeSpaceSafDelete: (List<FreeSpaceCandidate.SafDocument>) -> Unit = {},
    onSetPhotoGridColumns: (Int) -> Unit = {},
    onBackupLocalFile: (String) -> Unit = {}
) {
    val colors = TeleVaultTheme.colors
    var activeTab by rememberSaveable { mutableStateOf(LiquidHomeTab.GALLERY) }
    var activeOthersFolder by rememberSaveable { mutableStateOf<OthersSubfolder?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchActive by rememberSaveable { mutableStateOf(false) }
    var starredOnly by rememberSaveable { mutableStateOf(false) }

    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var pendingMoveTargetFolderId by remember { mutableStateOf<String?>(null) }
    var showBulkMoveConfirm by remember { mutableStateOf(false) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }

    var showDrawerMenu by remember { mutableStateOf(false) }
    var showUploadMenu by remember { mutableStateOf(false) }
    var showProfileDialog by remember { mutableStateOf(false) }
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showFoldersManagerSheet by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<CloudFileEntity?>(null) }
    var deleteConfirmTarget by remember { mutableStateOf<CloudFileEntity?>(null) }
    var gallerySelectionActive by remember { mutableStateOf(false) }

    val selectionMode = selectedIds.isNotEmpty()

    val photosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isNotEmpty()) onUploadUris(uris)
    }

    val videosPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(30)
    ) { uris ->
        if (uris.isNotEmpty()) onUploadUris(uris)
    }

    val anyFilesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onUploadUris(uris)
    }

    val folderTreePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onUploadFolder(uri)
    }

    BackHandler(
        enabled = selectionMode || showDrawerMenu || showUploadMenu || showProfileDialog || showFoldersManagerSheet || starredOnly || isSearchActive ||
            activeTab != LiquidHomeTab.GALLERY
    ) {
        when {
            selectionMode -> selectedIds = emptySet()
            showFoldersManagerSheet -> showFoldersManagerSheet = false
            showUploadMenu -> showUploadMenu = false
            showDrawerMenu -> showDrawerMenu = false
            showProfileDialog -> showProfileDialog = false
            isSearchActive -> {
                isSearchActive = false
                searchQuery = ""
            }
            starredOnly -> starredOnly = false
            activeTab != LiquidHomeTab.GALLERY -> activeTab = LiquidHomeTab.GALLERY
        }
    }

    val visibleBase = remember(allFiles, starredOnly) {
        val seenIds = HashSet<String>(allFiles.size)
        val result = ArrayList<CloudFileEntity>(allFiles.size)
        for (file in allFiles) {
            if (starredOnly && !file.isFavorite) continue
            if (CloudHiddenFilter.isHiddenOrBlankImage(file)) continue
            if (seenIds.add(file.internalId)) {
                result.add(file)
            }
        }
        result
    }

    val othersPartition = remember(visibleBase) {
        CloudFileClassifier.partitionOthersSection(visibleBase)
    }

    val filteredFiles = remember(visibleBase, activeTab, searchQuery, starredOnly) {
        val byTab = if (starredOnly) {
            visibleBase
        } else {
            when (activeTab) {
                LiquidHomeTab.GALLERY -> visibleBase.filter { it.isImage || it.isVideo }
                LiquidHomeTab.FILES,
                LiquidHomeTab.MUSIC,
                LiquidHomeTab.OVERVIEW -> visibleBase
            }
        }
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            byTab
        } else {
            byTab.filter { it.originalFilename.contains(q, ignoreCase = true) }
        }
    }

    val resolvedTrackMetaMap = audioTrackMetaMap ?: audioPlaybackState.trackMetadataMap
    val activeTrackId = audioListStatus?.activeTrackId ?: audioPlaybackState.activeTrack?.internalId
    val isAudioPlaying = audioListStatus?.isPlaying ?: audioPlaybackState.isPlaying
    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val listBottomPadding = 132.dp + navBarBottomInset

    val profileInitials = remember(user) {
        val name = user?.displayName?.trim().orEmpty()
        if (name.isEmpty()) {
            "TV"
        } else {
            val parts = name.split(" ").filter { it.isNotBlank() }
            when {
                parts.size >= 2 -> "${parts[0].first().uppercaseChar()}${parts[1].first().uppercaseChar()}"
                parts.size == 1 && parts[0].length >= 2 -> parts[0].take(2).uppercase()
                else -> "TV"
            }
        }
    }

    val resolvedProfilePhotoPath = remember(profilePhotoPath, user?.profilePhotoLocalPath) {
        profilePhotoPath?.takeIf { it.isNotBlank() } ?: user?.profilePhotoLocalPath
    }

    val animationsEnabled = LocalAnimationsEnabled.current
    val tabContentKey = Triple(activeTab, activeOthersFolder, starredOnly)
    val pendingById = remember(pendingUploads) { pendingUploads.associateBy { it.uploadId } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        AnimatedContent(
            targetState = tabContentKey,
            transitionSpec = {
                if (!animationsEnabled) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    fadeIn(tween(TeleVaultMotion.TabCrossfadeMs, easing = TeleVaultMotion.DefaultEasing)) togetherWith
                        fadeOut(tween(TeleVaultMotion.TabCrossfadeMs, easing = TeleVaultMotion.DefaultEasing))
                }
            },
            label = "home_tab_crossfade",
            modifier = Modifier.fillMaxSize()
        ) { (tabState, folderState, starredState) ->
        if (tabState == LiquidHomeTab.GALLERY && !starredState) {
            val resolvedHomeGalleryItems = remember(
                unifiedGalleryItems,
                deviceMediaItems,
                visibleBase,
                pendingUploads,
                starredOnly
            ) {
                if (!starredOnly && unifiedGalleryItems.isNotEmpty()) {
                    unifiedGalleryItems
                } else {
                    unifiedGalleryItems.ifEmpty {
                        UnifiedGalleryMerger.merge(
                            deviceItems = deviceMediaItems,
                            cloudFiles = visibleBase,
                            trackedFiles = emptyList(),
                            pendingUploads = pendingUploads
                        )
                    }
                }
            }
            GooglePhotosGalleryScreen(
                deviceMediaItems = deviceMediaItems,
                deviceAlbums = deviceAlbums,
                permissionState = galleryPermissionState,
                isLoadingMedia = isDeviceMediaLoading,
                cloudAlbums = cloudAlbums,
                cloudFiles = visibleBase,
                pendingUploads = pendingUploads,
                unifiedGalleryItems = resolvedHomeGalleryItems,
                unifiedGalleryTimeline = if (!starredOnly) unifiedGalleryTimeline else null,
                galleryBackupOverlays = galleryBackupOverlays,
                uploadProgressFlow = uploadProgressFlow,
                syncState = syncState,
                autoBackupEnabled = autoBackupEnabled,
                backupPaused = backupPaused,
                onRefreshGallery = onRefreshGallery,
                onOpenDeviceViewer = onOpenDeviceViewer,
                onOpenCloudViewer = onOpenCloudPhotoViewer,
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
                onUploadSelectedUris = onUploadUris,
                onShareDeviceItems = onShareDeviceItems,
                onShareUnifiedItems = onShareUnifiedItems,
                onDownloadSelectedItems = onDownloadSelectedGalleryItems,
                onDeleteCloudFiles = onDeleteFiles,
                onOptimisticallyDeleteDeviceItems = onOptimisticallyDeleteDeviceItems,
                onRollbackDeletedDeviceItems = onRollbackDeletedDeviceItems,
                onOptimisticallyHideCloudFiles = onOptimisticallyHideCloudFiles,
                onRollbackHiddenCloudFiles = onRollbackHiddenCloudFiles,
                onReportBrokenDeviceUri = onReportBrokenDeviceUri,
                onSelectionModeChanged = {
                    gallerySelectionActive = it
                    onGallerySelectionModeChanged(it)
                },
                onOpenBackupDashboard = onOpenBackupDashboard,
                onOpenUploadMenu = { showUploadMenu = true },
                onOpenSearch = onOpenSearch,
                onOpenSettings = onOpenSettings,
                onSyncCloudNow = onSyncCloudNow,
                newItemKeys = newGalleryItemKeys,
                onRetrySync = onRetryGallerySync,
                onNotifyUser = onNotifyUser,
                onBackToHome = null,
                embeddedInHomeShell = true,
                gridColumns = settings.photoGridColumns,
                onGridColumnsChanged = onSetPhotoGridColumns,
                profileInitials = profileInitials,
                profilePhotoPath = resolvedProfilePhotoPath,
                onMenuClick = { showDrawerMenu = true },
                onAvatarClick = { showProfileDialog = true },
                modifier = Modifier.fillMaxSize()
            )
        } else if (tabState == LiquidHomeTab.OVERVIEW && !starredState && !selectionMode) {
            HomeDashboardContent(
                allFiles = visibleBase,
                foldersCount = folders.size,
                vaultFilesCount = vaultFilesCount,
                isVaultUnlocked = isVaultUnlocked,
                pendingUploads = pendingUploads,
                trackedBackupFiles = trackedBackupFiles,
                backupFolders = backupFolders,
                revokedFolderUris = revokedFolderUris,
                deviceAlbums = deviceAlbums,
                galleryPermissionState = galleryPermissionState,
                backupScanProgress = backupScanProgress,
                freeSpaceSummary = freeSpaceSummary,
                settings = settings,
                profileInitials = profileInitials,
                profilePhotoPath = resolvedProfilePhotoPath,
                isDarkTheme = isDarkTheme,
                onMenuClick = { showDrawerMenu = true },
                onSearchClick = onOpenSearch,
                onProfileClick = { showProfileDialog = true },
                onOpenMyFiles = onOpenMyFiles,
                onOpenVault = onOpenVault,
                onOpenStorage = onOpenStorage,
                onOpenStorageCategory = onOpenStorageCategory,
                onOpenDuplicates = onOpenDuplicates,
                duplicateScanState = duplicateScanState,
                onOpenBackupDashboard = onOpenBackupDashboard,
                onSetAutoBackup = onSetAutoBackup,
                onOpenFoldersSheet = {
                    onRefreshGallery()
                    showFoldersManagerSheet = true
                },
                onFreeSpaceMediaStoreDeleted = onFreeSpaceMediaStoreDeleted,
                onFreeSpaceSafDelete = onFreeSpaceSafDelete,
                onNotifyUser = onNotifyUser,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            val isSubFolder = starredState
            val screenTitle = if (starredState) "Starred" else ""

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.background)
            ) {
                if (selectionMode) {
                    val summary = MultiSelectLogic.computeSummary(
                        visibleItems = filteredFiles,
                        selectedIds = selectedIds,
                        idOf = { it.internalId },
                        sizeOf = { it.fileSize }
                    )
                    NeuSelectionBar(
                        selectedCount = summary.count,
                        totalBytes = summary.totalBytes,
                        allSelected = summary.allSelected,
                        onClear = { selectedIds = emptySet() },
                        onToggleSelectAll = {
                            selectedIds = MultiSelectLogic.toggleSelectAll(
                                visibleIds = filteredFiles.map { it.internalId },
                                selectedIds = selectedIds
                            )
                        },
                        onMove = { showMoveDialog = true },
                        onShare = {
                            onShareMultiple(selectedIds.toList())
                            selectedIds = emptySet()
                        },
                        onDownloadOffline = {
                            onDownloadFilesOffline(selectedIds.toList())
                            selectedIds = emptySet()
                        },
                        onDelete = { showBulkDeleteConfirm = true },
                        modifier = Modifier
                            .statusBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                    )
                } else {
                    NeuHeader(
                        title = screenTitle,
                        isSubScreen = isSubFolder,
                        showLogo = false,
                        onMenuOrBackClick = {
                            when {
                                starredState -> starredOnly = false
                                else -> showDrawerMenu = true
                            }
                        },
                        onSearchClick = {
                            isSearchActive = !isSearchActive
                            if (!isSearchActive) searchQuery = ""
                        },
                        isSearchActive = isSearchActive,
                        searchQuery = searchQuery,
                        onSearchQueryChange = { searchQuery = it },
                        avatarInitials = profileInitials,
                        avatarPhotoPath = resolvedProfilePhotoPath,
                        onAvatarClick = { showProfileDialog = true },
                        extraActions = {
                            if (starredState) {
                                NeuCircleButton(
                                    onClick = onToggleTheme,
                                    contentDescription = if (isDarkTheme) "Switch to Soft Light" else "Switch to Black",
                                    size = 48.dp,
                                    modifier = Modifier.testTag("theme_toggle_button")
                                ) {
                                    Icon(
                                        imageVector = if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                        contentDescription = null,
                                        tint = colors.text,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    )
                }

                val showSkeletonLoading = isInitialSyncing && visibleBase.isEmpty() && searchQuery.isBlank() && !starredState
                val showEmptyCard = filteredFiles.isEmpty() && !showSkeletonLoading
                if (showSkeletonLoading) {
                    LiquidGlassSkeletonList(
                        count = 5,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .testTag("home_skeleton_list")
                    )
                } else if (showEmptyCard) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                            .padding(bottom = 112.dp)
                    ) {
                        NeuCard(
                            cornerRadius = 26.dp,
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 32.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag(if (starredState) "starred_empty_card" else "home_empty_card")
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = when {
                                        searchQuery.isNotBlank() -> "No files match. Try another name."
                                        starredState -> "No starred files yet"
                                        else -> "Your TeleVault cloud is empty."
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 21.sp,
                                    color = colors.text,
                                    textAlign = TextAlign.Center
                                )
                                if (starredState && searchQuery.isBlank()) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .neuPressed(
                                                shape = RoundedCornerShape(18.dp),
                                                fillColor = colors.surface,
                                                shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                                                blurRadius = TeleVaultTheme.Shadows.PressedBlur
                                            )
                                            .padding(horizontal = 18.dp, vertical = 18.dp)
                                    ) {
                                        Text(
                                            text = "Tap the star on any photo, video or file to keep it here.",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 14.sp,
                                            color = colors.mutedText,
                                            textAlign = TextAlign.Center,
                                            lineHeight = 20.sp
                                        )
                                    }
                                    NeuPillButton(
                                        onClick = {
                                            starredOnly = false
                                            activeTab = LiquidHomeTab.GALLERY
                                        },
                                        isAccent = true,
                                        contentPadding = PaddingValues(horizontal = 26.dp, vertical = 14.dp),
                                        modifier = Modifier.testTag("starred_browse_gallery_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.StarOutline,
                                            contentDescription = null,
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = "Browse gallery",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.5.sp,
                                            color = colors.onAccent
                                        )
                                    }
                                } else if (searchQuery.isBlank()) {
                                    Text(
                                        text = "Tap the upload button below to add photos, videos, or files.",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 13.sp,
                                        color = colors.mutedText,
                                        textAlign = TextAlign.Center
                                    )
                                }
                            }
                        }
                    }
                } else {
                    val listSession = rememberEntranceSession(tabContentKey)
                    val isOthersTab = false
                    val homeListState = rememberLazyListState()
                    val homeDragActive = remember { BooleanArray(1) }
                    val orderedHomeIds = remember(filteredFiles) { filteredFiles.map { it.internalId } }
                    LazyColumn(
                        state = homeListState,
                        contentPadding = PaddingValues(
                            start = 20.dp,
                            end = 20.dp,
                            top = 14.dp,
                            bottom = listBottomPadding
                        ),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .dragSelectForList(
                                listState = homeListState,
                                orderedSelectableKeysProvider = { orderedHomeIds },
                                selectedKeysProvider = { selectedIds },
                                isSelectionModeProvider = { selectionMode },
                                onSelectionChanged = { selectedIds = it },
                                onDragSelectActiveChanged = { homeDragActive[0] = it },
                                resetKey = tabContentKey,
                                bottomInsetDp = listBottomPadding,
                                checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                                checkboxHitZoneDp = 64.dp
                            )
                            .testTag("home_file_list")
                    ) {
                        val isMusicFolder = false

                        itemsIndexed(
                            items = filteredFiles,
                            key = { _, f -> f.internalId },
                            contentType = { _, f ->
                                when {
                                    f.isAudio -> "audio_row"
                                    f.isImage || f.isVideo -> "media_row"
                                    else -> "doc_row"
                                }
                            }
                        ) { index, file ->
                            val trackMeta = resolvedTrackMetaMap[file.internalId]
                            val isPlayingThisTrack = isMusicFolder &&
                                activeTrackId == file.internalId &&
                                isAudioPlaying
                            val isSelected = file.internalId in selectedIds
                            val itemEnterModifier = if (index < TeleVaultMotion.MaxStaggeredItems) {
                                if (isOthersTab) {
                                    Modifier.teleVaultEnter(
                                        entranceKey = "oth_${file.internalId}",
                                        offsetY = TeleVaultMotion.OthersCardRiseDp,
                                        startScale = TeleVaultMotion.OthersCardStartScale,
                                        delayMs = TeleVaultMotion.staggerDelay(index, TeleVaultMotion.OthersCardStaggerMs),
                                        sessionTracker = listSession
                                    )
                                } else {
                                    Modifier.teleVaultEnter(
                                        entranceKey = "row_${file.internalId}",
                                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                                        startScale = TeleVaultMotion.HomeCardStartScale,
                                        delayMs = TeleVaultMotion.staggerDelay(index, TeleVaultMotion.HomeCardStaggerMs),
                                        sessionTracker = listSession
                                    )
                                }
                            } else {
                                Modifier
                            }
                            Box(modifier = itemEnterModifier) {
                                NeuHomeFileCard(
                                    file = file,
                                    pendingStatus = pendingById[file.internalId]?.status,
                                    trackMeta = if (file.isAudio) trackMeta else null,
                                    isPlayingAudio = isPlayingThisTrack,
                                    isSelected = isSelected,
                                    selectionMode = selectionMode,
                                    onRequestThumb = onRequestThumb,
                                    onClick = {
                                        if (selectionMode) {
                                            selectedIds = if (isSelected) selectedIds - file.internalId else selectedIds + file.internalId
                                        } else if (isMusicFolder || file.isAudio) {
                                            val queue = othersPartition.musicFiles.ifEmpty { listOf(file) }
                                            onPlayAudioTrack(file, queue)
                                            onOpenNowPlaying()
                                        } else {
                                            onOpenViewer(file.internalId)
                                        }
                                    },
                                    onLongClick = {
                                        if (!homeDragActive[0]) {
                                            selectedIds = selectedIds + file.internalId
                                        }
                                    },
                                    onOpenPlayer = if (file.isAudio) {
                                        {
                                            onPlayAudioTrack(file, othersPartition.musicFiles)
                                            onOpenNowPlaying()
                                        }
                                    } else null,
                                    onToggleFavorite = { onToggleFavorite(file.internalId) },
                                    onDownload = { onDownloadFile(file.internalId) },
                                    onBackupNow = { onBackupLocalFile(file.internalId) },
                                    onShare = { onShareFile(file) },
                                    onRename = { renameTarget = file },
                                    onDelete = { deleteConfirmTarget = file }
                                )
                            }
                        }
                    }
                }
            }
        }
        }

        val hideBottomBarForGallerySelection = activeTab == LiquidHomeTab.GALLERY && !starredOnly && gallerySelectionActive
        LaunchedEffect(!hideBottomBarForGallerySelection) {
            onBottomNavVisibleChanged(!hideBottomBarForGallerySelection)
        }
        if (!hideBottomBarForGallerySelection) {
            NeuBottomNavBar(
                selectedDestination = activeTab.toNavDestination(),
                onSelectDestination = { dest ->
                    when (dest) {
                        NeuNavDestination.FILES -> {
                            selectedIds = emptySet()
                            gallerySelectionActive = false
                            onGallerySelectionModeChanged(false)
                            onOpenMyFiles()
                        }
                        NeuNavDestination.MUSIC -> {
                            selectedIds = emptySet()
                            gallerySelectionActive = false
                            onGallerySelectionModeChanged(false)
                            onOpenMusicPlayer()
                        }
                        NeuNavDestination.GALLERY,
                        NeuNavDestination.OVERVIEW -> {
                            val tab = dest.toHomeTab()
                            if (tab != activeTab) {
                                selectedIds = emptySet()
                                gallerySelectionActive = false
                                onGallerySelectionModeChanged(false)
                                isSearchActive = false
                                searchQuery = ""
                            }
                            starredOnly = false
                            activeTab = tab
                        }
                    }
                },
                onUploadClick = { showUploadMenu = true },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }

        // Drawer menu overlay: grows from menu button (0.3 -> 1 with slight overshoot, 300ms), dim #8294B0 40%, close 200ms
        AnimatedVisibility(
            visible = showDrawerMenu,
            enter = if (animationsEnabled) {
                fadeIn(tween(TeleVaultMotion.MenuOpenMs, easing = TeleVaultMotion.DefaultEasing))
            } else {
                fadeIn(tween(0))
            },
            exit = if (animationsEnabled) {
                fadeOut(tween(TeleVaultMotion.MenuCloseMs, easing = TeleVaultMotion.DefaultEasing))
            } else {
                fadeOut(tween(0))
            }
        ) {
            val animScope = this
            NeuModalOverlay(onDismiss = { showDrawerMenu = false }) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = with(animScope) {
                        Modifier
                            .width(268.dp)
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(start = 20.dp, top = 68.dp)
                            .animateEnterExit(
                            enter = if (animationsEnabled) {
                                scaleIn(
                                    animationSpec = tween(
                                        durationMillis = TeleVaultMotion.MenuOpenMs,
                                        easing = TeleVaultMotion.MenuOvershootEasing
                                    ),
                                    initialScale = TeleVaultMotion.MenuStartScale,
                                    transformOrigin = TransformOrigin(0.08f, 0.04f)
                                )
                            } else {
                                EnterTransition.None
                            },
                            exit = if (animationsEnabled) {
                                scaleOut(
                                    animationSpec = tween(
                                        durationMillis = TeleVaultMotion.MenuCloseMs,
                                        easing = TeleVaultMotion.DefaultEasing
                                    ),
                                    targetScale = TeleVaultMotion.MenuStartScale,
                                    transformOrigin = TransformOrigin(0.08f, 0.04f)
                                )
                            } else {
                                ExitTransition.None
                            }
                        )
                    }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .testTag("home_menu_popup")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        NeuMenuRow(
                            icon = Icons.Rounded.SwapVert,
                            label = "Transfers",
                            testTag = "menu_transfers",
                            onClick = {
                                showDrawerMenu = false
                                onOpenTransfers()
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Outlined.StarOutline,
                            label = "Starred",
                            testTag = "menu_starred",
                            onClick = {
                                showDrawerMenu = false
                                starredOnly = true
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Outlined.Delete,
                            label = "Trash",
                            testTag = "menu_trash",
                            onClick = {
                                showDrawerMenu = false
                                onOpenTrash()
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Outlined.Settings,
                            label = "Settings",
                            testTag = "menu_settings",
                            onClick = {
                                showDrawerMenu = false
                                onOpenSettings()
                            }
                        )
                        NeuMenuRow(
                            icon = if (isDarkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                            label = if (isDarkTheme) "Soft Light" else "Black",
                            testTag = "menu_toggle_theme",
                            onClick = {
                                showDrawerMenu = false
                                onToggleTheme()
                            }
                        )
                    }
                }
            }
        }

        // Upload sheet overlay
        AnimatedVisibility(
            visible = showUploadMenu,
            enter = if (animationsEnabled) {
                fadeIn(tween(TeleVaultMotion.SheetEnterMs, easing = TeleVaultMotion.DefaultEasing))
            } else {
                fadeIn(tween(0))
            },
            exit = if (animationsEnabled) {
                fadeOut(tween(TeleVaultMotion.SheetExitMs, easing = TeleVaultMotion.DefaultEasing))
            } else {
                fadeOut(tween(0))
            }
        ) {
            val uploadAnimScope = this
            NeuModalOverlay(onDismiss = { showUploadMenu = false }) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = with(uploadAnimScope) {
                        Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 16.dp)
                            .animateEnterExit(
                            enter = if (animationsEnabled) {
                                slideInVertically(
                                    animationSpec = tween(
                                        durationMillis = TeleVaultMotion.SheetEnterMs,
                                        easing = TeleVaultMotion.DefaultEasing
                                    ),
                                    initialOffsetY = { it / 2 }
                                )
                            } else {
                                EnterTransition.None
                            },
                            exit = if (animationsEnabled) {
                                slideOutVertically(
                                    animationSpec = tween(
                                        durationMillis = TeleVaultMotion.SheetExitMs,
                                        easing = TeleVaultMotion.DefaultEasing
                                    ),
                                    targetOffsetY = { it / 2 }
                                )
                            } else {
                                ExitTransition.None
                            }
                        )
                    }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .testTag("upload_menu_sheet")
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "Upload to TeleVault",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = colors.text,
                                modifier = Modifier.weight(1f)
                            )
                            if (pendingUploads.isNotEmpty()) {
                                NeuPillButton(
                                    onClick = {
                                        showUploadMenu = false
                                        onOpenTransfers()
                                    },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "${pendingUploads.size} active",
                                        color = colors.accent,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                        NeuMenuRow(
                            icon = Icons.Rounded.AddPhotoAlternate,
                            label = "Upload photos",
                            testTag = "upload_photos_action",
                            onClick = {
                                showUploadMenu = false
                                photosPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Rounded.VideoCall,
                            label = "Upload videos",
                            testTag = "upload_videos_action",
                            onClick = {
                                showUploadMenu = false
                                videosPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Rounded.UploadFile,
                            label = "Upload files",
                            testTag = "upload_files_action",
                            onClick = {
                                showUploadMenu = false
                                anyFilesPicker.launch(arrayOf("*/*"))
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Outlined.Folder,
                            label = "Upload folder (with subfolders)",
                            testTag = "upload_folder_action",
                            onClick = {
                                showUploadMenu = false
                                folderTreePicker.launch(null)
                            }
                        )
                        NeuMenuRow(
                            icon = Icons.Rounded.CreateNewFolder,
                            label = "New folder",
                            testTag = "new_folder_action",
                            onClick = {
                                showUploadMenu = false
                                showNewFolderDialog = true
                            }
                        )
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        NeuDialog(
            onDismissRequest = { showNewFolderDialog = false },
            title = "New folder"
        ) {
            NeuTextField(
                value = folderName,
                onValueChange = { folderName = it },
                placeholder = "Folder name",
                modifier = Modifier.testTag("home_new_folder_input")
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showNewFolderDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.text)
                }
                NeuPillButton(
                    onClick = {
                        if (folderName.isNotBlank()) {
                            onCreateFolder(folderName.trim())
                            showNewFolderDialog = false
                        }
                    },
                    isAccent = true,
                    enabled = folderName.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Create", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.onAccent)
                }
            }
        }
    }

    if (showProfileDialog) {
        val totalBytes = remember(allFiles) { allFiles.sumOf { it.fileSize } }
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showProfileDialog = false },
            sheetState = sheetState,
            containerColor = colors.background,
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            dragHandle = {
                Box(
                    modifier = Modifier
                        .padding(top = 12.dp, bottom = 14.dp)
                        .width(44.dp)
                        .height(5.dp)
                        .clip(CircleShape)
                        .background(colors.shadowDark.copy(alpha = 0.85f))
                )
            },
            modifier = Modifier.testTag("profile_bottom_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 24.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuProfileAvatar(
                        photoPath = resolvedProfilePhotoPath,
                        initials = profileInitials,
                        size = 58.dp,
                        fontSize = 20.sp,
                        contentDescription = "User profile photo",
                        modifier = Modifier.testTag("profile_sheet_avatar")
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = user?.displayName ?: "TeleVault Cloud",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Channel: ${selectedChannelTitle ?: "Private Channel"}",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.5.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.height(22.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(
                        "Files" to "${allFiles.size}",
                        "Folders" to "${folders.size}",
                        "Used" to HashUtils.formatBytes(totalBytes)
                    ).forEach { (label, value) ->
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier
                                .weight(1f)
                                .neuPressed(
                                    shape = RoundedCornerShape(18.dp),
                                    fillColor = colors.surface,
                                    shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                                    blurRadius = TeleVaultTheme.Shadows.PressedBlur
                                )
                                .padding(horizontal = 8.dp, vertical = 14.dp)
                                .testTag("profile_stat_${label.lowercase()}")
                        ) {
                            Text(
                                text = value,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                color = colors.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = label,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                color = colors.mutedText,
                                maxLines = 1
                            )
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))

                NeuPillButton(
                    onClick = {
                        showProfileDialog = false
                        onSwitchChannel()
                    },
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_switch_channel_button")
                ) {
                    Text(
                        text = "Switch storage channel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.text
                    )
                }

                Spacer(Modifier.height(14.dp))

                NeuPillButton(
                    onClick = { showProfileDialog = false },
                    isAccent = true,
                    contentPadding = PaddingValues(vertical = 15.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("profile_done_button")
                ) {
                    Text(
                        text = "Done",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.onAccent
                    )
                }
            }
        }
    }

    if (showFoldersManagerSheet) {
        BackupFoldersManagerSheet(
            settings = settings,
            deviceAlbums = deviceAlbums,
            backupFolders = backupFolders,
            revokedFolderUris = revokedFolderUris,
            trackedBackupFiles = trackedBackupFiles,
            galleryPermissionState = galleryPermissionState,
            isDarkTheme = isDarkTheme,
            onToggleMediaBucket = onToggleMediaBucket,
            onAddSafFolder = onAddBackupFolder,
            onRemoveSafFolder = onRemoveBackupFolder,
            onRefreshGallery = onRefreshGallery,
            onDismiss = { showFoldersManagerSheet = false }
        )
    }

    renameTarget?.let { target ->
        RenameDialog(
            currentName = target.originalFilename,
            onConfirm = { newName ->
                onRenameFile(target.internalId, newName)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }

    deleteConfirmTarget?.let { target ->
        NeuDialog(
            onDismissRequest = { deleteConfirmTarget = null },
            title = "Delete file?"
        ) {
            Text(
                text = "Move \"${target.originalFilename}\" to Trash? You can restore it later from Trash.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Spacer(modifier = Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { deleteConfirmTarget = null },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.text)
                }
                NeuPillButton(
                    onClick = {
                        onDeleteFile(target.internalId)
                        deleteConfirmTarget = null
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Delete", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.errorTint)
                }
            }
        }
    }

    if (showMoveDialog) {
        FolderPickerDialog(
            folders = folders,
            title = "Move ${selectedIds.size} file(s) to Folder",
            onSelectFolder = { folderId ->
                pendingMoveTargetFolderId = folderId
                showMoveDialog = false
                showBulkMoveConfirm = true
            },
            onCreateFolder = { name -> onCreateFolder(name) },
            onDismiss = { showMoveDialog = false }
        )
    }

    if (showBulkMoveConfirm) {
        val targetName = pendingMoveTargetFolderId?.let { id ->
            folders.find { it.folderId == id }?.name
        } ?: "Root Cloud Drive"
        BulkActionConfirmDialog(
            title = "Move ${selectedIds.size} selected file(s)?",
            message = "Move ${selectedIds.size} file(s) to \"$targetName\"?",
            confirmLabel = "Move",
            onConfirm = {
                onMoveFiles(selectedIds.toList(), pendingMoveTargetFolderId)
                selectedIds = emptySet()
                showBulkMoveConfirm = false
            },
            onDismiss = { showBulkMoveConfirm = false }
        )
    }

    if (showBulkDeleteConfirm) {
        val totalBytes = filteredFiles.filter { it.internalId in selectedIds }.sumOf { it.fileSize.coerceAtLeast(0L) }
        val copy = MultiSelectLogic.buildDeleteConfirmation(
            count = selectedIds.size,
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
                onDeleteFiles(selectedIds.toList())
                selectedIds = emptySet()
                showBulkDeleteConfirm = false
            },
            onDismiss = { showBulkDeleteConfirm = false }
        )
    }
}

@Composable
private fun NeuSelectionBar(
    selectedCount: Int,
    totalBytes: Long = 0L,
    allSelected: Boolean,
    onClear: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onMove: () -> Unit,
    onShare: () -> Unit,
    onDownloadOffline: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.testTag("home_select_clear")
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "Clear selection", tint = colors.text)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$selectedCount selected",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (totalBytes > 0L) {
                    Text(
                        text = HashUtils.formatBytes(totalBytes),
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.5.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onToggleSelectAll,
                modifier = Modifier.testTag("home_select_all_toggle")
            ) {
                Icon(
                    imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    tint = colors.accent
                )
            }
            IconButton(
                onClick = onMove,
                modifier = Modifier.testTag("home_select_move")
            ) {
                Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Move selected", tint = colors.text)
            }
            IconButton(
                onClick = onShare,
                modifier = Modifier.testTag("home_select_share")
            ) {
                Icon(Icons.Outlined.Share, contentDescription = "Share selected", tint = colors.text)
            }
            IconButton(
                onClick = onDownloadOffline,
                modifier = Modifier.testTag("home_select_download")
            ) {
                Icon(Icons.Outlined.Download, contentDescription = "Save offline", tint = colors.text)
            }
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("home_select_delete")
            ) {
                Icon(Icons.Outlined.Delete, contentDescription = "Delete selected", tint = colors.errorTint)
            }
        }
    }
}

private fun buildFolderSummary(files: List<CloudFileEntity>): String {
    if (files.isEmpty()) return "0 items"
    val totalBytes = files.sumOf { it.fileSize }
    val countLabel = if (files.size == 1) "1 item" else "${files.size} items"
    return if (totalBytes > 0L) "$countLabel, ${HashUtils.formatBytes(totalBytes)}" else countLabel
}

@Composable
private fun NeuOthersFolderCard(
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuIconWell(size = 48.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = "Open $title",
                tint = colors.mutedText,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NeuHomeFileCard(
    file: CloudFileEntity,
    pendingStatus: String? = null,
    trackMeta: AudioTrackMeta? = null,
    isPlayingAudio: Boolean = false,
    isSelected: Boolean = false,
    selectionMode: Boolean = false,
    onRequestThumb: (CloudFileEntity) -> Unit = {},
    onClick: () -> Unit,
    onLongClick: () -> Unit = {},
    onOpenPlayer: (() -> Unit)? = null,
    onToggleFavorite: () -> Unit = {},
    onDownload: () -> Unit,
    onBackupNow: () -> Unit = {},
    onShare: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    var menuExpanded by remember { mutableStateOf(false) }

    val thumbFile = rememberVerifiedMediaFile(
        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}",
        trackMeta?.artworkPath,
        file.thumbnailLocalPath,
        if ((file.isImage || file.isVideo) && !file.isClientEncrypted) file.localCachedPath else null
    )

    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbFile?.absolutePath) {
        if (thumbFile == null && !file.isClientEncrypted && (file.isImage || file.isVideo || file.isAudio)) {
            kotlinx.coroutines.delay(65L)
            onRequestThumb(file)
        }
    }

    val titleText = if (file.isAudio) {
        com.example.audio.AudioMetadataNormalizer.cleanDisplayTitle(
            trackMeta?.title,
            file.originalFilename
        )
    } else {
        file.originalFilename
    }
    val artistText = remember(file.internalId, file.originalFilename, file.isAudio, trackMeta) {
        if (file.isAudio) {
            com.example.audio.AudioMetadataNormalizer.cleanDisplayArtist(
                trackMeta?.artist?.takeUnless { com.example.audio.AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: trackMeta?.albumArtist?.takeUnless { com.example.audio.AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                file.originalFilename
            )
        } else null
    }
    val isBackedUp = file.isCloudBackedUp
    val honestStatusSuffix = when {
        isBackedUp -> null
        pendingStatus == SyncStatus.UPLOADING.name -> "Uploading"
        pendingStatus == SyncStatus.FAILED.name || file.syncStatus == SyncStatus.FAILED.name -> "Failed"
        pendingStatus == SyncStatus.PENDING.name || file.syncStatus == SyncStatus.PENDING.name -> "Queued"
        else -> "Local only"
    }
    val metaLineText = remember(file.internalId, file.originalFilename, file.mimeType, file.fileSize, file.uploadTimestamp, file.isAudio, file.durationSeconds, trackMeta, honestStatusSuffix) {
        val base = if (file.isAudio) {
            val formatLabel = com.example.audio.MusicQueueEngine.inferAudioFormatLabel(
                file.originalFilename,
                file.mimeType
            )
            val durSec = ((trackMeta?.durationMs ?: (file.durationSeconds * 1000L)) / 1000L).toInt()
            val parts = buildList {
                if (formatLabel.isNotBlank()) add(formatLabel)
                if (durSec > 0) add(HashUtils.formatDuration(durSec))
                if (file.fileSize > 0L) add(HashUtils.formatBytes(file.fileSize))
            }
            if (parts.isNotEmpty()) parts.joinToString(" • ") else formatLiquidFileSubtitle(file)
        } else {
            formatLiquidFileSubtitle(file)
        }
        if (honestStatusSuffix != null) "$base • $honestStatusSuffix" else base
    }

    val originTracker = LocalTransferOriginTracker.current
    var rowOriginCenter by remember { mutableStateOf(Offset.Zero) }
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        pressed = isSelected,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { rowOriginCenter = it.boundsInWindow().center }
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("home_file_card_${file.internalId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            var thumbLoadFailed by remember(
                file.internalId,
                file.versionNumber,
                thumbFile?.absolutePath,
                thumbFile?.lastModified(),
                thumbFile?.length()
            ) { mutableStateOf(false) }

            if (!selectionMode && thumbFile != null && !thumbLoadFailed) {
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
                    com.example.core.util.MediaIdentityUtils.coilCacheKey("home_thumb", file, thumbFile)
                }
                val req = remember(thumbKey, context) {
                    ImageRequest.Builder(context)
                        .data(thumbFile)
                        .size(256, 256)
                        .allowRgb565(!file.isAudio)
                        .memoryCacheKey(thumbKey)
                        .diskCacheKey(thumbKey)
                        .placeholder(null)
                        .error(null)
                        .crossfade(false)
                        .build()
                }
                CoverThumb(
                    model = req,
                    cacheKey = thumbKey,
                    contentDescription = file.originalFilename,
                    outerRadius = TeleVaultTheme.Radii.Thumbnail,
                    gap = 2.dp,
                    showShadow = true,
                    onError = { thumbLoadFailed = true },
                    modifier = Modifier.size(52.dp),
                    placeholder = {
                        Icon(
                            imageVector = liquidFileLineIcon(file),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    },
                    badge = if (file.isVideo) {
                        {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(4.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Video",
                                    tint = colors.onAccent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    } else null
                )
            } else {
                NeuIconWell(size = 52.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                    if (selectionMode) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.Circle,
                            contentDescription = if (isSelected) "Selected" else "Not selected",
                            tint = colors.accent,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        Icon(
                            imageVector = liquidFileLineIcon(file),
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = titleText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = if (isPlayingAudio) colors.accent else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (file.isAudio && !artistText.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = artistText,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isPlayingAudio) {
                        Icon(
                            imageVector = Icons.Rounded.Pause,
                            contentDescription = "Playing",
                            tint = colors.accent,
                            modifier = Modifier
                                .size(13.dp)
                                .padding(end = 2.dp)
                        )
                        Spacer(modifier = Modifier.width(3.dp))
                    }
                    Text(
                        text = metaLineText,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = if (isPlayingAudio) colors.accent else colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.width(48.dp)
            ) {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("home_file_more_${file.internalId}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "File options",
                        tint = colors.mutedText,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.surface
                ) {
                    if (onOpenPlayer != null) {
                        DropdownMenuItem(
                            text = { Text("Open Player", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                            leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = colors.accent) },
                            onClick = {
                                menuExpanded = false
                                onOpenPlayer()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                if (file.isFavorite) "Remove Star" else "Star",
                                fontFamily = RobotoBoldFontFamily,
                                color = colors.text
                            )
                        },
                        leadingIcon = {
                            Icon(
                                if (file.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                                contentDescription = null,
                                tint = colors.accent
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        }
                    )
                    if (file.isCloudBackedUp) {
                        DropdownMenuItem(
                            text = { Text("Download", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                            leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null, tint = colors.accent) },
                            onClick = {
                                menuExpanded = false
                                if (rowOriginCenter != Offset.Zero) {
                                    originTracker.record(rowOriginCenter.x, rowOriginCenter.y, thumbFile)
                                }
                                onDownload()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (honestStatusSuffix == "Failed") "Retry Upload" else "Back Up Now",
                                    fontFamily = RobotoBoldFontFamily,
                                    color = colors.accent
                                )
                            },
                            leadingIcon = { Icon(Icons.Rounded.UploadFile, contentDescription = null, tint = colors.accent) },
                            onClick = {
                                menuExpanded = false
                                if (rowOriginCenter != Offset.Zero) {
                                    originTracker.record(rowOriginCenter.x, rowOriginCenter.y, thumbFile)
                                }
                                onBackupNow()
                            }
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Share", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = colors.accent) },
                        onClick = {
                            menuExpanded = false
                            onShare()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, contentDescription = null, tint = colors.accent) },
                        onClick = {
                            menuExpanded = false
                            onRename()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Delete",
                                fontFamily = RobotoBoldFontFamily,
                                color = colors.errorTint
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Delete,
                                contentDescription = null,
                                tint = colors.errorTint
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun NeuModalOverlay(
    onDismiss: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TeleVaultMotion.MenuDimColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        content = content
    )
}

@Composable
private fun NeuMenuRow(
    icon: ImageVector,
    label: String,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val blueRipple = rememberTeleVaultRipple(bounded = true)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .sizeIn(minHeight = 48.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = blueRipple,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag(testTag)
    ) {
        NeuIconWell(size = 38.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(19.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun sampleLiquidPreviewFiles(): List<CloudFileEntity> {
    val now = System.currentTimeMillis()
    return listOf(
        CloudFileEntity(
            internalId = "p1",
            telegramChannelId = -1001L,
            telegramMessageId = 101L,
            telegramFileId = 101,
            thumbnailFileId = null,
            originalFilename = "Family trip album",
            mimeType = "image/jpeg",
            fileSize = 1_288_490_188L,
            sha256Hash = "h1",
            uploadTimestamp = now
        ),
        CloudFileEntity(
            internalId = "p2",
            telegramChannelId = -1001L,
            telegramMessageId = 102L,
            telegramFileId = 102,
            thumbnailFileId = null,
            originalFilename = "Birthday video.mp4",
            mimeType = "video/mp4",
            fileSize = 356_515_840L,
            sha256Hash = "h2",
            uploadTimestamp = now
        ),
        CloudFileEntity(
            internalId = "p3",
            telegramChannelId = -1001L,
            telegramMessageId = 103L,
            telegramFileId = 103,
            thumbnailFileId = null,
            originalFilename = "Semester notes.pdf",
            mimeType = "application/pdf",
            fileSize = 5_033_164L,
            sha256Hash = "h3",
            uploadTimestamp = now - 86_400_000L
        ),
        CloudFileEntity(
            internalId = "p4",
            telegramChannelId = -1001L,
            telegramMessageId = 104L,
            telegramFileId = 104,
            thumbnailFileId = null,
            originalFilename = "Project backup.zip",
            mimeType = "application/zip",
            fileSize = 796_917_760L,
            sha256Hash = "h4",
            uploadTimestamp = now - (3L * 86_400_000L)
        )
    )
}

@Preview(name = "TeleVault Home - Light", showBackground = true, backgroundColor = 0xFFE6EBF2)
@Composable
fun TeleVaultHomeDayPreview() {
    TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
        LiquidGlassBackdrop {
            HomeScreen(
                allFiles = sampleLiquidPreviewFiles(),
                isDarkTheme = false,
                onOpenViewer = {}
            )
        }
    }
}

@Preview(name = "TeleVault Home - Midnight Dim", showBackground = true, backgroundColor = 0xFF1C1F26)
@Composable
fun TeleVaultHomeNightPreview() {
    TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
        LiquidGlassBackdrop {
            HomeScreen(
                allFiles = sampleLiquidPreviewFiles(),
                isDarkTheme = true,
                onOpenViewer = {}
            )
        }
    }
}
