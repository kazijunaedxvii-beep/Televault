package com.example.viewer

import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.request.Disposable
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.PhotoAlbumEntity
import com.example.gallery.UriRecoveryResult
import com.example.gallery.ViewerImageCacheHelper
import com.example.gallery.ViewerPaginationHelper
import com.example.share.ShareSheetHelper
import com.example.storage.DeleteMediaScope
import com.example.storage.DownloadToGalleryOutcome
import com.example.storage.EditedSaveMode
import com.example.storage.MediaTransferKind
import com.example.storage.MediaTransferState
import com.example.storage.MediaTransferStatus
import com.example.storage.PreparedSharePayload
import com.example.storage.SavedEditResult
import com.example.storage.TrashRestoreSnapshot
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private sealed interface CloudImageResolveState {
    data object Loading : CloudImageResolveState
    data class Ready(val source: Any) : CloudImageResolveState
    data class Error(val message: String) : CloudImageResolveState
}

private sealed interface LocalUriResolveState {
    data object Checking : LocalUriResolveState
    data class Ready(val uriString: String) : LocalUriResolveState
    data class Unavailable(val reason: String) : LocalUriResolveState
}

private fun checkBasicLocalUriReadable(context: android.content.Context, localUri: String?): String? {
    val raw = localUri?.trim()?.takeIf { it.isNotBlank() } ?: return null
    return if (ViewerImageCacheHelper.isLocalUriReadableQuick(context, raw)) raw else null
}

private fun buildStablePhotoCacheKey(
    item: MediaItemEntity,
    resolvedUri: String? = item.localUri,
    cloudUniqueId: String? = null
): String {
    val uniquePart = cloudUniqueId?.takeIf { it.isNotBlank() }
        ?: item.cloudInternalId?.takeIf { it.isNotBlank() }
        ?: item.deviceUniqueKey?.takeIf { it.isNotBlank() }
        ?: item.telegramFileId?.let { "fid_$it" }
        ?: item.id
    val volPart = item.volumeName?.takeIf { it.isNotBlank() } ?: "default"
    val uriSig = resolvedUri?.trim()?.takeIf { it.isNotBlank() }?.hashCode() ?: 0
    val modSig = if (item.dateModifiedSec > 0L) item.dateModifiedSec else item.dateTaken
    val contentSig = item.hash.takeIf { it.isNotBlank() }?.take(10) ?: "${item.size}_$modSig"
    return "tv_photo_${uniquePart}_${volPart}_${uriSig}_$contentSig"
}

@OptIn(ExperimentalCoilApi::class)
@Composable
fun TeleVaultPhotoViewer(
    photos: List<MediaItemEntity>,
    initialMediaId: String,
    transferStates: Map<String, MediaTransferState>,
    albums: List<PhotoAlbumEntity>,
    hasVaultPin: Boolean,
    vaultBiometricEnabled: Boolean,
    thumbnailFilesById: Map<String, File> = emptyMap(),
    cloudUniqueIdsById: Map<String, String> = emptyMap(),
    onResolveCloudUniqueId: ((String) -> String?)? = null,
    onGetCachedCloudThumbFile: ((String) -> File?)? = null,
    onResolveCloudThumbFile: ((String) -> File?)? = null,
    onResolveCloudThumbMemoryKeys: ((MediaItemEntity) -> List<String>)? = null,
    onBack: () -> Unit,
    onActivePhotoChanged: (MediaItemEntity) -> Unit = {},
    onVerifyOrRecoverLocalUri: (suspend (MediaItemEntity, Boolean) -> UriRecoveryResult)? = null,
    onResolveCloudImageSource: suspend (MediaItemEntity) -> Any? = { null },
    onResolveCloudImageSourceResult: (suspend (MediaItemEntity) -> Result<Any>)? = null,
    onInvalidateCloudImageCache: (suspend (MediaItemEntity) -> Unit)? = null,
    onToggleFavorite: (MediaItemEntity) -> Unit,
    onBackup: (MediaItemEntity) -> Unit,
    onDownloadToGallery: suspend (MediaItemEntity) -> DownloadToGalleryOutcome,
    onCancelDownload: (MediaItemEntity) -> Unit,
    onPrepareShare: suspend (MediaItemEntity, (Int) -> Unit) -> Result<PreparedSharePayload>,
    onCancelShare: (MediaItemEntity) -> Unit,
    onCleanupShareTemp: (File?) -> Unit,
    onSaveRotated: suspend (MediaItemEntity, Int, EditedSaveMode) -> Result<SavedEditResult>,
    onSaveCropped: suspend (MediaItemEntity, Bitmap, EditedSaveMode) -> Result<SavedEditResult>,
    onUndoEdit: suspend (SavedEditResult, String) -> Result<Unit>,
    onMoveToTrash: suspend (MediaItemEntity, DeleteMediaScope) -> Result<TrashRestoreSnapshot>,
    onRestoreTrash: suspend (TrashRestoreSnapshot) -> Result<Unit>,
    onRequestDeviceDelete: (Uri, () -> Unit) -> Unit,
    onRename: (MediaItemEntity, String) -> Unit,
    onAssignAlbum: (MediaItemEntity, String) -> Unit,
    onCreateAlbumAndAssign: (String, MediaItemEntity) -> Unit,
    onHideInVault: (MediaItemEntity) -> Unit,
    onVerifyVaultPin: (String) -> Boolean,
    onRefreshGallery: () -> Unit,
    onNotifyUser: (String) -> Unit
) {
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val initialDisplayMetrics = remember(context) { context.resources.displayMetrics }
    var viewerContainerW by remember { mutableIntStateOf(initialDisplayMetrics.widthPixels) }
    var viewerContainerH by remember { mutableIntStateOf(initialDisplayMetrics.heightPixels) }

    val resolveCloudUniqueId: (String) -> String? = remember(onResolveCloudUniqueId, cloudUniqueIdsById) {
        { cloudId -> onResolveCloudUniqueId?.invoke(cloudId) ?: cloudUniqueIdsById[cloudId] }
    }
    val getCachedCloudThumb: (String) -> File? = remember(onGetCachedCloudThumbFile, thumbnailFilesById) {
        { cloudId -> onGetCachedCloudThumbFile?.invoke(cloudId) ?: thumbnailFilesById[cloudId] }
    }

    val pagerPhotos = remember(photos) {
        val t0 = SystemClock.elapsedRealtime()
        var hasVideo = false
        for (item in photos) {
            if (item.isVideo) {
                hasVideo = true
                break
            }
        }
        val filtered = if (hasVideo) photos.filter { !it.isVideo } else photos
        val res = ViewerPaginationHelper.deduplicateById(filtered) { it.id }
        Log.i(
            "TV_VIEWER_PERF",
            "viewerDedup in=${photos.size} out=${res.size} copy=${res !== photos} ms=${SystemClock.elapsedRealtime() - t0}"
        )
        res
    }
    val latestPagerPhotos by rememberUpdatedState(pagerPhotos)
    var syncedPagerPhotos by remember { mutableStateOf(pagerPhotos) }
    val initialIndex = remember(initialMediaId, pagerPhotos.size) {
        pagerPhotos.indexOfFirst { it.id == initialMediaId }.coerceAtLeast(0)
    }
    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { pagerPhotos.size.coerceAtLeast(1) }
    )
    var trackedMediaId by remember {
        mutableStateOf(initialMediaId.ifBlank { pagerPhotos.firstOrNull()?.id.orEmpty() })
    }
    var lastHandledExternalId by remember { mutableStateOf<String?>(null) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // 1. Explicit external jump / initial media alignment (O(1) fast-path when already aligned)
    LaunchedEffect(initialMediaId, pagerPhotos.size) {
        if (pagerPhotos.isEmpty() || initialMediaId.isBlank() || initialMediaId == lastHandledExternalId) return@LaunchedEffect
        val t0 = SystemClock.elapsedRealtime()
        val targetIdx = if (pagerPhotos.getOrNull(pagerState.currentPage)?.id == initialMediaId) {
            pagerState.currentPage
        } else {
            pagerPhotos.indexOfFirst { it.id == initialMediaId }
        }
        Log.i(
            "TV_VIEWER_PERF",
            "viewerInitAlign key=${initialMediaId.hashCode().toUInt().toString(16)} targetIdx=$targetIdx size=${pagerPhotos.size} cur=${pagerState.currentPage} isScroll=${pagerState.isScrollInProgress} ms=${SystemClock.elapsedRealtime() - t0}"
        )
        if (targetIdx >= 0) {
            lastHandledExternalId = initialMediaId
            trackedMediaId = initialMediaId
            if (pagerState.currentPage != targetIdx && !pagerState.isScrollInProgress) {
                isProgrammaticScroll = true
                try {
                    pagerState.scrollToPage(targetIdx)
                } finally {
                    isProgrammaticScroll = false
                }
            }
            syncedPagerPhotos = pagerPhotos
        }
    }

    // 2. Track currently visible page during user swipes (never triggers programmatic scroll or dataset-shift clobber)
    LaunchedEffect(pagerState.currentPage) {
        val currentList = latestPagerPhotos
        if (currentList.isEmpty() || isProgrammaticScroll || currentList !== syncedPagerPhotos) return@LaunchedEffect
        val current = currentList.getOrNull(pagerState.currentPage)
        if (current != null) {
            trackedMediaId = current.id
            Log.i(
                "TV_VIEWER_PERF",
                "viewerPage page=${pagerState.currentPage} settled=${pagerState.settledPage} size=${currentList.size} key=${current.id.hashCode().toUInt().toString(16)} hasLocal=${!current.localUri.isNullOrBlank()} hasCloud=${!current.cloudInternalId.isNullOrBlank()}"
            )
        }
    }

    // 3. React to dataset changes (deletion fallback or list shift) with O(1) fast-path
    LaunchedEffect(pagerPhotos) {
        if (pagerPhotos.isEmpty() || lastHandledExternalId == null) {
            syncedPagerPhotos = pagerPhotos
            return@LaunchedEffect
        }
        try {
            val t0 = SystemClock.elapsedRealtime()
            val currentAtPage = pagerPhotos.getOrNull(pagerState.currentPage)
            val targetIdx = if (currentAtPage?.id == trackedMediaId) {
                pagerState.currentPage
            } else {
                pagerPhotos.indexOfFirst { it.id == trackedMediaId }
            }
            Log.i(
                "TV_VIEWER_PERF",
                "viewerDatasetSync size=${pagerPhotos.size} targetIdx=$targetIdx cur=${pagerState.currentPage} settled=${pagerState.settledPage} ms=${SystemClock.elapsedRealtime() - t0}"
            )
            if (targetIdx >= 0) {
                if (pagerState.currentPage != targetIdx && !pagerState.isScrollInProgress && pagerState.currentPage == pagerState.settledPage) {
                    isProgrammaticScroll = true
                    try {
                        pagerState.scrollToPage(targetIdx)
                    } finally {
                        isProgrammaticScroll = false
                    }
                }
            } else {
            val fallbackIdx = if (pagerPhotos.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, pagerPhotos.lastIndex)
            val neighbor = pagerPhotos.getOrNull(fallbackIdx)
            if (neighbor != null) {
                trackedMediaId = neighbor.id
                if (pagerState.currentPage != fallbackIdx && !pagerState.isScrollInProgress && pagerState.currentPage == pagerState.settledPage) {
                    isProgrammaticScroll = true
                    try {
                        pagerState.scrollToPage(fallbackIdx)
                    } finally {
                        isProgrammaticScroll = false
                    }
                }
                onActivePhotoChanged(neighbor)
                }
            }
        } finally {
            syncedPagerPhotos = pagerPhotos
        }
    }

    var chromeVisible by remember { mutableStateOf(true) }
    var autoHideTick by remember { mutableIntStateOf(0) }
    var isZoomed by remember { mutableStateOf(false) }
    var heroDragFraction by remember { mutableFloatStateOf(0f) }

    // Sub-modes & Modals
    var isInlineRotating by remember { mutableStateOf(false) }
    var pendingRotationDeg by remember { mutableIntStateOf(0) }
    val animatedRotationDeg by animateIntAsState(
        targetValue = pendingRotationDeg,
        animationSpec = tween(TeleVaultTheme.FadeDurationMs),
        label = "inlinePhotoRotate"
    )
    var isCropMode by remember { mutableStateOf(false) }
    var isProcessingCrop by remember { mutableStateOf(false) }
    var pendingCropAction by remember { mutableStateOf<Triple<NormalizedCropRect, Int, Float>?>(null) }
    var saveEditDialogKind by remember { mutableStateOf<String?>(null) } // "rotate" or "crop"

    var isSlideshowActive by remember { mutableStateOf(false) }
    var isSlideshowPaused by remember { mutableStateOf(false) }

    var showInfoSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showAlbumSheet by remember { mutableStateOf(false) }
    var showVaultVerifyDialog by remember { mutableStateOf(false) }
    var shareTargetItem by remember { mutableStateOf<MediaItemEntity?>(null) }
    var shareProgressPct by remember { mutableIntStateOf(0) }
    var failedDownloadOutcome by remember { mutableStateOf<Pair<MediaItemEntity, DownloadToGalleryOutcome.Failure>?>(null) }

    val currentPageIndex = if (pagerPhotos.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, pagerPhotos.lastIndex)
    val activePhoto = pagerPhotos.getOrNull(currentPageIndex)
    val localResolveStates = remember { mutableStateMapOf<String, LocalUriResolveState>() }
    val cloudResolveStates = remember { mutableStateMapOf<String, CloudImageResolveState>() }
    val retryNonceById = remember { mutableStateMapOf<String, Int>() }
    val autoRecoverAttemptedUriById = remember { mutableStateMapOf<String, String>() }

    val activeCacheBaseById = remember { mutableMapOf<String, String>() }
    var hasSeenScroll by remember { mutableStateOf(false) }
    var thumbPreloadTick by remember { mutableIntStateOf(0) }
    val latestResolveCloudUniqueId by rememberUpdatedState(resolveCloudUniqueId)
    val latestOnActivePhotoChanged by rememberUpdatedState(onActivePhotoChanged)
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress) hasSeenScroll = true
    }

    DisposableEffect(initialMediaId) {
        onDispose {
            localResolveStates.clear()
            cloudResolveStates.clear()
            retryNonceById.clear()
            autoRecoverAttemptedUriById.clear()
            activeCacheBaseById.clear()
        }
    }

    // Synchronize active item callback and O(1) sliding-window memory eviction on page settle.
    // Keyed only on lastHandledExternalId so dataset updates never tear down or restart this collector.
    LaunchedEffect(lastHandledExternalId) {
        if (lastHandledExternalId == null) return@LaunchedEffect
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .collect { settledIdx ->
                val list = latestPagerPhotos
                if (isProgrammaticScroll || list.isEmpty() || list !== syncedPagerPhotos) return@collect
                isZoomed = false
                isInlineRotating = false
                pendingRotationDeg = 0
                val current = list.getOrNull(settledIdx)
                if (current != null) {
                    trackedMediaId = current.id
                    latestOnActivePhotoChanged(current)
                }
                val minKeep = (settledIdx - 2).coerceAtLeast(0)
                val maxKeep = (settledIdx + 2).coerceAtMost(list.lastIndex)
                val keepIds = HashSet<String>((maxKeep - minKeep + 1) * 2)
                for (i in minKeep..maxKeep) {
                    keepIds.add(list[i].id)
                }
                val dm = context.resources.displayMetrics
                val targetPx = ViewerImageCacheHelper.computeViewerTargetPx(dm.widthPixels, dm.heightPixels)
                val staleIds = HashSet<String>()
                for (k in localResolveStates.keys) if (k !in keepIds) staleIds.add(k)
                for (k in cloudResolveStates.keys) if (k !in keepIds) staleIds.add(k)
                for (k in retryNonceById.keys) if (k !in keepIds) staleIds.add(k)
                for (k in autoRecoverAttemptedUriById.keys) if (k !in keepIds) staleIds.add(k)
                for (k in activeCacheBaseById.keys) if (k !in keepIds) staleIds.add(k)
                for (staleId in staleIds) {
                    localResolveStates.remove(staleId)
                    cloudResolveStates.remove(staleId)
                    autoRecoverAttemptedUriById.remove(staleId)
                    retryNonceById.remove(staleId)
                    // O(1) eviction using tracked base cache key; preserves tiny thumbs in Coil LRU
                    // so fast swipe-back never flashes black.
                    val staleBase = activeCacheBaseById.remove(staleId)
                    if (!staleBase.isNullOrBlank()) {
                        ViewerImageCacheHelper.evictViewerKeysForBaseKey(
                            context = context,
                            baseCacheKey = staleBase,
                            targetPx = targetPx,
                            evictThumb = false
                        )
                    }
                }
            }
    }

    // Reset zoom immediately on page change so HorizontalPager never stays locked.
    LaunchedEffect(pagerState.currentPage) {
        isZoomed = false
        heroDragFraction = 0f
    }

    // Cache network tier per session and refresh at most every 15s off the main thread so swiping
    // never invokes ConnectivityManager IPC on the UI thread.
    var networkTier by remember(context) { mutableStateOf(NetworkQualityTier.FAST) }
    var lastNetworkTierCheckMs by remember { mutableStateOf(0L) }
    LaunchedEffect(pagerState.settledPage, context) {
        val now = SystemClock.elapsedRealtime()
        if (lastNetworkTierCheckMs != 0L && (now - lastNetworkTierCheckMs) < 15_000L) return@LaunchedEffect
        lastNetworkTierCheckMs = now
        val t0 = SystemClock.elapsedRealtime()
        val detected = withContext(Dispatchers.IO) {
            NetworkAdaptiveImagePolicy.detectNetworkTier(context)
        }
        networkTier = detected
        Log.i("TV_VIEWER_PERF", "networkTier=$detected settled=${pagerState.settledPage} ms=${SystemClock.elapsedRealtime() - t0}")
    }

    // Keep adjacent preload requests alive until pages leave the preload window:
    // - Tiny 384px thumbnails preload at radius 3 on currentPage (fast, negligible RAM, kills black frames).
    // - Full-resolution images preload only after settledPage stabilizes (+120ms) across adaptive radius 1–2
    //   so rapid flings never trigger wasted decodes or starve the settled page.
    val activePreloadHandles = remember { mutableMapOf<String, Disposable>() }
    val activeThumbPreloadHandles = remember { mutableMapOf<String, Disposable>() }
    DisposableEffect(Unit) {
        onDispose {
            activePreloadHandles.values.forEach { it.dispose() }
            activePreloadHandles.clear()
            activeThumbPreloadHandles.values.forEach { it.dispose() }
            activeThumbPreloadHandles.clear()
        }
    }
    LaunchedEffect(
        pagerState.currentPage,
        pagerPhotos.size,
        lastHandledExternalId
    ) {
        if (lastHandledExternalId == null || pagerPhotos.isEmpty()) return@LaunchedEffect
        val currentIdx = pagerState.currentPage
        val thumbDesiredIndices = ViewerPaginationHelper.computeThumbPreloadIndices(
            currentPage = currentIdx,
            totalCount = pagerPhotos.size,
            radius = 3
        )
        val thumbDesiredIds = HashSet<String>(thumbDesiredIndices.size)
        for (i in thumbDesiredIndices) thumbDesiredIds.add(pagerPhotos[i].id)

        val thumbIter = activeThumbPreloadHandles.entries.iterator()
        while (thumbIter.hasNext()) {
            val entry = thumbIter.next()
            if (entry.key !in thumbDesiredIds) {
                entry.value.dispose()
                thumbIter.remove()
            }
        }

        for (idx in thumbDesiredIndices) {
            currentCoroutineContext().ensureActive()
            val adj = pagerPhotos.getOrNull(idx) ?: continue
            val stableThumbKey = "tv_thumb_${adj.id}"
            if (activeThumbPreloadHandles.containsKey(adj.id)) continue
            if (ViewerImageCacheHelper.getCachedBitmapInMemory(context, stableThumbKey) != null) continue
            val cloudThumb = adj.cloudInternalId?.let { cloudId ->
                getCachedCloudThumb(cloudId) ?: withContext(Dispatchers.IO) {
                    onResolveCloudThumbFile?.invoke(cloudId)
                }
            }
            val thumbFile = cloudThumb ?: withContext(Dispatchers.IO) {
                ViewerImageCacheHelper.resolveCachedThumbnailFileForItem(
                    context = context,
                    deviceUniqueKey = adj.deviceUniqueKey,
                    sizeBytes = adj.size,
                    dateTakenMs = adj.dateTaken,
                    cloudThumbFile = null,
                    dateModifiedSec = adj.dateModifiedSec,
                    volumeName = adj.volumeName
                )
            }
            if (thumbFile != null) {
                ViewerImageCacheHelper.preloadThumbForViewerWithKey(
                    context = context,
                    thumbFile = thumbFile,
                    thumbCacheKey = stableThumbKey,
                    onComplete = { thumbPreloadTick++ }
                )?.let {
                    activeThumbPreloadHandles[adj.id] = it
                }
            }
        }
    }
    LaunchedEffect(
        pagerState.settledPage,
        pagerState.isScrollInProgress,
        pagerPhotos.size,
        lastHandledExternalId,
        networkTier,
        viewerContainerW,
        viewerContainerH
    ) {
        if (lastHandledExternalId == null || pagerPhotos.isEmpty() || pagerState.isScrollInProgress) {
            return@LaunchedEffect
        }
        if (hasSeenScroll) {
            delay(120L)
            if (pagerState.isScrollInProgress) return@LaunchedEffect
        }
        val preloadStartMs = SystemClock.elapsedRealtime()
        var preloadFullStarted = 0
        var preloadSkippedNull = 0
        val baseTargetPx = ViewerImageCacheHelper.computeViewerTargetPx(viewerContainerW, viewerContainerH)
        val currentIdx = pagerState.settledPage
        val preloadRadius = ViewerPaginationHelper.computeAdaptivePreloadRadius(context, baseTargetPx)
        val desiredIndices = ViewerPaginationHelper.computePreloadIndices(
            currentPage = currentIdx,
            totalCount = pagerPhotos.size,
            radius = preloadRadius
        )
        val desiredIds = HashSet<String>(desiredIndices.size)
        for (i in desiredIndices) desiredIds.add(pagerPhotos[i].id)

        val fullIter = activePreloadHandles.entries.iterator()
        while (fullIter.hasNext()) {
            val entry = fullIter.next()
            if (entry.key !in desiredIds) {
                entry.value.dispose()
                fullIter.remove()
            }
        }

        // Warm full-resolution images across adaptive radius 1–2 only after settling.
        for (idx in desiredIndices) {
            currentCoroutineContext().ensureActive()
            val adj = pagerPhotos.getOrNull(idx) ?: continue
            if (activePreloadHandles.containsKey(adj.id)) continue
            val verifiedLocal = if (onVerifyOrRecoverLocalUri != null && !adj.localUri.isNullOrBlank()) {
                when (val recovery = onVerifyOrRecoverLocalUri(adj, false)) {
                    is UriRecoveryResult.Valid -> recovery.uriString
                    is UriRecoveryResult.Recovered -> recovery.uriString
                    is UriRecoveryResult.Unavailable -> null
                }
            } else {
                withContext(Dispatchers.IO) {
                    checkBasicLocalUriReadable(context, adj.localUri)
                }
            }
            currentCoroutineContext().ensureActive()
            val baseKey = buildStablePhotoCacheKey(
                item = adj,
                resolvedUri = verifiedLocal ?: adj.localUri,
                cloudUniqueId = adj.cloudInternalId?.let { latestResolveCloudUniqueId(it) }
            )
            activeCacheBaseById[adj.id] = baseKey
            val adjUri = verifiedLocal?.let { runCatching { Uri.parse(it) }.getOrNull() }
            val prefetchPx = NetworkAdaptiveImagePolicy.resolveViewerTargetPx(
                baseMaxPx = baseTargetPx,
                tier = networkTier,
                isZoomedOrFullRequested = (adjUri != null)
            )
            val handle = if (adjUri != null) {
                ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                    context = context,
                    imageUri = adjUri,
                    baseCacheKey = baseKey,
                    targetPx = prefetchPx,
                    disableDiskCache = true
                )
            } else {
                val cloudSource = (cloudResolveStates[adj.id] as? CloudImageResolveState.Ready)?.source
                when (cloudSource) {
                    is File -> ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                        context = context,
                        imageFile = cloudSource,
                        baseCacheKey = baseKey,
                        targetPx = prefetchPx,
                        disableDiskCache = true
                    )
                    is ByteArray -> ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                        context = context,
                        imageBytes = cloudSource,
                        baseCacheKey = baseKey,
                        targetPx = prefetchPx,
                        disableDiskCache = true
                    )
                    is Uri -> ViewerImageCacheHelper.preloadLocalOrBytePhoto(
                        context = context,
                        imageUri = cloudSource,
                        baseCacheKey = baseKey,
                        targetPx = prefetchPx,
                        disableDiskCache = true
                    )
                    else -> null
                }
            }
            if (handle != null) {
                activePreloadHandles[adj.id] = handle
                preloadFullStarted++
            } else {
                preloadSkippedNull++
            }
        }
        Log.i(
            "TV_VIEWER_PERF",
            "preload settled=$currentIdx radius=$preloadRadius full=$preloadFullStarted skippedNull=$preloadSkippedNull ms=${SystemClock.elapsedRealtime() - preloadStartMs}"
        )
    }

    // Chrome auto-hide after 3s of inactivity
    val modalBlockingHide = showInfoSheet || showDeleteDialog || showRenameDialog || showAlbumSheet ||
        showVaultVerifyDialog || shareTargetItem != null || saveEditDialogKind != null || isInlineRotating || isCropMode
    LaunchedEffect(chromeVisible, autoHideTick, modalBlockingHide, isZoomed, isSlideshowActive) {
        if (chromeVisible && !modalBlockingHide && !isZoomed && !isSlideshowActive) {
            delay(TeleVaultTheme.ChromeAutoHideDelayMs)
            chromeVisible = false
        }
    }

    // Slideshow timer + KeepScreenOn
    DisposableEffect(isSlideshowActive, isSlideshowPaused) {
        val activity = context as? Activity
        if (isSlideshowActive && !isSlideshowPaused) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    LaunchedEffect(isSlideshowActive, isSlideshowPaused, pagerState.currentPage, pagerPhotos.size) {
        if (isSlideshowActive && !isSlideshowPaused && pagerPhotos.size > 1) {
            delay(3_000L)
            val nextPage = (pagerState.currentPage + 1) % pagerPhotos.size
            pagerState.animateScrollToPage(nextPage, animationSpec = tween(420))
        }
    }

    BackHandler {
        when {
            isCropMode -> isCropMode = false
            isInlineRotating -> {
                isInlineRotating = false
                pendingRotationDeg = 0
            }
            isSlideshowActive -> isSlideshowActive = false
            else -> onBack()
        }
    }

    fun launchShareSheet(item: MediaItemEntity, externalViewOnly: Boolean = false) {
        scope.launch {
            val isLocalReady = !item.localUri.isNullOrBlank()
            if (!isLocalReady) {
                shareTargetItem = item
                shareProgressPct = 5
            }
            val result = onPrepareShare(item) { pct -> shareProgressPct = pct }
            shareTargetItem = null
            result.onSuccess { payload ->
                val chooser = if (externalViewOnly) {
                    ShareSheetHelper.buildViewChooserIntent(
                        uri = payload.contentUri,
                        mimeType = payload.mimeType,
                        title = "Open ${item.displayName} with",
                        contentResolver = context.contentResolver
                    )
                } else {
                    ShareSheetHelper.buildSendChooserIntent(
                        uris = listOf(payload.contentUri),
                        mimeType = payload.mimeType,
                        title = "Share ${item.displayName}",
                        contentResolver = context.contentResolver
                    )
                }
                runCatching { context.startActivity(chooser) }
                    .onFailure { onNotifyUser("No app available to open this photo") }
                onCleanupShareTemp(payload.tempCacheFile)
            }.onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    onNotifyUser(err.localizedMessage ?: "Failed to prepare photo")
                }
            }
        }
    }

    fun startDownloadToGallery(item: MediaItemEntity) {
        scope.launch {
            when (val outcome = onDownloadToGallery(item)) {
                is DownloadToGalleryOutcome.AlreadyOnDevice -> {
                    onNotifyUser("Already on this device")
                }
                is DownloadToGalleryOutcome.SavedToGallery -> {
                    val res = snackbarHostState.showSnackbar(
                        message = "Saved to Gallery",
                        actionLabel = "Open",
                        duration = SnackbarDuration.Long
                    )
                    if (res == SnackbarResult.ActionPerformed) {
                        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(outcome.uri, item.mimeType.ifBlank { "image/*" })
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { context.startActivity(viewIntent) }
                            .onFailure { onNotifyUser("No gallery viewer found") }
                    }
                }
                is DownloadToGalleryOutcome.Failure -> {
                    failedDownloadOutcome = item to outcome
                }
            }
        }
    }

    fun executeWallpaperSet(item: MediaItemEntity) {
        scope.launch {
            val payload = onPrepareShare(item) {}.getOrNull()
            if (payload == null) {
                onNotifyUser("Download photo first to set wallpaper")
                return@launch
            }
            val wm = WallpaperManager.getInstance(context)
            val intentLaunched = runCatching {
                val cropIntent = wm.getCropAndSetWallpaperIntent(payload.contentUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(cropIntent)
                true
            }.getOrDefault(false)

            if (!intentLaunched) {
                val appliedDirect = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(payload.contentUri)?.use { stream ->
                            val bmp = BitmapFactory.decodeStream(stream)
                            if (bmp != null) {
                                wm.setBitmap(bmp)
                                bmp.recycle()
                                true
                            } else false
                        } ?: false
                    }.getOrDefault(false)
                }
                onNotifyUser(if (appliedDirect) "Wallpaper updated" else "Unable to set wallpaper")
            }
            onCleanupShareTemp(payload.tempCacheFile)
        }
    }

    fun commitRotateOrCrop(item: MediaItemEntity, mode: EditedSaveMode, kind: String) {
        scope.launch {
            val res = if (kind == "rotate") {
                onSaveRotated(item, pendingRotationDeg, mode)
            } else {
                isProcessingCrop = true
                val (rect, steps, straight) = pendingCropAction ?: Triple(NormalizedCropRect(), 0, 0f)
                val bmp = PhotoViewerMetadataExtractor.cropAndTransformBitmap(
                    context = context,
                    localUriStr = item.localUri,
                    cropRect = rect,
                    rotation90Steps = steps,
                    straightenDegrees = straight
                )
                if (bmp == null) {
                    isProcessingCrop = false
                    Result.failure(IllegalStateException("Unable to crop image"))
                } else {
                    onSaveCropped(item, bmp, mode).also {
                        bmp.recycle()
                        isProcessingCrop = false
                    }
                }
            }

            isInlineRotating = false
            pendingRotationDeg = 0
            isCropMode = false
            pendingCropAction = null

            res.onSuccess { saved ->
                onRefreshGallery()
                val action = snackbarHostState.showSnackbar(
                    message = "Saved",
                    actionLabel = if (saved.undoBackupFile != null) "Undo" else null,
                    duration = SnackbarDuration.Long
                )
                if (action == SnackbarResult.ActionPerformed) {
                    onUndoEdit(saved, item.id)
                        .onSuccess { onRefreshGallery() }
                        .onFailure { onNotifyUser(it.localizedMessage ?: "Undo failed") }
                }
            }.onFailure { err ->
                onNotifyUser(err.localizedMessage ?: "Save failed")
            }
        }
    }

    val canvasAlpha = (1f - (heroDragFraction * 0.65f)).coerceIn(0.35f, 1f)
    val viewerBackdrop = palette.viewerBlack

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(viewerBackdrop.copy(alpha = canvasAlpha))
            .onSizeChanged { sz ->
                if (sz.width > 0 && sz.height > 0) {
                    viewerContainerW = sz.width
                    viewerContainerH = sz.height
                }
            }
    ) {
        if (pagerPhotos.isEmpty()) {
            Text(
                text = "No photos available",
                color = palette.text,
                modifier = Modifier.align(Alignment.Center)
            )
        } else {
            val singlePageFling = PagerDefaults.flingBehavior(
                state = pagerState,
                pagerSnapDistance = PagerSnapDistance.atMost(1),
                snapPositionalThreshold = 0.25f,
                snapAnimationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMedium
                )
            )
            HorizontalPager(
                state = pagerState,
                key = { idx -> pagerPhotos.getOrNull(idx)?.id?.ifBlank { "photo_$idx" } ?: "photo_$idx" },
                pageSpacing = 12.dp,
                beyondViewportPageCount = 1,
                flingBehavior = singlePageFling,
                userScrollEnabled = !isInlineRotating && !isCropMode,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("photo_viewer_pager")
            ) { pageIndex ->
                val pageItem = pagerPhotos.getOrNull(pageIndex) ?: return@HorizontalPager
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                val retryNonce = retryNonceById[pageItem.id] ?: 0
                val localState = localResolveStates[pageItem.id]
                val cloudState = cloudResolveStates[pageItem.id]

                val isSettledPage = (pageIndex == pagerState.settledPage && !pagerState.isScrollInProgress)
                LaunchedEffect(pageItem.id, pageItem.localUri, retryNonce, isSettledPage) {
                    val key = pageItem.id.hashCode().toUInt().toString(16)
                    val effectStartMs = SystemClock.elapsedRealtime()
                    val forceRetry = retryNonce > 0
                    val hasLocalCandidate = !pageItem.localUri.isNullOrBlank()
                    val hasCloudId = !pageItem.cloudInternalId.isNullOrBlank()
                    if (!isSettledPage && !forceRetry) {
                        return@LaunchedEffect
                    }
                    val alreadyLocalReady = hasLocalCandidate &&
                        (localResolveStates[pageItem.id] as? LocalUriResolveState.Ready)?.uriString == pageItem.localUri
                    val alreadyCloudReady = !hasLocalCandidate &&
                        cloudResolveStates[pageItem.id] is CloudImageResolveState.Ready
                    if (!forceRetry && hasSeenScroll && !alreadyLocalReady && !alreadyCloudReady) {
                        delay(120L)
                        if (pagerState.isScrollInProgress || pagerState.settledPage != pageIndex) {
                            return@LaunchedEffect
                        }
                    }
                    Log.i(
                        "TV_VIEWER_PERF",
                        "pageEffectStart page=$pageIndex key=$key hasLocal=$hasLocalCandidate hasCloud=$hasCloudId retry=$retryNonce prevLocal=${localResolveStates[pageItem.id]?.javaClass?.simpleName} prevCloud=${cloudResolveStates[pageItem.id]?.javaClass?.simpleName}"
                    )
                    val resolvedLocalUri: String? = if (hasLocalCandidate) {
                        val cachedLocal = localResolveStates[pageItem.id]
                        if (!forceRetry && cachedLocal is LocalUriResolveState.Ready &&
                            cachedLocal.uriString == pageItem.localUri
                        ) {
                            Log.i("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=CACHED_READY ms=${SystemClock.elapsedRealtime() - effectStartMs}")
                            cachedLocal.uriString
                        } else {
                            localResolveStates[pageItem.id] = LocalUriResolveState.Checking
                            val localT0 = SystemClock.elapsedRealtime()
                            try {
                                val recovery = if (onVerifyOrRecoverLocalUri != null) {
                                    onVerifyOrRecoverLocalUri(pageItem, forceRetry)
                                } else {
                                    val okUri = withContext(Dispatchers.IO) {
                                        checkBasicLocalUriReadable(context, pageItem.localUri)
                                    }
                                    if (okUri != null) {
                                        UriRecoveryResult.Valid(okUri)
                                    } else {
                                        UriRecoveryResult.Unavailable("Original image unavailable")
                                    }
                                }
                                when (recovery) {
                                    is UriRecoveryResult.Valid -> {
                                        localResolveStates[pageItem.id] = LocalUriResolveState.Ready(recovery.uriString)
                                        Log.i("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=VALID ms=${SystemClock.elapsedRealtime() - localT0}")
                                        recovery.uriString
                                    }
                                    is UriRecoveryResult.Recovered -> {
                                        localResolveStates[pageItem.id] = LocalUriResolveState.Ready(recovery.uriString)
                                        Log.i("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=RECOVERED ms=${SystemClock.elapsedRealtime() - localT0}")
                                        recovery.uriString
                                    }
                                    is UriRecoveryResult.Unavailable -> {
                                        localResolveStates[pageItem.id] = LocalUriResolveState.Unavailable(recovery.reason)
                                        Log.i("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=UNAVAILABLE ms=${SystemClock.elapsedRealtime() - localT0}")
                                        null
                                    }
                                }
                            } catch (ce: CancellationException) {
                                Log.w("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=CANCEL ms=${SystemClock.elapsedRealtime() - localT0}")
                                localResolveStates.remove(pageItem.id)
                                throw ce
                            } catch (t: Throwable) {
                                Log.w("TV_VIEWER_PERF", "localVerify page=$pageIndex key=$key outcome=ERROR err=${t.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - localT0}")
                                Log.w("TeleVaultPhotoViewer", "Local URI verification failed for ${pageItem.id}: ${t.message}")
                                localResolveStates[pageItem.id] = LocalUriResolveState.Unavailable("Original image unavailable")
                                null
                            }
                        }
                    } else {
                        localResolveStates[pageItem.id] = LocalUriResolveState.Unavailable("Original image unavailable")
                        null
                    }

                    if (resolvedLocalUri != null) {
                        Log.i("TV_VIEWER_PERF", "pageEffectExit page=$pageIndex key=$key reason=HAS_LOCAL")
                        return@LaunchedEffect
                    }
                    if (pageItem.cloudInternalId.isNullOrBlank()) {
                        Log.i("TV_VIEWER_PERF", "pageEffectExit page=$pageIndex key=$key reason=NO_CLOUD_ID")
                        return@LaunchedEffect
                    }

                    val existingCloud = cloudResolveStates[pageItem.id]
                    if (!forceRetry && (existingCloud is CloudImageResolveState.Ready || existingCloud is CloudImageResolveState.Loading)) {
                        Log.i("TV_VIEWER_PERF", "pageEffectExit page=$pageIndex key=$key reason=ALREADY_${existingCloud.javaClass.simpleName}")
                        return@LaunchedEffect
                    }
                    cloudResolveStates[pageItem.id] = CloudImageResolveState.Loading
                    val cloudT0 = SystemClock.elapsedRealtime()
                    Log.i("TV_VIEWER_PERF", "cloudReqStart page=$pageIndex key=$key retry=$retryNonce hasThumb=${pageItem.cloudInternalId?.let { getCachedCloudThumb(it) != null } == true}")
                    val resolveResult: Result<Any> = try {
                        if (onResolveCloudImageSourceResult != null) {
                            onResolveCloudImageSourceResult(pageItem)
                        } else {
                            val legacy = onResolveCloudImageSource(pageItem)
                            if (legacy != null) Result.success(legacy)
                            else Result.failure(IllegalStateException("Original image unavailable"))
                        }
                    } catch (ce: CancellationException) {
                        Log.w("TV_VIEWER_PERF", "cloudReqDone page=$pageIndex key=$key outcome=CANCEL ms=${SystemClock.elapsedRealtime() - cloudT0}")
                        cloudResolveStates.remove(pageItem.id)
                        throw ce
                    } catch (t: Throwable) {
                        Result.failure(t)
                    }

                    resolveResult.fold(
                        onSuccess = { fetched ->
                            val type = when (fetched) {
                                is File -> "File"
                                is ByteArray -> "Bytes"
                                is Uri -> "Uri"
                                else -> fetched.javaClass.simpleName
                            }
                            Log.i("TV_VIEWER_PERF", "cloudReqDone page=$pageIndex key=$key outcome=OK type=$type ms=${SystemClock.elapsedRealtime() - cloudT0}")
                            cloudResolveStates[pageItem.id] = CloudImageResolveState.Ready(fetched)
                        },
                        onFailure = { err ->
                            Log.e(
                                "TV_VIEWER_PERF",
                                "cloudReqDone page=$pageIndex key=$key outcome=FAIL err=${err.javaClass.simpleName} cause=${err.cause?.javaClass?.simpleName} ms=${SystemClock.elapsedRealtime() - cloudT0}"
                            )
                            Log.e(
                                "TeleVaultPhotoViewer",
                                "Failed resolving cloud photo ${pageItem.id} (${pageItem.displayName}): ${err.message}",
                                err
                            )
                            cloudResolveStates[pageItem.id] = CloudImageResolveState.Error(
                                err.localizedMessage?.takeIf {
                                    it.isNotBlank() &&
                                        !it.contains("FileNotFoundException", ignoreCase = true) &&
                                        !it.contains("Telegram", ignoreCase = true)
                                } ?: "Unavailable"
                            )
                        }
                    )
                }

                val verifiedLocalUri = (localState as? LocalUriResolveState.Ready)?.uriString
                val isCheckingLocal = !pageItem.localUri.isNullOrBlank() &&
                    (localState == null || localState is LocalUriResolveState.Checking)
                val resolvedSource: Any? = verifiedLocalUri
                    ?: if (!isCheckingLocal) (cloudState as? CloudImageResolveState.Ready)?.source else null
                val isResolvingCloud = !isCheckingLocal && verifiedLocalUri == null &&
                    !pageItem.cloudInternalId.isNullOrBlank() &&
                    (cloudState == null || cloudState is CloudImageResolveState.Loading)
                val isAnyResolving = isCheckingLocal || isResolvingCloud

                val externalErrorMsg = when {
                    isAnyResolving || resolvedSource != null -> null
                    !pageItem.cloudInternalId.isNullOrBlank() -> (cloudState as? CloudImageResolveState.Error)?.message
                    localState is LocalUriResolveState.Unavailable -> localState.reason
                    else -> "Original image unavailable"
                }

                val stableThumbCacheKey = "tv_thumb_${pageItem.id}"
                val cachedCloudThumb = pageItem.cloudInternalId?.let { getCachedCloudThumb(it) }
                val memThumbMemoryKey = remember(
                    pageItem.id,
                    pageItem.deviceUniqueKey,
                    pageItem.cloudInternalId,
                    pageItem.dateModifiedSec,
                    pageItem.size,
                    pageItem.volumeName,
                    pageItem.localUri,
                    thumbPreloadTick
                ) {
                    val cloudCandidates = onResolveCloudThumbMemoryKeys?.invoke(pageItem).orEmpty()
                    val allCandidates = buildList(cloudCandidates.size + 1) {
                        add(stableThumbCacheKey)
                        addAll(cloudCandidates)
                    }
                    ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                        context = context,
                        deviceUniqueKey = pageItem.deviceUniqueKey,
                        sizeBytes = pageItem.size,
                        dateModifiedSec = pageItem.dateModifiedSec,
                        volumeName = pageItem.volumeName,
                        additionalKeyCandidates = allCandidates,
                        contentUriString = pageItem.localUri
                    )
                }
                val memThumbBitmap = remember(
                    pageItem.id,
                    memThumbMemoryKey,
                    thumbPreloadTick
                ) {
                    ViewerImageCacheHelper.getCachedBitmapInMemory(context, memThumbMemoryKey)
                        ?: ViewerImageCacheHelper.getCachedBitmapInMemory(context, stableThumbCacheKey)
                }
                val diskThumbFile by produceState<File?>(
                    initialValue = cachedCloudThumb,
                    pageItem.id,
                    pageItem.deviceUniqueKey,
                    pageItem.cloudInternalId,
                    pageItem.dateModifiedSec,
                    pageItem.size,
                    pageItem.volumeName,
                    cachedCloudThumb,
                    memThumbBitmap != null
                ) {
                    if (cachedCloudThumb != null || memThumbBitmap != null) {
                        value = cachedCloudThumb
                        return@produceState
                    }
                    value = withContext(Dispatchers.IO) {
                        val cloudFile = pageItem.cloudInternalId?.let { cid ->
                            onResolveCloudThumbFile?.invoke(cid) ?: thumbnailFilesById[cid]
                        }
                        ViewerImageCacheHelper.resolveCachedThumbnailFileForItem(
                            context = context,
                            deviceUniqueKey = pageItem.deviceUniqueKey,
                            sizeBytes = pageItem.size,
                            dateTakenMs = pageItem.dateTaken,
                            cloudThumbFile = cloudFile,
                            dateModifiedSec = pageItem.dateModifiedSec,
                            volumeName = pageItem.volumeName
                        )
                    }
                }
                val resolvedThumbPreview: Any? = memThumbBitmap ?: diskThumbFile

                val effectiveUriForKey = verifiedLocalUri ?: pageItem.localUri
                val stableCacheKey = buildStablePhotoCacheKey(
                    item = pageItem,
                    resolvedUri = effectiveUriForKey,
                    cloudUniqueId = pageItem.cloudInternalId?.let { resolveCloudUniqueId(it) }
                ) + if (retryNonce > 0) "_r$retryNonce" else ""
                activeCacheBaseById[pageItem.id] = stableCacheKey

                val viewerResetKey = "${pageItem.id}_${pageItem.dateModifiedSec}_${pageItem.size}_${effectiveUriForKey.orEmpty().hashCode()}_$retryNonce"
                val isCurrentPage = pageIndex == pagerState.currentPage
                SubsampledPhotoCanvas(
                        imageData = resolvedSource,
                        localUriForRegion = verifiedLocalUri,
                        thumbnailPreviewFile = diskThumbFile ?: cachedCloudThumb,
                        thumbnailPreviewData = resolvedThumbPreview,
                        placeholderMemoryCacheKey = memThumbMemoryKey,
                        thumbCacheKey = stableThumbCacheKey,
                        cacheKey = stableCacheKey,
                        contentDescription = pageItem.displayName,
                        resetKey = viewerResetKey,
                        isExternalLoading = isAnyResolving,
                        externalErrorMessage = externalErrorMsg,
                        isCurrentPage = isCurrentPage,
                        isScrollInProgress = pagerState.isScrollInProgress,
                        networkTier = networkTier,
                        onAutoRecover = {
                            val currentUriKey = verifiedLocalUri ?: pageItem.localUri.orEmpty()
                            if (autoRecoverAttemptedUriById[pageItem.id] != currentUriKey) {
                                autoRecoverAttemptedUriById[pageItem.id] = currentUriKey
                                localResolveStates.remove(pageItem.id)
                                retryNonceById[pageItem.id] = retryNonce + 1
                            }
                        },
                        onRetry = {
                            scope.launch {
                                runCatching { onInvalidateCloudImageCache?.invoke(pageItem) }
                                val dm = context.resources.displayMetrics
                                val targetPx = ViewerImageCacheHelper.computeViewerTargetPx(dm.widthPixels, dm.heightPixels)
                                val fullKey = ViewerImageCacheHelper.buildViewerCacheKey(stableCacheKey, targetPx)
                                ViewerImageCacheHelper.evictViewerMemoryKey(context, fullKey)
                                ViewerImageCacheHelper.evictViewerMemoryKey(context, "${fullKey}_sw")
                                runCatching {
                                    context.imageLoader.diskCache?.remove(fullKey)
                                    context.imageLoader.diskCache?.remove("${fullKey}_sw")
                                }
                                autoRecoverAttemptedUriById.remove(pageItem.id)
                                localResolveStates.remove(pageItem.id)
                                cloudResolveStates.remove(pageItem.id)
                                retryNonceById[pageItem.id] = retryNonce + 1
                            }
                        },
                        onOpenExternal = if (verifiedLocalUri != null || !pageItem.cloudInternalId.isNullOrBlank()) {
                            { launchShareSheet(pageItem, externalViewOnly = true) }
                        } else null,
                        inlinePreviewRotationDeg = if (isCurrentPage && isInlineRotating) animatedRotationDeg.toFloat() else 0f,
                        isRotationPreview = isCurrentPage && isInlineRotating,
                        onTap = {
                            if (isSlideshowActive) {
                                isSlideshowPaused = !isSlideshowPaused
                            } else if (!isInlineRotating) {
                                chromeVisible = !chromeVisible
                                autoHideTick++
                            }
                        },
                        onSwipeDownDismiss = onBack,
                        onSwipeUpInfo = {
                            chromeVisible = true
                            showInfoSheet = true
                        },
                        onHeroDragFractionChanged = { frac ->
                            if (isCurrentPage) heroDragFraction = frac
                        },
                        onZoomChanged = { zoomed ->
                            if (isCurrentPage) isZoomed = zoomed
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        if (activePhoto != null && !isCropMode) {
                val viewerAnimsEnabled = com.example.ui.theme.LocalAnimationsEnabled.current
                val viewerFadeMs = if (viewerAnimsEnabled) 150 else 0
                AnimatedVisibility(
                    visible = (chromeVisible || isInlineRotating) && !isSlideshowActive,
                    enter = fadeIn(tween(viewerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                    exit = fadeOut(tween(viewerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    val activeTransfer = transferStates[activePhoto.id]
                    PhotoViewerTopChrome(
                        item = activePhoto,
                        positionIndex = currentPageIndex,
                        totalCount = pagerPhotos.size,
                        transferState = activeTransfer,
                        onBack = onBack,
                        onToggleFavorite = {
                            autoHideTick++
                            onToggleFavorite(activePhoto)
                        },
                        onCancelDownload = { onCancelDownload(activePhoto) },
                        onOpenInfo = {
                            autoHideTick++
                            showInfoSheet = true
                        },
                        onToggleSlideshow = {
                            isSlideshowActive = !isSlideshowActive
                            isSlideshowPaused = false
                            if (isSlideshowActive) chromeVisible = false
                        },
                        isSlideshowActive = isSlideshowActive,
                        onRename = { showRenameDialog = true },
                        onSetWallpaper = { executeWallpaperSet(activePhoto) },
                        onOpenWith = { launchShareSheet(activePhoto, externalViewOnly = true) },
                        onAddToAlbum = { showAlbumSheet = true },
                        onHideInVault = { showVaultVerifyDialog = true },
                        onDelete = { showDeleteDialog = true }
                    )
                }

                AnimatedVisibility(
                    visible = chromeVisible || isInlineRotating,
                    enter = fadeIn(tween(viewerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                    exit = fadeOut(tween(viewerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    if (!isSlideshowActive) {
                        PhotoViewerBottomChrome(
                            activeItem = activePhoto,
                            isInlineRotating = isInlineRotating,
                            inlineRotationDeg = pendingRotationDeg,
                            onShare = {
                                autoHideTick++
                                launchShareSheet(activePhoto)
                            },
                            onDownload = {
                                autoHideTick++
                                startDownloadToGallery(activePhoto)
                            },
                            onBackup = {
                                autoHideTick++
                                if (activePhoto.parsedBackupState == MediaBackupState.BACKED_UP) {
                                    onNotifyUser("Already backed up")
                                } else {
                                    onBackup(activePhoto)
                                }
                            },
                            onRotate = {
                                if (activePhoto.localUri.isNullOrBlank()) {
                                    onNotifyUser("Download photo first to rotate")
                                } else {
                                    isInlineRotating = true
                                    pendingRotationDeg = 90
                                    chromeVisible = true
                                }
                            },
                            onCrop = {
                                if (activePhoto.localUri.isNullOrBlank()) {
                                    onNotifyUser("Download photo first to crop")
                                } else {
                                    isCropMode = true
                                }
                            },
                            onRotateStepCw = { pendingRotationDeg = (pendingRotationDeg + 90) },
                            onCancelRotate = {
                                isInlineRotating = false
                                pendingRotationDeg = 0
                            },
                            onSaveRotate = {
                                if (pendingRotationDeg % 360 == 0) {
                                    isInlineRotating = false
                                } else {
                                    saveEditDialogKind = "rotate"
                                }
                            }
                        )
                    }
                }

                // Floating Slideshow Status Pill
                AnimatedVisibility(
                    visible = isSlideshowActive,
                    enter = fadeIn(tween(TeleVaultTheme.FadeDurationMs)),
                    exit = fadeOut(tween(TeleVaultTheme.FadeDurationMs)),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .statusBarsPadding()
                        .padding(top = 14.dp)
                ) {
                    ViewerFlatChromeSurface(
                        shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                        modifier = Modifier.clickable { isSlideshowActive = false }
                    ) {
                        Text(
                            text = if (isSlideshowPaused) "Slideshow Paused • Tap photo to resume • Tap here to exit"
                            else "Slideshow Playing • Tap to pause",
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 11.sp,
                            color = palette.textPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Fullscreen Interactive Crop Overlay
            if (isCropMode && activePhoto != null) {
                PhotoCropEditorOverlay(
                    localUriString = activePhoto.localUri,
                    displayName = activePhoto.displayName,
                    isProcessingSave = isProcessingCrop,
                    onCancel = { isCropMode = false },
                    onApplyCrop = { rect, steps, straight ->
                        pendingCropAction = Triple(rect, steps, straight)
                        saveEditDialogKind = "crop"
                    }
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 78.dp)
            )
        }

    // ---- Modal Sheets & Dialogs ----
    if (showInfoSheet && activePhoto != null) {
        var exifInfo by remember(activePhoto.id, activePhoto.localUri) {
            mutableStateOf(
                PhotoExifInfo(
                    widthPx = activePhoto.width,
                    heightPx = activePhoto.height,
                    dateTakenFormatted = PhotoViewerMetadataExtractor.formatDateTimeLabel(activePhoto.dateTaken)
                        .takeIf { it.isNotBlank() }
                )
            )
        }
        LaunchedEffect(activePhoto.id, activePhoto.localUri) {
            exifInfo = PhotoViewerMetadataExtractor.extractExif(
                context = context,
                localUriStr = activePhoto.localUri,
                fallbackWidth = activePhoto.width,
                fallbackHeight = activePhoto.height,
                fallbackDateMs = activePhoto.dateTaken
            )
        }
        PhotoInfoBottomSheet(
            item = activePhoto,
            exifInfo = exifInfo,
            onDismiss = { showInfoSheet = false }
        )
    }

    if (showDeleteDialog && activePhoto != null) {
        PhotoDeleteOptionsDialog(
            displayName = activePhoto.displayName,
            hasLocalCopy = !activePhoto.localUri.isNullOrBlank(),
            hasCloudCopy = activePhoto.cloudInternalId != null,
            onSelectScope = { deleteScope ->
                showDeleteDialog = false
                val target = activePhoto
                val localUri = target.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                val performRoomTrash = {
                    scope.launch {
                        onMoveToTrash(target, deleteScope).onSuccess { restoreSnap ->
                            if (pagerPhotos.size <= 1) onBack()
                            val res = snackbarHostState.showSnackbar(
                                message = "Moved to Trash (30 days)",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                onRestoreTrash(restoreSnap)
                            }
                        }.onFailure { err ->
                            onNotifyUser(err.localizedMessage ?: "Delete failed")
                        }
                    }
                }
                if ((deleteScope == DeleteMediaScope.DEVICE_ONLY || deleteScope == DeleteMediaScope.BOTH) &&
                    localUri != null && localUri.scheme == "content"
                ) {
                    onRequestDeviceDelete(localUri) {
                        performRoomTrash()
                    }
                } else {
                    performRoomTrash()
                }
            },
            onDismiss = { showDeleteDialog = false }
        )
    }

    if (saveEditDialogKind != null && activePhoto != null) {
        val kind = saveEditDialogKind!!
        val canReplace = !activePhoto.localUri.isNullOrBlank() && activePhoto.localUri!!.startsWith("content://")
        PhotoSaveEditModeDialog(
            title = if (kind == "rotate") "Save Rotated Photo" else "Save Cropped Photo",
            canReplaceOriginal = canReplace,
            onSelectMode = { mode ->
                saveEditDialogKind = null
                commitRotateOrCrop(activePhoto, mode, kind)
            },
            onDismiss = { saveEditDialogKind = null }
        )
    }

    if (showRenameDialog && activePhoto != null) {
        PhotoRenameDialog(
            currentName = activePhoto.displayName,
            onConfirm = { newName ->
                showRenameDialog = false
                onRename(activePhoto, newName)
            },
            onDismiss = { showRenameDialog = false }
        )
    }

    if (showAlbumSheet && activePhoto != null) {
        PhotoAddToAlbumSheet(
            albums = albums,
            currentAlbumId = activePhoto.albumId,
            onSelectAlbum = { albumId -> onAssignAlbum(activePhoto, albumId) },
            onCreateAlbum = { name -> onCreateAlbumAndAssign(name, activePhoto) },
            onDismiss = { showAlbumSheet = false }
        )
    }

    if (showVaultVerifyDialog && activePhoto != null) {
        PhotoVaultVerifyDialog(
            hasVaultPin = hasVaultPin,
            biometricEnabled = vaultBiometricEnabled,
            onVerifyPin = onVerifyVaultPin,
            onVerified = {
                showVaultVerifyDialog = false
                onHideInVault(activePhoto)
                if (pagerPhotos.size <= 1) onBack()
            },
            onDismiss = { showVaultVerifyDialog = false }
        )
    }

    shareTargetItem?.let { item ->
        SharePrepareProgressDialog(
            fileName = item.displayName,
            progressPercent = shareProgressPct,
            onCancel = {
                onCancelShare(item)
                shareTargetItem = null
            }
        )
    }

    failedDownloadOutcome?.let { (item, failure) ->
        NeuDialog(
            onDismissRequest = { failedDownloadOutcome = null },
            title = when {
                failure.isStorageFull -> "Storage Full"
                failure.isNetworkError -> "Network Error"
                else -> "Download Failed"
            }
        ) {
            Text(
                text = failure.message,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { failedDownloadOutcome = null },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        failedDownloadOutcome = null
                        startDownloadToGallery(item)
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Retry",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }
}
