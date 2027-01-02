package com.example.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoCall
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.view.LayoutInflater
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.player.TeleVaultMediaCodecSelector
import com.example.player.TeleVaultVideoStreamCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import coil.size.Size
import com.example.audio.AudioPlaybackState
import com.example.audio.SleepTimerOption
import com.example.backup.BackupScanProgress
import kotlinx.coroutines.CancellationException
import com.example.core.prefs.AppSettings
import com.example.core.util.MediaIdentityUtils
import com.example.core.util.HashUtils
import com.example.core.util.pressScale
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.FileVersionEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.storage.CloudViewTarget
import com.example.storage.VideoPlayTarget
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.viewer.DocumentParsers
import com.example.viewer.DocumentViewerKind
import com.example.viewer.IntegratedAudioViewerCard
import com.example.viewer.ResilientImageDecoder
import com.example.viewer.TdLibVideoDataSource
import com.example.viewer.UniversalFileViewerContent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private enum class VideoBackupUiStatus {
    BACKED_UP,
    UPLOADING,
    QUEUED,
    FAILED
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideosScreen(
    videos: List<CloudFileEntity>,
    pendingUploads: List<PendingUploadEntity>,
    settings: AppSettings = AppSettings(),
    folders: List<VirtualFolderEntity> = emptyList(),
    backupFolders: List<BackupFolderConfigEntity> = emptyList(),
    trackedFiles: List<BackupTrackedFileEntity> = emptyList(),
    revokedFolderUris: Set<String> = emptySet(),
    scanProgress: BackupScanProgress = BackupScanProgress(),
    onBack: () -> Unit,
    onUploadVideos: (List<Uri>) -> Unit,
    onOpenUploadSheet: () -> Unit,
    onRequestThumb: (CloudFileEntity) -> Unit,
    onOpenViewer: (String) -> Unit,
    onToggleOffline: (String) -> Unit,
    onDownloadOffline: (List<String>) -> Unit = { ids -> ids.forEach(onToggleOffline) },
    onMoveFiles: (List<String>, String?) -> Unit = { _, _ -> },
    onDeleteFiles: (List<String>) -> Unit = {},
    onCreateFolder: (String) -> Unit = {},
    onSetAutoVideoBackup: (Boolean) -> Unit = {},
    onPauseBackup: () -> Unit = {},
    onResumeBackup: () -> Unit = {},
    onSelectVideoFolder: (Uri) -> Unit = {},
    onSyncNow: () -> Unit = {},
    onRetryUpload: (String) -> Unit = {},
    onRetryFailed: () -> Unit = {}
) {
    val context = LocalContext.current
    val colors = TeleVaultTheme.colors
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showMoveConfirm by remember { mutableStateOf(false) }
    var pendingTargetFolderId by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val selectionMode = selectedIds.isNotEmpty()
    val allVideosSelected = videos.isNotEmpty() && videos.all { it.internalId in selectedIds }
    val foldersById = remember(folders) { folders.associateBy { it.folderId } }

    BackHandler(enabled = selectionMode) {
        selectedIds = emptySet()
    }

    val videoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
    ) { uris ->
        if (uris.isNotEmpty()) onUploadVideos(uris)
    }

    val videoFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onSelectVideoFolder(uri)
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onSetAutoVideoBackup(true)
    }

    val pendingVideoUploads = remember(pendingUploads) {
        pendingUploads.filter { it.mimeType.startsWith("video/", true) }
    }
    val trackedVideos = remember(trackedFiles) {
        trackedFiles.filter {
            it.mimeType.startsWith("video/", true) &&
                it.status != BackupFileStatus.LOCAL_DELETED.name
        }
    }
    val pendingByFilename = remember(pendingVideoUploads) {
        pendingVideoUploads.associateBy { it.originalFilename }
    }
    val trackedByCloudId = remember(trackedVideos) {
        trackedVideos.mapNotNull { t -> t.cloudFileInternalId?.let { it to t } }.toMap()
    }
    val trackedByFilename = remember(trackedVideos) {
        trackedVideos.associateBy { it.fileName }
    }

    val activeUploadingVideo = remember(pendingVideoUploads) {
        pendingVideoUploads.firstOrNull { it.status == SyncStatus.UPLOADING.name }
    }
    val queuedVideosCount = remember(pendingVideoUploads, trackedVideos) {
        maxOf(
            pendingVideoUploads.count {
                it.status == SyncStatus.PENDING.name || it.status == SyncStatus.UPLOADING.name
            },
            trackedVideos.count {
                it.status == BackupFileStatus.QUEUED.name ||
                    it.status == BackupFileStatus.UPLOADING.name ||
                    it.status == BackupFileStatus.MODIFIED.name
            }
        )
    }
    val failedVideosCount = remember(pendingVideoUploads, trackedVideos) {
        maxOf(
            pendingVideoUploads.count { it.status == SyncStatus.FAILED.name },
            trackedVideos.count { it.status == BackupFileStatus.FAILED.name }
        )
    }
    val completedVideosCount = remember(videos, trackedVideos) {
        maxOf(
            videos.size,
            trackedVideos.count { it.status == BackupFileStatus.BACKED_UP.name }
        )
    }

    val primaryFolder = backupFolders.firstOrNull()
    val hasRevokedFolder = backupFolders.any { it.treeUri in revokedFolderUris }

    val queueOrFailedItems = remember(pendingVideoUploads) {
        pendingVideoUploads.filter {
            it.status == SyncStatus.UPLOADING.name ||
                it.status == SyncStatus.PENDING.name ||
                it.status == SyncStatus.FAILED.name
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        if (selectionMode) {
            MultiSelectTopBar(
                selectedCount = selectedIds.size,
                allSelected = allVideosSelected,
                onToggleSelectAll = {
                    selectedIds = if (allVideosSelected) emptySet() else videos.map { it.internalId }.toSet()
                },
                onClearSelection = { selectedIds = emptySet() },
                onMoveToFolder = { showMoveDialog = true },
                onDownloadOffline = {
                    onDownloadOffline(selectedIds.toList())
                    selectedIds = emptySet()
                },
                onDelete = { showDeleteConfirm = true }
            )
        } else {
            NeuHeader(
                title = "Videos (${videos.size})",
                isSubScreen = true,
                onMenuOrBackClick = onBack,
                modifier = Modifier.teleVaultEnter(
                    entranceKey = "videos_standalone_header",
                    offsetX = TeleVaultMotion.FolderHeaderSlideDp,
                    durationMs = TeleVaultMotion.FolderFadeMs
                ),
                extraActions = {
                    NeuCircleButton(
                        onClick = onSyncNow,
                        contentDescription = "Scan & back up videos now",
                        size = 48.dp,
                        modifier = Modifier.testTag("videos_sync_now_icon")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    NeuCircleButton(
                        onClick = {
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        contentDescription = "Upload videos",
                        isAccent = true,
                        size = 48.dp,
                        modifier = Modifier.testTag("videos_upload_fab")
                    ) {
                        Icon(
                            imageVector = Icons.Default.VideoCall,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            )
        }

        val videosListSession = rememberEntranceSession("videos_standalone_list")
        val videosListState = rememberLazyListState()
        val videosDragActive = remember { BooleanArray(1) }
        val orderedVideoIds = remember(videos) { videos.map { it.internalId } }
        val videoSelectableKeySet = remember(orderedVideoIds) { orderedVideoIds.toHashSet() }
        LazyColumn(
            state = videosListState,
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 128.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .dragSelectForList(
                    listState = videosListState,
                    orderedSelectableKeysProvider = { orderedVideoIds },
                    selectedKeysProvider = { selectedIds },
                    isSelectionModeProvider = { selectionMode },
                    onSelectionChanged = { selectedIds = it },
                    onDragSelectActiveChanged = { videosDragActive[0] = it },
                    isSelectableKey = { k -> k in videoSelectableKeySet },
                    bottomInsetDp = 120.dp,
                    checkboxCorner = DragSelectCheckboxCorner.TOP_START,
                    checkboxHitZoneDp = 64.dp
                )
        ) {
            // Auto Video Backup Control Panel
            item(key = "auto_video_backup_card") {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auto_video_backup_card")
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Backup,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto Video Backup",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = when {
                                    scanProgress.isScanning -> "Scanning ${scanProgress.currentFolderName}..."
                                    activeUploadingVideo != null -> "Uploading ${activeUploadingVideo.originalFilename}"
                                    settings.backupPaused -> "Paused • Tap Resume to continue"
                                    settings.autoVideoBackupEnabled && primaryFolder != null ->
                                        "Active • Original resolution preserved"
                                    settings.autoVideoBackupEnabled -> "Select a device folder to start"
                                    else -> "Paused/Off • Original quality sync"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        NeuSwitch(
                            checked = settings.autoVideoBackupEnabled,
                            onCheckedChange = { checked ->
                                if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                onSetAutoVideoBackup(checked)
                            },
                            contentDescription = "Auto Video Backup",
                            modifier = Modifier.testTag("videos_auto_backup_switch")
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // Folder Selection Row
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CreateNewFolder,
                            contentDescription = null,
                            tint = if (hasRevokedFolder) colors.errorTint else colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    primaryFolder == null -> "No device video folder selected"
                                    backupFolders.size == 1 -> primaryFolder.displayName
                                    else -> "${primaryFolder.displayName} +${backupFolders.size - 1} folder(s)"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (hasRevokedFolder) {
                                    "Permission revoked — re-select folder"
                                } else {
                                    "Detects newly added & existing videos automatically"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (hasRevokedFolder) colors.errorTint else colors.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        NeuPillButton(
                            onClick = { videoFolderLauncher.launch(null) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("videos_select_folder_button")
                        ) {
                            Text(
                                text = when {
                                    primaryFolder == null -> "Select"
                                    hasRevokedFolder -> "Re-select"
                                    else -> "Add"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.accent
                            )
                        }
                    }

                    // Active upload progress bar
                    if (activeUploadingVideo != null || scanProgress.isScanning) {
                        Spacer(Modifier.height(10.dp))
                        val pct = if (activeUploadingVideo != null && activeUploadingVideo.fileSize > 0L) {
                            (activeUploadingVideo.bytesUploaded.toFloat() / activeUploadingVideo.fileSize.toFloat()).coerceIn(0f, 1f)
                        } else {
                            0.35f
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            NeuProgressBar(progress = pct, height = 8.dp)
                            if (activeUploadingVideo != null) {
                                Text(
                                    text = "${activeUploadingVideo.originalFilename} • ${HashUtils.formatBytes(activeUploadingVideo.bytesUploaded)} / ${HashUtils.formatBytes(activeUploadingVideo.fileSize)} (${(pct * 100).toInt()}%)",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = colors.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    // Completed / Queued / Failed Counters
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        VideoBackupMiniStat(
                            label = "Backed Up",
                            count = completedVideosCount,
                            icon = Icons.Default.CloudDone,
                            tintError = false,
                            modifier = Modifier.weight(1f)
                        )
                        VideoBackupMiniStat(
                            label = "Queued",
                            count = queuedVideosCount,
                            icon = Icons.Default.Schedule,
                            tintError = false,
                            modifier = Modifier.weight(1f)
                        )
                        VideoBackupMiniStat(
                            label = "Failed",
                            count = failedVideosCount,
                            icon = Icons.Default.ErrorOutline,
                            tintError = failedVideosCount > 0,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    // Pause/Resume & Sync Now Controls
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NeuPillButton(
                            onClick = { if (settings.backupPaused) onResumeBackup() else onPauseBackup() },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("videos_pause_resume_button")
                        ) {
                            Icon(
                                imageVector = if (settings.backupPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                contentDescription = null,
                                tint = colors.text,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (settings.backupPaused) "Resume" else "Pause",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.text
                            )
                        }
                        NeuPillButton(
                            onClick = onSyncNow,
                            isAccent = true,
                            enabled = backupFolders.isNotEmpty() || settings.backupFolderUris.isNotEmpty(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("videos_sync_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CloudUpload,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Sync Videos",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.onAccent
                            )
                        }
                    }

                    if (failedVideosCount > 0) {
                        Spacer(Modifier.height(10.dp))
                        NeuPillButton(
                            onClick = onRetryFailed,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("videos_retry_failed_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = colors.errorTint,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Retry $failedVideosCount Failed Video(s)",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.errorTint
                            )
                        }
                    }
                }
            }

            // Active / Failed Video Upload Rows
            if (queueOrFailedItems.isNotEmpty()) {
                item(key = "video_queue_header") {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenUploadSheet)
                            .padding(top = 4.dp, bottom = 2.dp)
                    ) {
                        Text(
                            text = "Upload Progress (${queueOrFailedItems.size})",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.mutedText,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Queue",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.accent
                        )
                    }
                }
                itemsIndexed(queueOrFailedItems.take(8), key = { _, up -> "vq_${up.uploadId}" }) { _, up ->
                    val pct = if (up.fileSize > 0L) (up.bytesUploaded.toFloat() / up.fileSize.toFloat()).coerceIn(0f, 1f) else 0f
                    val isFailed = up.status == SyncStatus.FAILED.name
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(40.dp)
                                    .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                            ) {
                                Icon(
                                    imageVector = if (isFailed) Icons.Default.ErrorOutline else Icons.Default.CloudUpload,
                                    contentDescription = null,
                                    tint = if (isFailed) colors.errorTint else colors.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = up.originalFilename,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        isFailed -> up.lastError ?: "Upload failed"
                                        up.status == SyncStatus.UPLOADING.name -> "Uploading ${(pct * 100).toInt()}% • ${HashUtils.formatBytes(up.fileSize)}"
                                        else -> "Queued • ${HashUtils.formatBytes(up.fileSize)}"
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = if (isFailed) colors.errorTint else colors.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (isFailed) {
                                Spacer(Modifier.width(8.dp))
                                NeuPillButton(
                                    onClick = { onRetryUpload(up.uploadId) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "Retry",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = colors.accent
                                    )
                                }
                            }
                        }
                        if (up.status == SyncStatus.UPLOADING.name) {
                            Spacer(Modifier.height(8.dp))
                            NeuProgressBar(progress = pct, height = 6.dp)
                        }
                    }
                }
            }

            if (videos.isEmpty()) {
                item(key = "empty_videos_state") {
                    EmptyCloudState(
                        title = "No Cloud Videos Yet",
                        subtitle = "Upload original-quality videos or select a folder above to auto-back up newly added videos without Telegram compression.",
                        actionLabel = "Upload Video",
                        onAction = {
                            videoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp)
                    )
                }
            } else {
                itemsIndexed(
                    items = videos,
                    key = { _, it -> it.internalId },
                    contentType = { _, _ -> "video_row" }
                ) { index, video ->
                    val thumbFile = rememberVerifiedMediaFile(
                        identityKey = "${video.internalId}|${video.telegramChannelId}|${video.telegramMessageId}|${video.versionNumber}|${video.fileSize}",
                        video.thumbnailLocalPath,
                        video.localCachedPath
                    )
                    LaunchedEffect(
                        video.internalId,
                        video.telegramMessageId,
                        video.versionNumber,
                        thumbFile?.absolutePath
                    ) {
                        if (thumbFile == null && !video.isClientEncrypted &&
                            (video.thumbnailFileId != null || video.thumbnailRemoteFileId != null || video.telegramMessageId > 0L)
                        ) {
                            onRequestThumb(video)
                        }
                    }
                    val matchingPending = pendingByFilename[video.originalFilename]
                    val matchingTracked = trackedByCloudId[video.internalId] ?: trackedByFilename[video.originalFilename]
                    val statusUi = when {
                        matchingPending?.status == SyncStatus.UPLOADING.name -> VideoBackupUiStatus.UPLOADING
                        matchingPending?.status == SyncStatus.PENDING.name -> VideoBackupUiStatus.QUEUED
                        matchingPending?.status == SyncStatus.FAILED.name ||
                            matchingTracked?.status == BackupFileStatus.FAILED.name -> VideoBackupUiStatus.FAILED
                        else -> VideoBackupUiStatus.BACKED_UP
                    }
                    val statusLabel = when (statusUi) {
                        VideoBackupUiStatus.BACKED_UP -> "Backed Up"
                        VideoBackupUiStatus.UPLOADING -> {
                            val pct = matchingPending?.takeIf { it.fileSize > 0L }?.let { pending ->
                                ((pending.bytesUploaded * 100L) / pending.fileSize).toInt().coerceIn(0, 100)
                            } ?: 0
                            "Uploading $pct%"
                        }
                        VideoBackupUiStatus.QUEUED -> "Queued"
                        VideoBackupUiStatus.FAILED -> "Failed"
                    }
                    val formatLabel = remember(video.mimeType, video.originalFilename) {
                        MediaViewerMetadataHelper.resolveFormatLabel(video.mimeType, video.originalFilename)
                    }

                    val isSelected = video.internalId in selectedIds
                    val videoEnterMod = if (index < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "vs_${video.internalId}",
                            offsetY = TeleVaultMotion.VideoCardRiseDp,
                            startScale = TeleVaultMotion.VideoCardStartScale,
                            delayMs = TeleVaultMotion.staggerDelay(index, TeleVaultMotion.VideoCardStaggerMs),
                            sessionTracker = videosListSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        pressed = isSelected,
                        contentPadding = PaddingValues(16.dp),
                        modifier = videoEnterMod
                            .fillMaxWidth()
                            .pressScale()
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .testTag("video_card_${video.internalId}")
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) {
                                            selectedIds - video.internalId
                                        } else {
                                            selectedIds + video.internalId
                                        }
                                    } else {
                                        onOpenViewer(video.internalId)
                                    }
                                },
                                onLongClick = {
                                    if (!videosDragActive[0]) {
                                        selectedIds = selectedIds + video.internalId
                                    }
                                }
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                        val tileContext = LocalContext.current
                        val videoThumbKey = remember(
                            video.internalId,
                            video.telegramChannelId,
                            video.telegramMessageId,
                            video.versionNumber,
                            video.fileSize,
                            video.sha256Hash,
                            thumbFile?.absolutePath,
                            thumbFile?.lastModified(),
                            thumbFile?.length()
                        ) {
                            if (thumbFile != null) {
                                MediaIdentityUtils.coilCacheKey("video_thumb", video, thumbFile)
                            } else null
                        }
                        val videoThumbReq = remember(videoThumbKey, thumbFile, tileContext) {
                            if (thumbFile != null && videoThumbKey != null) {
                                ImageRequest.Builder(tileContext)
                                    .data(thumbFile)
                                    .size(360, 360)
                                    .precision(Precision.INEXACT)
                                    .allowRgb565(true)
                                    .memoryCacheKey(videoThumbKey)
                                    .diskCacheKey(videoThumbKey)
                                    .placeholder(null)
                                    .error(null)
                                    .crossfade(false)
                                    .build()
                            } else null
                        }
                        CoverThumb(
                            model = videoThumbReq,
                            cacheKey = videoThumbKey,
                            contentDescription = video.originalFilename,
                            outerRadius = TeleVaultTheme.Radii.Thumbnail,
                            gap = 2.dp,
                            showShadow = videoThumbReq != null,
                            modifier = Modifier
                                .width(120.dp)
                                .aspectRatio(16f / 10f)
                                .then(
                                    if (videoThumbReq == null) {
                                        Modifier.neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                                    } else Modifier
                                ),
                            placeholder = {
                                Icon(
                                    imageVector = Icons.Default.Videocam,
                                    contentDescription = null,
                                    tint = colors.accent
                                )
                            },
                            badge = {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(colors.surface.copy(alpha = 0.85f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Play video",
                                        tint = colors.text,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                if (isSelected) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(colors.accent),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                if (video.durationSeconds > 0) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(4.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(colors.surface.copy(alpha = 0.85f))
                                            .padding(horizontal = 5.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = HashUtils.formatDuration(video.durationSeconds),
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            color = colors.text
                                        )
                                    }
                                }
                            }
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = video.originalFilename,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    append(formatLabel)
                                    append(" • ")
                                    append(HashUtils.formatBytes(video.fileSize))
                                    if (video.mediaWidth > 0 && video.mediaHeight > 0) {
                                        append(" • ${video.mediaWidth}×${video.mediaHeight}")
                                    }
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(4.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = when (statusUi) {
                                        VideoBackupUiStatus.BACKED_UP -> Icons.Default.CloudDone
                                        VideoBackupUiStatus.UPLOADING -> Icons.Default.CloudUpload
                                        VideoBackupUiStatus.QUEUED -> Icons.Default.Schedule
                                        VideoBackupUiStatus.FAILED -> Icons.Default.ErrorOutline
                                    },
                                    contentDescription = null,
                                    tint = if (statusUi == VideoBackupUiStatus.FAILED) colors.errorTint else colors.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = statusLabel,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = if (statusUi == VideoBackupUiStatus.FAILED) colors.errorTint else colors.accent,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        NeuCircleButton(
                            onClick = { onToggleOffline(video.internalId) },
                            contentDescription = if (video.isOfflinePinned) "Pinned offline" else "Download offline",
                            isSelected = video.isOfflinePinned,
                            size = 48.dp
                        ) {
                            Icon(
                                imageVector = if (video.isOfflinePinned) Icons.Default.DownloadDone else Icons.Default.CloudDownload,
                                contentDescription = null,
                                tint = if (video.isOfflinePinned) colors.accent else colors.mutedText,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        }
                    }
                }
            }
        }
    }

    if (showMoveDialog) {
        FolderPickerDialog(
            folders = folders,
            title = "Move ${selectedIds.size} Video(s) to Folder",
            onSelectFolder = { folderId ->
                pendingTargetFolderId = folderId
                showMoveDialog = false
                showMoveConfirm = true
            },
            onCreateFolder = onCreateFolder,
            onDismiss = { showMoveDialog = false }
        )
    }

    if (showMoveConfirm) {
        val destName = pendingTargetFolderId?.let { foldersById[it]?.name } ?: "Root Cloud Drive"
        BulkActionConfirmDialog(
            title = "Move ${selectedIds.size} video(s)?",
            message = "Move ${selectedIds.size} selected video(s) into '$destName'?",
            confirmLabel = "Move",
            onConfirm = {
                onMoveFiles(selectedIds.toList(), pendingTargetFolderId)
                selectedIds = emptySet()
                showMoveConfirm = false
            },
            onDismiss = { showMoveConfirm = false }
        )
    }

    if (showDeleteConfirm) {
        BulkActionConfirmDialog(
            title = "Move ${selectedIds.size} video(s) to Recycle Bin?",
            message = "Selected videos remain recoverable in the Recycle Bin until permanently deleted.",
            confirmLabel = "Move to Bin",
            isDestructive = true,
            onConfirm = {
                onDeleteFiles(selectedIds.toList())
                selectedIds = emptySet()
                showDeleteConfirm = false
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }
}

@Composable
private fun VideoBackupMiniStat(
    label: String,
    count: Int,
    icon: ImageVector,
    tintError: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val contentTint = if (tintError) colors.errorTint else colors.accent
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .padding(horizontal = 8.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(15.dp)
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = count.toString(),
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = if (tintError) colors.errorTint else colors.text
            )
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 10.sp,
                color = colors.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaViewerScreen(
    file: CloudFileEntity?,
    initialTargetId: String = file?.internalId.orEmpty(),
    files: List<CloudFileEntity> = emptyList(),
    versions: List<FileVersionEntity> = emptyList(),
    downloadProgress: Map<Int, Float>,
    channelTitle: String? = null,
    folders: List<VirtualFolderEntity> = emptyList(),
    isDarkTheme: Boolean = TeleVaultTheme.colors.isDark,
    onActiveFileChanged: (String) -> Unit = {},
    onPageFocused: (List<CloudFileEntity>, Int) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onPrepareFileForViewing: suspend (String) -> File?,
    onOpenCloudTarget: (suspend (String) -> Result<CloudViewTarget>)? = null,
    onPrepareVideoStreamTarget: (suspend (String) -> VideoPlayTarget?)? = null,
    onCreateTdLibStreamFactory: ((Int, Long) -> TdLibVideoDataSource.Factory)? = null,
    onRefreshTdLibFileId: (suspend (String) -> Int?)? = null,
    onOpenCloudPdfProxy: (suspend (Int, Long) -> Result<Pair<ParcelFileDescriptor, () -> Unit>>)? = null,
    onReleaseTempViewCache: (String) -> Unit = {},
    onReleaseCloudViewCache: (String, Int?) -> Unit = { id, _ -> onReleaseTempViewCache(id) },
    onCancelDownload: (String) -> Unit = {},
    onToggleOffline: (String) -> Unit,
    onRemoveLocalCopy: (String) -> Unit = {},
    onToggleFavorite: (String) -> Unit = {},
    onRename: (String, String) -> Unit,
    onShareFileIntent: (String) -> Unit,
    onSaveToDevice: (String, Uri) -> Unit = { _, _ -> },
    onRequestShareLink: suspend (String) -> Result<String> = { Result.failure(UnsupportedOperationException()) },
    onUploadNewVersion: (String, Uri) -> Unit = { _, _ -> },
    onRestoreVersion: (String) -> Unit = {},
    onEnrichMetadata: (String) -> Unit = {},
    onMoveToVault: (String, Boolean) -> Unit = { _, _ -> },
    onDelete: (String) -> Unit,
    onPermanentDelete: (String) -> Unit = onDelete,
    audioPlaybackState: AudioPlaybackState = AudioPlaybackState(),
    onPlayAudioTrack: (CloudFileEntity, List<CloudFileEntity>) -> Unit = { _, _ -> },
    onToggleAudioPlayPause: () -> Unit = {},
    onSeekAudio: (Long) -> Unit = {},
    onSeekAudioBy: (Long) -> Unit = {},
    onNextAudio: () -> Unit = {},
    onPrevAudio: () -> Unit = {},
    onToggleAudioShuffle: () -> Unit = {},
    onCycleAudioRepeat: () -> Unit = {},
    onSelectAudioSpeed: (Float) -> Unit = {},
    onSelectAudioSleepTimer: (SleepTimerOption) -> Unit = {},
    onOpenMusicPlayer: (() -> Unit)? = null,
    extractMusicGlowColors: suspend (String?) -> Pair<Color, Color>? = { null },
    onOpenExternal: (String) -> Unit = onShareFileIntent,
    onBackupLocalFile: (String) -> Unit = {},
    initialPage: Int = 0,
    castUiState: com.example.cast.CastUiState = com.example.cast.CastUiState(),
    castController: com.example.cast.CastMediaController? = null
) {
    val colors = TeleVaultTheme.colors
    val palette = colors
    val viewerAnimationsEnabled = LocalAnimationsEnabled.current
    val foldersByName = remember(folders) { folders.associate { it.folderId to it.name } }
    val targetId = initialTargetId.ifBlank { file?.internalId.orEmpty() }

    val pagerItems = remember(files, file) {
        val distinctFiles = ViewerPaginationHelper.deduplicateById(files) { it.internalId }
            .filterNot { it.isDeleted }
        val activeNonDeleted = file?.takeUnless { it.isDeleted }
        when {
            distinctFiles.isNotEmpty() -> {
                if (activeNonDeleted != null && distinctFiles.none { it.internalId == activeNonDeleted.internalId }) {
                    listOf(activeNonDeleted) + distinctFiles
                } else {
                    distinctFiles
                }
            }
            activeNonDeleted != null -> listOf(activeNonDeleted)
            else -> emptyList()
        }
    }

    val initialIndex = remember(targetId, pagerItems.size) {
        if (targetId.isBlank()) 0
        else pagerItems.indexOfFirst { it.internalId == targetId }.coerceAtLeast(0)
    }

    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { pagerItems.size.coerceAtLeast(1) }
    )

    var committedActiveId by remember(targetId) {
        mutableStateOf(targetId.ifBlank { pagerItems.firstOrNull()?.internalId.orEmpty() })
    }
    var hasAlignedInitialPage by remember(targetId) { mutableStateOf(false) }
    var isProgrammaticScroll by remember(targetId) { mutableStateOf(false) }
    var lastAlignedIds by remember(targetId) { mutableStateOf<List<String>>(emptyList()) }

    // Keep pager aligned to committedActiveId across initial load AND genuine list reorders/inserts,
    // without snapping back during user swipes or metadata-only updates.
    LaunchedEffect(pagerItems, targetId) {
        if (pagerItems.isEmpty()) {
            if (hasAlignedInitialPage) {
                onBack()
            }
            return@LaunchedEffect
        }
        val currentIds = pagerItems.map { it.internalId }
        if (hasAlignedInitialPage && currentIds == lastAlignedIds) {
            return@LaunchedEffect
        }
        val desiredId = if (!hasAlignedInitialPage && targetId.isNotBlank()) {
            targetId
        } else {
            committedActiveId.ifBlank { targetId }
        }
        if (hasAlignedInitialPage && pagerState.isScrollInProgress) {
            snapshotFlow { pagerState.isScrollInProgress }.first { !it }
            val userSettledId = pagerItems.getOrNull(pagerState.settledPage)?.internalId
            if (!userSettledId.isNullOrBlank()) {
                committedActiveId = userSettledId
                lastAlignedIds = currentIds
                return@LaunchedEffect
            }
        }
        val desiredIdx = pagerItems.indexOfFirst { it.internalId == desiredId }
        if (desiredIdx >= 0) {
            if (pagerState.currentPage != desiredIdx && !pagerState.isScrollInProgress) {
                isProgrammaticScroll = true
                try {
                    pagerState.scrollToPage(desiredIdx)
                } finally {
                    isProgrammaticScroll = false
                }
            }
            committedActiveId = desiredId
            hasAlignedInitialPage = true
            lastAlignedIds = currentIds
        } else if (!hasAlignedInitialPage && files.isNotEmpty() && file != null) {
            val fallbackIdx = pagerItems.indexOfFirst { it.internalId == file.internalId }
            if (fallbackIdx >= 0) {
                if (pagerState.currentPage != fallbackIdx && !pagerState.isScrollInProgress) {
                    isProgrammaticScroll = true
                    try {
                        pagerState.scrollToPage(fallbackIdx)
                    } finally {
                        isProgrammaticScroll = false
                    }
                }
                committedActiveId = file.internalId
                hasAlignedInitialPage = true
                lastAlignedIds = currentIds
            }
        } else if (hasAlignedInitialPage) {
            val fallbackIdx = pagerState.currentPage.coerceIn(0, pagerItems.lastIndex)
            pagerItems.getOrNull(fallbackIdx)?.let { committedActiveId = it.internalId }
            lastAlignedIds = currentIds
        }
    }

    // Update committedActiveId on real user swipes (settledPage changes without programmatic scroll)
    LaunchedEffect(pagerState.settledPage) {
        if (!hasAlignedInitialPage || isProgrammaticScroll) return@LaunchedEffect
        val settledFile = pagerItems.getOrNull(pagerState.settledPage) ?: return@LaunchedEffect
        if (settledFile.internalId != committedActiveId) {
            committedActiveId = settledFile.internalId
        }
        onPageFocused(pagerItems, pagerState.settledPage)
    }

    LaunchedEffect(hasAlignedInitialPage, pagerItems.size) {
        if (hasAlignedInitialPage && pagerItems.isNotEmpty()) {
            val idx = pagerItems.indexOfFirst { it.internalId == committedActiveId }
                .takeIf { it >= 0 }
                ?: pagerState.settledPage
            if (idx in pagerItems.indices) {
                onPageFocused(pagerItems, idx)
            }
        }
    }

    val nonDeletedFile = file?.takeUnless { it.isDeleted }
    val activeFile: CloudFileEntity? = nonDeletedFile?.takeIf { it.internalId == committedActiveId }
        ?: pagerItems.firstOrNull { it.internalId == committedActiveId }
        ?: nonDeletedFile
        ?: pagerItems.getOrNull(pagerState.currentPage)
    var isActivePageZoomed by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    val initialViewerContext = LocalContext.current
    val initialDisplayMetrics = remember(initialViewerContext) { initialViewerContext.resources.displayMetrics }
    var viewerContainerW by remember { mutableIntStateOf(initialDisplayMetrics.widthPixels) }
    var viewerContainerH by remember { mutableIntStateOf(initialDisplayMetrics.heightPixels) }
    val viewerTargetPx = remember(viewerContainerW, viewerContainerH) {
        ViewerImageCacheHelper.computeViewerTargetPx(viewerContainerW, viewerContainerH)
    }

    LaunchedEffect(activeFile?.internalId, hasAlignedInitialPage) {
        isActivePageZoomed = false
        if (hasAlignedInitialPage && activeFile != null) {
            onActiveFileChanged(activeFile.internalId)
        }
    }

    val localFileCache = remember(targetId) { mutableStateMapOf<String, File>() }
    val cloudImageMemoryCache = remember(targetId) { mutableStateMapOf<String, ByteArray>() }
    val videoStreamTargets = remember(targetId) { mutableStateMapOf<String, VideoPlayTarget.CloudStream>() }
    val pdfStreamTargets = remember(targetId) { mutableStateMapOf<String, CloudViewTarget.CloudPdfStream>() }
    val trackedSessionHandles = remember(targetId) { mutableStateMapOf<String, Int?>() }
    val keyToInternalId = remember(targetId) { mutableStateMapOf<String, String>() }
    val fetchingState = remember(targetId) { mutableStateMapOf<String, Boolean>() }
    val failedState = remember(targetId) { mutableStateMapOf<String, Boolean>() }
    val errorMessages = remember(targetId) { mutableStateMapOf<String, String?>() }
    val retryCounts = remember(targetId) { mutableStateMapOf<String, Int>() }

    LaunchedEffect(pagerState.settledPage, pagerItems.size) {
        if (!hasAlignedInitialPage || pagerItems.isEmpty()) return@LaunchedEffect
        val keepStart = (pagerState.settledPage - 1).coerceAtLeast(0)
        val keepEnd = (pagerState.settledPage + 1).coerceAtMost(pagerItems.lastIndex)
        val activeWindowIds = (keepStart..keepEnd).map { pagerItems[it].internalId }.toSet()
        val toEvictIds = trackedSessionHandles.keys.filter { it !in activeWindowIds }
        for (evictId in toEvictIds) {
            val tdId = trackedSessionHandles.remove(evictId)
            onReleaseCloudViewCache(evictId, tdId)
        }
        val staleKeys = keyToInternalId.filterValues { it !in activeWindowIds }.keys.toList()
        for (staleKey in staleKeys) {
            cloudImageMemoryCache.remove(staleKey)
            localFileCache.remove(staleKey)
            videoStreamTargets.remove(staleKey)
            pdfStreamTargets.remove(staleKey)
        }
    }

    DisposableEffect(targetId) {
        onDispose {
            trackedSessionHandles.forEach { (id, tdId) ->
                onReleaseCloudViewCache(id, tdId)
            }
            trackedSessionHandles.clear()
            cloudImageMemoryCache.clear()
        }
    }

    var showInfoSheet by remember { mutableStateOf(false) }
    var showShareSheet by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingSaveTarget by remember { mutableStateOf<CloudFileEntity?>(null) }

    val versionPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val current = activeFile
        if (uri != null && current != null) {
            onUploadNewVersion(current.internalId, uri)
        }
    }

    val saveToDeviceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { destUri ->
        val target = pendingSaveTarget
        pendingSaveTarget = null
        if (destUri != null && target != null) {
            onSaveToDevice(target.internalId, destUri)
        }
    }

    val viewerContext = LocalContext.current
    val activePreloadHandles = remember(targetId) { mutableMapOf<String, coil.request.Disposable>() }
    DisposableEffect(targetId) {
        onDispose {
            activePreloadHandles.values.forEach { it.dispose() }
            activePreloadHandles.clear()
        }
    }
    LaunchedEffect(
        pagerState.currentPage,
        pagerItems,
        viewerTargetPx,
        hasAlignedInitialPage,
        localFileCache.size,
        cloudImageMemoryCache.size
    ) {
        if (!hasAlignedInitialPage || pagerItems.isEmpty()) return@LaunchedEffect
        val preloadRadius = ViewerPaginationHelper.computeAdaptivePreloadRadius(viewerContext, viewerTargetPx)
        val desiredIndices = ViewerPaginationHelper.computePreloadIndices(
            currentPage = pagerState.currentPage,
            totalCount = pagerItems.size,
            radius = preloadRadius
        )
        val desiredIds = desiredIndices.map { pagerItems[it].internalId }.toSet()
        val iter = activePreloadHandles.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in desiredIds && !desiredIds.any { entry.key == "${it}_thumb" }) {
                entry.value.dispose()
                iter.remove()
            }
        }
        for (adjIdx in desiredIndices) {
            val adjFile = pagerItems.getOrNull(adjIdx) ?: continue
            if (!adjFile.isImage) continue
            val adjIdentity = "${adjFile.internalId}|${adjFile.telegramChannelId}|${adjFile.telegramMessageId}|v${adjFile.versionNumber}|${adjFile.fileSize}|${adjFile.sha256Hash.take(8)}"
            val adjBytes = cloudImageMemoryCache[adjIdentity]?.takeIf { it.isNotEmpty() }
            val adjLocal = localFileCache[adjIdentity]?.takeIf { it.exists() && it.length() > 0L }
                ?: if (adjFile.isOfflinePinned && !adjFile.isClientEncrypted && !adjFile.localCachedPath.isNullOrBlank()) {
                    File(adjFile.localCachedPath).takeIf { it.exists() && it.length() > 0L }
                } else {
                    null
                }
            if (adjBytes != null) {
                val baseKey = MediaIdentityUtils.coilCacheKey("viewer_cloud_mem_${adjBytes.size}", adjFile, null)
                if (!activePreloadHandles.containsKey(adjFile.internalId)) {
                    ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                        context = viewerContext,
                        imageBytes = adjBytes,
                        baseCacheKey = baseKey,
                        targetPx = viewerTargetPx,
                        disableDiskCache = !adjFile.isOfflinePinned
                    )?.let { activePreloadHandles[adjFile.internalId] = it }
                }
            } else if (adjLocal != null) {
                val baseKey = MediaIdentityUtils.coilCacheKey("viewer_orig", adjFile, adjLocal)
                if (!activePreloadHandles.containsKey(adjFile.internalId)) {
                    ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                        context = viewerContext,
                        imageFile = adjLocal,
                        baseCacheKey = baseKey,
                        targetPx = viewerTargetPx,
                        disableDiskCache = !adjFile.isOfflinePinned
                    )?.let { activePreloadHandles[adjFile.internalId] = it }
                }
                val thumbFile = adjFile.thumbnailLocalPath?.takeIf { path ->
                    MediaIdentityUtils.doesCachePathMatchEntityVersion(path, adjFile) &&
                        File(path).let { it.exists() && it.length() > 0L }
                }?.let(::File)
                if (thumbFile != null && !activePreloadHandles.containsKey("${adjFile.internalId}_thumb")) {
                    ViewerImageCacheHelper.preloadThumbForViewer(
                        context = viewerContext,
                        thumbFile = thumbFile,
                        fullCacheKey = ViewerImageCacheHelper.buildViewerCacheKey(baseKey, viewerTargetPx)
                    )?.let { activePreloadHandles["${adjFile.internalId}_thumb"] = it }
                }
            }
        }
    }

    val viewerBackdrop = if (activeFile != null && (activeFile.isImage || activeFile.isVideo)) {
        colors.viewerBlack
    } else {
        colors.background
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(viewerBackdrop)
            .onSizeChanged { sz ->
                if (sz.width > 0 && sz.height > 0) {
                    viewerContainerW = sz.width
                    viewerContainerH = sz.height
                }
            }
    ) {
        if (pagerItems.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "File not found",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
            }
        } else {
            val singlePageFling = PagerDefaults.flingBehavior(
                state = pagerState,
                pagerSnapDistance = PagerSnapDistance.atMost(1),
                snapPositionalThreshold = 0.2f
            )
            HorizontalPager(
                state = pagerState,
                key = { idx -> pagerItems[idx].internalId },
                beyondViewportPageCount = 2,
                flingBehavior = singlePageFling,
                userScrollEnabled = !isActivePageZoomed,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("media_viewer_pager")
            ) { pageIndex ->
                val pageFile = pagerItems.getOrNull(pageIndex) ?: return@HorizontalPager
                key(pageFile.internalId) {
                val pageIdentityKey = remember(
                    pageFile.internalId,
                    pageFile.telegramChannelId,
                    pageFile.telegramMessageId,
                    pageFile.versionNumber,
                    pageFile.fileSize,
                    pageFile.sha256Hash
                ) {
                    "${pageFile.internalId}|${pageFile.telegramChannelId}|${pageFile.telegramMessageId}|v${pageFile.versionNumber}|${pageFile.fileSize}|${pageFile.sha256Hash.take(8)}"
                }
                val cachedEntry = localFileCache[pageIdentityKey]
                val memCached = remember(pageIdentityKey, cachedEntry, pageFile.fileSize, pageFile.sha256Hash, pageFile.isClientEncrypted) {
                    cachedEntry?.takeIf {
                        MediaIdentityUtils.validateCachedMediaFile(it, pageFile.fileSize, pageFile.sha256Hash, verifySha256 = false) ||
                            (pageFile.isClientEncrypted && it.exists() && it.length() > 0L)
                    }
                }
                val memImageBytes = cloudImageMemoryCache[pageIdentityKey]?.takeIf { it.isNotEmpty() }
                val diskCached = remember(
                    pageIdentityKey,
                    pageFile.isOfflinePinned,
                    pageFile.isClientEncrypted,
                    pageFile.localCachedPath,
                    pageFile.fileSize,
                    pageFile.sha256Hash
                ) {
                    if (pageFile.isOfflinePinned && !pageFile.isClientEncrypted && !pageFile.localCachedPath.isNullOrBlank()) {
                        File(pageFile.localCachedPath).takeIf {
                            MediaIdentityUtils.doesCachePathMatchEntityVersion(pageFile.localCachedPath, pageFile) &&
                                MediaIdentityUtils.validateCachedMediaFile(it, pageFile.fileSize, pageFile.sha256Hash, verifySha256 = false)
                        }
                    } else {
                        null
                    }
                }
                val cachedLocal = memCached ?: diskCached
                val fetchFailed = failedState[pageIdentityKey] == true
                val errorText = errorMessages[pageIdentityKey]
                val retryAttempt = retryCounts[pageIdentityKey] ?: 0

                val viewerKind = remember(pageIdentityKey, pageFile.mimeType, pageFile.originalFilename) {
                    DocumentParsers.detectViewerKind(pageFile.mimeType, pageFile.originalFilename)
                }
                val autoPreview = remember(viewerKind, pageFile.fileSize) {
                    DocumentParsers.isAutoPreviewSupported(viewerKind, pageFile.fileSize)
                }
                val activeStreamTarget = videoStreamTargets[pageIdentityKey]
                val activePdfStreamTarget = pdfStreamTargets[pageIdentityKey]
                val shouldAutoOpenCloud = viewerKind != DocumentViewerKind.AUDIO &&
                    !fetchFailed &&
                    (autoPreview ||
                        (onOpenCloudTarget == null &&
                            pageFile.isVideo &&
                            !pageFile.isClientEncrypted &&
                            onPrepareVideoStreamTarget != null &&
                            onCreateTdLibStreamFactory != null))
                val isFetching = fetchingState[pageIdentityKey] == true ||
                    (shouldAutoOpenCloud &&
                        fetchingState[pageIdentityKey] == null &&
                        cachedLocal == null &&
                        memImageBytes == null &&
                        activeStreamTarget == null &&
                        activePdfStreamTarget == null)

                LaunchedEffect(
                    pageIdentityKey,
                    cachedLocal?.absolutePath,
                    memImageBytes != null,
                    retryAttempt,
                    autoPreview
                ) {
                    keyToInternalId[pageIdentityKey] = pageFile.internalId
                    if (viewerKind == DocumentViewerKind.AUDIO) {
                        fetchingState[pageIdentityKey] = false
                        failedState[pageIdentityKey] = false
                        errorMessages.remove(pageIdentityKey)
                        if (cachedLocal != null && cachedLocal.exists() && cachedLocal.length() > 0L) {
                            localFileCache[pageIdentityKey] = cachedLocal
                        }
                    } else if (cachedLocal != null && cachedLocal.exists() && cachedLocal.length() > 0L) {
                        localFileCache[pageIdentityKey] = cachedLocal
                        cloudImageMemoryCache.remove(pageIdentityKey)
                        videoStreamTargets.remove(pageIdentityKey)
                        pdfStreamTargets.remove(pageIdentityKey)
                        fetchingState[pageIdentityKey] = false
                        failedState[pageIdentityKey] = false
                        errorMessages.remove(pageIdentityKey)
                    } else if (memImageBytes != null) {
                        fetchingState[pageIdentityKey] = false
                        failedState[pageIdentityKey] = false
                        errorMessages.remove(pageIdentityKey)
                    } else if (onOpenCloudTarget != null) {
                        localFileCache.remove(pageIdentityKey)
                        cloudImageMemoryCache.remove(pageIdentityKey)
                        videoStreamTargets.remove(pageIdentityKey)
                        pdfStreamTargets.remove(pageIdentityKey)
                        if (autoPreview || retryAttempt > 0) {
                            fetchingState[pageIdentityKey] = true
                            failedState[pageIdentityKey] = false
                            errorMessages.remove(pageIdentityKey)
                            val outcome = try {
                                onOpenCloudTarget(pageFile.internalId)
                            } catch (ce: CancellationException) {
                                fetchingState[pageIdentityKey] = false
                                throw ce
                            }
                            outcome.fold(
                                onSuccess = { target ->
                                    if (!target.isOfflinePinned) {
                                        trackedSessionHandles[pageFile.internalId] = target.tdLibFileId
                                    }
                                    when (target) {
                                        is CloudViewTarget.CloudImageMemory -> {
                                            cloudImageMemoryCache[pageIdentityKey] = target.bytes
                                            failedState[pageIdentityKey] = false
                                        }
                                        is CloudViewTarget.LocalFileTarget -> {
                                            localFileCache[pageIdentityKey] = target.file
                                            failedState[pageIdentityKey] = false
                                        }
                                        is CloudViewTarget.CloudVideoStream -> {
                                            videoStreamTargets[pageIdentityKey] = VideoPlayTarget.CloudStream(
                                                fileId = target.tdLibFileId,
                                                fileSize = target.fileSize,
                                                mimeType = target.mimeType,
                                                fileName = target.fileName
                                            )
                                            failedState[pageIdentityKey] = false
                                        }
                                        is CloudViewTarget.CloudPdfStream -> {
                                            pdfStreamTargets[pageIdentityKey] = target
                                            failedState[pageIdentityKey] = false
                                        }
                                    }
                                },
                                onFailure = { err ->
                                    failedState[pageIdentityKey] = true
                                    errorMessages[pageIdentityKey] = err.localizedMessage
                                        ?: "Unable to load file from Telegram Cloud."
                                }
                            )
                            fetchingState[pageIdentityKey] = false
                        }
                    } else if (
                        pageFile.isVideo &&
                        !pageFile.isClientEncrypted &&
                        onPrepareVideoStreamTarget != null &&
                        onCreateTdLibStreamFactory != null
                    ) {
                        fetchingState[pageIdentityKey] = true
                        failedState[pageIdentityKey] = false
                        errorMessages.remove(pageIdentityKey)
                        val target = try {
                            onPrepareVideoStreamTarget(pageFile.internalId)
                        } catch (ce: CancellationException) {
                            fetchingState[pageIdentityKey] = false
                            throw ce
                        }
                        when (target) {
                            is VideoPlayTarget.LocalFile -> {
                                localFileCache[pageIdentityKey] = target.file
                                videoStreamTargets.remove(pageIdentityKey)
                                if (target.isTemporaryUnpinned) {
                                    trackedSessionHandles[pageFile.internalId] = pageFile.telegramFileId
                                }
                                failedState[pageIdentityKey] = false
                            }
                            is VideoPlayTarget.CloudStream -> {
                                localFileCache.remove(pageIdentityKey)
                                videoStreamTargets[pageIdentityKey] = target
                                trackedSessionHandles[pageFile.internalId] = target.fileId
                                failedState[pageIdentityKey] = false
                            }
                            null -> {
                                localFileCache.remove(pageIdentityKey)
                                videoStreamTargets.remove(pageIdentityKey)
                                val downloaded = try {
                                    onPrepareFileForViewing(pageFile.internalId)
                                } catch (ce: CancellationException) {
                                    fetchingState[pageIdentityKey] = false
                                    throw ce
                                }
                                if (downloaded != null && MediaIdentityUtils.validateCachedMediaFile(downloaded, pageFile.fileSize, pageFile.sha256Hash, verifySha256 = false)) {
                                    localFileCache[pageIdentityKey] = downloaded
                                    if (!pageFile.isOfflinePinned) {
                                        trackedSessionHandles[pageFile.internalId] = pageFile.telegramFileId
                                    }
                                    failedState[pageIdentityKey] = false
                                } else {
                                    failedState[pageIdentityKey] = true
                                    errorMessages[pageIdentityKey] = "Unable to stream video from Telegram Cloud."
                                }
                            }
                        }
                        fetchingState[pageIdentityKey] = false
                    } else {
                        localFileCache.remove(pageIdentityKey)
                        videoStreamTargets.remove(pageIdentityKey)
                        if (autoPreview || retryAttempt > 0) {
                            fetchingState[pageIdentityKey] = true
                            failedState[pageIdentityKey] = false
                            errorMessages.remove(pageIdentityKey)
                            val downloaded = try {
                                onPrepareFileForViewing(pageFile.internalId)
                            } catch (ce: CancellationException) {
                                fetchingState[pageIdentityKey] = false
                                throw ce
                            }
                            val isValidDownloaded = downloaded != null && (
                                (pageFile.isClientEncrypted && downloaded.exists() && downloaded.length() > 0L) ||
                                    MediaIdentityUtils.validateCachedMediaFile(downloaded, pageFile.fileSize, pageFile.sha256Hash, verifySha256 = false)
                                )
                            if (isValidDownloaded && downloaded != null) {
                                localFileCache[pageIdentityKey] = downloaded
                                if (!pageFile.isOfflinePinned && !pageFile.isClientEncrypted) {
                                    trackedSessionHandles[pageFile.internalId] = pageFile.telegramFileId
                                }
                                failedState[pageIdentityKey] = false
                            } else {
                                failedState[pageIdentityKey] = true
                                errorMessages[pageIdentityKey] = "Unable to fetch file from Telegram Cloud."
                            }
                            fetchingState[pageIdentityKey] = false
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        viewerKind == DocumentViewerKind.AUDIO -> {
                            val audioQueue = remember(pagerItems) {
                                pagerItems.filter { it.isAudio }.ifEmpty { listOf(pageFile) }
                            }
                            key(pageIdentityKey) {
                                IntegratedAudioViewerCard(
                                    cloudFile = pageFile,
                                    playbackState = audioPlaybackState,
                                    onPlayThisTrack = { onPlayAudioTrack(pageFile, audioQueue) },
                                    onTogglePlayPause = onToggleAudioPlayPause,
                                    onSeek = onSeekAudio,
                                    onNext = onNextAudio,
                                    onPrev = onPrevAudio,
                                    onOpenExternal = { onOpenExternal(pageFile.internalId) },
                                    onShare = { onShareFileIntent(pageFile.internalId) },
                                    isDarkTheme = isDarkTheme,
                                    onSeekBy = onSeekAudioBy,
                                    onToggleShuffle = onToggleAudioShuffle,
                                    onCycleRepeat = onCycleAudioRepeat,
                                    onSelectSpeed = onSelectAudioSpeed,
                                    onSelectSleepTimer = onSelectAudioSleepTimer,
                                    onOpenMusicPlayer = onOpenMusicPlayer,
                                    extractGlowColors = extractMusicGlowColors,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        pageFile.isVideo && cachedLocal != null && cachedLocal.exists() -> {
                            key(pageIdentityKey, cachedLocal.absolutePath, cachedLocal.lastModified(), cachedLocal.length()) {
                                Media3VideoPlayer(
                                    videoFile = cachedLocal,
                                    mimeType = pageFile.mimeType,
                                    fileName = pageFile.originalFilename,
                                    isActivePage = (pageIndex == pagerState.settledPage),
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        pageFile.isVideo && activeStreamTarget != null && onCreateTdLibStreamFactory != null -> {
                            val streamUri = remember(pageIdentityKey, activeStreamTarget.fileId, activeStreamTarget.fileSize) {
                                TdLibVideoDataSource.buildCloudStreamUri(
                                    fileId = activeStreamTarget.fileId,
                                    internalId = pageFile.internalId,
                                    fileSize = activeStreamTarget.fileSize
                                )
                            }
                            val streamFactory = remember(pageIdentityKey, activeStreamTarget.fileId, activeStreamTarget.fileSize) {
                                onCreateTdLibStreamFactory(activeStreamTarget.fileId, activeStreamTarget.fileSize)
                            }
                            key(pageIdentityKey, activeStreamTarget.fileId) {
                                Media3VideoPlayer(
                                    streamFactory = streamFactory,
                                    streamUri = streamUri,
                                    streamKey = "${pageIdentityKey}_${activeStreamTarget.fileId}",
                                    mimeType = pageFile.mimeType,
                                    fileName = pageFile.originalFilename,
                                    isActivePage = (pageIndex == pagerState.settledPage),
                                    onRetryRefreshStream = {
                                        videoStreamTargets.remove(pageIdentityKey)
                                        retryCounts[pageIdentityKey] = (retryCounts[pageIdentityKey] ?: 0) + 1
                                    },
                                    onRefreshFileId = if (onRefreshTdLibFileId != null) {
                                        { onRefreshTdLibFileId(pageFile.internalId) }
                                    } else null,
                                    onDisposePlayer = {
                                        if (!pageFile.isOfflinePinned) {
                                            onReleaseCloudViewCache(pageFile.internalId, activeStreamTarget.fileId)
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        pageFile.isImage && memImageBytes != null -> {
                            val viewerImageKey = remember(pageIdentityKey, memImageBytes.size) {
                                MediaIdentityUtils.coilCacheKey("viewer_cloud_mem_${memImageBytes.size}", pageFile, null)
                            }
                            val cloudThumbPlaceholderKey = remember<String?>(
                                pageIdentityKey,
                                pageFile.thumbnailRemoteFileId,
                                pageFile.telegramRemoteFileId,
                                pageFile.thumbnailLocalPath
                            ) {
                                val buckets = listOf(560, 420, 360, 352, 320, 288, 280, 256, 240, 224, 192)
                                val thumbPath = pageFile.thumbnailLocalPath?.takeIf { it.isNotBlank() }
                                val candidates = buildList {
                                    for (px in buckets) {
                                        add(MediaIdentityUtils.buildStableThumbnailCacheKey(pageFile, px))
                                    }
                                    if (thumbPath != null) {
                                        val base = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", pageFile, thumbPath)
                                        for (px in buckets) {
                                            add("${base}_$px")
                                        }
                                    }
                                }
                                ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                                    context = viewerContext,
                                    deviceUniqueKey = null,
                                    sizeBytes = pageFile.fileSize,
                                    additionalKeyCandidates = candidates
                                )
                            }
                            key(viewerImageKey) {
                                ZoomablePhotoView(
                                    imageBytes = memImageBytes,
                                    placeholderMemoryCacheKey = cloudThumbPlaceholderKey,
                                    imageCacheKey = viewerImageKey,
                                    disableDiskCache = !pageFile.isOfflinePinned,
                                    contentDescription = pageFile.originalFilename,
                                    resetKey = viewerImageKey,
                                    onTap = { chromeVisible = !chromeVisible },
                                    onZoomChanged = { zoomed ->
                                        if (pageIndex == pagerState.currentPage) {
                                            isActivePageZoomed = zoomed
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        pageFile.isImage && cachedLocal != null && cachedLocal.exists() -> {
                            val viewerImageKey = remember(
                                pageIdentityKey,
                                cachedLocal.absolutePath,
                                cachedLocal.lastModified(),
                                cachedLocal.length()
                            ) {
                                MediaIdentityUtils.coilCacheKey("viewer_orig", pageFile, cachedLocal)
                            }
                            val cloudThumbPlaceholderKey = remember<String?>(
                                pageIdentityKey,
                                pageFile.thumbnailRemoteFileId,
                                pageFile.telegramRemoteFileId,
                                pageFile.thumbnailLocalPath
                            ) {
                                val buckets = listOf(560, 420, 360, 352, 320, 288, 280, 256, 240, 224, 192)
                                val thumbPath = pageFile.thumbnailLocalPath?.takeIf { it.isNotBlank() }
                                val candidates = buildList {
                                    for (px in buckets) {
                                        add(MediaIdentityUtils.buildStableThumbnailCacheKey(pageFile, px))
                                    }
                                    if (thumbPath != null) {
                                        val base = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", pageFile, thumbPath)
                                        for (px in buckets) {
                                            add("${base}_$px")
                                        }
                                    }
                                }
                                ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                                    context = viewerContext,
                                    deviceUniqueKey = null,
                                    sizeBytes = pageFile.fileSize,
                                    additionalKeyCandidates = candidates
                                )
                            }
                            key(viewerImageKey) {
                                ZoomablePhotoView(
                                    imageFile = cachedLocal,
                                    placeholderMemoryCacheKey = cloudThumbPlaceholderKey,
                                    imageCacheKey = viewerImageKey,
                                    disableDiskCache = !pageFile.isOfflinePinned,
                                    contentDescription = pageFile.originalFilename,
                                    resetKey = viewerImageKey,
                                    onTap = { chromeVisible = !chromeVisible },
                                    onZoomChanged = { zoomed ->
                                        if (pageIndex == pagerState.currentPage) {
                                            isActivePageZoomed = zoomed
                                        }
                                    },
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        viewerKind == DocumentViewerKind.PDF && activePdfStreamTarget != null -> {
                            key(pageIdentityKey, activePdfStreamTarget.tdLibFileId) {
                                UniversalFileViewerContent(
                                    cloudFile = pageFile,
                                    localFile = cachedLocal,
                                    viewerKind = viewerKind,
                                    audioPlaybackState = audioPlaybackState,
                                    onPlayAudioTrack = { onPlayAudioTrack(pageFile, listOf(pageFile)) },
                                    onToggleAudioPlayPause = onToggleAudioPlayPause,
                                    onSeekAudio = onSeekAudio,
                                    onNextAudio = onNextAudio,
                                    onPrevAudio = onPrevAudio,
                                    onOpenExternal = { onOpenExternal(pageFile.internalId) },
                                    onShare = { onShareFileIntent(pageFile.internalId) },
                                    onChromeToggle = { chromeVisible = !chromeVisible },
                                    chromeVisible = chromeVisible,
                                    onZoomChanged = { zoomed ->
                                        if (pageIndex == pagerState.currentPage) {
                                            isActivePageZoomed = zoomed
                                        }
                                    },
                                    cloudPdfStream = activePdfStreamTarget,
                                    onOpenCloudPdfProxy = onOpenCloudPdfProxy,
                                    initialPage = if (pageFile.internalId == targetId) initialPage else 0,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        cachedLocal != null && cachedLocal.exists() -> {
                            key(pageIdentityKey, cachedLocal.absolutePath, cachedLocal.lastModified(), cachedLocal.length()) {
                                UniversalFileViewerContent(
                                    cloudFile = pageFile,
                                    localFile = cachedLocal,
                                    viewerKind = viewerKind,
                                    audioPlaybackState = audioPlaybackState,
                                    onPlayAudioTrack = { onPlayAudioTrack(pageFile, listOf(pageFile)) },
                                    onToggleAudioPlayPause = onToggleAudioPlayPause,
                                    onSeekAudio = onSeekAudio,
                                    onNextAudio = onNextAudio,
                                    onPrevAudio = onPrevAudio,
                                    onOpenExternal = { onOpenExternal(pageFile.internalId) },
                                    onShare = { onShareFileIntent(pageFile.internalId) },
                                    onChromeToggle = { chromeVisible = !chromeVisible },
                                    chromeVisible = chromeVisible,
                                    onZoomChanged = { zoomed ->
                                        if (pageIndex == pagerState.currentPage) {
                                            isActivePageZoomed = zoomed
                                        }
                                    },
                                    initialPage = if (pageFile.internalId == targetId) initialPage else 0,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                        isFetching -> {
                            val progressiveThumb = remember(pageIdentityKey, pageFile.thumbnailLocalPath) {
                                pageFile.thumbnailLocalPath?.takeIf { path ->
                                    MediaIdentityUtils.doesCachePathMatchEntityVersion(path, pageFile) &&
                                        File(path).let { it.exists() && it.length() > 0L }
                                }?.let(::File)
                            }
                            if (pageFile.isImage && progressiveThumb != null) {
                                val thumbKey = remember(pageIdentityKey, progressiveThumb.absolutePath, progressiveThumb.lastModified()) {
                                    "prog_thumb_${pageIdentityKey}_${progressiveThumb.lastModified()}"
                                }
                                key(thumbKey) {
                                    AsyncImage(
                                        model = ImageRequest.Builder(LocalContext.current)
                                            .data(progressiveThumb)
                                            .size(512, 512)
                                            .precision(Precision.INEXACT)
                                            .memoryCacheKey(thumbKey)
                                            .placeholder(null)
                                            .error(null)
                                            .crossfade(false)
                                            .build(),
                                        contentDescription = null,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .graphicsLayer { alpha = 0.65f }
                                            .clickable { chromeVisible = !chromeVisible }
                                    )
                                }
                            }
                            val progress = pageFile.telegramFileId?.let { downloadProgress[it] }
                            NeuCard(
                                cornerRadius = TeleVaultTheme.Radii.Card,
                                contentPadding = PaddingValues(24.dp)
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    if (progress != null) {
                                        CircularProgressIndicator(
                                            progress = { progress },
                                            color = colors.accent
                                        )
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = if (pageFile.isClientEncrypted) "Decrypting ${(progress * 100).toInt()}%..."
                                            else "Streaming from Cloud ${(progress * 100).toInt()}%...",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                    } else {
                                        CircularProgressIndicator(color = colors.accent)
                                        Spacer(Modifier.height(10.dp))
                                        Text(
                                            text = if (pageFile.isClientEncrypted) "Streaming & decrypting..."
                                            else "Opening from Telegram Cloud...",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                    }
                                    Spacer(Modifier.height(12.dp))
                                    NeuPillButton(
                                        onClick = {
                                            onCancelDownload(pageFile.internalId)
                                            fetchingState[pageIdentityKey] = false
                                            failedState[pageIdentityKey] = true
                                        },
                                        modifier = Modifier.testTag("viewer_cancel_download_button")
                                    ) {
                                        Text(
                                            text = "Cancel",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                    }
                                }
                            }
                        }
                        else -> {
                            NeuCard(
                                cornerRadius = TeleVaultTheme.Radii.Card,
                                onClick = { chromeVisible = !chromeVisible },
                                contentPadding = PaddingValues(24.dp),
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = if (pageFile.isClientEncrypted) Icons.Default.Lock else fileTypeIcon(pageFile.mimeType),
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(60.dp)
                                    )
                                    Spacer(Modifier.height(16.dp))
                                    Text(
                                        text = pageFile.originalFilename,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp,
                                        color = colors.text,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = errorText ?: "${HashUtils.formatBytes(pageFile.fileSize)} • ${pageFile.mimeType}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (fetchFailed && !errorText.isNullOrBlank()) {
                                            colors.errorTint
                                        } else {
                                            colors.mutedText
                                        },
                                        textAlign = TextAlign.Center
                                    )
                                    Spacer(Modifier.height(20.dp))
                                    if (autoPreview || pageFile.isImage || pageFile.isVideo || fetchFailed) {
                                        NeuPillButton(
                                            onClick = {
                                                failedState[pageIdentityKey] = false
                                                errorMessages.remove(pageIdentityKey)
                                                retryCounts[pageIdentityKey] = retryAttempt + 1
                                            },
                                            isAccent = true,
                                            modifier = Modifier.testTag("viewer_retry_download_button")
                                        ) {
                                            Icon(Icons.Default.Refresh, contentDescription = null, tint = colors.onAccent)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = if (fetchFailed) "Retry" else "Open from Cloud",
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.onAccent
                                            )
                                        }
                                    } else {
                                        NeuPillButton(
                                            onClick = { onOpenExternal(pageFile.internalId) },
                                            isAccent = true
                                        ) {
                                            Icon(Icons.Default.Share, contentDescription = null, tint = colors.onAccent)
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                text = "Open With Another App",
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                color = colors.onAccent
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
        }

        // Floating neumorphic viewer top bar (toggled by single tap on photo)
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(if (viewerAnimationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (viewerAnimationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .neuRaised(
                            shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                            fillColor = colors.surface.copy(alpha = 0.94f),
                            shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                            blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                        )
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    NeuCircleButton(
                        onClick = onBack,
                        contentDescription = "Back",
                        size = 48.dp,
                        modifier = Modifier.testTag("viewer_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = colors.text,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = activeFile?.originalFilename ?: "Viewer",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (pagerItems.size > 1) {
                            Text(
                                text = "${pagerState.currentPage + 1} / ${pagerItems.size}",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = colors.mutedText
                            )
                        }
                    }
                    if (activeFile != null) {
                        if (castController != null &&
                            !activeFile.isClientEncrypted &&
                            (activeFile.isImage || activeFile.isVideo || activeFile.isAudio)
                        ) {
                            com.example.cast.CastIconButton(
                                connectionState = castUiState.connectionState,
                                onClick = {
                                    val castItems = pagerItems
                                        .filter { !it.isClientEncrypted && (it.isImage || it.isVideo || it.isAudio) }
                                        .map { cf ->
                                            com.example.cast.CastMediaItem(
                                                id = cf.internalId,
                                                title = cf.originalFilename,
                                                mimeType = cf.mimeType,
                                                isImage = cf.isImage,
                                                isVideo = cf.isVideo,
                                                isAudio = cf.isAudio,
                                                localPath = cf.localCachedPath
                                            )
                                        }
                                    val startIdx = castItems.indexOfFirst { it.id == activeFile.internalId }.coerceAtLeast(0)
                                    castController.prepareQueue(castItems, startIdx) { castItem ->
                                        onPrepareFileForViewing(castItem.id)
                                    }
                                    showCastSheet = true
                                }
                            )
                        }
                        NeuCircleButton(
                            onClick = { onToggleFavorite(activeFile.internalId) },
                            contentDescription = "Toggle favorite",
                            isSelected = activeFile.isFavorite,
                            size = 48.dp,
                            modifier = Modifier.testTag("viewer_favorite_button")
                        ) {
                            Icon(
                                imageVector = if (activeFile.isFavorite) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        if (activeFile.isCloudBackedUp) {
                            NeuCircleButton(
                                onClick = { onToggleOffline(activeFile.internalId) },
                                contentDescription = "Toggle offline download",
                                isSelected = activeFile.isOfflinePinned,
                                size = 48.dp,
                                modifier = Modifier.testTag("viewer_offline_button")
                            ) {
                                Icon(
                                    imageVector = if (activeFile.isOfflinePinned) Icons.Default.DownloadDone else Icons.Default.CloudDownload,
                                    contentDescription = null,
                                    tint = if (activeFile.isOfflinePinned) colors.accent else colors.text,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        } else {
                            NeuCircleButton(
                                onClick = { onBackupLocalFile(activeFile.internalId) },
                                contentDescription = "Back Up Now",
                                size = 48.dp,
                                modifier = Modifier.testTag("viewer_backup_now_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CloudUpload,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // Floating neumorphic bottom quick action bar (Share, Save to Device, Info Details, Delete)
        AnimatedVisibility(
            visible = chromeVisible && activeFile != null,
            enter = fadeIn(tween(if (viewerAnimationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (viewerAnimationsEnabled) 180 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val targetFile = activeFile
            if (targetFile != null) {
                CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                    Row(
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp)
                            .neuRaised(
                                shape = RoundedCornerShape(TeleVaultTheme.Radii.NavBar),
                                fillColor = colors.surface.copy(alpha = 0.94f),
                                shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                                blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                            )
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        ViewerBottomAction(
                            icon = Icons.Default.Share,
                            label = "Share",
                            onClick = { showShareSheet = true },
                            modifier = Modifier.testTag("viewer_action_share")
                        )
                        ViewerBottomAction(
                            icon = Icons.Default.Download,
                            label = "Save",
                            onClick = {
                                pendingSaveTarget = targetFile
                                saveToDeviceLauncher.launch(targetFile.originalFilename)
                            },
                            modifier = Modifier.testTag("viewer_action_save")
                        )
                        ViewerBottomAction(
                            icon = Icons.Default.Info,
                            label = "Details",
                            onClick = { showInfoSheet = true },
                            modifier = Modifier.testTag("viewer_action_details")
                        )
                        ViewerBottomAction(
                            icon = Icons.Default.Delete,
                            label = "Delete",
                            isDestructive = true,
                            onClick = { showDeleteConfirm = true },
                            modifier = Modifier.testTag("viewer_action_delete")
                        )
                    }
                }
            }
        }
    }

    if (showShareSheet && activeFile != null) {
        ShareOptionsBottomSheet(
            file = activeFile,
            onRequestShareLink = onRequestShareLink,
            onShareFileIntent = onShareFileIntent,
            onDismiss = { showShareSheet = false }
        )
    }

    if (showCastSheet && castController != null) {
        com.example.cast.CastControllerSheet(
            state = castUiState,
            onStartDiscovery = castController::startDiscovery,
            onStopDiscovery = castController::stopDiscovery,
            onConnectDevice = castController::connectToDevice,
            onDisconnect = castController::disconnect,
            onReconnect = castController::reconnect,
            onTogglePlayPause = castController::togglePlayPause,
            onSeekTo = castController::seekTo,
            onSkipPrevious = castController::skipPrevious,
            onSkipNext = castController::skipNext,
            onDismiss = { showCastSheet = false }
        )
    }

    if (showInfoSheet && activeFile != null) {
        val infoLocalFile = localFileCache[activeFile.internalId]
            ?: activeFile.localCachedPath?.let { File(it) }?.takeIf { it.exists() }
        val formatLabel = remember(activeFile.internalId, activeFile.mimeType, activeFile.originalFilename) {
            MediaViewerMetadataHelper.resolveFormatLabel(activeFile.mimeType, activeFile.originalFilename)
        }
        val resolution = remember(activeFile.internalId, infoLocalFile?.absolutePath, activeFile.mediaWidth, activeFile.mediaHeight) {
            MediaViewerMetadataHelper.resolveExactResolution(infoLocalFile, activeFile)
        }
        val capturedDisplay = remember(activeFile.internalId, infoLocalFile?.absolutePath, activeFile.exifSummary) {
            MediaViewerMetadataHelper.extractCapturedDateDisplay(infoLocalFile, activeFile.exifSummary)
        }
        val storageLocation = remember(activeFile.internalId, channelTitle, foldersByName) {
            MediaViewerMetadataHelper.buildStorageLocationLabel(
                file = activeFile,
                channelTitle = channelTitle,
                channelId = activeFile.telegramChannelId,
                folderName = activeFile.folderId?.let { foldersByName[it] }
            )
        }

        ModalBottomSheet(
            onDismissRequest = { showInfoSheet = false },
            containerColor = colors.background,
            dragHandle = null
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp)
            ) {
                Text(
                    text = "Photo & File Details",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = colors.text
                )
                MetadataRow("Original Filename", activeFile.originalFilename)
                MetadataRow("Format", "$formatLabel (${activeFile.mimeType})")
                if (resolution.first > 0 && resolution.second > 0) {
                    val resolutionDetail = buildString {
                        append("${resolution.first} × ${resolution.second} px")
                        if (activeFile.isVideo && activeFile.durationSeconds > 0) {
                            append(" • ${HashUtils.formatDuration(activeFile.durationSeconds)}")
                        }
                    }
                    MetadataRow("Dimensions / Resolution", resolutionDetail)
                } else if (activeFile.isVideo && activeFile.durationSeconds > 0) {
                    MetadataRow("Duration", HashUtils.formatDuration(activeFile.durationSeconds))
                }
                MetadataRow("File Size", HashUtils.formatBytes(activeFile.fileSize))
                if (!capturedDisplay.isNullOrBlank()) {
                    MetadataRow("Date Captured", capturedDisplay)
                }
                MetadataRow("Date Uploaded", DateFormat.getDateTimeInstance().format(Date(activeFile.uploadTimestamp)))
                MetadataRow("Storage Location", storageLocation)
                MetadataRow(
                    "Version",
                    "v${activeFile.versionNumber}${if (activeFile.isClientEncrypted) " • Client AES-256-GCM" else ""}"
                )
                MetadataRow("Telegram File ID", activeFile.telegramFileId?.toString() ?: activeFile.telegramRemoteFileId ?: "Pending")
                MetadataRow("SHA-256", activeFile.sha256Hash.ifBlank { "Not computed" })

                if (!activeFile.exifSummary.isNullOrBlank()) {
                    MetadataRow("Camera / EXIF", activeFile.exifSummary)
                }
                if (!activeFile.conflictNote.isNullOrBlank()) {
                    MetadataRow("Sync Note", activeFile.conflictNote)
                }

                NeuPillButton(
                    onClick = { onEnrichMetadata(activeFile.internalId) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.AutoAwesome, null, tint = colors.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Scan Camera / EXIF Metadata",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = colors.text
                    )
                }

                if (activeFile.isCloudBackedUp && (activeFile.localCachedPath != null || activeFile.isOfflinePinned)) {
                    NeuPillButton(
                        onClick = {
                            onRemoveLocalCopy(activeFile.internalId)
                            localFileCache.remove(activeFile.internalId)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CloudOff, null, tint = colors.mutedText, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Remove Local Copy (Keep in Cloud)",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.text
                        )
                    }
                } else if (!activeFile.isCloudBackedUp) {
                    NeuPillButton(
                        onClick = { onBackupLocalFile(activeFile.internalId) },
                        isAccent = true,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.CloudUpload, null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Back Up Now",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.onAccent
                        )
                    }
                }

                if (activeFile.isCloudBackedUp) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    ) {
                        Icon(Icons.Default.History, null, tint = colors.accent)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "Version History (${versions.size + 1})",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.text,
                            modifier = Modifier.weight(1f)
                        )
                        NeuPillButton(
                            onClick = { versionPicker.launch(arrayOf("*/*")) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Icon(Icons.Default.UploadFile, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "New Version",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.accent
                            )
                        }
                    }
                }
                versions.forEach { ver ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "v${ver.versionNumber} • ${ver.originalFilename}",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${HashUtils.formatBytes(ver.fileSize)} • ${DateFormat.getDateTimeInstance().format(Date(ver.createdAt))}",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = colors.mutedText
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        NeuPillButton(
                            onClick = { onRestoreVersion(ver.versionId) },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(Icons.Default.Restore, null, tint = colors.accent, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "Restore",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.accent
                            )
                        }
                    }
                }

                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuPillButton(
                        onClick = {
                            showInfoSheet = false
                            onMoveToVault(activeFile.internalId, !activeFile.isVaultLocked)
                            if (!activeFile.isVaultLocked) onBack()
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Lock, null, tint = colors.text, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = if (activeFile.isVaultLocked) "Unlock" else "Vault",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.text
                        )
                    }
                    NeuPillButton(
                        onClick = {
                            showInfoSheet = false
                            showRenameDialog = true
                        },
                        isAccent = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Rename",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.onAccent
                        )
                    }
                    NeuPillButton(
                        onClick = {
                            showInfoSheet = false
                            showDeleteConfirm = true
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = colors.errorTint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Delete",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.errorTint
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }

    if (showRenameDialog && activeFile != null) {
        RenameDialog(
            currentName = activeFile.originalFilename,
            onConfirm = { newName ->
                onRename(activeFile.internalId, newName)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showDeleteConfirm && activeFile != null) {
        NeuDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = "Delete '${activeFile.originalFilename}'?"
        ) {
            Text(
                text = "Choose whether to move this file to the Recycle Bin or permanently delete its message and data from your Telegram cloud channel.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Spacer(Modifier.height(14.dp))
            NeuPillButton(
                onClick = {
                    val id = activeFile.internalId
                    showDeleteConfirm = false
                    onPermanentDelete(id)
                    if (pagerItems.size <= 1) onBack()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Delete from Telegram",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.errorTint
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showDeleteConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        val id = activeFile.internalId
                        showDeleteConfirm = false
                        onDelete(id)
                        if (pagerItems.size <= 1) onBack()
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Move to Bin",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
internal fun ZoomablePhotoView(
    imageFile: File? = null,
    imageBytes: ByteArray? = null,
    imageUri: Uri? = null,
    thumbnailPreviewData: Any? = null,
    placeholderMemoryCacheKey: String? = null,
    imageCacheKey: String,
    disableDiskCache: Boolean = true,
    contentDescription: String,
    resetKey: String,
    isExternalLoading: Boolean = false,
    externalErrorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    onAutoRecover: (() -> Unit)? = null,
    onTap: () -> Unit,
    onZoomChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    var scale by remember(resetKey) { mutableFloatStateOf(1f) }
    var offsetX by remember(resetKey) { mutableFloatStateOf(0f) }
    var offsetY by remember(resetKey) { mutableFloatStateOf(0f) }
    var activeAnimJob by remember(resetKey) { mutableStateOf<Job?>(null) }

    LaunchedEffect(resetKey) {
        snapshotFlow { scale > 1.01f }
            .distinctUntilChanged()
            .collect { zoomed ->
                onZoomChanged(zoomed)
            }
    }

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
    ) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        val viewerTargetPx = remember(containerWidthPx, containerHeightPx) {
            ViewerImageCacheHelper.computeViewerTargetPx(
                containerWidthPx.toInt(),
                containerHeightPx.toInt()
            )
        }
        val fullCacheKey = remember(imageCacheKey, viewerTargetPx) {
            ViewerImageCacheHelper.buildViewerCacheKey(imageCacheKey, viewerTargetPx)
        }

        val context = LocalContext.current
        val dataPayload: Any? = imageBytes ?: imageFile ?: imageUri
        val thumbFile = remember(thumbnailPreviewData) {
            (thumbnailPreviewData as? File)?.takeIf { it.exists() && it.length() > 0L }
        }
        val thumbBitmap = remember(thumbnailPreviewData) {
            (thumbnailPreviewData as? Bitmap)?.takeIf { !it.isRecycled }
        }
        val hasThumbPreview = thumbFile != null || thumbBitmap != null
        val thumbRequest = remember(fullCacheKey, thumbFile, context) {
            thumbFile?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .size(384, 384)
                    .scale(Scale.FIT)
                    .precision(Precision.INEXACT)
                    .allowHardware(true)
                    .memoryCacheKey("${fullCacheKey}_thumb")
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(false)
                    .build()
            }
        }

        val payloadIdentity = remember(dataPayload) {
            if (dataPayload is ByteArray) System.identityHashCode(dataPayload) else dataPayload?.toString().orEmpty()
        }
        var allowHardwareDecode by remember(fullCacheKey, payloadIdentity) { mutableStateOf(true) }
        val viewerRequest = remember(
            fullCacheKey,
            dataPayload,
            viewerTargetPx,
            disableDiskCache,
            allowHardwareDecode,
            placeholderMemoryCacheKey,
            context
        ) {
            dataPayload?.let {
                ViewerImageCacheHelper.buildViewerPhotoRequest(
                    context = context,
                    data = it,
                    cacheKey = if (allowHardwareDecode) fullCacheKey else "${fullCacheKey}_sw",
                    targetPx = viewerTargetPx,
                    disableDiskCache = disableDiskCache,
                    allowHardware = allowHardwareDecode,
                    placeholderMemoryCacheKey = placeholderMemoryCacheKey
                )
            }
        }

        val initiallyMemoryCached = remember(fullCacheKey, payloadIdentity) {
            dataPayload != null && ViewerImageCacheHelper.hasViewerBitmapInMemory(context, fullCacheKey)
        }
        var fullLoaded by remember(fullCacheKey, payloadIdentity) { mutableStateOf(initiallyMemoryCached) }
        var resolvedInstantly by remember(fullCacheKey, payloadIdentity) { mutableStateOf(initiallyMemoryCached) }
        var isLoading by remember(fullCacheKey, payloadIdentity) { mutableStateOf(viewerRequest != null && !initiallyMemoryCached) }
        var coilErrorDetail by remember(fullCacheKey, payloadIdentity) { mutableStateOf<String?>(null) }
        var fallbackBitmap by remember(fullCacheKey, payloadIdentity) { mutableStateOf<Bitmap?>(null) }
        var didAttemptSafeFallback by remember(fullCacheKey, payloadIdentity) { mutableStateOf(false) }
        var didAttemptAutoRecover by remember(resetKey, payloadIdentity) { mutableStateOf(false) }

        DisposableEffect(resetKey, fullCacheKey) {
            onDispose {
                fallbackBitmap = null
            }
        }

        val combinedLoading = isExternalLoading || isLoading
        val effectiveError = externalErrorMessage ?: coilErrorDetail
        val activeFallbackBitmap = fallbackBitmap?.takeIf { !it.isRecycled }
        val hasError = effectiveError != null || (!combinedLoading && viewerRequest == null && activeFallbackBitmap == null)

        val fullRevealAlpha by androidx.compose.animation.core.animateFloatAsState(
            targetValue = if (fullLoaded) 1f else 0f,
            animationSpec = tween(durationMillis = 0, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            label = "cloudFullRevealAlpha"
        )
        val previewBlurRadius by androidx.compose.animation.core.animateDpAsState(
            targetValue = 0.dp,
            animationSpec = tween(durationMillis = 0, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            label = "cloudPreviewBlurToClear"
        )

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(resetKey) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { tapOffset ->
                            activeAnimJob?.cancel()
                            activeAnimJob = scope.launch {
                                val startScale = scale
                                val startX = offsetX
                                val startY = offsetY
                                val targetScale = if (startScale > 1.2f) 1f else 2.5f
                                val (targetX, targetY) = if (targetScale <= 1.01f) {
                                    0f to 0f
                                } else {
                                    val focalDx = (containerWidthPx * 0.5f - tapOffset.x) * (targetScale - 1f) * 0.55f
                                    val focalDy = (containerHeightPx * 0.5f - tapOffset.y) * (targetScale - 1f) * 0.55f
                                    MediaViewerMetadataHelper.clampPanOffset(
                                        offsetX = focalDx,
                                        offsetY = focalDy,
                                        scale = targetScale,
                                        containerWidth = containerWidthPx,
                                        containerHeight = containerHeightPx
                                    )
                                }
                                animate(
                                    initialValue = 0f,
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 200)
                                ) { fraction, _ ->
                                    scale = startScale + (targetScale - startScale) * fraction
                                    offsetX = startX + (targetX - startX) * fraction
                                    offsetY = startY + (targetY - startY) * fraction
                                }
                            }
                        }
                    )
                }
                .pointerInput(resetKey, containerWidthPx, containerHeightPx) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        do {
                            val event = awaitPointerEvent()
                            val activePointers = event.changes.count { it.pressed }
                            if (activePointers > 1 || scale > 1.01f) {
                                activeAnimJob?.cancel()
                                val zoomChange = event.calculateZoom()
                                val panChange = event.calculatePan()
                                val newScale = (scale * zoomChange).coerceIn(1f, 4f)
                                if (newScale <= 1.01f) {
                                    scale = 1f
                                    offsetX = 0f
                                    offsetY = 0f
                                } else {
                                    val (clampedX, clampedY) = MediaViewerMetadataHelper.clampPanOffset(
                                        offsetX = offsetX + panChange.x,
                                        offsetY = offsetY + panChange.y,
                                        scale = newScale,
                                        containerWidth = containerWidthPx,
                                        containerHeight = containerHeightPx
                                    )
                                    scale = newScale
                                    offsetX = clampedX
                                    offsetY = clampedY
                                }
                                event.changes.forEach { change ->
                                    if (change.positionChanged()) change.consume()
                                }
                            }
                        } while (event.changes.any { it.pressed })
                        if (scale <= 1.04f && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                            onZoomChanged(false)
                        }
                    }
                }
        ) {
            val transformMod = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offsetX
                    translationY = offsetY
                }

            if (hasThumbPreview && (fullRevealAlpha < 0.99f || hasError)) {
                val blurMod = if (!hasError && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && previewBlurRadius > 0.5.dp) {
                    Modifier.blur(previewBlurRadius)
                } else {
                    Modifier
                }
                if (thumbRequest != null) {
                    AsyncImage(
                        model = thumbRequest,
                        contentDescription = if (hasError) "$contentDescription (thumbnail)" else null,
                        contentScale = ContentScale.Fit,
                        modifier = transformMod.then(blurMod)
                    )
                } else if (thumbBitmap != null) {
                    Image(
                        bitmap = thumbBitmap.asImageBitmap(),
                        contentDescription = if (hasError) "$contentDescription (thumbnail)" else null,
                        contentScale = ContentScale.Fit,
                        modifier = transformMod.then(blurMod)
                    )
                }
            }

            val fullTransformMod = transformMod.graphicsLayer {
                alpha = if (resolvedInstantly) {
                    if (fullLoaded) 1f else 0f
                } else {
                    fullRevealAlpha
                }
            }
            if (activeFallbackBitmap != null) {
                Image(
                    bitmap = activeFallbackBitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = fullTransformMod
                )
            } else if (viewerRequest != null && externalErrorMessage == null) {
                key(fullCacheKey, payloadIdentity) {
                    AsyncImage(
                        model = viewerRequest,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        onLoading = {
                            if (!fullLoaded) {
                                isLoading = true
                                coilErrorDetail = null
                            }
                        },
                        onSuccess = { successState ->
                            if (successState.result.dataSource == coil.decode.DataSource.MEMORY_CACHE) {
                                resolvedInstantly = true
                            }
                            isLoading = false
                            fullLoaded = true
                            coilErrorDetail = null
                        },
                        onError = { errorResult ->
                            val throwable = errorResult.result.throwable
                            android.util.Log.e(
                                "ZoomableCloudImage",
                                "Image load failed for '$contentDescription' (key=$fullCacheKey, hw=$allowHardwareDecode): ${throwable.message}",
                                throwable
                            )
                            val isMissingOrUriError = throwable is java.io.FileNotFoundException ||
                                throwable is SecurityException ||
                                throwable.cause is java.io.FileNotFoundException ||
                                throwable.cause is SecurityException
                            if (isMissingOrUriError && onAutoRecover != null && !didAttemptAutoRecover) {
                                didAttemptAutoRecover = true
                                isLoading = true
                                coilErrorDetail = null
                                onAutoRecover()
                            } else if (!isMissingOrUriError && allowHardwareDecode) {
                                allowHardwareDecode = false
                                isLoading = true
                            } else if (!isMissingOrUriError && !didAttemptSafeFallback && dataPayload != null) {
                                didAttemptSafeFallback = true
                                isLoading = true
                                coilErrorDetail = null
                                scope.launch {
                                    val rescued = runCatching {
                                        ResilientImageDecoder.decodePayloadSafely(
                                            context = context,
                                            payload = dataPayload,
                                            targetMaxPx = viewerTargetPx
                                        )
                                    }.getOrNull()
                                    if (rescued != null && !rescued.isRecycled) {
                                        fallbackBitmap = rescued
                                        fullLoaded = true
                                        coilErrorDetail = null
                                    } else {
                                        coilErrorDetail = "Unable to display image"
                                    }
                                    isLoading = false
                                }
                            } else {
                                isLoading = false
                                coilErrorDetail = if (isMissingOrUriError) {
                                    "Original image unavailable"
                                } else {
                                    "Unable to display image"
                                }
                            }
                        },
                        modifier = fullTransformMod
                    )
                }
            }

            val viewerColors = TeleVaultTheme.colors
            if (hasError && !combinedLoading) {
                if (hasThumbPreview) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(viewerColors.background.copy(alpha = 0.45f))
                    )
                }
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(18.dp),
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .padding(horizontal = 24.dp)
                        .testTag("viewer_photo_error_box")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = "Original image unavailable",
                            tint = viewerColors.mutedText,
                            modifier = Modifier.size(38.dp)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = effectiveError?.takeIf {
                                it.isNotBlank() && !it.contains("FileNotFoundException", ignoreCase = true) && !it.contains("content://")
                            } ?: "Original image unavailable",
                            color = viewerColors.text,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (hasThumbPreview) {
                                "Showing cached preview. Refresh to re-check device storage."
                            } else {
                                "The file may have been moved, deleted, or permission revoked."
                            },
                            color = viewerColors.mutedText,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center
                        )
                        if (onRetry != null) {
                            Spacer(Modifier.height(14.dp))
                            NeuPillButton(
                                onClick = {
                                    coilErrorDetail = null
                                    fullLoaded = false
                                    allowHardwareDecode = true
                                    didAttemptAutoRecover = false
                                    onRetry()
                                },
                                isAccent = true,
                                modifier = Modifier.testTag("viewer_photo_retry")
                            ) {
                                Text(
                                    text = "Refresh",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = viewerColors.onAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerBottomAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isDestructive: Boolean = false
) {
    val colors = TeleVaultTheme.colors
    val tint = if (isDestructive) colors.errorTint else colors.text
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = tint
        )
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    val colors = TeleVaultTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = colors.mutedText
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = colors.text
        )
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun Media3VideoPlayer(
    videoFile: File? = null,
    streamFactory: TdLibVideoDataSource.Factory? = null,
    streamUri: Uri? = null,
    streamKey: String = videoFile?.absolutePath ?: streamUri?.toString().orEmpty(),
    mimeType: String? = null,
    fileName: String? = null,
    isActivePage: Boolean = true,
    onRetryRefreshStream: (() -> Unit)? = null,
    onRefreshFileId: (suspend () -> Int?)? = null,
    onDisposePlayer: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    key(streamKey) {
        var isBuffering: Boolean by remember(streamKey) { mutableStateOf<Boolean>(true) }
        var playerError: String? by remember(streamKey) { mutableStateOf<String?>(null) }
        var preferSoftwareDecoder: Boolean by remember(streamKey) { mutableStateOf<Boolean>(false) }
        var retryAttempt: Int by remember(streamKey) { mutableIntStateOf(0) }
        var retryJob: Job? by remember(streamKey) { mutableStateOf<Job?>(null) }
        var savedRebuildPositionMs: Long by remember(streamKey) { mutableStateOf<Long>(0L) }
        var resolvedMimeType: String? by remember<MutableState<String?>>(
            streamKey,
            mimeType,
            fileName,
            videoFile,
            streamUri
        ) {
            mutableStateOf<String?>(
                resolveVideoMimeTypeLocal(
                    mimeTypeHint = mimeType,
                    fileName = fileName ?: videoFile?.name,
                    uriString = streamUri?.toString()
                )
            )
        }

        LaunchedEffect(streamKey, resolvedMimeType, videoFile, streamUri) {
            if (resolvedMimeType == null) {
                val targetUri = videoFile?.let(Uri::fromFile) ?: streamUri
                if (targetUri != null && !TeleVaultVideoStreamCache.isCloudStreamUri(targetUri)) {
                    val sniffed: String? = withContext<String?>(Dispatchers.IO) {
                        sniffLocalOrUriVideoMimeLocal(context, targetUri)
                    }
                    if (!sniffed.isNullOrBlank()) {
                        resolvedMimeType = sniffed
                    }
                }
            }
        }

        val exoPlayer: ExoPlayer = remember<ExoPlayer>(streamKey, preferSoftwareDecoder) {
            val renderersFactory = DefaultRenderersFactory(context)
                .setEnableDecoderFallback(true)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setMediaCodecSelector(TeleVaultMediaCodecSelector(preferSoftwareDecoder))
            val loadControl = TeleVaultVideoStreamCache.buildTunedLoadControl()
            val extractorsFactory = TeleVaultVideoStreamCache.buildTunedExtractorsFactory()
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
            val isCloud = streamFactory != null && streamUri != null
            val streamCache = if (isCloud) TeleVaultVideoStreamCache.getOrCreate(context) else null
            val effectiveCloudFactory = if (streamFactory != null && streamCache != null) {
                CacheDataSource.Factory()
                    .setCache(streamCache)
                    .setCacheKeyFactory { dataSpec ->
                        TeleVaultVideoStreamCache.buildCacheKey(dataSpec.uri, dataSpec.key)
                    }
                    .setUpstreamDataSourceFactory(streamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            } else {
                streamFactory
            }

            ExoPlayer.Builder(context, renderersFactory)
                .setLoadControl(loadControl)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
                .setWakeMode(if (isCloud) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
                .build()
                .apply {
                    when {
                        effectiveCloudFactory != null && streamUri != null -> {
                            val itemBuilder = MediaItem.Builder().setUri(streamUri)
                            resolvedMimeType?.takeIf { it.isNotBlank() }?.let(itemBuilder::setMimeType)
                            val mediaSource = ProgressiveMediaSource.Factory(effectiveCloudFactory, extractorsFactory)
                                .createMediaSource(itemBuilder.build())
                            setMediaSource(mediaSource)
                        }
                        videoFile != null -> {
                            val itemBuilder = MediaItem.Builder().setUri(Uri.fromFile(videoFile))
                            resolvedMimeType?.takeIf { it.isNotBlank() }?.let(itemBuilder::setMimeType)
                            setMediaItem(itemBuilder.build())
                        }
                        streamUri != null -> {
                            val itemBuilder = MediaItem.Builder().setUri(streamUri)
                            resolvedMimeType?.takeIf { it.isNotBlank() }?.let(itemBuilder::setMimeType)
                            setMediaItem(itemBuilder.build())
                        }
                    }
                    if (savedRebuildPositionMs > 0L) {
                        seekTo(savedRebuildPositionMs)
                    }
                    prepare()
                    playWhenReady = isActivePage
                }
        }

        // Release caller-owned TDLib view cache only when leaving this video page, NOT during software-decoder rebuild.
        DisposableEffect(streamKey) {
            onDispose {
                retryJob?.cancel()
                onDisposePlayer()
            }
        }

        LaunchedEffect(exoPlayer, isActivePage) {
            exoPlayer.playWhenReady = isActivePage
            if (!isActivePage && exoPlayer.isPlaying) {
                exoPlayer.pause()
            }
        }

        DisposableEffect(lifecycleOwner, exoPlayer) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                    if (exoPlayer.isPlaying) exoPlayer.pause()
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        DisposableEffect(exoPlayer) {
            val listener = object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    isBuffering = playbackState == Player.STATE_BUFFERING
                    if (playbackState == Player.STATE_READY) {
                        playerError = null
                        retryAttempt = 0
                        retryJob?.cancel()
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    val httpStatus = TeleVaultVideoStreamCache.extractHttpStatusCode(error)
                    Log.w(
                        "Media3VideoPlayer",
                        "Inline video error code=${error.errorCodeName}(${error.errorCode}) " +
                            "http=${httpStatus ?: -1} attempt=$retryAttempt sw=$preferSoftwareDecoder " +
                            "cause=${error.cause?.message ?: error.message}"
                    )
                    val decision = classifyVideoPlaybackErrorLocal(
                        errorCode = error.errorCode,
                        httpStatusCode = httpStatus,
                        message = error.cause?.message ?: error.message,
                        retryAttempt = retryAttempt
                    )
                    if (decision.isCodecError && !preferSoftwareDecoder) {
                        retryJob?.cancel()
                        savedRebuildPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        isBuffering = true
                        playerError = null
                        preferSoftwareDecoder = true
                        return
                    }
                    if (decision.shouldRetry) {
                        val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                        val attempt = retryAttempt
                        retryAttempt = attempt + 1
                        isBuffering = true
                        playerError = null
                        retryJob?.cancel()
                        retryJob = scope.launch {
                            delay(decision.backoffMs)
                            if (decision.shouldRefreshSource && onRefreshFileId != null) {
                                val refreshed: Int? = runCatching<Int?> { onRefreshFileId() }.getOrNull()
                                if (refreshed != null && refreshed > 0 && onRetryRefreshStream != null) {
                                    savedRebuildPositionMs = pos
                                    onRetryRefreshStream()
                                    return@launch
                                }
                            }
                            exoPlayer.seekTo(pos)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = isActivePage
                        }
                        return
                    }
                    isBuffering = false
                    playerError = decision.userMessage
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                exoPlayer.removeListener(listener)
                exoPlayer.release()
            }
        }

        Box(modifier = modifier) {
            AndroidView(
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx)
                        .inflate(R.layout.televault_player_view, null, false) as PlayerView
                    view.apply {
                        player = exoPlayer
                        useController = true
                    }
                },
                update = { view ->
                    if (view.player !== exoPlayer) {
                        view.player = exoPlayer
                    }
                },
                modifier = Modifier.fillMaxSize()
            )

            val playerColors = TeleVaultTheme.colors
            if (isBuffering && playerError == null) {
                CircularProgressIndicator(
                    color = playerColors.accent,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            if (playerError != null) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(20.dp),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp)
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = playerColors.errorTint,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = playerError ?: "Video stream error",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = playerColors.text,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(12.dp))
                        NeuPillButton(
                            onClick = {
                                playerError = null
                                retryAttempt = 0
                                retryJob?.cancel()
                                isBuffering = true
                                savedRebuildPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                                if (onRetryRefreshStream != null) {
                                    onRetryRefreshStream()
                                } else {
                                    exoPlayer.prepare()
                                    exoPlayer.playWhenReady = isActivePage
                                }
                            },
                            isAccent = true,
                            modifier = Modifier.testTag("video_stream_retry_button")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, tint = playerColors.onAccent)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Retry Stream",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = playerColors.onAccent
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun resolveVideoMimeTypeLocal(
    mimeTypeHint: String?,
    fileName: String? = null,
    uriString: String? = null
): String? {
    val cleaned = mimeTypeHint?.trim()?.lowercase(Locale.US).orEmpty()
    val isConcreteVideo = cleaned.startsWith("video/") &&
        cleaned != "video/*" &&
        cleaned != "video/unknown" &&
        cleaned != "video/octet-stream"
    if (isConcreteVideo) {
        return when (cleaned) {
            "video/mkv", "video/matroska" -> "video/x-matroska"
            "video/m4v", "video/mp4v-es" -> "video/mp4"
            "video/mov" -> "video/quicktime"
            "video/avi", "video/msvideo" -> "video/x-msvideo"
            else -> cleaned
        }
    }
    return inferVideoMimeFromPathLocal(fileName) ?: inferVideoMimeFromPathLocal(uriString)
}

private fun inferVideoMimeFromPathLocal(raw: String?): String? {
    val candidate = raw.orEmpty()
        .trim()
        .substringBefore('?')
        .substringBefore('#')
        .substringAfterLast('/')
        .lowercase(Locale.US)
    if (candidate.isEmpty() || !candidate.contains('.')) return null
    val ext = candidate.substringAfterLast('.', "")
    return when (ext) {
        "mp4", "m4v", "f4v" -> "video/mp4"
        "mov", "qt" -> "video/quicktime"
        "mkv" -> "video/x-matroska"
        "webm" -> "video/webm"
        "3gp", "3gpp", "3g2" -> "video/3gpp"
        "avi" -> "video/x-msvideo"
        "mpg", "mpeg", "mpe" -> "video/mpeg"
        "ts", "m2ts", "mts" -> "video/mp2t"
        "flv" -> "video/x-flv"
        else -> null
    }
}

private fun sniffLocalOrUriVideoMimeLocal(context: Context, uri: Uri): String? {
    val scheme = uri.scheme?.lowercase(Locale.US)
    if (scheme == "televault-stream" ||
        (scheme == "televault" && "tdlib".equals(uri.authority, ignoreCase = true))
    ) {
        return null
    }
    return runCatching<String?> {
        val header = ByteArray(64)
        val read = if (uri.scheme == "file") {
            val f = uri.path?.let(::File) ?: return@runCatching null
            if (!f.exists() || f.length() <= 0L) return@runCatching null
            f.inputStream().use { it.read(header) }
        } else {
            context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: -1
        }
        if (read > 0) sniffVideoMimeFromHeaderLocal(header, read) else null
    }.getOrNull()
}

private fun sniffVideoMimeFromHeaderLocal(header: ByteArray, length: Int): String? {
    val n = minOf(header.size, length)
    if (n < 4) return null
    fun u(i: Int): Int = header[i].toInt() and 0xFF

    if (u(0) == 0x1A && u(1) == 0x45 && u(2) == 0xDF && u(3) == 0xA3) {
        val probeText = String(header, 0, minOf(n, 64), Charsets.ISO_8859_1).lowercase(Locale.US)
        return if (probeText.contains("webm")) "video/webm" else "video/x-matroska"
    }
    if (u(0) == 0x46 && u(1) == 0x4C && u(2) == 0x56) {
        return "video/x-flv"
    }
    if (n >= 12 &&
        u(4) == 0x66 && u(5) == 0x74 && u(6) == 0x79 && u(7) == 0x70
    ) {
        val brand = String(header, 8, 4, Charsets.ISO_8859_1).lowercase(Locale.US)
        return when {
            brand.startsWith("qt") -> "video/quicktime"
            brand.startsWith("3g") -> "video/3gpp"
            else -> "video/mp4"
        }
    }
    if (n >= 12 &&
        u(0) == 0x52 && u(1) == 0x49 && u(2) == 0x46 && u(3) == 0x46 &&
        u(8) == 0x41 && u(9) == 0x56 && u(10) == 0x49 && u(11) == 0x20
    ) {
        return "video/x-msvideo"
    }
    if (n >= 377 && u(0) == 0x47 && u(188) == 0x47 && u(376) == 0x47) {
        return "video/mp2t"
    }
    return null
}

private data class VideoErrorDecisionLocal(
    val isCodecError: Boolean,
    val shouldRetry: Boolean,
    val shouldRefreshSource: Boolean,
    val backoffMs: Long,
    val userMessage: String
)

private fun classifyVideoPlaybackErrorLocal(
    errorCode: Int,
    httpStatusCode: Int?,
    message: String?,
    retryAttempt: Int,
    maxRetries: Int = 2
): VideoErrorDecisionLocal {
    val isCodec = errorCode == 4001 ||
        errorCode == 4003 ||
        errorCode == 4005 ||
        errorCode == 7001
    val lowerMsg = message.orEmpty().lowercase(Locale.US)
    val isStaleOrMissing = httpStatusCode == 403 ||
        httpStatusCode == 404 ||
        httpStatusCode == 410 ||
        errorCode == 2005 ||
        lowerMsg.contains("file_reference") ||
        lowerMsg.contains("file not found") ||
        lowerMsg.contains("expired") ||
        lowerMsg.contains("not found") ||
        lowerMsg.contains("invalid file") ||
        lowerMsg.contains("stalled") ||
        lowerMsg.contains("timed out")
    val isIoOrNetwork = errorCode in 2000..2099 ||
        lowerMsg.contains("timeout") ||
        lowerMsg.contains("network") ||
        lowerMsg.contains("connection") ||
        lowerMsg.contains("stalled")
    val canRetry = !isCodec &&
        errorCode != 2008 &&
        retryAttempt < maxRetries &&
        (isStaleOrMissing || isIoOrNetwork)
    val shouldRefresh = canRetry && (isStaleOrMissing || retryAttempt >= 1)
    val userMessage = when {
        isCodec -> "This video format isn't supported by the device decoder."
        httpStatusCode == 404 || httpStatusCode == 410 || (isStaleOrMissing && !isIoOrNetwork) ->
            "Video file is temporarily unavailable. Tap Retry to refresh."
        isIoOrNetwork -> "Connection interrupted while streaming video. Tap Retry to continue."
        else -> "Unable to play this video. Tap Retry to try again."
    }
    val backoffMs = if (retryAttempt <= 0) 800L else 2_000L
    return VideoErrorDecisionLocal(
        isCodecError = isCodec,
        shouldRetry = canRetry,
        shouldRefreshSource = shouldRefresh,
        backoffMs = backoffMs,
        userMessage = userMessage
    )
}

@Preview(showBackground = true)
@Composable
fun VideosScreenPreview() {
    TeleVaultTheme {
        VideosScreen(
            videos = listOf(
                CloudFileEntity(
                    internalId = "v1",
                    telegramChannelId = -1001L,
                    telegramMessageId = 20L,
                    originalFilename = "Iceland_Glacier_4K.mp4",
                    mimeType = "video/mp4",
                    fileSize = 285_000_000L,
                    sha256Hash = "h1",
                    uploadTimestamp = System.currentTimeMillis(),
                    mediaWidth = 3840,
                    mediaHeight = 2160,
                    durationSeconds = 94,
                    isOfflinePinned = true
                )
            ),
            pendingUploads = emptyList(),
            onBack = {},
            onUploadVideos = {},
            onOpenUploadSheet = {},
            onRequestThumb = {},
            onOpenViewer = {},
            onToggleOffline = {}
        )
    }
}
