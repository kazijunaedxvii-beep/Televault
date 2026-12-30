package com.example.gallery

import android.app.Activity
import android.app.RecoverableSecurityException
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.PhotoAlbum
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PhotoAlbum
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import java.io.File
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.transfer.LocalTransferOriginTracker
import coil.annotation.ExperimentalCoilApi
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.imageLoader
import coil.memory.MemoryCache
import com.example.storage.MediaPreloadManager
import coil.request.Disposable
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.core.util.VerifiedMediaPathCache
import com.example.core.util.pressScale
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.sync.GallerySyncPhase
import com.example.sync.SyncProgressState
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.SyncProgressBanner
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import com.example.people.data.PeoplePersonUi
import com.example.people.data.PeopleUiState
import com.example.people.ui.GalleryPeopleRow
import com.example.people.ui.MergePersonPickerDialog
import com.example.people.ui.NotThisPersonDialog
import com.example.people.ui.PersonActionsDialog
import com.example.people.ui.RenamePersonDialog
import com.example.people.ui.SelectedPersonHeaderBar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class GallerySubTab(val label: String) {
    PHOTOS("Gallery"),
    ALBUMS("Albums"),
    SEARCH("Search")
}

private enum class GalleryTopChip(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    ALBUMS("Albums"),
    NOT_BACKED_UP("Not Backed Up")
}

private data class FilteredMediaTimeline(
    val items: List<UnifiedGalleryItem>,
    val entries: List<UnifiedGalleryGridEntry>?,
    val timelineIndex: GalleryTimelineIndex?,
    val versionToken: Long?
)

private enum class GallerySearchFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos")
}

private val SelectedTileShape = RoundedCornerShape(10.dp)
private val GalleryVideoBadgeShape = RoundedCornerShape(4.dp)
private val GalleryNewBadgeShape = RoundedCornerShape(6.dp)
private val GalleryVideoBadgeBg = Color.Black.copy(alpha = 0.48f)
private val LocalReportBrokenDeviceUri = staticCompositionLocalOf<(String) -> Unit> { {} }

fun computeGalleryColumnCount(availableWidth: Dp): Int {
    return when {
        availableWidth < 480.dp -> 3
        availableWidth < 680.dp -> 4
        availableWidth < 960.dp -> 5
        else -> 6
    }
}

@Composable
fun GooglePhotosGalleryScreen(
    deviceMediaItems: List<DeviceMediaItem>,
    deviceAlbums: List<DeviceMediaAlbum>,
    permissionState: GalleryPermissionState,
    isLoadingMedia: Boolean,
    cloudAlbums: List<PhotoAlbumEntity> = emptyList(),
    cloudFiles: List<CloudFileEntity> = emptyList(),
    pendingUploads: List<PendingUploadEntity> = emptyList(),
    trackedBackupFiles: List<BackupTrackedFileEntity> = emptyList(),
    unifiedGalleryItems: List<UnifiedGalleryItem> = remember(deviceMediaItems, cloudFiles) {
        UnifiedGalleryMerger.merge(
            deviceItems = deviceMediaItems,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList()
        )
    },
    unifiedGalleryTimeline: UnifiedGalleryTimelineData? = null,
    galleryBackupOverlays: Map<String, GalleryTileBackupOverlay>? = null,
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    syncState: SyncProgressState = SyncProgressState(),
    autoBackupEnabled: Boolean = false,
    backupPaused: Boolean = false,
    initialSubTab: GallerySubTab = GallerySubTab.PHOTOS,
    onRefreshGallery: () -> Unit,
    onOpenDeviceViewer: (item: DeviceMediaItem, bucketNameFilter: String?) -> Unit,
    onOpenCloudViewer: (String) -> Unit = {},
    onRequestCloudThumb: (CloudFileEntity) -> Unit = {},
    onRequestCloudThumbWithPriority: ((CloudFileEntity, Int) -> Unit)? = null,
    onCancelLookaheadCloudThumbs: () -> Unit = {},
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onRetainCloudThumbKeys: (Set<String>) -> Unit = {},
    onGalleryScrollingChanged: (Boolean) -> Unit = {},
    thumbnailReadyEvents: SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    onOpenCloudAlbum: (String) -> Unit = {},
    onCreateCloudAlbum: (String) -> Unit = {},
    onDeleteCloudAlbum: (String) -> Unit = {},
    onUploadSelectedUris: (List<Uri>) -> Unit,
    onShareDeviceItems: (List<DeviceMediaItem>) -> Unit,
    onShareUnifiedItems: (List<UnifiedGalleryItem>) -> Unit = { items ->
        onShareDeviceItems(items.mapNotNull { it.deviceItem })
    },
    onDownloadSelectedItems: (List<UnifiedGalleryItem>) -> Unit = {},
    onDeleteCloudFiles: (List<String>) -> Unit = {},
    onOptimisticallyDeleteDeviceItems: (List<String>) -> Unit = {},
    onRollbackDeletedDeviceItems: (List<String>) -> Unit = {},
    onOptimisticallyHideCloudFiles: (List<String>) -> Unit = {},
    onRollbackHiddenCloudFiles: (List<String>) -> Unit = {},
    onReportBrokenDeviceUri: (String) -> Unit = {},
    onSelectionModeChanged: (Boolean) -> Unit = {},
    onOpenBackupDashboard: () -> Unit = {},
    onOpenUploadMenu: () -> Unit = {},
    onOpenSearch: (() -> Unit)? = null,
    onOpenSettings: () -> Unit = {},
    onSyncCloudNow: () -> Unit = {},
    newItemKeys: Set<String> = syncState.newItemKeys,
    onRetrySync: () -> Unit = onSyncCloudNow,
    onNotifyUser: (String) -> Unit = {},
    onBackToHome: (() -> Unit)? = null,
    embeddedInHomeShell: Boolean = false,
    gridColumns: Int = 3,
    onGridColumnsChanged: (Int) -> Unit = {},
    profileInitials: String = "TV",
    profilePhotoPath: String? = null,
    onMenuClick: (() -> Unit)? = null,
    onAvatarClick: (() -> Unit)? = null,
    peopleUiState: PeopleUiState = PeopleUiState(),
    selectedPersonPhotoKeys: Set<String> = emptySet(),
    onSelectPerson: (String?) -> Unit = {},
    onRenamePerson: (String, String?) -> Unit = { _, _ -> },
    onMergePeople: (String, String) -> Unit = { _, _ -> },
    onHidePerson: (String) -> Unit = {},
    onRemovePhotoFromPerson: (String, String) -> Unit = { _, _ -> },
    onRequestPeopleScan: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeSubTab by rememberSaveable(initialSubTab) { mutableStateOf(initialSubTab) }
    var activeTopChip by rememberSaveable(initialSubTab) {
        mutableStateOf(
            if (initialSubTab == GallerySubTab.ALBUMS) GalleryTopChip.ALBUMS else GalleryTopChip.ALL
        )
    }
    var lastMediaChip by rememberSaveable(initialSubTab) { mutableStateOf(GalleryTopChip.ALL) }
    var activeBackupFilter by rememberSaveable { mutableStateOf(GalleryBackupFilter.ALL) }
    var selectedBucketFilter by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedKeysState = rememberSaveable(
        saver = Saver<MutableState<Set<String>>, ArrayList<String>>(
            save = { ArrayList(it.value) },
            restore = { mutableStateOf(it.toSet()) }
        )
    ) { mutableStateOf<Set<String>>(emptySet()) }
    var selectedKeys by selectedKeysState
    var showLegacyDeleteDialog by remember { mutableStateOf(false) }
    var showBackedUpScopeDialog by remember { mutableStateOf(false) }
    var isDeletingSelection by remember { mutableStateOf(false) }
    var isRecoverablePermissionFlow by remember { mutableStateOf(false) }
    var pendingCloudDeleteIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingBackedUpCloudIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingLocalDeleteItems by remember { mutableStateOf<List<DeviceMediaItem>>(emptyList()) }
    var pendingLocalDeleteKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var pendingLegacyRemainingItems by remember { mutableStateOf<List<DeviceMediaItem>>(emptyList()) }
    var pendingLegacyAlreadyDeletedKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    var showCreateAlbumDialog by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchFilter by rememberSaveable { mutableStateOf(GallerySearchFilter.ALL) }
    var selectedPersonId by rememberSaveable { mutableStateOf<String?>(null) }
    var actionTargetPersonId by remember { mutableStateOf<String?>(null) }
    var renameTargetPersonId by remember { mutableStateOf<String?>(null) }
    var mergeSourcePersonId by remember { mutableStateOf<String?>(null) }
    var notThisPersonPhotoKey by remember { mutableStateOf<String?>(null) }
    val selectedPerson = remember(selectedPersonId, peopleUiState.people) {
        selectedPersonId?.let { id -> peopleUiState.people.firstOrNull { it.id == id } }
    }
    val actionTargetPerson = remember(actionTargetPersonId, peopleUiState.people) {
        actionTargetPersonId?.let { id -> peopleUiState.people.firstOrNull { it.id == id } }
    }
    val renameTargetPerson = remember(renameTargetPersonId, peopleUiState.people) {
        renameTargetPersonId?.let { id -> peopleUiState.people.firstOrNull { it.id == id } }
    }
    val mergeSourcePerson = remember(mergeSourcePersonId, peopleUiState.people) {
        mergeSourcePersonId?.let { id -> peopleUiState.people.firstOrNull { it.id == id } }
    }
    LaunchedEffect(selectedPersonId) {
        onSelectPerson(selectedPersonId)
    }
    val cachedCloudImageCount = remember(cloudFiles) {
        cloudFiles.count {
            it.isImage &&
                (!it.thumbnailLocalPath.isNullOrBlank() || !it.localCachedPath.isNullOrBlank())
        }
    }
    LaunchedEffect(
        permissionState,
        activeSubTab,
        activeTopChip,
        deviceMediaItems.size,
        unifiedGalleryItems.size,
        cachedCloudImageCount
    ) {
        val hasAnyItems = unifiedGalleryItems.isNotEmpty() ||
            deviceMediaItems.isNotEmpty() ||
            cachedCloudImageCount > 0
        if (activeSubTab == GallerySubTab.PHOTOS &&
            (permissionState != GalleryPermissionState.DENIED || hasAnyItems)
        ) {
            onRequestPeopleScan()
        }
    }

    val selectionModeState = remember { derivedStateOf { selectedKeysState.value.isNotEmpty() } }
    val selectionMode by selectionModeState
    val newItemKeysState = rememberUpdatedState(newItemKeys)
    val onReportBrokenDeviceUriRef = rememberUpdatedState(onReportBrokenDeviceUri)
    val stableReportBrokenDeviceUri: (String) -> Unit = remember {
        { uri -> onReportBrokenDeviceUriRef.value(uri) }
    }

    val lastReportedSelectionMode = remember { mutableStateOf<Boolean?>(null) }
    androidx.compose.runtime.SideEffect {
        if (lastReportedSelectionMode.value != selectionMode) {
            lastReportedSelectionMode.value = selectionMode
            onSelectionModeChanged(selectionMode)
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onSelectionModeChanged(false) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        onRefreshGallery()
    }

    lateinit var deleteSenderLauncher: androidx.activity.result.ActivityResultLauncher<IntentSenderRequest>
    deleteSenderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val wasRecoverableFlow = isRecoverablePermissionFlow
        val localItems = pendingLocalDeleteItems
        val localKeys = pendingLocalDeleteKeys
        val cloudIds = pendingCloudDeleteIds
        val remainingItems = pendingLegacyRemainingItems
        val prevDeletedKeys = pendingLegacyAlreadyDeletedKeys

        isRecoverablePermissionFlow = false
        pendingLocalDeleteKeys = emptyList()
        pendingLocalDeleteItems = emptyList()
        pendingCloudDeleteIds = emptyList()
        pendingBackedUpCloudIds = emptyList()
        pendingLegacyRemainingItems = emptyList()
        pendingLegacyAlreadyDeletedKeys = emptyList()

        if (wasRecoverableFlow) {
            if (result.resultCode == Activity.RESULT_OK && remainingItems.isNotEmpty()) {
                scope.launch {
                    val keyByUri = remainingItems.associate { it.contentUri() to it.uniqueKey }
                    val itemByUri = remainingItems.associateBy { it.contentUri() }
                    val batchResult = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                        contentResolver = context.contentResolver,
                        uris = remainingItems.map { it.contentUri() }
                    )
                    val newlyDeletedKeys = batchResult.succeededUris.mapNotNull { keyByUri[it] }
                    val allDeletedKeys = (prevDeletedKeys + newlyDeletedKeys).distinct()
                    val failedKeys = batchResult.failedUris.mapNotNull { keyByUri[it] }.distinct()
                    if (failedKeys.isNotEmpty()) {
                        onRollbackDeletedDeviceItems(failedKeys)
                    }
                    val nextSender = batchResult.recoverableSender
                    if (nextSender != null && batchResult.remainingUris.isNotEmpty()) {
                        val nextRemaining = batchResult.remainingUris.mapNotNull { itemByUri[it] }
                        isRecoverablePermissionFlow = true
                        pendingLocalDeleteItems = localItems
                        pendingLocalDeleteKeys = localKeys
                        pendingCloudDeleteIds = cloudIds
                        pendingLegacyRemainingItems = nextRemaining
                        pendingLegacyAlreadyDeletedKeys = allDeletedKeys
                        deleteSenderLauncher.launch(IntentSenderRequest.Builder(nextSender).build())
                    } else {
                        if (cloudIds.isNotEmpty()) {
                            onDeleteCloudFiles(cloudIds)
                        }
                        isDeletingSelection = false
                        selectedKeys = emptySet()
                        when {
                            allDeletedKeys.isNotEmpty() && failedKeys.isEmpty() && cloudIds.isEmpty() ->
                                onNotifyUser("Deleted ${allDeletedKeys.size} device item(s)")
                            allDeletedKeys.isNotEmpty() && failedKeys.isNotEmpty() ->
                                onNotifyUser("Deleted ${allDeletedKeys.size} item(s); ${failedKeys.size} could not be deleted")
                            failedKeys.isNotEmpty() && cloudIds.isEmpty() ->
                                onNotifyUser(batchResult.lastErrorMessage ?: "Could not delete selected items")
                        }
                    }
                }
            } else {
                val keysToRestore = remainingItems.map { it.uniqueKey }.ifEmpty { localKeys }
                if (keysToRestore.isNotEmpty()) {
                    onRollbackDeletedDeviceItems(keysToRestore)
                }
                if (cloudIds.isNotEmpty()) {
                    onRollbackHiddenCloudFiles(cloudIds)
                }
                isDeletingSelection = false
                onNotifyUser("Deletion cancelled")
            }
            return@rememberLauncherForActivityResult
        }

        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch {
                val (succeeded, stillActive) = if (localItems.isNotEmpty()) {
                    PlatformMediaTrashHelper.filterVerifiedTrashedOrGone(context.contentResolver, localItems)
                } else {
                    emptyList<DeviceMediaItem>() to emptyList()
                }
                if (stillActive.isNotEmpty()) {
                    onRollbackDeletedDeviceItems(stillActive.map { it.uniqueKey })
                }
                if (cloudIds.isNotEmpty()) {
                    onDeleteCloudFiles(cloudIds)
                }
                isDeletingSelection = false
                selectedKeys = emptySet()
                when {
                    stillActive.isNotEmpty() && succeeded.isEmpty() -> {
                        onNotifyUser("Could not move selected items to Trash")
                    }
                    stillActive.isNotEmpty() -> {
                        onNotifyUser("Moved ${succeeded.size} item(s) to Trash; ${stillActive.size} remained on device")
                    }
                    cloudIds.isEmpty() -> {
                        val movedCount = succeeded.size.takeIf { it > 0 } ?: localKeys.size
                        onNotifyUser("Moved $movedCount item(s) to Trash")
                    }
                }
            }
        } else {
            if (localKeys.isNotEmpty()) {
                onRollbackDeletedDeviceItems(localKeys)
            }
            if (cloudIds.isNotEmpty()) {
                onRollbackHiddenCloudFiles(cloudIds)
            }
            isDeletingSelection = false
            onNotifyUser("Deletion cancelled")
        }
    }

    LaunchedEffect(Unit) {
        if (deviceMediaItems.isEmpty() || permissionState == GalleryPermissionState.DENIED) {
            onRefreshGallery()
        }
    }

    BackHandler(
        enabled = selectionMode ||
            selectedPerson != null ||
            selectedBucketFilter != null ||
            activeSubTab != GallerySubTab.PHOTOS ||
            onBackToHome != null
    ) {
        when {
            selectionMode -> selectedKeys = emptySet()
            selectedPerson != null -> selectedPersonId = null
            selectedBucketFilter != null -> selectedBucketFilter = null
            activeSubTab != GallerySubTab.PHOTOS -> {
                activeSubTab = GallerySubTab.PHOTOS
                activeTopChip = lastMediaChip
            }
            onBackToHome != null -> onBackToHome()
        }
    }

    val resolvedAllItems = remember(unifiedGalleryTimeline, unifiedGalleryItems) {
        if (unifiedGalleryTimeline != null &&
            (unifiedGalleryTimeline.allItems.isNotEmpty() || unifiedGalleryItems.isEmpty())
        ) {
            unifiedGalleryTimeline.allItems
        } else {
            unifiedGalleryItems
        }
    }

    // Freeze the gallery snapshot while multi-selecting so background sync updates
    // never shift items, reorder sections, or cause selection counts/sizes to bounce.
    var frozenAllItems by remember { mutableStateOf<List<UnifiedGalleryItem>?>(null) }
    var frozenTimeline by remember { mutableStateOf<UnifiedGalleryTimelineData?>(null) }
    val resolvedAllItemsRef = rememberUpdatedState(resolvedAllItems)
    val unifiedGalleryTimelineRef = rememberUpdatedState(unifiedGalleryTimeline)
    LaunchedEffect(selectionMode) {
        if (!selectionMode) {
            frozenAllItems = null
            frozenTimeline = null
        } else if (frozenAllItems == null && resolvedAllItems.isNotEmpty()) {
            frozenAllItems = resolvedAllItems
            frozenTimeline = unifiedGalleryTimeline
        }
    }
    val effectiveAllItems = if (selectionMode && !frozenAllItems.isNullOrEmpty()) {
        frozenAllItems.orEmpty()
    } else {
        resolvedAllItems
    }
    val effectiveTimeline = if (selectionMode && frozenTimeline != null) {
        frozenTimeline
    } else {
        unifiedGalleryTimeline
    }

    val pendingStatusSnapshot = remember(galleryBackupOverlays, pendingUploads) {
        if (galleryBackupOverlays != null) emptyList()
        else pendingUploads.map { p ->
            PendingUploadEntity(
                uploadId = p.uploadId,
                sourceUri = p.sourceUri,
                stagedFilePath = "",
                originalFilename = p.originalFilename,
                mimeType = p.mimeType,
                fileSize = p.fileSize,
                sha256Hash = p.sha256Hash,
                status = p.status,
                bytesUploaded = 0L,
                createdAt = 0L,
                replaceExistingFileId = p.replaceExistingFileId
            )
        }
    }

    val trackedStatusSnapshot = remember(galleryBackupOverlays, trackedBackupFiles) {
        if (galleryBackupOverlays != null) emptyList()
        else trackedBackupFiles.filter {
            it.status == BackupFileStatus.UPLOADING.name ||
                it.status == BackupFileStatus.FAILED.name
        }.map { it.copy(lastError = null, updatedAt = 0L) }
    }

    val fallbackOverlays = remember(galleryBackupOverlays, resolvedAllItems, pendingStatusSnapshot, trackedStatusSnapshot) {
        if (galleryBackupOverlays != null) emptyMap()
        else UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = resolvedAllItems,
            pendingUploads = pendingStatusSnapshot,
            trackedFiles = trackedStatusSnapshot
        )
    }

    val effectiveBackupOverlays = galleryBackupOverlays ?: fallbackOverlays
    val backupOverlaysState = rememberUpdatedState(effectiveBackupOverlays)
    val uploadProgressSource = remember(uploadProgressFlow) { GalleryProgressFlowHolder(uploadProgressFlow) }

    val onOpenDeviceViewerRef = rememberUpdatedState(onOpenDeviceViewer)
    val onOpenCloudViewerRef = rememberUpdatedState(onOpenCloudViewer)
    val onRequestCloudThumbRef = rememberUpdatedState(onRequestCloudThumb)
    val onRequestCloudThumbWithPriorityRef = rememberUpdatedState(onRequestCloudThumbWithPriority)
    val onCancelLookaheadRef = rememberUpdatedState(onCancelLookaheadCloudThumbs)
    val onCancelCloudThumbRef = rememberUpdatedState(onCancelCloudThumb)
    val onRetainCloudThumbKeysRef = rememberUpdatedState(onRetainCloudThumbKeys)
    val onGalleryScrollingChangedRef = rememberUpdatedState(onGalleryScrollingChanged)
    val peekReadyThumbnailPathRef = rememberUpdatedState(peekReadyThumbnailPath)
    val peekMicroThumbnailBytesRef = rememberUpdatedState(peekMicroThumbnailBytes)
    val isThumbPermMissingRef = rememberUpdatedState(isThumbnailPermanentlyMissing)
    val activeBucketRef = rememberUpdatedState(if (activeSubTab == GallerySubTab.ALBUMS) selectedBucketFilter else null)

    val stableRequestCloudThumb: (CloudFileEntity) -> Unit = remember {
        { cloud -> onRequestCloudThumbRef.value(cloud) }
    }
    val stableRequestCloudThumbWithPriority: (CloudFileEntity, Int) -> Unit = remember {
        { cloud, priority ->
            val withPriority = onRequestCloudThumbWithPriorityRef.value
            if (withPriority != null) {
                withPriority(cloud, priority)
            } else {
                onRequestCloudThumbRef.value(cloud)
            }
        }
    }
    val stableCancelLookaheadCloudThumbs: () -> Unit = remember {
        { onCancelLookaheadRef.value() }
    }
    val stableCancelCloudThumb: (CloudFileEntity) -> Unit = remember {
        { cloud -> onCancelCloudThumbRef.value(cloud) }
    }
    val stableRetainCloudThumbKeys: (Set<String>) -> Unit = remember {
        { keys -> onRetainCloudThumbKeysRef.value(keys) }
    }
    val stableGalleryScrollingChanged: (Boolean) -> Unit = remember {
        { scrolling -> onGalleryScrollingChangedRef.value(scrolling) }
    }
    val stablePeekReadyThumbnailPath: (String) -> String? = remember {
        { id -> peekReadyThumbnailPathRef.value(id) }
    }
    val stablePeekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = remember {
        { cloud -> peekMicroThumbnailBytesRef.value(cloud) }
    }
    val stableIsThumbPermMissing: (CloudFileEntity) -> Boolean = remember {
        { cloud -> isThumbPermMissingRef.value(cloud) }
    }
    val stableOnTileClick: (UnifiedGalleryItem) -> Unit = remember {
        { item ->
            val currentKeys = selectedKeysState.value
            if (currentKeys.isNotEmpty()) {
                selectedKeysState.value = if (item.stableKey in currentKeys) {
                    currentKeys - item.stableKey
                } else {
                    currentKeys + item.stableKey
                }
            } else if (item.deviceItem != null) {
                onOpenDeviceViewerRef.value(item.deviceItem, activeBucketRef.value)
            } else if (item.cloudFile != null) {
                onOpenCloudViewerRef.value(item.cloudFile.internalId)
            }
        }
    }
    val stableOnTileLongClick: (UnifiedGalleryItem) -> Unit = remember {
        { item ->
            val currentKeys = selectedKeysState.value
            if (currentKeys.isEmpty() && resolvedAllItemsRef.value.isNotEmpty()) {
                frozenAllItems = resolvedAllItemsRef.value
                frozenTimeline = unifiedGalleryTimelineRef.value
            }
            selectedKeysState.value = currentKeys + item.stableKey
        }
    }
    val stableOnToggleSectionKeys: (List<String>, Boolean) -> Unit = remember {
        { keys, shouldSelect ->
            val currentKeys = selectedKeysState.value
            if (shouldSelect && currentKeys.isEmpty() && resolvedAllItemsRef.value.isNotEmpty()) {
                frozenAllItems = resolvedAllItemsRef.value
                frozenTimeline = unifiedGalleryTimelineRef.value
            }
            selectedKeysState.value = if (shouldSelect) {
                currentKeys + keys
            } else {
                currentKeys - keys.toSet()
            }
        }
    }

    val baseTimelineItems = remember(effectiveTimeline, effectiveAllItems, activeBackupFilter) {
        if (effectiveTimeline != null &&
            (effectiveTimeline.allItems.isNotEmpty() || effectiveAllItems.isEmpty())
        ) {
            effectiveTimeline.itemsFor(activeBackupFilter)
        } else {
            UnifiedGalleryMerger.filterItems(effectiveAllItems, activeBackupFilter)
        }
    }

    val baseTimelineEntries = remember(effectiveTimeline, effectiveAllItems, activeBackupFilter) {
        if (effectiveTimeline != null &&
            (effectiveTimeline.allItems.isNotEmpty() || effectiveAllItems.isEmpty())
        ) {
            effectiveTimeline.entriesFor(activeBackupFilter)
        } else {
            null
        }
    }

    val baseTimelineIndex = remember(effectiveTimeline, effectiveAllItems, activeBackupFilter) {
        if (effectiveTimeline != null &&
            (effectiveTimeline.allItems.isNotEmpty() || effectiveAllItems.isEmpty())
        ) {
            effectiveTimeline.timelineIndexFor(activeBackupFilter)
        } else {
            null
        }
    }

    val baseTimelineVersion = remember(effectiveTimeline, effectiveAllItems, activeBackupFilter) {
        if (effectiveTimeline != null &&
            (effectiveTimeline.allItems.isNotEmpty() || effectiveAllItems.isEmpty())
        ) {
            effectiveTimeline.contentVersion xor activeBackupFilter.ordinal.toLong()
        } else {
            null
        }
    }

    val mediaTypeChip = if (activeSubTab == GallerySubTab.ALBUMS) lastMediaChip else activeTopChip
    val isMediaTypeFiltered = mediaTypeChip == GalleryTopChip.PHOTOS || mediaTypeChip == GalleryTopChip.VIDEOS

    val cachedMediaTypeTimelines = remember {
        mutableMapOf<GalleryTopChip, FilteredMediaTimeline>()
    }
    var mediaTypeTimelineState by remember {
        mutableStateOf<FilteredMediaTimeline?>(null)
    }
    LaunchedEffect(baseTimelineItems, mediaTypeChip, baseTimelineVersion, isMediaTypeFiltered) {
        if (!isMediaTypeFiltered) {
            mediaTypeTimelineState = null
            return@LaunchedEffect
        }
        cachedMediaTypeTimelines[mediaTypeChip]?.let { prev ->
            mediaTypeTimelineState = prev
        }
        val wantVideo = mediaTypeChip == GalleryTopChip.VIDEOS
        val versionToken = (baseTimelineVersion ?: baseTimelineItems.size.toLong()) xor
            if (wantVideo) 0x564944L else 0x50484FL
        val computed = if (baseTimelineItems.size <= 80) {
            val filtered = baseTimelineItems.filter { it.isVideo == wantVideo }
            val entries = UnifiedGalleryMerger.buildFlattenedGridEntries(
                UnifiedGalleryMerger.groupByMonthYear(filtered)
            )
            val index = UnifiedGalleryPagerFactory.buildTimelineIndex(entries)
            FilteredMediaTimeline(filtered, entries, index, versionToken)
        } else {
            withContext(Dispatchers.Default) {
                val filtered = baseTimelineItems.filter { it.isVideo == wantVideo }
                val entries = UnifiedGalleryMerger.buildFlattenedGridEntries(
                    UnifiedGalleryMerger.groupByMonthYear(filtered)
                )
                val index = UnifiedGalleryPagerFactory.buildTimelineIndex(entries)
                FilteredMediaTimeline(filtered, entries, index, versionToken)
            }
        }
        cachedMediaTypeTimelines[mediaTypeChip] = computed
        mediaTypeTimelineState = computed
    }
    val asyncMediaTypeTimeline = mediaTypeTimelineState

    val filteredTimelineItems = if (isMediaTypeFiltered) {
        asyncMediaTypeTimeline?.items.orEmpty()
    } else {
        baseTimelineItems
    }
    val filteredTimelineEntries = if (isMediaTypeFiltered) {
        asyncMediaTypeTimeline?.entries
    } else {
        baseTimelineEntries
    }
    val filteredTimelineIndex = if (isMediaTypeFiltered) {
        asyncMediaTypeTimeline?.timelineIndex
    } else {
        baseTimelineIndex
    }
    val filteredTimelineVersion = if (isMediaTypeFiltered) {
        asyncMediaTypeTimeline?.versionToken
    } else {
        baseTimelineVersion
    }
    val isMediaTypeComputing = isMediaTypeFiltered && asyncMediaTypeTimeline == null

    val activeAlbumItems = remember<List<UnifiedGalleryItem>>(effectiveAllItems, selectedBucketFilter) {
        val bucket = selectedBucketFilter ?: return@remember emptyList()
        effectiveAllItems.filter { PhotoRepository.matchesAlbumBucket(it, bucket) }
    }

    val visibleGalleryItems = when {
        activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter != null -> activeAlbumItems
        else -> filteredTimelineItems
    }

    // Authoritative lookup covering both visible and frozen all-items so selection counts
    // and total byte sizes stay exact and never drop or bounce during background refresh.
    val itemsByKey = remember(visibleGalleryItems, effectiveAllItems, selectionMode) {
        if (!selectionMode) emptyMap()
        else {
            val map = HashMap<String, UnifiedGalleryItem>(maxOf(visibleGalleryItems.size, effectiveAllItems.size))
            for (item in effectiveAllItems) {
                map[item.stableKey] = item
            }
            for (item in visibleGalleryItems) {
                map[item.stableKey] = item
            }
            map
        }
    }

    val selectedItems = remember(selectedKeys, itemsByKey) {
        if (selectedKeys.isEmpty() || itemsByKey.isEmpty()) emptyList()
        else selectedKeys.mapNotNull { itemsByKey[it] }
    }

    fun launchDeviceAndCloudDelete(
        localTargets: List<DeviceMediaItem>,
        cloudIds: List<String>
    ) {
        if (isDeletingSelection) return
        val localKeys = localTargets.map { it.uniqueKey }.filter(String::isNotBlank).distinct()
        val distinctCloudIds = cloudIds.filter(String::isNotBlank).distinct()

        if (localTargets.isEmpty()) {
            if (distinctCloudIds.isNotEmpty()) {
                onOptimisticallyHideCloudFiles(distinctCloudIds)
                onDeleteCloudFiles(distinctCloudIds)
            }
            pendingCloudDeleteIds = emptyList()
            pendingLocalDeleteItems = emptyList()
            pendingLocalDeleteKeys = emptyList()
            selectedKeys = emptySet()
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val uris = localTargets.map { it.contentUri() }
            val senderResult = PlatformMediaTrashHelper.createTrashIntentSender(context.contentResolver, uris)
            senderResult.onSuccess { intentSender ->
                isDeletingSelection = true
                isRecoverablePermissionFlow = false
                pendingLocalDeleteItems = localTargets
                pendingLocalDeleteKeys = localKeys
                pendingCloudDeleteIds = distinctCloudIds
                if (localKeys.isNotEmpty()) {
                    onOptimisticallyDeleteDeviceItems(localKeys)
                }
                if (distinctCloudIds.isNotEmpty()) {
                    onOptimisticallyHideCloudFiles(distinctCloudIds)
                }
                selectedKeys = emptySet()
                runCatching {
                    deleteSenderLauncher.launch(
                        IntentSenderRequest.Builder(intentSender).build()
                    )
                }.onFailure { err ->
                    isDeletingSelection = false
                    pendingCloudDeleteIds = emptyList()
                    pendingLocalDeleteItems = emptyList()
                    pendingLocalDeleteKeys = emptyList()
                    if (localKeys.isNotEmpty()) onRollbackDeletedDeviceItems(localKeys)
                    if (distinctCloudIds.isNotEmpty()) onRollbackHiddenCloudFiles(distinctCloudIds)
                    onNotifyUser(err.localizedMessage ?: "Unable to request media Trash permission")
                }
            }.onFailure { err ->
                pendingCloudDeleteIds = emptyList()
                pendingLocalDeleteItems = emptyList()
                pendingLocalDeleteKeys = emptyList()
                onNotifyUser(err.localizedMessage ?: "Unable to prepare selected items for Trash")
            }
        } else {
            pendingLocalDeleteItems = localTargets
            pendingLocalDeleteKeys = localKeys
            pendingCloudDeleteIds = distinctCloudIds
            showLegacyDeleteDialog = true
        }
    }

    fun triggerDeleteForSelected() {
        if (isDeletingSelection) return
        val targets = selectedItems
        if (targets.isEmpty()) return
        val plan = DeleteBatchPlan.fromSelection(targets)
        if (plan.isEmpty) return

        if (!plan.hasLocalTargets) {
            if (plan.hasCloudOnly) {
                pendingLocalDeleteItems = emptyList()
                pendingLocalDeleteKeys = emptyList()
                pendingCloudDeleteIds = plan.cloudOnlyIds
                showLegacyDeleteDialog = true
            }
            return
        }

        if (plan.hasBackedUpLocal) {
            pendingLocalDeleteItems = plan.localTargets
            pendingLocalDeleteKeys = plan.localTargets.map { it.uniqueKey }
            pendingCloudDeleteIds = plan.cloudOnlyIds
            pendingBackedUpCloudIds = plan.backedUpCloudIds
            showBackedUpScopeDialog = true
            return
        }

        launchDeviceAndCloudDelete(localTargets = plan.localTargets, cloudIds = plan.cloudOnlyIds)
    }

    fun performLegacyOrCloudDelete() {
        if (isDeletingSelection) return
        val localTargets = pendingLocalDeleteItems.ifEmpty { selectedItems.mapNotNull { it.deviceItem } }
        val cloudIds = pendingCloudDeleteIds.distinct()
        val localKeys = localTargets.map { it.uniqueKey }.filter(String::isNotBlank).distinct()

        if (localTargets.isEmpty()) {
            if (cloudIds.isNotEmpty()) {
                onOptimisticallyHideCloudFiles(cloudIds)
                onDeleteCloudFiles(cloudIds)
            }
            pendingCloudDeleteIds = emptyList()
            pendingLocalDeleteItems = emptyList()
            pendingLocalDeleteKeys = emptyList()
            selectedKeys = emptySet()
            return
        }

        isDeletingSelection = true
        if (localKeys.isNotEmpty()) {
            onOptimisticallyDeleteDeviceItems(localKeys)
        }
        if (cloudIds.isNotEmpty()) {
            onOptimisticallyHideCloudFiles(cloudIds)
        }
        selectedKeys = emptySet()
        pendingCloudDeleteIds = emptyList()
        pendingLocalDeleteItems = emptyList()
        pendingLocalDeleteKeys = emptyList()
        pendingBackedUpCloudIds = emptyList()

        scope.launch {
            val keyByUri = localTargets.associate { it.contentUri() to it.uniqueKey }
            val itemByUri = localTargets.associateBy { it.contentUri() }
            val batchResult = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                contentResolver = context.contentResolver,
                uris = localTargets.map { it.contentUri() }
            )
            val deletedKeys = batchResult.succeededUris.mapNotNull { keyByUri[it] }.distinct()
            val failedKeys = batchResult.failedUris.mapNotNull { keyByUri[it] }.distinct()
            if (failedKeys.isNotEmpty()) {
                onRollbackDeletedDeviceItems(failedKeys)
            }
            val sender = batchResult.recoverableSender
            if (sender != null && batchResult.remainingUris.isNotEmpty()) {
                isRecoverablePermissionFlow = true
                pendingLocalDeleteItems = localTargets
                pendingLocalDeleteKeys = localKeys
                pendingCloudDeleteIds = cloudIds
                pendingLegacyRemainingItems = batchResult.remainingUris.mapNotNull { itemByUri[it] }
                pendingLegacyAlreadyDeletedKeys = deletedKeys
                deleteSenderLauncher.launch(IntentSenderRequest.Builder(sender).build())
            } else {
                if (cloudIds.isNotEmpty()) {
                    onDeleteCloudFiles(cloudIds)
                }
                isDeletingSelection = false
                when {
                    deletedKeys.isNotEmpty() && failedKeys.isEmpty() && cloudIds.isEmpty() ->
                        onNotifyUser("Deleted ${deletedKeys.size} device item(s)")
                    deletedKeys.isNotEmpty() && failedKeys.isNotEmpty() ->
                        onNotifyUser("Deleted ${deletedKeys.size} item(s); ${failedKeys.size} could not be deleted")
                    cloudIds.isEmpty() ->
                        onNotifyUser(batchResult.lastErrorMessage ?: "Could not delete selected items")
                }
            }
        }
    }

    val activeUploadCount = remember(pendingUploads) {
        pendingUploads.count {
            it.status == SyncStatus.PENDING.name || it.status == SyncStatus.UPLOADING.name
        }
    }
    val failedUploadCount = remember(pendingUploads) {
        pendingUploads.count { it.status == SyncStatus.FAILED.name }
    }
    val backedUpCount = remember(unifiedGalleryTimeline, resolvedAllItems) {
        if (unifiedGalleryTimeline != null &&
            (unifiedGalleryTimeline.allItems.isNotEmpty() || resolvedAllItems.isEmpty())
        ) {
            unifiedGalleryTimeline.backedUpCount
        } else {
            resolvedAllItems.count { it.isBackedUp }
        }
    }

    val backupStatusText = remember(activeUploadCount, failedUploadCount, syncState.isSyncing, autoBackupEnabled, backupPaused, backedUpCount) {
        when {
            activeUploadCount > 0 -> "Backing up $activeUploadCount"
            syncState.isSyncing -> "Syncing cloud..."
            backupPaused -> "Backup paused"
            failedUploadCount > 0 -> "Backup incomplete"
            autoBackupEnabled || backedUpCount > 0 -> "Backup complete"
            else -> "Backup ready"
        }
    }

    val effectiveBottomPadding = when {
        selectionMode -> 144.dp
        embeddedInHomeShell -> 132.dp
        else -> 112.dp
    }

    CompositionLocalProvider(LocalReportBrokenDeviceUri provides stableReportBrokenDeviceUri) {
        Box(modifier = modifier.fillMaxSize().background(colors.background)) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (embeddedInHomeShell) Modifier else Modifier.statusBarsPadding())
            ) {
            if (embeddedInHomeShell) {
                val headerTitle = when {
                    activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter != null ->
                        selectedBucketFilter.orEmpty()
                    activeSubTab == GallerySubTab.ALBUMS -> "Albums"
                    activeSubTab == GallerySubTab.SEARCH -> "Search Gallery"
                    else -> ""
                }
                com.example.ui.theme.NeuHeader(
                    title = headerTitle,
                    showLogo = false,
                    isSubScreen = selectedBucketFilter != null,
                    onMenuOrBackClick = {
                        if (selectedBucketFilter != null) {
                            selectedBucketFilter = null
                        } else {
                            onMenuClick?.invoke() ?: onBackToHome?.invoke()
                        }
                    },
                    onSearchClick = {
                        if (onOpenSearch != null) {
                            selectedKeys = emptySet()
                            onOpenSearch()
                        } else {
                            selectedKeys = emptySet()
                            selectedBucketFilter = null
                            if (activeSubTab == GallerySubTab.SEARCH) {
                                activeSubTab = GallerySubTab.PHOTOS
                                activeTopChip = lastMediaChip
                            } else {
                                activeSubTab = GallerySubTab.SEARCH
                            }
                        }
                    },
                    isSearchActive = onOpenSearch == null && activeSubTab == GallerySubTab.SEARCH,
                    avatarInitials = profileInitials,
                    avatarPhotoPath = profilePhotoPath,
                    onAvatarClick = onAvatarClick ?: onOpenSettings
                )
            } else if (activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp)
                ) {
                    NeuCircleButton(
                        onClick = { selectedBucketFilter = null },
                        contentDescription = "Back to Albums",
                        size = 48.dp,
                        modifier = Modifier.testTag("album_folder_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = null,
                            tint = colors.text,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedBucketFilter ?: "Album",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${activeAlbumItems.size} item(s)",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.mutedText
                        )
                    }
                    NeuCircleButton(
                        onClick = {
                            if (onOpenSearch != null) {
                                selectedKeys = emptySet()
                                onOpenSearch()
                            } else {
                                selectedKeys = emptySet()
                                selectedBucketFilter = null
                                activeSubTab = GallerySubTab.SEARCH
                            }
                        },
                        contentDescription = "Search inside files",
                        size = 48.dp,
                        modifier = Modifier.testTag("gallery_top_search_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = null,
                            tint = colors.text,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    NeuCircleButton(
                        onClick = onOpenUploadMenu,
                        contentDescription = "Upload to TeleVault",
                        size = 48.dp
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.text,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            } else {
                GooglePhotosTopHeader(
                    backupStatusText = backupStatusText,
                    isBackingUp = activeUploadCount > 0 || syncState.isSyncing,
                    showBackToCloud = onBackToHome != null,
                    onBackToCloud = { onBackToHome?.invoke() },
                    onBackupPillClick = {
                        onSyncCloudNow()
                        onOpenBackupDashboard()
                    },
                    onSearchClick = {
                        if (onOpenSearch != null) {
                            selectedKeys = emptySet()
                            onOpenSearch()
                        } else {
                            selectedKeys = emptySet()
                            selectedBucketFilter = null
                            activeSubTab = GallerySubTab.SEARCH
                        }
                    },
                    onAddClick = onOpenUploadMenu,
                    onSettingsClick = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)
                )
            }

            if (permissionState == GalleryPermissionState.PARTIAL_GRANTED) {
                GalleryPermissionNoticeBanner(
                    text = "Limited access • Showing selected device media & cloud backups",
                    actionLabel = "Manage",
                    onActionClick = {
                        permissionLauncher.launch(GalleryPermissionHelper.requiredGalleryPermissions())
                    },
                    testTag = "gallery_partial_access_banner"
                )
            } else if (permissionState == GalleryPermissionState.DENIED &&
                resolvedAllItems.isNotEmpty() &&
                activeSubTab == GallerySubTab.PHOTOS
            ) {
                GalleryPermissionNoticeBanner(
                    text = "Showing cloud backups • Allow access to include local device photos",
                    actionLabel = "Allow",
                    onActionClick = {
                        permissionLauncher.launch(GalleryPermissionHelper.requiredGalleryPermissions())
                    },
                    testTag = "gallery_denied_cloud_only_banner"
                )
            }

            // Single horizontally scrollable chip row: All | Photos | Videos | Albums | Not Backed Up
            val showTopChipRow = (activeSubTab == GallerySubTab.PHOTOS ||
                (activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter == null)) &&
                (permissionState != GalleryPermissionState.DENIED || resolvedAllItems.isNotEmpty())
            if (showTopChipRow) {
                GalleryTopFilterChipRow(
                    activeChip = if (activeSubTab == GallerySubTab.ALBUMS) GalleryTopChip.ALBUMS else activeTopChip,
                    onSelectChip = { chip ->
                        selectedKeys = emptySet()
                        when (chip) {
                            GalleryTopChip.ALL -> {
                                selectedBucketFilter = null
                                activeTopChip = GalleryTopChip.ALL
                                lastMediaChip = GalleryTopChip.ALL
                                activeBackupFilter = GalleryBackupFilter.ALL
                                activeSubTab = GallerySubTab.PHOTOS
                            }
                            GalleryTopChip.PHOTOS -> {
                                selectedBucketFilter = null
                                activeTopChip = GalleryTopChip.PHOTOS
                                lastMediaChip = GalleryTopChip.PHOTOS
                                activeBackupFilter = GalleryBackupFilter.ALL
                                activeSubTab = GallerySubTab.PHOTOS
                            }
                            GalleryTopChip.VIDEOS -> {
                                selectedBucketFilter = null
                                activeTopChip = GalleryTopChip.VIDEOS
                                lastMediaChip = GalleryTopChip.VIDEOS
                                activeBackupFilter = GalleryBackupFilter.ALL
                                activeSubTab = GallerySubTab.PHOTOS
                            }
                            GalleryTopChip.ALBUMS -> {
                                if (activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter != null) {
                                    selectedBucketFilter = null
                                }
                                activeTopChip = GalleryTopChip.ALBUMS
                                activeSubTab = GallerySubTab.ALBUMS
                            }
                            GalleryTopChip.NOT_BACKED_UP -> {
                                selectedBucketFilter = null
                                activeTopChip = GalleryTopChip.NOT_BACKED_UP
                                lastMediaChip = GalleryTopChip.NOT_BACKED_UP
                                activeBackupFilter = GalleryBackupFilter.NOT_BACKED_UP
                                activeSubTab = GallerySubTab.PHOTOS
                            }
                        }
                    },
                    modifier = Modifier.teleVaultEnter(
                        entranceKey = "photos_filter_bar",
                        offsetY = TeleVaultMotion.PhotosFilterRiseDp,
                        durationMs = TeleVaultMotion.ItemEnterMs,
                        delayMs = 40
                    )
                )
            }

            if (activeSubTab != GallerySubTab.SEARCH &&
                !selectionMode &&
                (permissionState != GalleryPermissionState.DENIED || resolvedAllItems.isNotEmpty())
            ) {
                GallerySyncStatusStrip(
                    syncState = syncState,
                    onRetrySync = onRetrySync
                )
            }

            when {
                permissionState == GalleryPermissionState.DENIED &&
                    resolvedAllItems.isEmpty() &&
                    activeSubTab != GallerySubTab.SEARCH -> {
                    GalleryPermissionRequiredView(
                        onRequestPermission = {
                            permissionLauncher.launch(GalleryPermissionHelper.requiredGalleryPermissions())
                        },
                        onOpenSettings = {
                            GalleryPermissionHelper.openAppSettings(context)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(bottom = effectiveBottomPadding)
                    )
                }
                activeSubTab == GallerySubTab.PHOTOS -> {
                    val activePerson = if (activeTopChip == GalleryTopChip.PHOTOS) selectedPerson else null
                    val personFilteredItems = remember(activePerson, filteredTimelineItems, selectedPersonPhotoKeys) {
                        if (activePerson == null) null
                        else filteredTimelineItems
                            .filter { it.stableKey in selectedPersonPhotoKeys }
                            .sortedByDescending { it.sortTimestampMs }
                    }
                    val personEntries = remember(personFilteredItems) {
                        personFilteredItems?.let { list ->
                            UnifiedGalleryMerger.buildFlattenedGridEntries(
                                UnifiedGalleryMerger.groupByMonthYear(list)
                            )
                        }
                    }
                    val personTimelineIndex = remember(personEntries) {
                        personEntries?.let { UnifiedGalleryPagerFactory.buildTimelineIndex(it) }
                    }
                    val showPeopleRowSlot = activeTopChip == GalleryTopChip.PHOTOS &&
                        activePerson == null &&
                        peopleUiState.shouldShowRow

                    val (emptyTitle, emptySubtitle) = when {
                        activePerson != null -> "No Photos For ${activePerson.displayName}" to
                            "Photos matching this person will appear here."
                        activeTopChip == GalleryTopChip.PHOTOS -> "No Photos Found" to
                            "Photos from your device and TeleVault cloud backups appear here automatically."
                        activeTopChip == GalleryTopChip.VIDEOS -> "No Videos Found" to
                            "Videos from your device and TeleVault cloud backups appear here automatically."
                        activeTopChip == GalleryTopChip.NOT_BACKED_UP -> "All Local Media Is Backed Up" to
                            "Every photo and video on this device has a confirmed cloud backup."
                        else -> "No Photos or Videos Found" to
                            "Photos and videos from your device and TeleVault cloud backups appear here automatically."
                    }
                    val activeGridScopeKey = when {
                        activePerson != null -> "person_${activePerson.id}"
                        activeTopChip == GalleryTopChip.PHOTOS -> "photos_IMAGES_ONLY"
                        activeTopChip == GalleryTopChip.VIDEOS -> "photos_VIDEOS_ONLY"
                        activeTopChip == GalleryTopChip.NOT_BACKED_UP -> "photos_${GalleryBackupFilter.NOT_BACKED_UP.name}"
                        else -> "photos_${activeBackupFilter.name}"
                    }
                    val isSyncingCloud = !selectionMode &&
                        (syncState.isSyncing || syncState.phase == com.example.sync.GallerySyncPhase.CHECKING)
                    val personLongClickHandler: (UnifiedGalleryItem) -> Unit = remember(activePerson?.id, stableOnTileLongClick) {
                        if (activePerson != null) {
                            { item -> notThisPersonPhotoKey = item.stableKey }
                        } else {
                            stableOnTileLongClick
                        }
                    }

                    if (activePerson != null) {
                        SelectedPersonHeaderBar(
                            person = activePerson,
                            onBack = { selectedPersonId = null },
                            onRenameClick = { renameTargetPersonId = activePerson.id },
                            onManageClick = { actionTargetPersonId = activePerson.id }
                        )
                    }

                    UnifiedGalleryTimelineGrid(
                        items = personFilteredItems ?: filteredTimelineItems,
                        precomputedEntries = personEntries ?: filteredTimelineEntries,
                        precomputedTimelineIndex = personTimelineIndex ?: filteredTimelineIndex,
                        timelineVersionToken = if (activePerson != null) {
                            (personFilteredItems?.size ?: 0).toLong() xor activePerson.id.hashCode().toLong()
                        } else {
                            filteredTimelineVersion
                        },
                        backupOverlaysState = backupOverlaysState,
                        uploadProgressSource = uploadProgressSource,
                        isLoading = isLoadingMedia || isMediaTypeComputing,
                        isSyncingCloud = isSyncingCloud,
                        selectedKeysState = selectedKeysState,
                        selectionModeState = selectionModeState,
                        newItemKeysState = newItemKeysState,
                        gridScopeKey = activeGridScopeKey,
                        gridColumns = gridColumns,
                        onGridColumnsChanged = onGridColumnsChanged,
                        bottomPadding = effectiveBottomPadding,
                        emptyTitle = emptyTitle,
                        emptySubtitle = emptySubtitle,
                        onRequestCloudThumb = stableRequestCloudThumb,
                        onRequestCloudThumbWithPriority = stableRequestCloudThumbWithPriority,
                        onCancelLookaheadCloudThumbs = stableCancelLookaheadCloudThumbs,
                        onCancelCloudThumb = stableCancelCloudThumb,
                        onRetainCloudThumbKeys = stableRetainCloudThumbKeys,
                        onGalleryScrollingChanged = stableGalleryScrollingChanged,
                        thumbnailReadyEvents = thumbnailReadyEvents,
                        peekReadyThumbnailPath = stablePeekReadyThumbnailPath,
                        peekMicroThumbnailBytes = stablePeekMicroThumbnailBytes,
                        isThumbnailPermanentlyMissing = stableIsThumbPermMissing,
                        onItemClick = stableOnTileClick,
                        onItemLongClick = personLongClickHandler,
                        onToggleSectionKeys = stableOnToggleSectionKeys,
                        peopleRowContent = if (showPeopleRowSlot) {
                            {
                                GalleryPeopleRow(
                                    state = peopleUiState,
                                    onPersonClick = { person ->
                                        selectedKeys = emptySet()
                                        selectedPersonId = person.id
                                    },
                                    onPersonLongClick = { person ->
                                        actionTargetPersonId = person.id
                                    },
                                    onScanClick = onRequestPeopleScan
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
                activeSubTab == GallerySubTab.ALBUMS -> {
                    if (selectedBucketFilter != null) {
                        UnifiedGalleryTimelineGrid(
                            items = activeAlbumItems,
                            precomputedEntries = null,
                            backupOverlaysState = backupOverlaysState,
                            uploadProgressSource = uploadProgressSource,
                            isLoading = false,
                            selectedKeysState = selectedKeysState,
                            selectionModeState = selectionModeState,
                            newItemKeysState = newItemKeysState,
                            gridScopeKey = "album_${selectedBucketFilter.orEmpty()}",
                            gridColumns = gridColumns,
                            onGridColumnsChanged = onGridColumnsChanged,
                            bottomPadding = effectiveBottomPadding,
                            emptyTitle = "Folder is Empty",
                            emptySubtitle = "No photos or videos remain in $selectedBucketFilter.",
                            onRequestCloudThumb = stableRequestCloudThumb,
                            onRequestCloudThumbWithPriority = stableRequestCloudThumbWithPriority,
                            onCancelLookaheadCloudThumbs = stableCancelLookaheadCloudThumbs,
                            onCancelCloudThumb = stableCancelCloudThumb,
                            onRetainCloudThumbKeys = stableRetainCloudThumbKeys,
                            onGalleryScrollingChanged = stableGalleryScrollingChanged,
                            thumbnailReadyEvents = thumbnailReadyEvents,
                            peekReadyThumbnailPath = stablePeekReadyThumbnailPath,
                            peekMicroThumbnailBytes = stablePeekMicroThumbnailBytes,
                            isThumbnailPermanentlyMissing = stableIsThumbPermMissing,
                            onItemClick = stableOnTileClick,
                            onItemLongClick = stableOnTileLongClick,
                            onToggleSectionKeys = stableOnToggleSectionKeys,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    } else {
                        GalleryAlbumsContent(
                            deviceAlbums = deviceAlbums,
                            cloudAlbums = cloudAlbums,
                            cloudFiles = cloudFiles,
                            bottomPadding = effectiveBottomPadding,
                            onOpenDeviceAlbum = { bucketName ->
                                selectedKeys = emptySet()
                                selectedBucketFilter = bucketName
                            },
                            onOpenCloudAlbum = onOpenCloudAlbum,
                            onCreateCloudAlbum = { showCreateAlbumDialog = true },
                            onDeleteCloudAlbum = onDeleteCloudAlbum,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                        )
                    }
                }
                activeSubTab == GallerySubTab.SEARCH -> {
                    GallerySearchContent(
                        unifiedItems = resolvedAllItems,
                        deviceAlbums = deviceAlbums,
                        cloudFiles = cloudFiles,
                        backupOverlays = effectiveBackupOverlays,
                        uploadProgressFlow = uploadProgressFlow,
                        permissionState = permissionState,
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        filter = searchFilter,
                        onFilterChange = { searchFilter = it },
                        bottomPadding = effectiveBottomPadding,
                        onRequestPermission = {
                            permissionLauncher.launch(GalleryPermissionHelper.requiredGalleryPermissions())
                        },
                        onRequestCloudThumb = onRequestCloudThumb,
                        onOpenUnifiedItem = { item ->
                            if (item.deviceItem != null) {
                                onOpenDeviceViewer(item.deviceItem, null)
                            } else if (item.cloudFile != null) {
                                onOpenCloudViewer(item.cloudFile.internalId)
                            }
                        },
                        onOpenDeviceAlbum = { bucketName ->
                            activeSubTab = GallerySubTab.ALBUMS
                            activeTopChip = GalleryTopChip.ALBUMS
                            selectedBucketFilter = bucketName
                        },
                        onOpenCloudFile = onOpenCloudViewer,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    )
                }
            }
        }

        if (selectionMode) {
            val selectedSummary = remember(selectedItems, visibleGalleryItems, selectedKeys) {
                val totalBytes = selectedItems.fold(0L) { acc, item -> acc + item.sizeBytes.coerceAtLeast(0L) }
                val allVisibleSelected = visibleGalleryItems.isNotEmpty() &&
                    selectedKeys.size >= visibleGalleryItems.size &&
                    visibleGalleryItems.all { it.stableKey in selectedKeys }
                MultiSelectSummary(
                    count = selectedKeys.size,
                    totalBytes = totalBytes,
                    allSelected = allVisibleSelected
                )
            }
            val allVisibleSelected = selectedSummary.allSelected
            val unbackedLocalUris = remember(selectedItems) {
                selectedItems.mapNotNull { item ->
                    if (!item.isBackedUp) item.deviceItem?.contentUri() else null
                }
            }
            val hasDownloadableCloudSelection = remember(selectedItems) {
                selectedItems.any { it.deviceItem == null && it.cloudFile != null }
            }
            val originTracker = LocalTransferOriginTracker.current
            val firstSelectedDownloadThumb = remember(selectedItems) {
                selectedItems.firstOrNull { it.deviceItem == null && it.cloudFile != null }
                    ?.cloudFile?.thumbnailLocalPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            }
            val firstSelectedUploadThumb = remember(unbackedLocalUris) { unbackedLocalUris.firstOrNull() }
            GallerySelectionBottomBar(
                selectedCount = selectedKeys.size,
                selectedBytes = selectedSummary.totalBytes,
                allSelected = allVisibleSelected,
                hasDownloadableSelection = hasDownloadableCloudSelection,
                hasUnbackedSelection = unbackedLocalUris.isNotEmpty(),
                onClear = { selectedKeys = emptySet() },
                onToggleSelectAll = {
                    selectedKeys = if (allVisibleSelected) {
                        emptySet()
                    } else {
                        visibleGalleryItems.map { it.stableKey }.toSet()
                    }
                },
                onDownloadSelected = {
                    if (selectedItems.isNotEmpty()) {
                        onDownloadSelectedItems(selectedItems)
                    }
                    selectedKeys = emptySet()
                },
                onUploadSelected = {
                    if (unbackedLocalUris.isNotEmpty()) {
                        onUploadSelectedUris(unbackedLocalUris)
                        selectedKeys = emptySet()
                    } else {
                        onNotifyUser("Selected items are already backed up to TeleVault")
                    }
                },
                onDownloadButtonCenterCaptured = { pt ->
                    originTracker.record(pt.x, pt.y, firstSelectedDownloadThumb)
                },
                onUploadButtonCenterCaptured = { pt ->
                    originTracker.record(pt.x, pt.y, firstSelectedUploadThumb)
                },
                onShareSelected = {
                    if (selectedItems.isNotEmpty()) {
                        onShareUnifiedItems(selectedItems)
                    }
                    selectedKeys = emptySet()
                },
                onDeleteSelected = { triggerDeleteForSelected() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            )
        } else if (!embeddedInHomeShell) {
            GalleryBottomNavigationBar(
                activeSubTab = activeSubTab,
                onSelectSubTab = { tab ->
                    if (tab != activeSubTab) {
                        selectedKeys = emptySet()
                    }
                    if (tab != GallerySubTab.ALBUMS) {
                        selectedBucketFilter = null
                    } else if (activeSubTab == GallerySubTab.ALBUMS && selectedBucketFilter != null) {
                        selectedBucketFilter = null
                    }
                    if (tab == GallerySubTab.ALBUMS) {
                        activeTopChip = GalleryTopChip.ALBUMS
                    } else if (tab == GallerySubTab.PHOTOS) {
                        activeTopChip = lastMediaChip
                    }
                    activeSubTab = tab
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }
    }

    if (showBackedUpScopeDialog) {
        val localItems = pendingLocalDeleteItems
        val baseCloudOnly = pendingCloudDeleteIds
        val backedCloud = pendingBackedUpCloudIds
        NeuDialog(
            onDismissRequest = {
                showBackedUpScopeDialog = false
                pendingLocalDeleteItems = emptyList()
                pendingLocalDeleteKeys = emptyList()
                pendingCloudDeleteIds = emptyList()
                pendingBackedUpCloudIds = emptyList()
            },
            title = "Delete Backed-Up Media?"
        ) {
            Text(
                text = "${backedCloud.size} selected item(s) are backed up to Telegram. Choose whether to delete them everywhere or only remove device copies.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = colors.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = {
                        showBackedUpScopeDialog = false
                        pendingBackedUpCloudIds = emptyList()
                        launchDeviceAndCloudDelete(
                            localTargets = localItems,
                            cloudIds = (baseCloudOnly + backedCloud).distinct()
                        )
                    },
                    isAccent = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gallery_delete_both_button")
                ) {
                    Text(
                        text = "Delete from device & cloud",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
                NeuPillButton(
                    onClick = {
                        showBackedUpScopeDialog = false
                        pendingBackedUpCloudIds = emptyList()
                        launchDeviceAndCloudDelete(
                            localTargets = localItems,
                            cloudIds = baseCloudOnly
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gallery_delete_device_only_button")
                ) {
                    Text(
                        text = "Delete device copy only",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        showBackedUpScopeDialog = false
                        pendingLocalDeleteItems = emptyList()
                        pendingLocalDeleteKeys = emptyList()
                        pendingCloudDeleteIds = emptyList()
                        pendingBackedUpCloudIds = emptyList()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.mutedText
                    )
                }
            }
        }
    }

    if (showLegacyDeleteDialog) {
        val localCount = pendingLocalDeleteItems.size.takeIf { it > 0 }
            ?: selectedItems.count { it.deviceItem != null }
        val cloudOnlyCount = pendingCloudDeleteIds.size
        val dialogTitle = when {
            localCount > 0 && cloudOnlyCount > 0 -> "Delete $localCount device & $cloudOnlyCount cloud item(s)?"
            cloudOnlyCount > 0 -> "Move $cloudOnlyCount cloud item(s) to Recycle Bin?"
            else -> "Delete $localCount item(s)?"
        }
        val dialogMessage = when {
            localCount > 0 && cloudOnlyCount > 0 ->
                "Device items are deleted from this phone. Cloud items move to TeleVault's Recycle Bin."
            cloudOnlyCount > 0 ->
                "Selected cloud items will move to TeleVault's Recycle Bin."
            else ->
                "This removes the selected media from your device gallery."
        }
        NeuDialog(
            onDismissRequest = {
                showLegacyDeleteDialog = false
                pendingCloudDeleteIds = emptyList()
                pendingLocalDeleteItems = emptyList()
                pendingLocalDeleteKeys = emptyList()
            },
            title = dialogTitle
        ) {
            Text(
                text = dialogMessage,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = colors.mutedText
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = {
                        showLegacyDeleteDialog = false
                        pendingCloudDeleteIds = emptyList()
                        pendingLocalDeleteItems = emptyList()
                        pendingLocalDeleteKeys = emptyList()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        showLegacyDeleteDialog = false
                        performLegacyOrCloudDelete()
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (localCount == 0 && cloudOnlyCount > 0) "Move to Trash" else "Delete",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
            }
        }
    }

    if (showCreateAlbumDialog) {
        var albumName by remember { mutableStateOf("") }
        NeuDialog(
            onDismissRequest = { showCreateAlbumDialog = false },
            title = "New Cloud Album"
        ) {
            NeuTextField(
                value = albumName,
                onValueChange = { albumName = it },
                placeholder = "Album name"
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showCreateAlbumDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        val trimmed = albumName.trim()
                        if (trimmed.isNotEmpty()) {
                            onCreateCloudAlbum(trimmed)
                            showCreateAlbumDialog = false
                        }
                    },
                    isAccent = true,
                    enabled = albumName.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Create",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
            }
        }
    }

    actionTargetPerson?.let { person ->
        PersonActionsDialog(
            person = person,
            canMerge = peopleUiState.people.size >= 2,
            onDismiss = { actionTargetPersonId = null },
            onRename = {
                actionTargetPersonId = null
                renameTargetPersonId = person.id
            },
            onMerge = {
                actionTargetPersonId = null
                mergeSourcePersonId = person.id
            },
            onHide = {
                actionTargetPersonId = null
                if (selectedPersonId == person.id) selectedPersonId = null
                onHidePerson(person.id)
                onNotifyUser("Hidden ${person.displayName}")
            }
        )
    }

    renameTargetPerson?.let { person ->
        RenamePersonDialog(
            person = person,
            onDismiss = { renameTargetPersonId = null },
            onSave = { newName ->
                renameTargetPersonId = null
                onRenamePerson(person.id, newName)
            }
        )
    }

    mergeSourcePerson?.let { source ->
        val candidates = peopleUiState.people.filter { it.id != source.id }
        if (candidates.isEmpty()) {
            mergeSourcePersonId = null
        } else {
            MergePersonPickerDialog(
                sourcePerson = source,
                candidates = candidates,
                onDismiss = { mergeSourcePersonId = null },
                onSelectTarget = { target ->
                    mergeSourcePersonId = null
                    if (selectedPersonId == source.id) selectedPersonId = target.id
                    onMergePeople(source.id, target.id)
                    onNotifyUser("Merged into ${target.displayName}")
                }
            )
        }
    }

    val pendingNotThisPhotoKey = notThisPersonPhotoKey
    if (pendingNotThisPhotoKey != null && selectedPerson != null) {
        NotThisPersonDialog(
            personName = selectedPerson.displayName,
            onDismiss = { notThisPersonPhotoKey = null },
            onConfirmNotThisPerson = {
                notThisPersonPhotoKey = null
                onRemovePhotoFromPerson(pendingNotThisPhotoKey, selectedPerson.id)
                onNotifyUser("Removed from ${selectedPerson.displayName}")
            }
        )
    }
    }
}

@Composable
private fun GalleryPermissionNoticeBanner(
    text: String,
    actionLabel: String,
    onActionClick: () -> Unit,
    testTag: String
) {
    val colors = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = text,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(10.dp))
            NeuPillButton(
                onClick = onActionClick,
                isAccent = true,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.testTag("gallery_manage_access_button")
            ) {
                Text(
                    text = actionLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = colors.onAccent
                )
            }
        }
    }
}

@Composable
private fun GalleryTopFilterChipRow(
    activeChip: GalleryTopChip,
    onSelectChip: (GalleryTopChip) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag("gallery_top_chip_row")
    ) {
        GalleryTopChip.entries.forEach { chip ->
            GalleryTopFilterPill(
                label = chip.label,
                selected = chip == activeChip,
                onClick = { onSelectChip(chip) },
                modifier = Modifier.testTag("gallery_top_chip_${chip.name.lowercase()}")
            )
        }
    }
}

@Composable
private fun GalleryTopFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val pillShape = RoundedCornerShape(999.dp)
    val fillColor = if (selected) {
        colors.accent
            .copy(alpha = if (colors.isDark) 0.24f else 0.14f)
            .compositeOver(colors.surface)
    } else {
        colors.surface
    }
    val contentColor = if (selected) colors.accent else colors.text

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 48.dp)
            .semantics { this.selected = selected }
            .neuRaised(
                shape = pillShape,
                fillColor = fillColor,
                shadowOffset = 3.dp,
                blurRadius = 6.dp
            )
            .clip(pillShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Clip
        )
    }
}

@Composable
private fun GooglePhotosTopHeader(
    backupStatusText: String,
    isBackingUp: Boolean,
    showBackToCloud: Boolean,
    onBackToCloud: () -> Unit,
    onBackupPillClick: () -> Unit,
    onSearchClick: () -> Unit,
    onAddClick: () -> Unit,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        if (showBackToCloud) {
            NeuCircleButton(
                onClick = onBackToCloud,
                contentDescription = "Back to TeleVault Cloud",
                size = 48.dp,
                modifier = Modifier.testTag("gallery_back_to_cloud")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = colors.text,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        NeuPillButton(
            onClick = onBackupPillClick,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier
                .weight(1f, fill = false)
                .testTag("gallery_backup_status_pill")
        ) {
            Icon(
                imageVector = if (isBackingUp) Icons.Outlined.CloudUpload else Icons.Outlined.CloudDone,
                contentDescription = backupStatusText,
                tint = if (isBackingUp) colors.accent else colors.text,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = backupStatusText,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.weight(1f))

        NeuCircleButton(
            onClick = onSearchClick,
            contentDescription = "Search inside files",
            size = 48.dp,
            modifier = Modifier.testTag("gallery_top_search_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(22.dp)
            )
        }

        NeuCircleButton(
            onClick = onAddClick,
            contentDescription = "Upload to TeleVault",
            size = 48.dp,
            modifier = Modifier.testTag("gallery_add_upload_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(24.dp)
            )
        }

        NeuCircleButton(
            onClick = onSettingsClick,
            contentDescription = "Settings",
            size = 48.dp,
            modifier = Modifier.testTag("gallery_settings_button")
        ) {
            Icon(
                imageVector = Icons.Outlined.Settings,
                contentDescription = null,
                tint = colors.text,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

@Composable
private fun GallerySelectionBottomBar(
    selectedCount: Int,
    selectedBytes: Long,
    allSelected: Boolean,
    hasDownloadableSelection: Boolean,
    hasUnbackedSelection: Boolean,
    onClear: () -> Unit,
    onToggleSelectAll: () -> Unit,
    onDownloadSelected: () -> Unit,
    onUploadSelected: () -> Unit,
    onShareSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    modifier: Modifier = Modifier,
    onDownloadButtonCenterCaptured: (Offset) -> Unit = {},
    onUploadButtonCenterCaptured: (Offset) -> Unit = {}
) {
    val colors = TeleVaultTheme.colors
    var downloadBtnCenter by remember { mutableStateOf(Offset.Zero) }
    var uploadBtnCenter by remember { mutableStateOf(Offset.Zero) }
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("gallery_selection_bottom_bar")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                androidx.compose.material3.IconButton(
                    onClick = onClear,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("gallery_selection_clear")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Clear selection",
                        tint = colors.text,
                        modifier = Modifier.size(20.dp)
                    )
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
                    if (selectedBytes > 0L) {
                        Text(
                            text = HashUtils.formatBytes(selectedBytes),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 11.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                androidx.compose.material3.IconButton(
                    onClick = onToggleSelectAll,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("gallery_select_all_toggle")
                ) {
                    Icon(
                        imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                        contentDescription = if (allSelected) "Deselect all" else "Select all",
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                GalleryBottomActionButton(
                    icon = Icons.Outlined.CloudDownload,
                    label = "Download",
                    tint = if (hasDownloadableSelection) colors.accent else colors.text,
                    onClick = {
                        if (downloadBtnCenter != Offset.Zero) {
                            onDownloadButtonCenterCaptured(downloadBtnCenter)
                        }
                        onDownloadSelected()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onGloballyPositioned { downloadBtnCenter = it.boundsInWindow().center }
                        .testTag("gallery_download_selected")
                )
                GalleryBottomActionButton(
                    icon = if (hasUnbackedSelection) Icons.Outlined.CloudUpload else Icons.Outlined.CloudDone,
                    label = "Backup",
                    tint = if (hasUnbackedSelection) colors.accent else colors.mutedText,
                    onClick = {
                        if (uploadBtnCenter != Offset.Zero) {
                            onUploadButtonCenterCaptured(uploadBtnCenter)
                        }
                        onUploadSelected()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .onGloballyPositioned { uploadBtnCenter = it.boundsInWindow().center }
                        .testTag("gallery_upload_selected")
                )
                GalleryBottomActionButton(
                    icon = Icons.Outlined.Share,
                    label = "Share",
                    tint = colors.text,
                    onClick = onShareSelected,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gallery_share_selected")
                )
                GalleryBottomActionButton(
                    icon = Icons.Outlined.Delete,
                    label = "Delete",
                    tint = colors.errorTint,
                    onClick = onDeleteSelected,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("gallery_delete_selected")
                )
            }
        }
    }
}

@Composable
private fun GalleryBottomActionButton(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .minimumInteractiveComponentSize()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 6.dp)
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
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Stable
private class GalleryProgressFlowHolder(val flow: StateFlow<Map<String, Float>>?)

@Stable
private class GridLayerEntry(
    val id: Long,
    val columns: Int,
    val gridState: LazyGridState
)

@Stable
private class GridTransitionController(initialColumns: Int) {
    var pendingLogicalColumns: Int = GalleryPinchZoomLogic.clampColumns(initialColumns)
    var activeTransitionJob: Job? = null
    var activeSettleJob: Job? = null
    var lastMeasuredHeaderHeightPx: Float = 0f
    var isTransitionCommitting: Boolean = false
    var lastStepTimestampNs: Long = 0L
    var nextLayerId: Long = 2L
}

private data class GridPrefetchSignal(
    val isScrolling: Boolean,
    val isPinching: Boolean,
    val isMorphing: Boolean,
    val firstVisibleIndex: Int,
    val visibleCount: Int
)

private fun resolveDevicePlaceholderCacheKey(
    memoryCache: MemoryCache?,
    dev: DeviceMediaItem,
    activeCacheKey: String,
    tierCandidates: List<Int>
): String {
    if (memoryCache == null) return activeCacheKey
    if (memoryCache[MemoryCache.Key(activeCacheKey)] != null) return activeCacheKey
    for (bucketPx in tierCandidates) {
        val candidateKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
            uniqueKey = dev.uniqueKey,
            contentUriString = dev.contentUriString,
            dateModifiedSec = dev.dateModifiedSec,
            sizeBytes = dev.sizeBytes,
            volumeName = dev.volumeName,
            widthPx = bucketPx,
            heightPx = bucketPx
        )
        if (memoryCache[MemoryCache.Key(candidateKey)] != null) {
            return candidateKey
        }
    }
    return activeCacheKey
}

private fun resolveCloudPlaceholderCacheKey(
    memoryCache: MemoryCache?,
    cloud: CloudFileEntity,
    activeCacheKey: String,
    tierCandidates: List<Int>
): String {
    if (memoryCache == null) return activeCacheKey
    if (memoryCache[MemoryCache.Key(activeCacheKey)] != null) return activeCacheKey
    for (bucketPx in tierCandidates) {
        val candidateKey = MediaIdentityUtils.buildStableThumbnailCacheKey(cloud, bucketPx)
        if (memoryCache[MemoryCache.Key(candidateKey)] != null) {
            return candidateKey
        }
    }
    return activeCacheKey
}

@OptIn(ExperimentalCoilApi::class)
private fun hasLocalOrDiskCachedThumb(
    imageLoader: coil.ImageLoader,
    cloud: CloudFileEntity,
    sizeBucketPx: Int
): Boolean {
    val path = cloud.thumbnailLocalPath?.takeIf { it.isNotBlank() }
    if (path != null && MediaIdentityUtils.doesCachePathMatchEntityVersion(path, cloud)) {
        val cached = VerifiedMediaPathCache.peekIfKnownValid(path)
        if (cached == true) return true
        if (cached == null) {
            val exists = runCatching { File(path).let { it.exists() && it.length() > 0L } }.getOrDefault(false)
            VerifiedMediaPathCache.markValidity(path, exists)
            if (exists) return true
        }
    }
    // Probe Coil disk cache ONLY when a local fallback file exists (so AsyncImage has non-null data).
    val fallbackPath = if (cloud.isImage) cloud.localCachedPath?.takeIf { it.isNotBlank() } else null
    if (fallbackPath != null && VerifiedMediaPathCache.peekIfKnownValid(fallbackPath) == true) {
        val diskKey = MediaIdentityUtils.buildStableThumbnailCacheKey(cloud, sizeBucketPx)
        val hasDisk = runCatching {
            imageLoader.diskCache?.openSnapshot(diskKey)?.use { true } == true
        }.getOrDefault(false)
        if (hasDisk) return true
    }
    return false
}

@Composable
private fun UnifiedGalleryTimelineGrid(
    items: List<UnifiedGalleryItem>,
    precomputedEntries: List<UnifiedGalleryGridEntry>? = null,
    precomputedTimelineIndex: GalleryTimelineIndex? = null,
    timelineVersionToken: Long? = null,
    backupOverlaysState: State<Map<String, GalleryTileBackupOverlay>>,
    uploadProgressSource: GalleryProgressFlowHolder,
    isLoading: Boolean,
    isSyncingCloud: Boolean = false,
    selectedKeysState: State<Set<String>>,
    selectionModeState: State<Boolean>,
    newItemKeysState: State<Set<String>> = remember<State<Set<String>>> { mutableStateOf<Set<String>>(emptySet()) },
    gridScopeKey: String = "default",
    gridColumns: Int = 3,
    onGridColumnsChanged: (Int) -> Unit = {},
    bottomPadding: Dp,
    emptyTitle: String,
    emptySubtitle: String,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onRequestCloudThumbWithPriority: ((CloudFileEntity, Int) -> Unit)? = null,
    onCancelLookaheadCloudThumbs: () -> Unit = {},
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onRetainCloudThumbKeys: (Set<String>) -> Unit = {},
    onGalleryScrollingChanged: (Boolean) -> Unit = {},
    thumbnailReadyEvents: SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    onItemClick: (UnifiedGalleryItem) -> Unit,
    onItemLongClick: (UnifiedGalleryItem) -> Unit,
    onToggleSectionKeys: (List<String>, Boolean) -> Unit,
    peopleRowContent: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val viewConfiguration = LocalViewConfiguration.current
    val initialCols = remember(gridScopeKey) { GalleryPinchZoomLogic.clampColumns(gridColumns) }
    var savedScrollIndex by rememberSaveable(gridScopeKey) { mutableIntStateOf(0) }
    var savedScrollOffset by rememberSaveable(gridScopeKey) { mutableIntStateOf(0) }
    var currentColumns by remember { mutableIntStateOf(initialCols) }
    var settledColumns by remember { mutableIntStateOf(initialCols) }
    var previousSettledColumns by remember { mutableStateOf<Int?>(null) }

    var activeLayer by remember(gridScopeKey) {
        mutableStateOf(
            GridLayerEntry(
                id = 1L,
                columns = initialCols,
                gridState = LazyGridState(
                    firstVisibleItemIndex = savedScrollIndex,
                    firstVisibleItemScrollOffset = savedScrollOffset
                )
            )
        )
    }
    var outgoingLayer by remember(gridScopeKey) { mutableStateOf<GridLayerEntry?>(null) }

    val isPinchingState = remember { mutableStateOf(false) }
    val pinchPreviewScale = remember { mutableFloatStateOf(1f) }
    val pinchPivotX = remember { mutableFloatStateOf(0.5f) }
    val pinchPivotY = remember { mutableFloatStateOf(0.5f) }
    val morphProgress = remember { Animatable(1f) }
    val morphFromCols = remember { mutableIntStateOf(initialCols) }
    val morphToCols = remember { mutableIntStateOf(initialCols) }
    val morphStartOutScale = remember { mutableFloatStateOf(1f) }
    val morphPivotX = remember { mutableFloatStateOf(0.5f) }
    val morphPivotY = remember { mutableFloatStateOf(0.5f) }
    val isMorphingState = remember { derivedStateOf { outgoingLayer != null } }
    val transitionController = remember(gridScopeKey) { GridTransitionController(initialCols) }
    val waveCoordinator = remember(gridScopeKey) { GalleryWaveRevealCoordinator() }

    LaunchedEffect(gridScopeKey) {
        waveCoordinator.resetForFilterOrScopeChange()
    }

    LaunchedEffect(gridColumns) {
        val coerced = GalleryPinchZoomLogic.clampColumns(gridColumns)
        if (!isPinchingState.value && outgoingLayer == null && coerced != currentColumns) {
            previousSettledColumns = settledColumns
            currentColumns = coerced
            settledColumns = coerced
            transitionController.pendingLogicalColumns = coerced
            val cur = activeLayer
            if (cur.columns != coerced) {
                activeLayer = GridLayerEntry(
                    id = transitionController.nextLayerId++,
                    columns = coerced,
                    gridState = LazyGridState(
                        firstVisibleItemIndex = cur.gridState.firstVisibleItemIndex,
                        firstVisibleItemScrollOffset = cur.gridState.firstVisibleItemScrollOffset
                    )
                )
            }
        }
    }

    val latestActiveLayer by rememberUpdatedState(activeLayer)
    DisposableEffect(transitionController, waveCoordinator, gridScopeKey) {
        onDispose {
            savedScrollIndex = latestActiveLayer.gridState.firstVisibleItemIndex
            savedScrollOffset = latestActiveLayer.gridState.firstVisibleItemScrollOffset
            transitionController.activeTransitionJob?.cancel()
            transitionController.activeTransitionJob = null
            transitionController.activeSettleJob?.cancel()
            transitionController.activeSettleJob = null
            transitionController.isTransitionCommitting = false
            waveCoordinator.cancelPendingWave()
            outgoingLayer = null
            isPinchingState.value = false
            pinchPreviewScale.floatValue = 1f
        }
    }

    val latestGridColumns by rememberUpdatedState(currentColumns)
    val latestOnGridColumnsChanged by rememberUpdatedState(onGridColumnsChanged)
    val latestTouchSlopPx by rememberUpdatedState(viewConfiguration.touchSlop)
    val clickHandler by rememberUpdatedState(onItemClick)
    val longClickHandler by rememberUpdatedState(onItemLongClick)
    val requestCloudThumbHandler by rememberUpdatedState(onRequestCloudThumb)
    val requestCloudThumbWithPriorityHandler by rememberUpdatedState(onRequestCloudThumbWithPriority)
    val cancelLookaheadHandler by rememberUpdatedState(onCancelLookaheadCloudThumbs)
    val cancelCloudThumbHandler by rememberUpdatedState(onCancelCloudThumb)
    val retainCloudThumbKeysHandler by rememberUpdatedState(onRetainCloudThumbKeys)
    val galleryScrollingChangedHandler by rememberUpdatedState(onGalleryScrollingChanged)
    val peekReadyThumbnailPathHandler by rememberUpdatedState(peekReadyThumbnailPath)
    val peekMicroThumbnailBytesHandler by rememberUpdatedState(peekMicroThumbnailBytes)
    val isThumbPermMissingHandler by rememberUpdatedState(isThumbnailPermanentlyMissing)
    val toggleSectionKeysHandler by rememberUpdatedState(onToggleSectionKeys)
    val stableClick: (UnifiedGalleryItem) -> Unit = remember { { clickHandler(it) } }
    val stableLongClick: (UnifiedGalleryItem) -> Unit = remember { { longClickHandler(it) } }
    val stableCloudThumb: (CloudFileEntity) -> Unit = remember { { requestCloudThumbHandler(it) } }
    val stableCloudThumbWithPriority: (CloudFileEntity, Int) -> Unit = remember {
        { cloud, priority ->
            val withPriority = requestCloudThumbWithPriorityHandler
            if (withPriority != null) {
                withPriority(cloud, priority)
            } else {
                requestCloudThumbHandler(cloud)
            }
        }
    }
    val stableCancelCloudThumb: (CloudFileEntity) -> Unit = remember { { cancelCloudThumbHandler(it) } }
    val stablePeekReadyPath: (String) -> String? = remember { { peekReadyThumbnailPathHandler(it) } }
    val stablePeekMicroBytes: (CloudFileEntity) -> ByteArray? = remember { { peekMicroThumbnailBytesHandler(it) } }
    val stableIsThumbPermMissing: (CloudFileEntity) -> Boolean = remember { { isThumbPermMissingHandler(it) } }

    LaunchedEffect(activeLayer.gridState) {
        val gs = activeLayer.gridState
        snapshotFlow { gs.isScrollInProgress }
            .distinctUntilChanged()
            .collect { scrolling ->
                galleryScrollingChangedHandler(scrolling)
                if (!scrolling) {
                    savedScrollIndex = gs.firstVisibleItemIndex
                    savedScrollOffset = gs.firstVisibleItemScrollOffset
                }
            }
    }
    DisposableEffect(Unit) {
        onDispose {
            galleryScrollingChangedHandler(false)
        }
    }

    var asyncFallbackEntries by remember(gridScopeKey) {
        mutableStateOf<List<UnifiedGalleryGridEntry>?>(
            precomputedEntries ?: if (items.size <= 80) {
                UnifiedGalleryMerger.buildFlattenedGridEntries(
                    UnifiedGalleryMerger.groupByMonthYear(items)
                )
            } else {
                null
            }
        )
    }

    LaunchedEffect(items, precomputedEntries) {
        if (precomputedEntries != null) {
            asyncFallbackEntries = precomputedEntries
        } else if (items.isEmpty()) {
            asyncFallbackEntries = emptyList()
        } else if (items.size <= 80) {
            asyncFallbackEntries = UnifiedGalleryMerger.buildFlattenedGridEntries(
                UnifiedGalleryMerger.groupByMonthYear(items)
            )
        } else {
            val computed = withContext(Dispatchers.Default) {
                UnifiedGalleryMerger.buildFlattenedGridEntries(
                    UnifiedGalleryMerger.groupByMonthYear(items)
                )
            }
            asyncFallbackEntries = computed
        }
    }

    val gridEntries = precomputedEntries ?: asyncFallbackEntries

    if ((isLoading && items.isEmpty()) || (items.isNotEmpty() && gridEntries == null)) {
        if (peopleRowContent != null) {
            Column(modifier = modifier) {
                peopleRowContent()
                GallerySkeletonGrid(
                    gridColumns = currentColumns,
                    bottomPadding = bottomPadding,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        } else {
            GallerySkeletonGrid(
                gridColumns = currentColumns,
                bottomPadding = bottomPadding,
                modifier = modifier
            )
        }
        return
    }

    if (items.isEmpty() || gridEntries.isNullOrEmpty()) {
        Column(modifier = modifier) {
            if (peopleRowContent != null) {
                peopleRowContent()
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 24.dp)
            ) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NeuIconWell(size = 56.dp) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = emptyTitle,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = colors.text,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = emptySubtitle,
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
        return
    }

    val gridScope = rememberCoroutineScope()
    var asyncTimelineIndex by remember(precomputedTimelineIndex, gridEntries) {
        mutableStateOf<GalleryTimelineIndex?>(
            precomputedTimelineIndex ?: if (gridEntries.size <= 200) {
                UnifiedGalleryPagerFactory.buildTimelineIndex(gridEntries)
            } else {
                null
            }
        )
    }
    LaunchedEffect(precomputedTimelineIndex, gridEntries) {
        if (precomputedTimelineIndex != null) {
            asyncTimelineIndex = precomputedTimelineIndex
        } else if (gridEntries.size > 200) {
            asyncTimelineIndex = withContext(Dispatchers.Default) {
                UnifiedGalleryPagerFactory.buildTimelineIndex(gridEntries)
            }
        }
    }
    val timelineIndex = precomputedTimelineIndex ?: asyncTimelineIndex ?: GalleryTimelineIndex(totalEntries = gridEntries.size)

    BoxWithConstraints(modifier = modifier.clipToBounds()) {
        val density = LocalDensity.current
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val gridSpacingPx = with(density) { 2.dp.toPx() }
        val contentPaddingTopPx = with(density) { 2.dp.toPx() }
        val defaultHeaderHeightPx = with(density) { 44.dp.toPx() }
        val latestMaxWidthPx by rememberUpdatedState(maxWidthPx)
        val latestGridSpacingPx by rememberUpdatedState(gridSpacingPx)
        val latestContentPaddingTopPx by rememberUpdatedState(contentPaddingTopPx)
        val latestDefaultHeaderHeightPx by rememberUpdatedState(defaultHeaderHeightPx)
        val latestTimelineIndex by rememberUpdatedState(timelineIndex)
        val latestGridEntries by rememberUpdatedState(gridEntries)
        val latestItemCount by rememberUpdatedState(gridEntries.size)
        val latestHasPeopleRow by rememberUpdatedState(peopleRowContent != null)

        // Exact downsampled bucket matched to settled column count; upgrades only after pinch settles
        // while keeping the previous column tier as placeholderMemoryCacheKey for zero blank flashes.
        val settledTilePx = remember(maxWidthPx, settledColumns) {
            GalleryPinchZoomLogic.computeSettledTileBucketPx(maxWidthPx, settledColumns)
        }
        val placeholderTierCandidates = remember(maxWidthPx, settledColumns, previousSettledColumns) {
            GalleryPinchZoomLogic.buildPlaceholderTierCandidates(
                containerWidthPx = maxWidthPx,
                activeColumns = settledColumns,
                previousColumns = previousSettledColumns
            )
        }

        val isFastScrollingState = remember { mutableStateOf(false) }
        val deferCloudRequestsState = remember {
            derivedStateOf { isFastScrollingState.value || isPinchingState.value || isMorphingState.value }
        }

        // Centralized scroll-aware thumbnail & wave coordinator:
        // - Pauses new remote Telegram thumbnail downloads during medium/fast scrolling and pinching.
        // - Cancels obsolete queued & in-flight cloud fetches outside viewport + small buffer.
        // - Once settled/slow, enqueues visible items in REVERSE order into MediaPreloadManager's
        //   LIFO queue so they download strictly top-to-bottom, left-to-right (Row 1 L->R, Row 2 L->R).
        // - Triggers GalleryWaveRevealCoordinator in exact row-major reading order.
        val activeGridState = activeLayer.gridState
        LaunchedEffect(activeGridState, gridEntries, timelineIndex.totalEntries, settledTilePx, waveCoordinator, activeLayer.columns) {
            val velocityTracker = GalleryScrollVelocityTracker()
            val activePrefetches = LinkedHashMap<String, Disposable>()
            val headerOffset = if (peopleRowContent != null) 1 else 0
            val useHardwareBitmaps = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            try {
                snapshotFlow {
                    GridPrefetchSignal(
                        isScrolling = activeGridState.isScrollInProgress,
                        isPinching = isPinchingState.value,
                        isMorphing = isMorphingState.value,
                        firstVisibleIndex = activeGridState.firstVisibleItemIndex,
                        visibleCount = activeGridState.layoutInfo.visibleItemsInfo.size
                    )
                }.collect { signal ->
                    if (signal.isPinching || signal.isMorphing) {
                        waveCoordinator.setSuspended(true)
                        activePrefetches.values.forEach { it.dispose() }
                        activePrefetches.clear()
                        cancelLookaheadHandler()
                        return@collect
                    }

                    val sample = velocityTracker.record(
                        firstVisibleIndex = signal.firstVisibleIndex,
                        isScrolling = signal.isScrolling,
                        timestampMs = System.nanoTime() / 1_000_000L
                    )
                    val pauseNewCloud = sample.tier == ScrollVelocityTier.FAST_FLING ||
                        sample.tier == ScrollVelocityTier.MEDIUM
                    if (isFastScrollingState.value != pauseNewCloud) {
                        isFastScrollingState.value = pauseNewCloud
                    }

                    if (sample.directionReversed || sample.tier == ScrollVelocityTier.FAST_FLING) {
                        waveCoordinator.setSuspended(true)
                        activePrefetches.values.forEach { it.dispose() }
                        activePrefetches.clear()
                        cancelLookaheadHandler()
                        if (sample.tier == ScrollVelocityTier.FAST_FLING) {
                            delay(95L)
                            return@collect
                        }
                    } else if (sample.tier == ScrollVelocityTier.MEDIUM) {
                        waveCoordinator.setSuspended(true)
                        activePrefetches.values.forEach { it.dispose() }
                        activePrefetches.clear()
                        cancelLookaheadHandler()
                        delay(45L)
                        return@collect
                    } else if (signal.isScrolling) {
                        delay(16L)
                    }

                    val totalSize = gridEntries.size
                    if (totalSize <= 0) return@collect

                    val cols = activeLayer.columns
                    val visibleInfos = activeGridState.layoutInfo.visibleItemsInfo
                    val safeVisible = signal.visibleCount.coerceAtLeast(cols * 3)

                    // Build strictly row-major visible media list (top-to-bottom, left-to-right).
                    val rowTolerancePx = ((maxWidthPx / cols.toFloat()) * 0.45f).coerceAtLeast(24f)
                    val sortedVisibleEntries = ArrayList<Pair<Int, UnifiedGalleryGridEntry.MediaTile>>(visibleInfos.size)
                    if (visibleInfos.isNotEmpty()) {
                        val sortedInfos = visibleInfos.sortedWith(
                            compareBy<androidx.compose.foundation.lazy.grid.LazyGridItemInfo>(
                                { (it.offset.y / rowTolerancePx).roundToInt() },
                                { it.offset.x }
                            )
                        )
                        for (info in sortedInfos) {
                            val entryIdx = info.index - headerOffset
                            if (entryIdx !in 0 until totalSize) continue
                            val tileEntry = gridEntries.getOrNull(entryIdx) as? UnifiedGalleryGridEntry.MediaTile ?: continue
                            sortedVisibleEntries.add(entryIdx to tileEntry)
                        }
                    }

                    // Zero-fade instant reveal policy: never delay or dim decoded thumbnails behind a wave timer.
                    waveCoordinator.setSuspended(true)

                    val plan = computeAdaptiveLookaheadPlan(
                        totalSize = totalSize,
                        firstVisibleIndex = signal.firstVisibleIndex,
                        visibleCount = safeVisible,
                        columnCount = cols,
                        scrollingUp = sample.scrollingUp,
                        velocityTier = sample.tier
                    )
                    if (plan.shouldDeferOffscreenDecodes) return@collect

                    val imageLoader = context.imageLoader
                    val memoryCache = imageLoader.memoryCache
                    val desiredKeys = HashSet<String>(safeVisible + cols * 4)
                    val desiredCloudKeys = HashSet<String>(safeVisible + cols * 4)
                    val visibleCloudToEnqueue = ArrayList<CloudFileEntity>(sortedVisibleEntries.size)
                    val lookaheadCloudToEnqueue = ArrayList<CloudFileEntity>(cols * 2)
                    var enqueuedDeviceNow = 0
                    val maxDevicePerPass = plan.maxEnqueuePerPass

                    val visibleEntryIndices = HashSet<Int>(sortedVisibleEntries.size)
                    for ((entryIdx, tileEntry) in sortedVisibleEntries) {
                        visibleEntryIndices.add(entryIdx)
                        val dev = tileEntry.item.deviceItem
                        if (dev != null) {
                            val cacheKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
                                uniqueKey = dev.uniqueKey,
                                contentUriString = dev.contentUriString,
                                dateModifiedSec = dev.dateModifiedSec,
                                sizeBytes = dev.sizeBytes,
                                volumeName = dev.volumeName,
                                widthPx = settledTilePx,
                                heightPx = settledTilePx
                            )
                            desiredKeys.add(cacheKey)
                            if (memoryCache?.get(MemoryCache.Key(cacheKey)) == null &&
                                !activePrefetches.containsKey(cacheKey) &&
                                enqueuedDeviceNow < maxDevicePerPass
                            ) {
                                val data = DeviceMediaThumbnailRequest(
                                    uniqueKey = dev.uniqueKey,
                                    mediaStoreId = dev.mediaStoreId,
                                    contentUriString = dev.contentUriString,
                                    isVideo = dev.isVideo,
                                    dateModifiedSec = dev.dateModifiedSec,
                                    sizeBytes = dev.sizeBytes,
                                    volumeName = dev.volumeName,
                                    widthPx = settledTilePx,
                                    heightPx = settledTilePx
                                )
                                val req = ImageRequest.Builder(context)
                                    .data(data)
                                    .size(settledTilePx, settledTilePx)
                                    .precision(Precision.INEXACT)
                                    .allowHardware(useHardwareBitmaps)
                                    .allowRgb565(!useHardwareBitmaps)
                                    .memoryCacheKey(cacheKey)
                                    .diskCacheKey(cacheKey)
                                    .scale(Scale.FILL)
                                    .crossfade(false)
                                    .build()
                                activePrefetches[cacheKey] = imageLoader.enqueue(req)
                                enqueuedDeviceNow++
                            }
                        } else {
                            val cloud = tileEntry.item.cloudFile
                            if (cloud != null) {
                                desiredCloudKeys.add(MediaIdentityUtils.buildAudioMetaKey(cloud))
                                if (!plan.shouldThrottleCloudFetches) {
                                    val knownValid = VerifiedMediaPathCache.peekIfKnownValid(cloud.thumbnailLocalPath)
                                    val streamed = stablePeekReadyPath(cloud.internalId)
                                    if (knownValid != true && streamed.isNullOrBlank()) {
                                        visibleCloudToEnqueue.add(cloud)
                                    }
                                }
                            }
                        }
                    }

                    // Bounded lookahead (~2 rows ahead of scroll direction) so next swipe feels instant.
                    val boundedAhead = plan.aheadIndices.take(cols * 2)
                    for (idx in boundedAhead) {
                        val entryIdx = idx - headerOffset
                        if (entryIdx !in 0 until totalSize || entryIdx in visibleEntryIndices) continue
                        val tileEntry = gridEntries.getOrNull(entryIdx) as? UnifiedGalleryGridEntry.MediaTile ?: continue
                        val dev = tileEntry.item.deviceItem
                        if (dev != null) {
                            val cacheKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
                                uniqueKey = dev.uniqueKey,
                                contentUriString = dev.contentUriString,
                                dateModifiedSec = dev.dateModifiedSec,
                                sizeBytes = dev.sizeBytes,
                                volumeName = dev.volumeName,
                                widthPx = settledTilePx,
                                heightPx = settledTilePx
                            )
                            desiredKeys.add(cacheKey)
                            if (memoryCache?.get(MemoryCache.Key(cacheKey)) == null &&
                                !activePrefetches.containsKey(cacheKey) &&
                                enqueuedDeviceNow < maxDevicePerPass
                            ) {
                                val data = DeviceMediaThumbnailRequest(
                                    uniqueKey = dev.uniqueKey,
                                    mediaStoreId = dev.mediaStoreId,
                                    contentUriString = dev.contentUriString,
                                    isVideo = dev.isVideo,
                                    dateModifiedSec = dev.dateModifiedSec,
                                    sizeBytes = dev.sizeBytes,
                                    volumeName = dev.volumeName,
                                    widthPx = settledTilePx,
                                    heightPx = settledTilePx
                                )
                                val req = ImageRequest.Builder(context)
                                    .data(data)
                                    .size(settledTilePx, settledTilePx)
                                    .precision(Precision.INEXACT)
                                    .allowHardware(useHardwareBitmaps)
                                    .allowRgb565(!useHardwareBitmaps)
                                    .memoryCacheKey(cacheKey)
                                    .diskCacheKey(cacheKey)
                                    .scale(Scale.FILL)
                                    .crossfade(false)
                                    .build()
                                activePrefetches[cacheKey] = imageLoader.enqueue(req)
                                enqueuedDeviceNow++
                            }
                        } else {
                            val cloud = tileEntry.item.cloudFile
                            if (cloud != null) {
                                desiredCloudKeys.add(MediaIdentityUtils.buildAudioMetaKey(cloud))
                                if (!plan.shouldThrottleCloudFetches) {
                                    val knownValid = VerifiedMediaPathCache.peekIfKnownValid(cloud.thumbnailLocalPath)
                                    val streamed = stablePeekReadyPath(cloud.internalId)
                                    if (knownValid != true && streamed.isNullOrBlank()) {
                                        lookaheadCloudToEnqueue.add(cloud)
                                    }
                                }
                            }
                        }
                    }

                    // Offload disk-validity checks, obsolete-key pruning, and queue submission to IO
                    // so scrolling/settling never performs synchronous File.exists() syscalls on Main.
                    val shouldRetain = desiredCloudKeys.isNotEmpty() || !signal.isScrolling
                    val shouldEnqueueCloud = !plan.shouldThrottleCloudFetches &&
                        (visibleCloudToEnqueue.isNotEmpty() || lookaheadCloudToEnqueue.isNotEmpty())
                    if (shouldRetain || shouldEnqueueCloud) {
                        val retainSnapshot = if (shouldRetain) HashSet(desiredCloudKeys) else null
                        val visibleSnapshot = if (shouldEnqueueCloud) ArrayList(visibleCloudToEnqueue) else emptyList()
                        val lookaheadSnapshot = if (shouldEnqueueCloud) ArrayList(lookaheadCloudToEnqueue) else emptyList()
                        withContext(Dispatchers.IO) {
                            if (retainSnapshot != null) {
                                retainCloudThumbKeysHandler(retainSnapshot)
                            }
                            if (lookaheadSnapshot.isNotEmpty()) {
                                for (i in lookaheadSnapshot.lastIndex downTo 0) {
                                    val cloud = lookaheadSnapshot[i]
                                    if (!hasLocalOrDiskCachedThumb(imageLoader, cloud, settledTilePx)) {
                                        stableCloudThumbWithPriority(cloud, MediaPreloadManager.PRIORITY_LOOKAHEAD_THUMB)
                                    }
                                }
                            }
                            if (visibleSnapshot.isNotEmpty()) {
                                for (i in visibleSnapshot.lastIndex downTo 0) {
                                    val cloud = visibleSnapshot[i]
                                    if (!hasLocalOrDiskCachedThumb(imageLoader, cloud, settledTilePx)) {
                                        stableCloudThumbWithPriority(cloud, MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
                                    }
                                }
                            }
                        }
                    }

                    // Immediately drop and cancel any Coil prefetch no longer in the active window.
                    if (activePrefetches.isNotEmpty()) {
                        val iter = activePrefetches.entries.iterator()
                        while (iter.hasNext()) {
                            val entry = iter.next()
                            if (entry.key !in desiredKeys) {
                                entry.value.dispose()
                                iter.remove()
                            }
                        }
                    }
                }
            } finally {
                activePrefetches.values.forEach { it.dispose() }
                activePrefetches.clear()
            }
        }

        val resolveMonthLabel = remember(gridEntries, timelineIndex) {
            { idx: Int ->
                val clamped = idx.coerceIn(0, (gridEntries.size - 1).coerceAtLeast(0))
                val direct = gridEntries.getOrNull(clamped)
                when (direct) {
                    is UnifiedGalleryGridEntry.MediaTile -> direct.sectionLabel
                    is UnifiedGalleryGridEntry.MonthHeader -> {
                        // Prefer the first media tile belonging to this section so the pill always matches visible content.
                        val nextTile = gridEntries.getOrNull(clamped + 1) as? UnifiedGalleryGridEntry.MediaTile
                        nextTile?.sectionLabel ?: direct.label
                    }
                    null -> timelineIndex.resolveLabelForGridIndex(idx)
                }
            }
        }
        val placeholderTileBg = colors.surfaceMuted
        val hasPeopleRow = peopleRowContent != null
        var hadPeopleRow by remember(gridScopeKey) { mutableStateOf(hasPeopleRow) }
        LaunchedEffect(hasPeopleRow, gridScopeKey) {
            if (hasPeopleRow && !hadPeopleRow) {
                val gs = activeLayer.gridState
                if (gs.firstVisibleItemIndex <= 1 && gs.firstVisibleItemScrollOffset == 0) {
                    gs.scrollToItem(0, 0)
                }
            }
            hadPeopleRow = hasPeopleRow
        }

        val layersToRender = remember(outgoingLayer, activeLayer) {
            val out = outgoingLayer
            if (out != null && out.id != activeLayer.id) listOf(out, activeLayer) else listOf(activeLayer)
        }

        // Multi-touch pinch detector lives on the outer clipped container so swapping grid layers
        // mid-gesture never cancels or interrupts continuous 5 <-> 4 <-> 3 <-> 2 pinching.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .clipToBounds()
                .pointerInput(gridScopeKey) {
                    val localTracker = GalleryPinchZoomLogic.PinchStepTracker(
                        minSpanSlopPx = latestTouchSlopPx.coerceAtLeast(16f)
                    )
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var gesturePinching = false
                        val gestureStartCols = GalleryPinchZoomLogic.clampColumns(latestGridColumns)
                        transitionController.pendingLogicalColumns = gestureStartCols
                        var lastCentroidX = size.width * 0.5f
                        var lastCentroidY = size.height * 0.5f
                        localTracker.reset()

                        try {
                            do {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val pressedChanges = event.changes.filter { it.pressed }

                                if (pressedChanges.size >= 2) {
                                    val p0 = pressedChanges[0].position
                                    val p1 = pressedChanges[1].position
                                    val span = GalleryPinchZoomLogic.computeFingerSpan(p0.x, p0.y, p1.x, p1.y)
                                    val centroid = GalleryPinchZoomLogic.computeCentroid(p0.x, p0.y, p1.x, p1.y)
                                    val eventCentroid = event.calculateCentroid(useCurrent = true)
                                    if (eventCentroid.isSpecified && eventCentroid.x.isFinite() && eventCentroid.y.isFinite()) {
                                        lastCentroidX = eventCentroid.x
                                        lastCentroidY = eventCentroid.y
                                    } else if (centroid != null) {
                                        lastCentroidX = centroid.first
                                        lastCentroidY = centroid.second
                                    }
                                    // Read calculateZoom to keep framework gesture delta consistent.
                                    @Suppress("UNUSED_VARIABLE")
                                    val frameZoom = event.calculateZoom()

                                    if (span != null) {
                                        val nowNs = System.nanoTime()
                                        val cooldownElapsed = (nowNs - transitionController.lastStepTimestampNs) >= 160_000_000L
                                        val canAdvanceStep = !transitionController.isTransitionCommitting && cooldownElapsed
                                        val activeCols = transitionController.pendingLogicalColumns

                                        if (!canAdvanceStep && gesturePinching) {
                                            localTracker.onPointersReleasedToSingleOrNone()
                                            event.changes.forEach { change ->
                                                if (change.pressed || change.positionChanged()) {
                                                    change.consume()
                                                }
                                            }
                                        } else {
                                            val step = localTracker.onTwoFingerSpan(span, activeCols)

                                            if (step.engaged) {
                                                if (!gesturePinching) {
                                                    gesturePinching = true
                                                    isPinchingState.value = true
                                                    waveCoordinator.setSuspended(true)
                                                    transitionController.activeSettleJob?.cancel()
                                                    transitionController.activeSettleJob = null
                                                }

                                                pinchPivotX.floatValue = GalleryPinchZoomLogic.computeSafePivot(
                                                    lastCentroidX,
                                                    size.width.toFloat()
                                                )
                                                pinchPivotY.floatValue = GalleryPinchZoomLogic.computeSafePivot(
                                                    lastCentroidY,
                                                    size.height.toFloat()
                                                )

                                                // Consume pointer changes strictly after 2-finger pinch engages.
                                                event.changes.forEach { change ->
                                                    if (change.pressed || change.positionChanged()) {
                                                        change.consume()
                                                    }
                                                }

                                                if (step.stepped) {
                                                    val newCols = GalleryPinchZoomLogic.clampColumns(step.newColumns)
                                                    val sourceLayer = latestActiveLayer
                                                    val sourceCols = sourceLayer.columns
                                                    val capturedOutScale = GalleryPinchZoomLogic.clampPreviewScale(pinchPreviewScale.floatValue)
                                                    transitionController.pendingLogicalColumns = newCols
                                                    transitionController.isTransitionCommitting = true
                                                    transitionController.lastStepTimestampNs = nowNs

                                                    val padTop = latestContentPaddingTopPx
                                                    val visibleInfos = sourceLayer.gridState.layoutInfo.visibleItemsInfo
                                                    val entriesSnapshot = latestGridEntries
                                                    val candidates = ArrayList<GalleryPinchZoomLogic.AnchorCandidate>(visibleInfos.size)
                                                    val headerOffset = if (latestHasPeopleRow) 1 else 0
                                                    for (info in visibleInfos) {
                                                        val entryIdx = info.index - headerOffset
                                                        if (entryIdx < 0) continue
                                                        val peeked = entriesSnapshot.getOrNull(entryIdx)
                                                        if (peeked != null) {
                                                            val isHeader = peeked is UnifiedGalleryGridEntry.MonthHeader
                                                            if (isHeader && info.size.height > 0) {
                                                                transitionController.lastMeasuredHeaderHeightPx = info.size.height.toFloat()
                                                            }
                                                            candidates.add(
                                                                GalleryPinchZoomLogic.AnchorCandidate(
                                                                    index = entryIdx,
                                                                    key = peeked.gridKey,
                                                                    isMediaTile = !isHeader,
                                                                    x = info.offset.x,
                                                                    y = info.offset.y,
                                                                    width = info.size.width,
                                                                    height = info.size.height
                                                                )
                                                            )
                                                        }
                                                    }

                                                    val anchor = GalleryPinchZoomLogic.selectAnchor(
                                                        visibleItems = candidates,
                                                        centroidX = lastCentroidX,
                                                        contentCentroidY = lastCentroidY - padTop
                                                    )
                                                    val capturedPivotX = GalleryPinchZoomLogic.sanitizePivot(pinchPivotX.floatValue)
                                                    val capturedPivotY = GalleryPinchZoomLogic.sanitizePivot(pinchPivotY.floatValue)
                                                    val widthPx = latestMaxWidthPx
                                                    val spacingPx = latestGridSpacingPx
                                                    val headerH = transitionController.lastMeasuredHeaderHeightPx.takeIf { it > 0f }
                                                        ?: latestDefaultHeaderHeightPx
                                                    val sections = latestTimelineIndex.monthSections

                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                                                    transitionController.activeTransitionJob?.cancel()
                                                    var newJob: Job? = null
                                                    newJob = gridScope.launch {
                                                        try {
                                                            val countNow = latestItemCount
                                                            val entriesNow = latestGridEntries
                                                            val scrollTarget = if (anchor != null && countNow > 0) {
                                                                val keyMap = GalleryPinchZoomLogic.buildLoadedKeyIndexMap(
                                                                    totalCount = countNow,
                                                                    centerIndex = anchor.fallbackIndex,
                                                                    windowRadius = 36
                                                                ) { idx ->
                                                                    entriesNow.getOrNull(idx)?.gridKey
                                                                }
                                                                val resolvedIdx = GalleryPinchZoomLogic.resolveAnchorIndex(
                                                                    anchor = anchor,
                                                                    totalCount = countNow,
                                                                    loadedKeyToIndex = keyMap
                                                                )
                                                                resolvedIdx?.let { idx ->
                                                                    GalleryPinchZoomLogic.computeScrollTarget(
                                                                        anchorIndex = idx,
                                                                        desiredTopOffsetY = anchor.topOffsetY,
                                                                        totalCount = countNow,
                                                                        newColumns = newCols,
                                                                        gridWidthPx = widthPx,
                                                                        horizontalSpacingPx = spacingPx,
                                                                        verticalSpacingPx = spacingPx,
                                                                        headerHeightPx = headerH,
                                                                        monthSections = sections
                                                                    )
                                                                }
                                                            } else {
                                                                null
                                                            }

                                                            val maxTarget = (countNow + headerOffset - 1).coerceAtLeast(0)
                                                            val targetIdx = if (scrollTarget != null && countNow > 0) {
                                                                (scrollTarget.index + headerOffset).coerceIn(0, maxTarget)
                                                            } else {
                                                                sourceLayer.gridState.firstVisibleItemIndex.coerceIn(0, maxTarget)
                                                            }
                                                            val targetOffset = scrollTarget?.scrollOffset?.coerceAtLeast(0) ?: 0

                                                            val incoming = GridLayerEntry(
                                                                id = transitionController.nextLayerId++,
                                                                columns = newCols,
                                                                gridState = LazyGridState(
                                                                    firstVisibleItemIndex = targetIdx,
                                                                    firstVisibleItemScrollOffset = targetOffset
                                                                )
                                                            )

                                                            morphFromCols.intValue = sourceCols
                                                            morphToCols.intValue = newCols
                                                            morphStartOutScale.floatValue = capturedOutScale
                                                            morphPivotX.floatValue = capturedPivotX
                                                            morphPivotY.floatValue = capturedPivotY
                                                            morphProgress.snapTo(0f)
                                                            pinchPreviewScale.floatValue = 1f
                                                            outgoingLayer = sourceLayer
                                                            activeLayer = incoming
                                                            currentColumns = newCols
                                                            savedScrollIndex = targetIdx
                                                            savedScrollOffset = targetOffset

                                                            // Unlock stepping after incoming layer commits its first layout frame.
                                                            withFrameNanos {}
                                                            transitionController.isTransitionCommitting = false

                                                            morphProgress.animateTo(
                                                                targetValue = 1f,
                                                                animationSpec = tween(
                                                                    durationMillis = 220,
                                                                    easing = FastOutSlowInEasing
                                                                )
                                                            )
                                                        } finally {
                                                            if (transitionController.activeTransitionJob === newJob) {
                                                                outgoingLayer = null
                                                                transitionController.isTransitionCommitting = false
                                                                transitionController.activeTransitionJob = null
                                                                if (!isPinchingState.value) {
                                                                    val finalColsNow = GalleryPinchZoomLogic.clampColumns(currentColumns)
                                                                    if (settledColumns != finalColsNow) {
                                                                        previousSettledColumns = settledColumns
                                                                        settledColumns = finalColsNow
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                    transitionController.activeTransitionJob = newJob
                                                } else {
                                                    pinchPreviewScale.floatValue = GalleryPinchZoomLogic.clampPreviewScale(step.previewScale)
                                                }
                                            }
                                        }
                                    }
                                } else if (gesturePinching) {
                                    // Suppress trailing single-finger drag/up events after releasing from a pinch.
                                    localTracker.onPointersReleasedToSingleOrNone()
                                    event.changes.forEach { change -> change.consume() }
                                } else {
                                    localTracker.onPointersReleasedToSingleOrNone()
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            localTracker.reset()
                            transitionController.isTransitionCommitting = false
                            if (gesturePinching) {
                                val finalCols = GalleryPinchZoomLogic.clampColumns(
                                    transitionController.pendingLogicalColumns
                                )
                                isPinchingState.value = false
                                if (finalCols != gestureStartCols) {
                                    latestOnGridColumnsChanged(finalCols)
                                }
                                if (outgoingLayer == null && settledColumns != currentColumns) {
                                    previousSettledColumns = settledColumns
                                    settledColumns = currentColumns
                                }
                                val startScale = GalleryPinchZoomLogic.clampPreviewScale(pinchPreviewScale.floatValue)
                                if (abs(startScale - 1f) > 0.002f) {
                                    transitionController.activeSettleJob?.cancel()
                                    transitionController.activeSettleJob = gridScope.launch {
                                        try {
                                            val settleAnim = Animatable(startScale)
                                            settleAnim.animateTo(
                                                targetValue = 1f,
                                                animationSpec = spring(
                                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                                    stiffness = Spring.StiffnessMediumLow
                                                )
                                            ) {
                                                pinchPreviewScale.floatValue = GalleryPinchZoomLogic.clampPreviewScale(value)
                                            }
                                        } finally {
                                            pinchPreviewScale.floatValue = 1f
                                        }
                                    }
                                } else {
                                    pinchPreviewScale.floatValue = 1f
                                }
                            } else {
                                isPinchingState.value = false
                                pinchPreviewScale.floatValue = 1f
                            }
                        }
                    }
                }
        ) {
            for (layer in layersToRender) {
                key(layer.id) {
                    val isIncomingActive = layer.id == activeLayer.id
                    val isOutgoingMorph = !isIncomingActive
                    val isMorphingLayer = layersToRender.size > 1
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(layer.columns),
                        state = layer.gridState,
                        userScrollEnabled = isIncomingActive && !isPinchingState.value && !isMorphingLayer,
                        contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 2.dp, bottom = bottomPadding),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val currentOut = outgoingLayer
                                if (currentOut != null && currentOut.id != activeLayer.id) {
                                    val transform = GalleryPinchZoomLogic.computeDualMorphTransform(
                                        fromColumns = morphFromCols.intValue,
                                        toColumns = morphToCols.intValue,
                                        progress = morphProgress.value,
                                        outgoingStartScale = morphStartOutScale.floatValue
                                    )
                                    if (isOutgoingMorph) {
                                        scaleX = transform.outgoingScale
                                        scaleY = transform.outgoingScale
                                        alpha = transform.outgoingAlpha
                                    } else {
                                        val liveScale = GalleryPinchZoomLogic.clampPreviewScale(pinchPreviewScale.floatValue)
                                        scaleX = transform.incomingScale * liveScale
                                        scaleY = transform.incomingScale * liveScale
                                        alpha = transform.incomingAlpha
                                    }
                                    transformOrigin = TransformOrigin(
                                        GalleryPinchZoomLogic.sanitizePivot(morphPivotX.floatValue),
                                        GalleryPinchZoomLogic.sanitizePivot(morphPivotY.floatValue)
                                    )
                                } else {
                                    val s = GalleryPinchZoomLogic.clampPreviewScale(pinchPreviewScale.floatValue)
                                    scaleX = s
                                    scaleY = s
                                    alpha = 1f
                                    transformOrigin = TransformOrigin(
                                        GalleryPinchZoomLogic.sanitizePivot(pinchPivotX.floatValue),
                                        GalleryPinchZoomLogic.sanitizePivot(pinchPivotY.floatValue)
                                    )
                                }
                            }
                            .then(if (isIncomingActive) Modifier.testTag("device_gallery_grid") else Modifier)
                    ) {
                        if (peopleRowContent != null) {
                            item(
                                key = "people_face_row",
                                span = { GridItemSpan(maxLineSpan) },
                                contentType = "people_face_row"
                            ) {
                                peopleRowContent()
                            }
                        }
                        items(
                            count = gridEntries.size,
                            key = { idx -> gridEntries.getOrNull(idx)?.gridKey ?: "placeholder_$idx" },
                            span = { idx ->
                                if (gridEntries.getOrNull(idx) is UnifiedGalleryGridEntry.MonthHeader) {
                                    GridItemSpan(maxLineSpan)
                                } else {
                                    GridItemSpan(1)
                                }
                            },
                            contentType = { idx ->
                                when (val entry = gridEntries.getOrNull(idx)) {
                                    is UnifiedGalleryGridEntry.MonthHeader -> "gallery_month_header"
                                    is UnifiedGalleryGridEntry.MediaTile ->
                                        if (entry.item.isVideo) "gallery_video_tile" else "gallery_image_tile"
                                    null -> "gallery_placeholder"
                                }
                            }
                        ) { idx ->
                            val entry = gridEntries.getOrNull(idx)
                            when (entry) {
                                null -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .aspectRatio(1f)
                                            .background(placeholderTileBg)
                                    )
                                }
                                is UnifiedGalleryGridEntry.MonthHeader -> {
                                    val inSelectionMode by remember {
                                        derivedStateOf { selectionModeState.value }
                                    }
                                    val allSectionSelected by remember(entry.sectionKey, entry.itemKeys) {
                                        derivedStateOf {
                                            if (!selectionModeState.value || entry.itemKeys.isEmpty()) false
                                            else {
                                                val selected = selectedKeysState.value
                                                if (selected.size < entry.itemKeys.size) false
                                                else entry.itemKeys.all { it in selected }
                                            }
                                        }
                                    }
                                    GalleryMonthDividerRow(
                                        label = entry.label,
                                        itemCount = entry.itemCount,
                                        isSyncing = isSyncingCloud,
                                        selectionMode = inSelectionMode,
                                        allSelected = allSectionSelected,
                                        onToggleSection = {
                                            toggleSectionKeysHandler(entry.itemKeys, !allSectionSelected)
                                        }
                                    )
                                }
                                is UnifiedGalleryGridEntry.MediaTile -> {
                                    UnifiedGallerySquareTile(
                                        item = entry.item,
                                        tilePx = settledTilePx,
                                        placeholderTierCandidates = placeholderTierCandidates,
                                        isCompactTile = layer.columns >= 4,
                                        selectedKeysState = selectedKeysState,
                                        selectionModeState = selectionModeState,
                                        newItemKeysState = newItemKeysState,
                                        backupOverlaysState = backupOverlaysState,
                                        uploadProgressSource = uploadProgressSource,
                                        isFastScrollingState = deferCloudRequestsState,
                                        waveCoordinator = waveCoordinator,
                                        suppressWaveReveal = isMorphingLayer || isPinchingState.value,
                                        thumbnailReadyEvents = thumbnailReadyEvents,
                                        peekReadyThumbnailPath = stablePeekReadyPath,
                                        peekMicroThumbnailBytes = stablePeekMicroBytes,
                                        isThumbnailPermanentlyMissing = stableIsThumbPermMissing,
                                        onRequestCloudThumb = stableCloudThumb,
                                        onCancelCloudThumb = stableCancelCloudThumb,
                                        onItemClick = stableClick,
                                        onItemLongClick = stableLongClick
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        val headerOffsetForScrollbar = if (peopleRowContent != null) 1 else 0
        GalleryVerticalFastScrollbar(
            gridState = activeLayer.gridState,
            totalEntries = gridEntries.size + headerOffsetForScrollbar,
            resolveDateLabel = { idx ->
                resolveMonthLabel((idx - headerOffsetForScrollbar).coerceAtLeast(0))
            },
            bottomPadding = bottomPadding,
            onDraggingChanged = {},
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
        )
    }
}

@Composable
private fun StickyMonthPillOverlay(
    gridState: LazyGridState,
    totalEntries: Int,
    resolveDateLabel: (Int) -> String?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val latestResolveDateLabel by rememberUpdatedState(resolveDateLabel)
    val stickyMonthLabel by remember(totalEntries, gridState) {
        derivedStateOf {
            if (totalEntries <= 0) null
            else {
                val visibleInfos = gridState.layoutInfo.visibleItemsInfo
                val meaningfulIdx = visibleInfos.firstOrNull { info ->
                    val h = info.size.height
                    if (h <= 0) true else (info.offset.y + h) > (h * 0.25f)
                }?.index ?: gridState.firstVisibleItemIndex
                latestResolveDateLabel(meaningfulIdx.coerceIn(0, totalEntries - 1))
            }
        }
    }
    val visible = !stickyMonthLabel.isNullOrBlank()
    val pillAlphaState = animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = 120, easing = FastOutSlowInEasing),
        label = "sticky_month_pill_alpha"
    )

    Box(
        modifier = modifier
            .graphicsLayer { alpha = pillAlphaState.value }
            .clip(RoundedCornerShape(999.dp))
            .background(colors.background.copy(alpha = 0.88f))
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .then(if (visible) Modifier.testTag("gallery_sticky_month_pill") else Modifier)
    ) {
        Text(
            text = stickyMonthLabel.orEmpty(),
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = colors.text,
            maxLines = 1
        )
    }
}

@Composable
private fun GalleryMonthDividerRow(
    label: String,
    itemCount: Int,
    isSyncing: Boolean = false,
    selectionMode: Boolean,
    allSelected: Boolean,
    onToggleSection: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)
            .testTag("gallery_month_header_$label")
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (selectionMode) {
            Box(
                contentAlignment = Alignment.CenterEnd,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(onClick = onToggleSection)
                    .padding(horizontal = 4.dp)
                    .testTag("gallery_month_select_$label")
            ) {
                Icon(
                    imageVector = if (allSelected) Icons.Default.CheckCircle else Icons.Outlined.Circle,
                    contentDescription = if (allSelected) "Deselect $label" else "Select all in $label",
                    tint = if (allSelected) colors.accent else colors.mutedText,
                    modifier = Modifier.size(20.dp)
                )
            }
        } else {
            Text(
                text = when {
                    isSyncing && itemCount > 0 -> "$itemCount+ items \u2022 Syncing"
                    itemCount == 1 -> "1 item"
                    else -> "$itemCount items"
                },
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.mutedText
            )
        }
    }
}

@Composable
private fun GallerySyncStatusStrip(
    syncState: SyncProgressState,
    onRetrySync: () -> Unit,
    modifier: Modifier = Modifier
) {
    SyncProgressBanner(
        syncState = syncState,
        onRetrySync = onRetrySync,
        modifier = modifier,
        tagPrefix = "gallery_sync",
        showUpToDateConfirmation = false
    )
}

@Composable
private fun GallerySkeletonGrid(
    gridColumns: Int = 3,
    bottomPadding: Dp,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val transition = rememberInfiniteTransition(label = "gallery_skeleton_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gallery_skeleton_alpha"
    )
    val tileColor = colors.shadowDark.copy(alpha = pulseAlpha * if (colors.isDark) 0.55f else 0.34f)

    BoxWithConstraints(
        modifier = modifier.testTag("gallery_skeleton_grid")
    ) {
        val columnCount = gridColumns.coerceIn(2, 5)
        val totalSlots = remember(columnCount) { columnCount * 6 }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            userScrollEnabled = false,
            contentPadding = PaddingValues(top = 6.dp, bottom = bottomPadding),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(span = { GridItemSpan(columnCount) }, key = "skeleton_header_0") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(120.dp)
                            .height(14.dp)
                            .clip(RoundedCornerShape(7.dp))
                            .background(tileColor)
                    )
                }
            }
            items(count = totalSlots, key = { "skeleton_tile_$it" }) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1f)
                        .background(tileColor)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedGallerySquareTile(
    item: UnifiedGalleryItem,
    tilePx: Int = 288,
    placeholderTierCandidates: List<Int> = emptyList(),
    isCompactTile: Boolean = false,
    selectedKeysState: State<Set<String>>,
    selectionModeState: State<Boolean>,
    newItemKeysState: State<Set<String>> = remember<State<Set<String>>> { mutableStateOf<Set<String>>(emptySet()) },
    backupOverlaysState: State<Map<String, GalleryTileBackupOverlay>>,
    uploadProgressSource: GalleryProgressFlowHolder,
    isFastScrollingState: State<Boolean> = remember { mutableStateOf(false) },
    waveCoordinator: GalleryWaveRevealCoordinator? = null,
    suppressWaveReveal: Boolean = false,
    thumbnailReadyEvents: SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onItemClick: (UnifiedGalleryItem) -> Unit,
    onItemLongClick: (UnifiedGalleryItem) -> Unit
) {
    val isSelected by remember(item.stableKey) {
        derivedStateOf { item.stableKey in selectedKeysState.value }
    }
    val selectionMode by remember {
        derivedStateOf { selectionModeState.value }
    }
    val isNewItem by remember(item.stableKey) {
        derivedStateOf { item.stableKey in newItemKeysState.value }
    }
    val backupOverlay by remember(item.stableKey, item.isBackedUp) {
        derivedStateOf {
            UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(
                item = item,
                activeOverlays = backupOverlaysState.value
            )
        }
    }
    UnifiedGallerySquareTileContent(
        item = item,
        tilePx = tilePx,
        placeholderTierCandidates = placeholderTierCandidates,
        isCompactTile = isCompactTile,
        isSelected = isSelected,
        selectionMode = selectionMode,
        isNewItem = isNewItem,
        backupOverlay = backupOverlay,
        uploadProgressFlow = uploadProgressSource.flow,
        isFastScrollingState = isFastScrollingState,
        waveCoordinator = waveCoordinator,
        suppressWaveReveal = suppressWaveReveal,
        thumbnailReadyEvents = thumbnailReadyEvents,
        peekReadyThumbnailPath = peekReadyThumbnailPath,
        peekMicroThumbnailBytes = peekMicroThumbnailBytes,
        isThumbnailPermanentlyMissing = isThumbnailPermanentlyMissing,
        onRequestCloudThumb = onRequestCloudThumb,
        onCancelCloudThumb = onCancelCloudThumb,
        onItemClick = onItemClick,
        onItemLongClick = onItemLongClick
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UnifiedGallerySquareTileContent(
    item: UnifiedGalleryItem,
    tilePx: Int = 288,
    placeholderTierCandidates: List<Int> = emptyList(),
    isCompactTile: Boolean = false,
    isSelected: Boolean,
    selectionMode: Boolean,
    isNewItem: Boolean = false,
    backupOverlay: GalleryTileBackupOverlay = if (item.isBackedUp) {
        GalleryTileBackupOverlay(state = GalleryBackupVisualState.BACKED_UP)
    } else {
        GalleryTileBackupOverlay(state = GalleryBackupVisualState.NONE)
    },
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    isFastScrollingState: State<Boolean> = remember { mutableStateOf(false) },
    waveCoordinator: GalleryWaveRevealCoordinator? = null,
    suppressWaveReveal: Boolean = false,
    thumbnailReadyEvents: SharedFlow<Pair<String, String>>? = null,
    peekReadyThumbnailPath: (String) -> String? = { null },
    peekMicroThumbnailBytes: (CloudFileEntity) -> ByteArray? = { null },
    isThumbnailPermanentlyMissing: (CloudFileEntity) -> Boolean = { false },
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onCancelCloudThumb: (CloudFileEntity) -> Unit = {},
    onItemClick: (UnifiedGalleryItem) -> Unit,
    onItemLongClick: (UnifiedGalleryItem) -> Unit
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val memoryCache = remember(context) { context.imageLoader.memoryCache }
    val useHardwareBitmaps = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    val dev = item.deviceItem
    val cloud = item.cloudFile

    // Keep parameter references used by callers without per-tile network churn
    // (remote cloud fetches & cancellations are centrally scheduled by UnifiedGalleryTimelineGrid).
    @Suppress("UNUSED_EXPRESSION")
    peekMicroThumbnailBytes
    @Suppress("UNUSED_EXPRESSION")
    onRequestCloudThumb
    @Suppress("UNUSED_EXPRESSION")
    onCancelCloudThumb

    val localCacheKey = remember(
        item.stableKey,
        dev?.uniqueKey,
        dev?.contentUriString,
        dev?.dateModifiedSec,
        dev?.sizeBytes,
        dev?.volumeName,
        tilePx
    ) {
        dev?.let {
            DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
                uniqueKey = it.uniqueKey,
                contentUriString = it.contentUriString,
                dateModifiedSec = it.dateModifiedSec,
                sizeBytes = it.sizeBytes,
                volumeName = it.volumeName,
                widthPx = tilePx,
                heightPx = tilePx
            )
        }
    }

    val localThumbRequest = remember(
        item.stableKey,
        localCacheKey,
        dev?.uniqueKey,
        dev?.volumeName,
        dev?.contentUriString,
        dev?.dateModifiedSec,
        dev?.sizeBytes,
        tilePx,
        placeholderTierCandidates,
        context,
        memoryCache
    ) {
        if (dev != null && localCacheKey != null) {
            val placeholderKey = resolveDevicePlaceholderCacheKey(
                memoryCache = memoryCache,
                dev = dev,
                activeCacheKey = localCacheKey,
                tierCandidates = placeholderTierCandidates
            )
            val data = DeviceMediaThumbnailRequest(
                uniqueKey = dev.uniqueKey,
                mediaStoreId = dev.mediaStoreId,
                contentUriString = dev.contentUriString,
                isVideo = dev.isVideo,
                dateModifiedSec = dev.dateModifiedSec,
                sizeBytes = dev.sizeBytes,
                volumeName = dev.volumeName,
                widthPx = tilePx,
                heightPx = tilePx
            )
            ImageRequest.Builder(context)
                .data(data)
                .size(tilePx, tilePx)
                .precision(Precision.INEXACT)
                .allowHardware(useHardwareBitmaps)
                .allowRgb565(!useHardwareBitmaps)
                .memoryCacheKey(localCacheKey)
                .diskCacheKey(localCacheKey)
                .placeholderMemoryCacheKey(placeholderKey)
                .scale(Scale.FILL)
                .crossfade(false)
                .placeholder(null)
                .error(null)
                .build()
        } else {
            null
        }
    }

    // Stream per-tile thumbnail completion directly from StorageRepository so each tile displays
    // the exact millisecond it finishes without waiting for Room's full gallery merge + Paging diff.
    val streamedThumbPathState = remember(dev == null, cloud?.internalId) {
        mutableStateOf(
            if (dev == null && cloud != null) peekReadyThumbnailPath(cloud.internalId) else null
        )
    }
    if (dev == null && cloud != null && thumbnailReadyEvents != null) {
        LaunchedEffect(cloud.internalId, thumbnailReadyEvents) {
            thumbnailReadyEvents.collect { (readyId, readyPath) ->
                if (readyId == cloud.internalId && streamedThumbPathState.value != readyPath) {
                    VerifiedMediaPathCache.markValidity(readyPath, true)
                    streamedThumbPathState.value = readyPath
                }
            }
        }
    }

    val effectiveCloudThumbPath = streamedThumbPathState.value ?: cloud?.thumbnailLocalPath
    val cloudImageFallbackPath = if (cloud?.isImage == true) cloud.localCachedPath else null
    val cloudThumbFile = if (dev == null && cloud != null) {
        rememberVerifiedMediaFile(
            identityKey = "${cloud.internalId}|${cloud.versionNumber}|${cloud.fileSize}|${cloud.sha256Hash}",
            effectiveCloudThumbPath,
            cloudImageFallbackPath
        )
    } else {
        null
    }

    val cloudCacheKey = if (dev == null && cloud != null && cloudThumbFile != null) {
        remember(
            item.stableKey,
            cloud.internalId,
            cloud.thumbnailRemoteFileId,
            cloud.telegramRemoteFileId,
            cloud.telegramChannelId,
            cloud.telegramMessageId,
            cloud.versionNumber,
            tilePx
        ) {
            MediaIdentityUtils.buildStableThumbnailCacheKey(cloud, tilePx)
        }
    } else {
        null
    }

    val cloudThumbRequest = remember(
        item.stableKey,
        cloudCacheKey,
        cloudThumbFile,
        tilePx,
        placeholderTierCandidates,
        context,
        memoryCache
    ) {
        if (dev == null && cloud != null && cloudThumbFile != null && cloudCacheKey != null) {
            val placeholderKey = resolveCloudPlaceholderCacheKey(
                memoryCache = memoryCache,
                cloud = cloud,
                activeCacheKey = cloudCacheKey,
                tierCandidates = placeholderTierCandidates
            )
            ImageRequest.Builder(context)
                .data(cloudThumbFile)
                .memoryCacheKey(cloudCacheKey)
                .diskCacheKey(cloudCacheKey)
                .placeholderMemoryCacheKey(placeholderKey)
                .size(tilePx, tilePx)
                .precision(Precision.INEXACT)
                .allowHardware(useHardwareBitmaps)
                .allowRgb565(!useHardwareBitmaps)
                .scale(Scale.FILL)
                .crossfade(false)
                .placeholder(null)
                .error(null)
                .build()
        } else {
            null
        }
    }

    val activeModel = localThumbRequest ?: cloudThumbRequest
    val activeCacheKey = localCacheKey ?: cloudCacheKey
    var coilLoadFailed by remember(activeCacheKey, cloudThumbFile?.absolutePath) { mutableStateOf(false) }
    val isPermMissing = remember(cloud?.internalId, cloud?.thumbnailLocalPath, cloudThumbFile == null, isThumbnailPermanentlyMissing) {
        dev == null && cloud != null && cloudThumbFile == null && isThumbnailPermanentlyMissing(cloud)
    }

    // Suppress unused-parameter warnings for legacy wave parameters without allocating Animatables or coroutines per tile.
    @Suppress("UNUSED_EXPRESSION")
    isFastScrollingState
    @Suppress("UNUSED_EXPRESSION")
    waveCoordinator
    @Suppress("UNUSED_EXPRESSION")
    suppressWaveReveal

    var hasLoadedOnce by remember(item.stableKey, activeCacheKey) { mutableStateOf(false) }

    val tileShape = if (isSelected) SelectedTileShape else RectangleShape
    val placeholderColor = colors.surfaceMuted
    val tileContainerBg = if (isSelected) {
        colors.accent.copy(alpha = if (colors.isDark) 0.28f else 0.16f)
    } else {
        placeholderColor
    }

    val isTileReady = hasLoadedOnce || coilLoadFailed || isPermMissing
    val latestItem by rememberUpdatedState(item)
    val latestSelectionMode by rememberUpdatedState(selectionMode)
    val latestIsSelected by rememberUpdatedState(isSelected)
    val latestIsTileReady by rememberUpdatedState(isTileReady)
    val latestOnItemClick by rememberUpdatedState(onItemClick)
    val latestOnItemLongClick by rememberUpdatedState(onItemLongClick)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .background(tileContainerBg)
            .semantics {
                if (selectionMode) {
                    selected = isSelected
                }
            }
            .combinedClickable(
                onClick = {
                    if (latestSelectionMode && !latestIsTileReady && !latestIsSelected) {
                        return@combinedClickable
                    }
                    latestOnItemClick(latestItem)
                },
                onLongClick = {
                    if (!latestIsTileReady) {
                        return@combinedClickable
                    }
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    latestOnItemLongClick(latestItem)
                }
            )
            .testTag("gallery_tile_${item.stableKey}")
    ) {
        val reportBrokenDeviceUri = LocalReportBrokenDeviceUri.current
        CoverThumb(
            model = activeModel,
            cacheKey = activeCacheKey,
            contentDescription = item.displayName,
            outerRadius = 0.dp,
            gap = 0.dp,
            showShadow = false,
            surfaceColor = Color.Transparent,
            placeholderColor = placeholderColor,
            smoothReveal = false,
            externalAlphaProvider = null,
            onSuccess = {
                hasLoadedOnce = true
                coilLoadFailed = false
            },
            onError = {
                coilLoadFailed = true
                if (dev != null) {
                    reportBrokenDeviceUri(dev.contentUriString)
                } else if (cloud != null) {
                    VerifiedMediaPathCache.invalidate(effectiveCloudThumbPath)
                    VerifiedMediaPathCache.invalidate(cloudImageFallbackPath)
                    streamedThumbPathState.value = null
                }
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(if (isSelected) 8.dp else 0.dp)
                .clip(tileShape),
            placeholder = {
                // Keep normal loading/scrolling/pinching placeholders completely clean
                // (flat dark charcoal square with no centered camera/image icons).
                // Show a minimal muted fallback icon only when permanently failed/missing.
                if (coilLoadFailed || isPermMissing) {
                    Icon(
                        imageVector = if (item.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Image,
                        contentDescription = item.displayName,
                        tint = colors.mutedText.copy(alpha = 0.38f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )

        val badgePad = if (isCompactTile) 4.dp else 6.dp
        if (isNewItem && !selectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (isCompactTile) 3.dp else 5.dp)
                    .clip(GalleryNewBadgeShape)
                    .background(colors.accent)
                    .padding(horizontal = if (isCompactTile) 4.dp else 5.dp, vertical = if (isCompactTile) 1.dp else 2.dp)
                    .testTag("gallery_new_badge_${item.stableKey}")
            ) {
                Text(
                    text = "New",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = if (isCompactTile) 8.sp else 9.sp,
                    color = colors.onAccent,
                    maxLines = 1
                )
            }
        }

        // Video duration badge: clean Google Photos-style subtle dark overlay with precomputed duration string
        if (item.isVideo) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(if (selectionMode) Alignment.TopStart else Alignment.TopEnd)
                    .padding(badgePad)
                    .clip(GalleryVideoBadgeShape)
                    .background(GalleryVideoBadgeBg)
                    .padding(horizontal = if (isCompactTile) 3.dp else 5.dp, vertical = if (isCompactTile) 1.dp else 2.dp)
                    .testTag("gallery_video_badge_${item.stableKey}")
            ) {
                if (item.formattedDuration.isNotEmpty()) {
                    Text(
                        text = item.formattedDuration,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = if (isCompactTile) 8.5.sp else 10.sp,
                        color = Color.White,
                        maxLines = 1
                    )
                    Spacer(Modifier.width(if (isCompactTile) 2.dp else 3.dp))
                }
                Icon(
                    imageVector = Icons.Default.PlayCircle,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(if (isCompactTile) 10.dp else 13.dp)
                )
            }
        }

        // Multi-select indicator: top-right accent circle tick only in multi-select mode
        if (selectionMode) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(badgePad)
                    .size(if (isCompactTile) 20.dp else 24.dp)
                    .clip(CircleShape)
                    .background(if (isSelected) colors.accent else colors.surface.copy(alpha = 0.88f))
                    .testTag("gallery_select_tick_${item.stableKey}")
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Rounded.Check else Icons.Outlined.Circle,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = if (isSelected) colors.onAccent else colors.text,
                    modifier = Modifier.size(
                        if (isCompactTile) {
                            if (isSelected) 13.dp else 16.dp
                        } else {
                            if (isSelected) 15.dp else 19.dp
                        }
                    )
                )
            }
        }

        // Bottom-right backup indicator (18dp, 6dp from edges; compact at 4-5 columns)
        if (backupOverlay.state != GalleryBackupVisualState.NONE) {
            ThumbnailBackupBadge(
                stableKey = item.stableKey,
                overlay = backupOverlay,
                uploadProgressFlow = uploadProgressFlow,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(badgePad)
                    .size(if (isCompactTile) 15.dp else 18.dp)
            )
        }
    }
}

@Composable
private fun ThumbnailBackupBadge(
    stableKey: String,
    overlay: GalleryTileBackupOverlay,
    uploadProgressFlow: StateFlow<Map<String, Float>>?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    when (overlay.state) {
        GalleryBackupVisualState.NONE -> Unit
        GalleryBackupVisualState.BACKED_UP -> {
            ShadowedThumbnailIcon(
                imageVector = Icons.Outlined.CloudDone,
                contentDescription = "Backed up",
                tint = Color.White,
                modifier = modifier
                    .size(18.dp)
                    .testTag("gallery_backup_badge_backed_up_$stableKey")
            )
        }
        GalleryBackupVisualState.FAILED -> {
            ShadowedThumbnailIcon(
                imageVector = Icons.Rounded.Warning,
                contentDescription = "Backup failed",
                tint = colors.errorTint,
                modifier = modifier
                    .size(18.dp)
                    .testTag("gallery_backup_badge_failed_$stableKey")
            )
        }
        GalleryBackupVisualState.UPLOADING -> {
            val uploadId = overlay.uploadId
            val liveProgress by if (uploadProgressFlow != null && uploadId != null) {
                remember(uploadProgressFlow, uploadId) {
                    uploadProgressFlow
                        .map { it[uploadId] }
                        .distinctUntilChanged()
                }.collectAsStateWithLifecycle(initialValue = overlay.initialProgress)
            } else {
                remember(overlay.initialProgress) { mutableStateOf(overlay.initialProgress) }
            }
            val fraction = (liveProgress ?: overlay.initialProgress).coerceIn(0f, 1f)
            val animatedFraction by animateFloatAsState(
                targetValue = fraction,
                animationSpec = tween(durationMillis = 150, easing = LinearEasing),
                label = "thumbnail_upload_progress"
            )
            val indeterminateAngle = if (fraction <= 0f) {
                val transition = rememberInfiniteTransition(label = "thumbnail_upload_spin")
                val angle by transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 900, easing = LinearEasing),
                        repeatMode = RepeatMode.Restart
                    ),
                    label = "thumbnail_upload_spin_angle"
                )
                angle
            } else {
                0f
            }

            Canvas(
                modifier = modifier
                    .size(18.dp)
                    .semantics { contentDescription = "Uploading" }
                    .testTag("gallery_backup_badge_uploading_$stableKey")
            ) {
                val strokePx = 1.8.dp.toPx()
                val shadowStrokePx = 3.2.dp.toPx()
                val inset = shadowStrokePx / 2f
                val arcSize = androidx.compose.ui.geometry.Size(
                    width = (size.width - shadowStrokePx).coerceAtLeast(1f),
                    height = (size.height - shadowStrokePx).coerceAtLeast(1f)
                )
                val topLeft = Offset(inset, inset)

                // Soft dark shadow halo under the ring for visibility on bright photos
                drawArc(
                    color = Color.Black.copy(alpha = 0.42f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = shadowStrokePx)
                )
                // Thin translucent track
                drawArc(
                    color = Color.White.copy(alpha = 0.28f),
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx)
                )

                val startAngle = if (fraction > 0f) -90f else indeterminateAngle - 90f
                val sweepAngle = if (fraction > 0f) {
                    (animatedFraction * 360f).coerceIn(10f, 360f)
                } else {
                    95f
                }
                drawArc(
                    color = Color.White,
                    startAngle = startAngle,
                    sweepAngle = sweepAngle,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }
    }
}

private object CachedShadowedBadgeBitmaps {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<ImageBitmap, Int>>()

    fun getOrCreate(
        key: String,
        iconPx: Int,
        padPx: Int,
        blurRadiusPx: Float,
        offsetYPx: Float,
        drawVector: androidx.compose.ui.graphics.drawscope.DrawScope.(Size) -> Unit
    ): Pair<ImageBitmap, Int>? = runCatching {
        cache[key]?.let { return@runCatching it }
        val totalPx = iconPx + padPx * 2
        val fgImage = ImageBitmap(iconPx, iconPx)
        val fgCanvas = ComposeCanvas(fgImage)
        val composeDrawScope = CanvasDrawScope()
        composeDrawScope.draw(
            density = androidx.compose.ui.unit.Density(1f),
            layoutDirection = androidx.compose.ui.unit.LayoutDirection.Ltr,
            canvas = fgCanvas,
            size = Size(iconPx.toFloat(), iconPx.toFloat())
        ) {
            drawVector(size)
        }
        val fgBitmap = fgImage.asAndroidBitmap()
        val alphaMask = fgBitmap.extractAlpha()
        val finalBitmap = android.graphics.Bitmap.createBitmap(
            totalPx,
            totalPx,
            android.graphics.Bitmap.Config.ARGB_8888
        )
        val androidCanvas = android.graphics.Canvas(finalBitmap)
        val shadowPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(145, 0, 0, 0)
            if (blurRadiusPx > 0.5f) {
                maskFilter = android.graphics.BlurMaskFilter(blurRadiusPx, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
        }
        androidCanvas.drawBitmap(alphaMask, padPx.toFloat(), padPx.toFloat() + offsetYPx, shadowPaint)
        androidCanvas.drawBitmap(fgBitmap, padPx.toFloat(), padPx.toFloat(), null)
        alphaMask.recycle()
        fgBitmap.recycle()

        val result = finalBitmap.asImageBitmap() to padPx
        if (cache.size < 64) {
            cache.putIfAbsent(key, result)
        }
        result
    }.getOrNull()
}

@Composable
private fun ShadowedThumbnailIcon(
    imageVector: ImageVector,
    contentDescription: String,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val density = LocalDensity.current
    val painter = rememberVectorPainter(imageVector)
    val iconPx = with(density) { 18.dp.roundToPx() }.coerceAtLeast(18)
    val padPx = with(density) { 3.dp.roundToPx() }.coerceAtLeast(2)
    val blurRadiusPx = with(density) { 1.8.dp.toPx() }
    val offsetYPx = with(density) { 0.8.dp.toPx() }
    val cacheKey = "${imageVector.name}_${tint.toArgb()}_${iconPx}"

    val cachedEntry = remember(cacheKey, painter) {
        CachedShadowedBadgeBitmaps.getOrCreate(
            key = cacheKey,
            iconPx = iconPx,
            padPx = padPx,
            blurRadiusPx = blurRadiusPx,
            offsetYPx = offsetYPx
        ) { drawSize ->
            with(painter) {
                draw(size = drawSize, alpha = 1f, colorFilter = ColorFilter.tint(tint))
            }
        }
    }

    if (cachedEntry != null) {
        val (bitmap, pad) = cachedEntry
        Canvas(
            modifier = modifier.semantics { this.contentDescription = contentDescription }
        ) {
            drawImage(
                image = bitmap,
                dstOffset = IntOffset(-pad, -pad),
                dstSize = IntSize(bitmap.width, bitmap.height)
            )
        }
    } else {
        Icon(
            imageVector = imageVector,
            contentDescription = contentDescription,
            tint = tint,
            modifier = modifier
        )
    }
}

@Composable
private fun GalleryAlbumsContent(
    deviceAlbums: List<DeviceMediaAlbum>,
    cloudAlbums: List<PhotoAlbumEntity>,
    cloudFiles: List<CloudFileEntity>,
    bottomPadding: Dp,
    onOpenDeviceAlbum: (String) -> Unit,
    onOpenCloudAlbum: (String) -> Unit,
    onCreateCloudAlbum: () -> Unit,
    onDeleteCloudAlbum: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val filesById = remember(cloudFiles) { cloudFiles.associateBy { it.internalId } }
    val cloudFilesByAlbumId = remember(cloudFiles) { cloudFiles.groupBy { it.albumId } }

    BoxWithConstraints(modifier = modifier) {
        val columnCount = if (maxWidth < 600.dp) 2 else 3
        LazyVerticalGrid(
            columns = GridCells.Fixed(columnCount),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = bottomPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .testTag("gallery_albums_grid")
        ) {
            if (deviceAlbums.isNotEmpty()) {
                item(span = { GridItemSpan(columnCount) }) {
                    Text(
                        text = "On this device",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.text,
                        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                    )
                }

                items(
                    items = deviceAlbums,
                    key = { "dev_album_${it.bucketId}_${it.bucketName}" },
                    contentType = { "device_album_card" }
                ) { album ->
                    val cover = album.coverItem
                    val coverCacheKey = remember(
                        cover.uniqueKey,
                        cover.contentUriString,
                        cover.dateModifiedSec,
                        cover.sizeBytes,
                        cover.volumeName
                    ) {
                        DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
                            uniqueKey = cover.uniqueKey,
                            contentUriString = cover.contentUriString,
                            dateModifiedSec = cover.dateModifiedSec,
                            sizeBytes = cover.sizeBytes,
                            volumeName = cover.volumeName,
                            widthPx = 320,
                            heightPx = 320
                        )
                    }
                    val thumbReq = remember(coverCacheKey, context) {
                        ImageRequest.Builder(context)
                            .data(
                                DeviceMediaThumbnailRequest(
                                    uniqueKey = cover.uniqueKey,
                                    mediaStoreId = cover.mediaStoreId,
                                    contentUriString = cover.contentUriString,
                                    isVideo = cover.isVideo,
                                    dateModifiedSec = cover.dateModifiedSec,
                                    sizeBytes = cover.sizeBytes,
                                    volumeName = cover.volumeName,
                                    widthPx = 320,
                                    heightPx = 320
                                )
                            )
                            .size(320, 320)
                            .precision(Precision.INEXACT)
                            .allowRgb565(true)
                            .memoryCacheKey(coverCacheKey)
                            .diskCacheKey(coverCacheKey)
                            .scale(Scale.FILL)
                            .placeholder(null)
                            .error(null)
                            .crossfade(false)
                            .build()
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenDeviceAlbum(album.bucketName) }
                            .testTag("device_album_card_${album.bucketName}")
                    ) {
                        CoverThumb(
                            model = thumbReq,
                            cacheKey = coverCacheKey,
                            contentDescription = album.bucketName,
                            outerRadius = 12.dp,
                            gap = 0.dp,
                            showShadow = false,
                            surfaceColor = Color.Transparent,
                            placeholderColor = colors.surfaceMuted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(12.dp)),
                            badge = if (cover.isVideo) {
                                {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(8.dp)
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.50f))
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayCircle,
                                            contentDescription = "Video album",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            } else null
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = album.bucketName,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (album.itemCount == 1) "1 item" else "${album.itemCount} items",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.mutedText
                        )
                    }
                }
            }

            item(span = { GridItemSpan(columnCount) }) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                ) {
                    Text(
                        text = "TeleVault Cloud Albums",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.text
                    )
                    NeuPillButton(
                        onClick = onCreateCloudAlbum,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "New album",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.accent
                        )
                    }
                }
            }

            if (cloudAlbums.isEmpty()) {
                item(span = { GridItemSpan(columnCount) }) {
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 46.dp) {
                                Icon(
                                    imageVector = Icons.Default.PhotoAlbum,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "No cloud albums yet",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = colors.text
                                )
                                Text(
                                    text = "Create albums synced across your Telegram vault.",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = colors.mutedText
                                )
                            }
                        }
                    }
                }
            } else {
                items(
                    items = cloudAlbums,
                    key = { "cloud_album_${it.albumId}" },
                    contentType = { "cloud_album_card" }
                ) { album ->
                    val itemsInAlbum = cloudFilesByAlbumId[album.albumId].orEmpty()
                    val cover = album.coverFileId?.let { filesById[it] } ?: itemsInAlbum.firstOrNull()
                    val coverFile = rememberVerifiedMediaFile(
                        identityKey = "${album.albumId}|${cover?.internalId}|${cover?.versionNumber}",
                        cover?.thumbnailLocalPath,
                        cover?.localCachedPath
                    )
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        onClick = { onOpenCloudAlbum(album.albumId) },
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val coverKey = remember(
                            album.albumId,
                            cover?.internalId,
                            cover?.versionNumber,
                            cover?.fileSize,
                            cover?.sha256Hash,
                            coverFile?.absolutePath,
                            coverFile?.lastModified(),
                            coverFile?.length()
                        ) {
                            if (coverFile != null && cover != null) {
                                MediaIdentityUtils.coilCacheKey("gallery_cloud_album_${album.albumId}", cover, coverFile)
                            } else null
                        }
                        val coverReq = remember(coverKey, coverFile, context) {
                            if (coverFile != null && coverKey != null) {
                                ImageRequest.Builder(context)
                                    .data(coverFile)
                                    .size(320, 320)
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
                                .aspectRatio(1f)
                                .then(
                                    if (coverReq == null) {
                                        Modifier.neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    } else Modifier
                                ),
                            placeholder = {
                                Icon(
                                    imageVector = Icons.Default.PhotoAlbum,
                                    contentDescription = null,
                                    tint = colors.accent,
                                    modifier = Modifier.size(32.dp)
                                )
                            }
                        )
                        Spacer(Modifier.height(8.dp))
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
                                onClick = { onDeleteCloudAlbum(album.albumId) },
                                contentDescription = "Delete album",
                                size = 48.dp
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Delete,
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
}

@Composable
private fun GallerySearchContent(
    unifiedItems: List<UnifiedGalleryItem>,
    deviceAlbums: List<DeviceMediaAlbum>,
    cloudFiles: List<CloudFileEntity>,
    backupOverlays: Map<String, GalleryTileBackupOverlay> = emptyMap(),
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    permissionState: GalleryPermissionState,
    query: String,
    onQueryChange: (String) -> Unit,
    filter: GallerySearchFilter,
    onFilterChange: (GallerySearchFilter) -> Unit,
    bottomPadding: Dp,
    onRequestPermission: () -> Unit,
    onRequestCloudThumb: (CloudFileEntity) -> Unit,
    onOpenUnifiedItem: (UnifiedGalleryItem) -> Unit,
    onOpenDeviceAlbum: (String) -> Unit,
    onOpenCloudFile: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val q = query.trim()

    val syncSmallMatches = remember(unifiedItems, cloudFiles, q, filter) {
        if (unifiedItems.size <= 150 && cloudFiles.size <= 150) {
            filterGallerySearchResults(unifiedItems, cloudFiles, q, filter)
        } else {
            null
        }
    }
    var asyncLargeMatches by remember {
        mutableStateOf<Pair<List<UnifiedGalleryItem>, List<CloudFileEntity>>>(
            emptyList<UnifiedGalleryItem>() to emptyList<CloudFileEntity>()
        )
    }
    LaunchedEffect(unifiedItems, cloudFiles, q, filter) {
        if (unifiedItems.size <= 150 && cloudFiles.size <= 150) return@LaunchedEffect
        if (q.isNotEmpty()) {
            delay(90L)
        }
        asyncLargeMatches = withContext(Dispatchers.Default) {
            filterGallerySearchResults(unifiedItems, cloudFiles, q, filter)
        }
    }
    val (matchingUnifiedItems, extraMatchingCloudDocs) = syncSmallMatches ?: asyncLargeMatches

    Column(modifier = modifier) {
        NeuTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = "Search Camera, Screenshots, WhatsApp, or cloud files",
            leadingIcon = {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = "Search",
                    tint = colors.mutedText,
                    modifier = Modifier.size(20.dp)
                )
            },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable { onQueryChange("") }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Clear search",
                            tint = colors.mutedText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else null,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .testTag("gallery_search_input")
        )

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            GallerySearchFilter.entries.forEach { entry ->
                NeuChip(
                    label = entry.label,
                    selected = entry == filter,
                    onClick = { onFilterChange(entry) }
                )
            }
            deviceAlbums.take(6).forEach { album ->
                NeuChip(
                    label = album.bucketName,
                    selected = false,
                    leadingIcon = Icons.Outlined.Folder,
                    onClick = { onOpenDeviceAlbum(album.bucketName) }
                )
            }
        }

        if (permissionState == GalleryPermissionState.DENIED &&
            matchingUnifiedItems.isEmpty() &&
            extraMatchingCloudDocs.isEmpty()
        ) {
            GalleryPermissionRequiredView(
                onRequestPermission = onRequestPermission,
                onOpenSettings = { GalleryPermissionHelper.openAppSettings(context) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(bottom = bottomPadding)
            )
        } else if (matchingUnifiedItems.isEmpty() && extraMatchingCloudDocs.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 24.dp)
            ) {
                Text(
                    text = if (q.isBlank()) "No media matches the selected filter." else "No results found for \"$q\".",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.mutedText,
                    textAlign = TextAlign.Center
                )
            }
        } else {
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val columnCount = remember(maxWidth) { computeGalleryColumnCount(maxWidth) }
                val density = LocalDensity.current
                val maxWidthPx = with(density) { maxWidth.toPx() }
                val tilePx = remember(maxWidthPx) {
                    GalleryPinchZoomLogic.computeSharedThumbnailBucketPx(maxWidthPx)
                }
                val searchClickHandler by rememberUpdatedState(onOpenUnifiedItem)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    contentPadding = PaddingValues(start = 0.dp, end = 0.dp, top = 4.dp, bottom = bottomPadding),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (matchingUnifiedItems.isNotEmpty()) {
                        items(
                            items = matchingUnifiedItems,
                            key = { "search_unified_${it.stableKey}" }
                        ) { item ->
                            val overlay = UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(
                                item = item,
                                activeOverlays = backupOverlays
                            )
                            UnifiedGallerySquareTileContent(
                                item = item,
                                tilePx = tilePx,
                                isSelected = false,
                                selectionMode = false,
                                backupOverlay = overlay,
                                uploadProgressFlow = uploadProgressFlow,
                                onRequestCloudThumb = onRequestCloudThumb,
                                onItemClick = searchClickHandler,
                                onItemLongClick = searchClickHandler
                            )
                        }
                    }

                    if (extraMatchingCloudDocs.isNotEmpty()) {
                        item(span = { GridItemSpan(columnCount) }) {
                            Text(
                                text = "Other TeleVault Cloud Files (${extraMatchingCloudDocs.size})",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.text,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                            )
                        }
                        items(
                            items = extraMatchingCloudDocs,
                            key = { "search_cloud_${it.internalId}" },
                            span = { GridItemSpan(columnCount) }
                        ) { file ->
                            NeuCard(
                                cornerRadius = TeleVaultTheme.Radii.Card,
                                onClick = { onOpenCloudFile(file.internalId) },
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    NeuIconWell(size = 42.dp) {
                                        Icon(
                                            imageVector = if (file.isVideo) Icons.Outlined.Videocam else Icons.Outlined.Image,
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = file.originalFilename,
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = colors.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = HashUtils.formatBytes(file.fileSize),
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = colors.mutedText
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

@Composable
private fun GalleryPermissionRequiredView(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.padding(horizontal = 24.dp)
    ) {
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            contentPadding = PaddingValues(24.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuIconWell(size = 64.dp) {
                    Icon(
                        imageVector = Icons.Outlined.PhotoLibrary,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Text(
                    text = "Access Device Photos & Videos",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = colors.text,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "Allow photo and video access so TeleVault can display your Camera, Screenshots, Downloads, and WhatsApp media.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.mutedText,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(4.dp))
                NeuPillButton(
                    onClick = onRequestPermission,
                    isAccent = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gallery_request_permission_button")
                ) {
                    Text(
                        text = "Allow Gallery Access",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
                NeuPillButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gallery_open_settings_button")
                ) {
                    Text(
                        text = "Open App Settings",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryBottomNavigationBar(
    activeSubTab: GallerySubTab,
    onSelectSubTab: (GallerySubTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val navShape = RoundedCornerShape(TeleVaultTheme.Radii.NavBar)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(68.dp)
                .neuRaised(shape = navShape, fillColor = colors.surface)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                GalleryNavPillItem(
                    label = GallerySubTab.PHOTOS.label,
                    icon = Icons.Outlined.PhotoLibrary,
                    selected = activeSubTab == GallerySubTab.PHOTOS,
                    onClick = { onSelectSubTab(GallerySubTab.PHOTOS) },
                    testTag = "gallery_nav_photos",
                    modifier = Modifier.weight(1f)
                )
                GalleryNavPillItem(
                    label = GallerySubTab.ALBUMS.label,
                    icon = Icons.Outlined.PhotoAlbum,
                    selected = activeSubTab == GallerySubTab.ALBUMS,
                    onClick = { onSelectSubTab(GallerySubTab.ALBUMS) },
                    testTag = "gallery_nav_albums",
                    modifier = Modifier.weight(1f)
                )
            }
        }

        val searchSelected = activeSubTab == GallerySubTab.SEARCH
        NeuCircleButton(
            onClick = { onSelectSubTab(GallerySubTab.SEARCH) },
            contentDescription = "Search",
            size = 62.dp,
            isAccent = searchSelected,
            isSelected = searchSelected,
            modifier = Modifier.testTag("gallery_nav_search")
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = if (searchSelected) colors.onAccent else colors.text,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
private fun GalleryNavPillItem(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val itemShape = RoundedCornerShape(TeleVaultTheme.Radii.Card)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxHeight()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .pressScale(pressedScale = 0.96f)
            .then(
                if (selected) {
                    Modifier.neuPressed(
                        shape = itemShape,
                        fillColor = colors.surface
                    )
                } else {
                    Modifier
                }
            )
            .clip(itemShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) colors.accent else colors.mutedText,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = if (selected) colors.accent else colors.text,
            maxLines = 1
        )
    }
}

private fun filterGallerySearchResults(
    unifiedItems: List<UnifiedGalleryItem>,
    cloudFiles: List<CloudFileEntity>,
    query: String,
    filter: GallerySearchFilter
): Pair<List<UnifiedGalleryItem>, List<CloudFileEntity>> {
    val q = query.trim()
    val matchingUnified = unifiedItems.filter { item ->
        val typeOk = when (filter) {
            GallerySearchFilter.ALL -> true
            GallerySearchFilter.PHOTOS -> !item.isVideo
            GallerySearchFilter.VIDEOS -> item.isVideo
        }
        if (!typeOk) return@filter false
        if (q.isEmpty()) true
        else {
            item.displayName.contains(q, ignoreCase = true) ||
                item.bucketName.contains(q, ignoreCase = true) ||
                (item.deviceItem?.relativePath?.contains(q, ignoreCase = true) == true) ||
                (item.cloudFile?.aiLabels?.contains(q, ignoreCase = true) == true) ||
                (item.cloudFile?.exifSummary?.contains(q, ignoreCase = true) == true)
        }
    }
    if (q.isEmpty()) return matchingUnified to emptyList()

    val matchedCloudIds = matchingUnified.mapNotNull { it.cloudFile?.internalId }.toSet()
    val extraDocs = ArrayList<CloudFileEntity>(20)
    for (f in cloudFiles) {
        val typeOk = when (filter) {
            GallerySearchFilter.ALL -> !f.isImage && !f.isVideo
            GallerySearchFilter.PHOTOS -> f.isImage && f.internalId !in matchedCloudIds
            GallerySearchFilter.VIDEOS -> f.isVideo && f.internalId !in matchedCloudIds
        }
        if (typeOk && (
                f.originalFilename.contains(q, ignoreCase = true) ||
                    (f.aiLabels?.contains(q, ignoreCase = true) == true) ||
                    (f.exifSummary?.contains(q, ignoreCase = true) == true)
                )
        ) {
            extraDocs.add(f)
            if (extraDocs.size >= 20) break
        }
    }
    return matchingUnified to extraDocs
}

/**
 * Computes bounded directional lookahead indices for viewport thumbnail preloading:
 * visible items first, then a small buffer in the active scroll direction (below when scrolling
 * down, above when scrolling up), followed by a smaller trailing buffer in the opposite direction.
 */
internal fun computeDirectionalLookaheadIndices(
    totalSize: Int,
    firstVisibleIndex: Int,
    visibleCount: Int,
    columnCount: Int,
    scrollingUp: Boolean
): List<Int> {
    if (totalSize <= 0) return emptyList()
    val cols = columnCount.coerceAtLeast(1)
    val visCount = visibleCount.coerceAtLeast(cols)
    val safeFirst = firstVisibleIndex.coerceIn(0, totalSize - 1)
    val safeLast = (safeFirst + visCount - 1).coerceIn(safeFirst, totalSize - 1)

    val aheadCount = cols * 4
    val behindCount = cols * 2
    val result = ArrayList<Int>(visCount + aheadCount + behindCount)

    // Visible items always come first.
    if (scrollingUp) {
        for (i in safeLast downTo safeFirst) result.add(i)
    } else {
        for (i in safeFirst..safeLast) result.add(i)
    }

    // Active-direction lookahead buffer.
    if (scrollingUp) {
        val start = (safeFirst - aheadCount).coerceAtLeast(0)
        for (i in (safeFirst - 1) downTo start) result.add(i)
        val end = (safeLast + behindCount).coerceAtMost(totalSize - 1)
        for (i in (safeLast + 1)..end) result.add(i)
    } else {
        val end = (safeLast + aheadCount).coerceAtMost(totalSize - 1)
        for (i in (safeLast + 1)..end) result.add(i)
        val start = (safeFirst - behindCount).coerceAtLeast(0)
        for (i in (safeFirst - 1) downTo start) result.add(i)
    }
    return result
}

