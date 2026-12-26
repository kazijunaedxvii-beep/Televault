package com.example.gallery

import android.app.Activity
import android.app.RecoverableSecurityException
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.request.Disposable
import com.example.core.util.HashUtils
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuRaised
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private sealed interface DeviceViewerUriState {
    data object Checking : DeviceViewerUriState
    data class Ready(val uri: Uri) : DeviceViewerUriState
    data class Unavailable(val reason: String) : DeviceViewerUriState
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceMediaViewerScreen(
    initialUniqueKey: String,
    items: List<DeviceMediaItem>,
    backedUpUniqueKeys: Set<String> = emptySet(),
    onVerifyOrRecoverDeviceItem: (suspend (DeviceMediaItem, Boolean) -> UriRecoveryResult)? = null,
    onBack: () -> Unit,
    onUploadToCloud: (List<Uri>) -> Unit,
    onShareItem: (DeviceMediaItem) -> Unit,
    onMediaDeleted: () -> Unit,
    onOptimisticallyDeleteDeviceItem: (String) -> Unit = {},
    onRollbackDeletedDeviceItem: (String) -> Unit = {},
    onNotifyUser: (String) -> Unit
) {
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val pagerItems = remember(items) { DeviceMediaTimelineHelper.deduplicateAndSort(items) }
    val latestPagerItems by rememberUpdatedState(pagerItems)
    var syncedPagerItems by remember { mutableStateOf(pagerItems) }
    val initialIndex = remember(initialUniqueKey, pagerItems.size) {
        pagerItems.indexOfFirst { it.uniqueKey == initialUniqueKey }.coerceAtLeast(0)
    }

    val pagerState = rememberPagerState(
        initialPage = initialIndex,
        pageCount = { pagerItems.size.coerceAtLeast(1) }
    )

    var trackedUniqueKey by remember {
        mutableStateOf(initialUniqueKey.ifBlank { pagerItems.firstOrNull()?.uniqueKey.orEmpty() })
    }
    val animationsEnabled = LocalAnimationsEnabled.current
    var lastHandledExternalKey by remember { mutableStateOf<String?>(null) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    // 1. Explicit external jump / initial media alignment
    LaunchedEffect(initialUniqueKey, pagerItems.size) {
        if (pagerItems.isEmpty() || initialUniqueKey.isBlank() || initialUniqueKey == lastHandledExternalKey) return@LaunchedEffect
        val targetIdx = pagerItems.indexOfFirst { it.uniqueKey == initialUniqueKey }
        if (targetIdx >= 0) {
            lastHandledExternalKey = initialUniqueKey
            trackedUniqueKey = initialUniqueKey
            if (pagerState.currentPage != targetIdx && !pagerState.isScrollInProgress) {
                isProgrammaticScroll = true
                try {
                    pagerState.scrollToPage(targetIdx)
                } finally {
                    isProgrammaticScroll = false
                }
            }
            syncedPagerItems = pagerItems
        }
    }

    // 2. Track currently visible page during user swipes (never triggers programmatic scroll or dataset-shift clobber)
    LaunchedEffect(pagerState.currentPage) {
        val currentList = latestPagerItems
        if (currentList.isEmpty() || isProgrammaticScroll || currentList !== syncedPagerItems) return@LaunchedEffect
        val current = currentList.getOrNull(pagerState.currentPage)
        if (current != null) {
            trackedUniqueKey = current.uniqueKey
        }
    }

    // 3. React to dataset changes (deletion fallback or list shift)
    LaunchedEffect(pagerItems) {
        if (pagerItems.isEmpty() || lastHandledExternalKey == null) {
            syncedPagerItems = pagerItems
            return@LaunchedEffect
        }
        try {
            val targetIdx = pagerItems.indexOfFirst { it.uniqueKey == trackedUniqueKey }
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
                val fallbackIdx = if (pagerItems.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, pagerItems.lastIndex)
                val neighbor = pagerItems.getOrNull(fallbackIdx)
                if (neighbor != null) {
                    trackedUniqueKey = neighbor.uniqueKey
                    if (pagerState.currentPage != fallbackIdx && !pagerState.isScrollInProgress && pagerState.currentPage == pagerState.settledPage) {
                        isProgrammaticScroll = true
                        try {
                            pagerState.scrollToPage(fallbackIdx)
                        } finally {
                            isProgrammaticScroll = false
                        }
                    }
                }
            }
        } finally {
            syncedPagerItems = pagerItems
        }
    }

    val currentPageIndex = if (pagerItems.isEmpty()) 0 else pagerState.currentPage.coerceIn(0, pagerItems.lastIndex)
    val activeItem = pagerItems.getOrNull(currentPageIndex)
    var isActiveZoomed by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showLegacyDeleteDialog by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }
    var isRecoverablePermissionFlow by remember { mutableStateOf(false) }
    var pendingDeleteItem by remember { mutableStateOf<DeviceMediaItem?>(null) }
    val initialDisplayMetrics = remember(context) { context.resources.displayMetrics }
    var viewerContainerW by remember { mutableIntStateOf(initialDisplayMetrics.widthPixels) }
    var viewerContainerH by remember { mutableIntStateOf(initialDisplayMetrics.heightPixels) }
    val viewerTargetPx = remember(viewerContainerW, viewerContainerH) {
        ViewerImageCacheHelper.computeViewerTargetPx(viewerContainerW, viewerContainerH)
    }

    LaunchedEffect(activeItem?.uniqueKey, pagerState.currentPage) {
        isActiveZoomed = false
    }

    var hasSeenScroll by remember { mutableStateOf(false) }
    var thumbPreloadTick by remember { mutableIntStateOf(0) }
    LaunchedEffect(pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress) hasSeenScroll = true
    }

    val uriStatesByKey = remember { mutableStateMapOf<String, DeviceViewerUriState>() }
    val retryNonceByKey = remember { mutableStateMapOf<String, Int>() }
    val autoRecoverAttemptedUriByKey = remember { mutableStateMapOf<String, String>() }

    fun resolvedItemFor(item: DeviceMediaItem): DeviceMediaItem {
        val ready = (uriStatesByKey[item.uniqueKey] as? DeviceViewerUriState.Ready)?.uri?.toString()
        return if (!ready.isNullOrBlank() && ready != item.contentUriString) {
            item.copy(
                contentUriString = ready,
                mediaStoreId = MediaRecoveryMatcher.extractMediaStoreId(ready).takeIf { it > 0L } ?: item.mediaStoreId,
                volumeName = MediaRecoveryMatcher.extractVolumeName(ready) ?: item.volumeName
            )
        } else {
            item
        }
    }

    DisposableEffect(initialUniqueKey) {
        onDispose {
            uriStatesByKey.clear()
            retryNonceByKey.clear()
            autoRecoverAttemptedUriByKey.clear()
        }
    }

    // Sliding-window eviction for offscreen pages after settle
    LaunchedEffect(pagerState.settledPage, pagerItems.size, viewerTargetPx, lastHandledExternalKey) {
        if (lastHandledExternalKey == null || pagerItems.isEmpty()) return@LaunchedEffect
        val settled = pagerState.settledPage
        val minKeep = (settled - 2).coerceAtLeast(0)
        val maxKeep = (settled + 2).coerceAtMost(pagerItems.lastIndex)
        val keepKeys = (minKeep..maxKeep).map { pagerItems[it].uniqueKey }.toSet()
        val staleKeys = (uriStatesByKey.keys + retryNonceByKey.keys + autoRecoverAttemptedUriByKey.keys)
            .filter { it !in keepKeys }
            .distinct()
        for (staleKey in staleKeys) {
            val resolvedUri = (uriStatesByKey[staleKey] as? DeviceViewerUriState.Ready)?.uri
            uriStatesByKey.remove(staleKey)
            val staleNonce = retryNonceByKey.remove(staleKey) ?: 0
            autoRecoverAttemptedUriByKey.remove(staleKey)
            pagerItems.firstOrNull { it.uniqueKey == staleKey }?.let { staleItem ->
                val baseKey = ViewerImageCacheHelper.buildDeviceViewerBaseKey(
                    item = staleItem,
                    uriString = resolvedUri?.toString() ?: staleItem.contentUriString,
                    retryNonce = staleNonce
                )
                ViewerImageCacheHelper.evictViewerKeysForBaseKey(
                    context = context,
                    baseCacheKey = baseKey,
                    targetPx = viewerTargetPx
                )
            }
        }
    }

    // Keep adjacent preload requests alive until pages leave the preload window:
    // - Lightweight 384px thumbnails preload at radius 3 on currentPage so fast flings never flash black.
    // - Full-resolution device photo preloads wait for settledPage (+120ms debounce) so flings don't waste I/O.
    val activePreloadHandles = remember { mutableMapOf<String, Disposable>() }
    val activeThumbPreloadHandles = remember { mutableMapOf<String, Disposable>() }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            activePreloadHandles.values.forEach { it.dispose() }
            activePreloadHandles.clear()
            activeThumbPreloadHandles.values.forEach { it.dispose() }
            activeThumbPreloadHandles.clear()
        }
    }
    LaunchedEffect(pagerState.currentPage, pagerItems.size, lastHandledExternalKey) {
        if (lastHandledExternalKey == null || pagerItems.isEmpty()) return@LaunchedEffect
        val thumbIndices = ViewerPaginationHelper.computeThumbPreloadIndices(
            currentPage = pagerState.currentPage,
            totalCount = pagerItems.size,
            radius = 3
        )
        val thumbDesiredKeys = HashSet<String>(thumbIndices.size)
        for (i in thumbIndices) thumbDesiredKeys.add(pagerItems[i].uniqueKey)

        val thumbIter = activeThumbPreloadHandles.entries.iterator()
        while (thumbIter.hasNext()) {
            val entry = thumbIter.next()
            if (entry.key !in thumbDesiredKeys) {
                entry.value.dispose()
                thumbIter.remove()
            }
        }

        for (adjIdx in thumbIndices) {
            currentCoroutineContext().ensureActive()
            val adjItem = pagerItems.getOrNull(adjIdx) ?: continue
            if (adjItem.isVideo || activeThumbPreloadHandles.containsKey(adjItem.uniqueKey)) continue
            val stableThumbKey = "dev_thumb_${adjItem.uniqueKey}"
            if (ViewerImageCacheHelper.getCachedBitmapInMemory(context, stableThumbKey) != null) continue
            val thumbFile = withContext(Dispatchers.IO) {
                ViewerImageCacheHelper.resolveCachedThumbnailFileForItem(
                    context = context,
                    deviceUniqueKey = adjItem.uniqueKey,
                    sizeBytes = adjItem.sizeBytes,
                    dateTakenMs = adjItem.sortTimestampMs,
                    cloudThumbFile = null,
                    dateModifiedSec = adjItem.dateModifiedSec,
                    volumeName = adjItem.volumeName
                )
            }
            if (thumbFile != null) {
                ViewerImageCacheHelper.preloadThumbForViewerWithKey(
                    context = context,
                    thumbFile = thumbFile,
                    thumbCacheKey = stableThumbKey,
                    onComplete = { thumbPreloadTick++ }
                )?.let { activeThumbPreloadHandles[adjItem.uniqueKey] = it }
            }
        }
    }
    LaunchedEffect(
        pagerState.settledPage,
        pagerState.isScrollInProgress,
        pagerItems,
        viewerTargetPx,
        lastHandledExternalKey
    ) {
        if (lastHandledExternalKey == null || pagerItems.isEmpty() || pagerState.isScrollInProgress) {
            return@LaunchedEffect
        }
        if (hasSeenScroll) {
            delay(120L)
            if (pagerState.isScrollInProgress) return@LaunchedEffect
        }
        val current = pagerState.settledPage
        val preloadRadius = ViewerPaginationHelper.computeAdaptivePreloadRadius(context, viewerTargetPx)
        val desiredIndices = ViewerPaginationHelper.computePreloadIndices(
            currentPage = current,
            totalCount = pagerItems.size,
            radius = preloadRadius
        )
        val desiredKeys = desiredIndices.map { pagerItems[it].uniqueKey }.toSet()

        val iter = activePreloadHandles.entries.iterator()
        while (iter.hasNext()) {
            val entry = iter.next()
            if (entry.key !in desiredKeys) {
                entry.value.dispose()
                iter.remove()
            }
        }

        for (adjIdx in desiredIndices) {
            currentCoroutineContext().ensureActive()
            val adjItem = pagerItems.getOrNull(adjIdx) ?: continue
            if (adjItem.isVideo || activePreloadHandles.containsKey(adjItem.uniqueKey)) continue
            val preloadUri = if (onVerifyOrRecoverDeviceItem != null) {
                when (val recovery = onVerifyOrRecoverDeviceItem(adjItem, false)) {
                    is UriRecoveryResult.Valid -> recovery.uriString
                    is UriRecoveryResult.Recovered -> recovery.uriString
                    is UriRecoveryResult.Unavailable -> null
                }
            } else {
                val readable = withContext(Dispatchers.IO) {
                    ViewerImageCacheHelper.isLocalUriReadableQuick(context, adjItem.contentUriString)
                }
                if (readable) adjItem.contentUriString else null
            }
            currentCoroutineContext().ensureActive()
            if (!preloadUri.isNullOrBlank()) {
                ViewerImageCacheHelper.preloadDevicePhoto(
                    context = context,
                    item = adjItem,
                    targetPx = viewerTargetPx,
                    resolvedUriString = preloadUri
                )?.let { activePreloadHandles[adjItem.uniqueKey] = it }
            }
        }
    }

    val deleteSenderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val target = pendingDeleteItem
        val wasRecoverable = isRecoverablePermissionFlow
        pendingDeleteItem = null
        isRecoverablePermissionFlow = false

        if (target == null) {
            isDeleting = false
            return@rememberLauncherForActivityResult
        }

        if (wasRecoverable) {
            if (result.resultCode == Activity.RESULT_OK) {
                scope.launch {
                    val batchResult = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                        contentResolver = context.contentResolver,
                        uris = listOf(target.contentUri())
                    )
                    isDeleting = false
                    if (batchResult.succeededUris.isNotEmpty()) {
                        DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, target.uniqueKey, target.contentUriString)
                        onMediaDeleted()
                        onNotifyUser("Deleted from device gallery")
                        if (pagerItems.isEmpty()) onBack()
                    } else {
                        onRollbackDeletedDeviceItem(target.uniqueKey)
                        onNotifyUser(batchResult.lastErrorMessage ?: "Unable to delete item")
                    }
                }
            } else {
                isDeleting = false
                onRollbackDeletedDeviceItem(target.uniqueKey)
                onNotifyUser("Deletion cancelled")
            }
            return@rememberLauncherForActivityResult
        }

        if (result.resultCode == Activity.RESULT_OK) {
            scope.launch {
                val (succeeded, stillActive) = PlatformMediaTrashHelper.filterVerifiedTrashedOrGone(
                    contentResolver = context.contentResolver,
                    items = listOf(target)
                )
                isDeleting = false
                if (succeeded.isNotEmpty() || stillActive.isEmpty()) {
                    DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, target.uniqueKey, target.contentUriString)
                    onMediaDeleted()
                    onNotifyUser("Moved to Trash")
                    if (pagerItems.isEmpty()) onBack()
                } else {
                    onRollbackDeletedDeviceItem(target.uniqueKey)
                    onNotifyUser("Could not move item to Trash")
                }
            }
        } else {
            isDeleting = false
            onRollbackDeletedDeviceItem(target.uniqueKey)
            onNotifyUser("Deletion cancelled")
        }
    }

    fun advanceSelectionBeforeOptimisticRemoval(targetKey: String) {
        val currentIdx = pagerItems.indexOfFirst { it.uniqueKey == targetKey }
        if (currentIdx >= 0) {
            val neighbor = pagerItems.getOrNull(currentIdx + 1) ?: pagerItems.getOrNull(currentIdx - 1)
            if (neighbor != null) {
                trackedUniqueKey = neighbor.uniqueKey
            }
        }
    }

    fun requestDeleteActiveItem() {
        if (isDeleting) return
        val target = activeItem?.let(::resolvedItemFor) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val senderResult = PlatformMediaTrashHelper.createTrashIntentSender(
                contentResolver = context.contentResolver,
                uris = listOf(target.contentUri())
            )
            senderResult.onSuccess { sender ->
                isDeleting = true
                isRecoverablePermissionFlow = false
                pendingDeleteItem = target
                val wasLastItem = pagerItems.size <= 1
                advanceSelectionBeforeOptimisticRemoval(target.uniqueKey)
                onOptimisticallyDeleteDeviceItem(target.uniqueKey)
                DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, target.uniqueKey, target.contentUriString)
                runCatching {
                    deleteSenderLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }.onFailure { err ->
                    isDeleting = false
                    pendingDeleteItem = null
                    onRollbackDeletedDeviceItem(target.uniqueKey)
                    onNotifyUser(err.localizedMessage ?: "Unable to request Trash permission")
                }
                if (wasLastItem && pendingDeleteItem != null) {
                    // Keep viewer alive until system sheet returns so result launcher stays registered
                }
            }.onFailure { err ->
                onNotifyUser(err.localizedMessage ?: "Unable to prepare item for Trash")
            }
        } else {
            showLegacyDeleteDialog = true
        }
    }

    fun performLegacyDelete(target: DeviceMediaItem) {
        if (isDeleting) return
        val effectiveTarget = resolvedItemFor(target)
        isDeleting = true
        advanceSelectionBeforeOptimisticRemoval(effectiveTarget.uniqueKey)
        onOptimisticallyDeleteDeviceItem(effectiveTarget.uniqueKey)
        DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, effectiveTarget.uniqueKey, effectiveTarget.contentUriString)
        val wasLastItem = pagerItems.size <= 1
        scope.launch {
            val batchResult = PlatformMediaTrashHelper.executeLegacyDeleteBatch(
                contentResolver = context.contentResolver,
                uris = listOf(effectiveTarget.contentUri())
            )
            val sender = batchResult.recoverableSender
            if (sender != null) {
                isRecoverablePermissionFlow = true
                pendingDeleteItem = effectiveTarget
                runCatching {
                    deleteSenderLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }.onFailure { err ->
                    isDeleting = false
                    isRecoverablePermissionFlow = false
                    pendingDeleteItem = null
                    onRollbackDeletedDeviceItem(effectiveTarget.uniqueKey)
                    onNotifyUser(err.localizedMessage ?: "Unable to request permission")
                }
            } else if (batchResult.succeededUris.isNotEmpty()) {
                isDeleting = false
                onNotifyUser("Deleted from device gallery")
                onMediaDeleted()
                if (wasLastItem) onBack()
            } else {
                isDeleting = false
                onRollbackDeletedDeviceItem(effectiveTarget.uniqueKey)
                onNotifyUser(batchResult.lastErrorMessage ?: "Unable to delete item")
            }
        }
    }

    val viewerBackdrop = palette.viewerBlack
    val chromeBg = palette.surface.copy(alpha = 0.92f)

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
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize()
            ) {
                Text(
                    text = "Media item unavailable",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.text
                )
            }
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
                key = { idx -> pagerItems.getOrNull(idx)?.uniqueKey?.ifBlank { "dev_$idx" } ?: "dev_$idx" },
                pageSpacing = 12.dp,
                beyondViewportPageCount = 1,
                flingBehavior = singlePageFling,
                userScrollEnabled = !isDeleting,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("device_media_viewer_pager")
            ) { pageIndex ->
                val pageItem = pagerItems.getOrNull(pageIndex) ?: return@HorizontalPager
                key(pageItem.uniqueKey) {
                val resetKey = "${pageItem.uniqueKey}_${pageItem.dateModifiedSec}_${pageItem.sizeBytes}"

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .clipToBounds()
                ) {
                    if (pageItem.isVideo) {
                        val streamKey = "dev_video_$resetKey"
                        key(streamKey) {
                            Media3VideoPlayer(
                                streamUri = pageItem.contentUri(),
                                streamKey = streamKey,
                                mimeType = pageItem.mimeType,
                                fileName = pageItem.displayName,
                                isActivePage = (pageIndex == pagerState.settledPage),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    } else {
                        val retryNonce = retryNonceByKey[pageItem.uniqueKey] ?: 0
                        val uriState = uriStatesByKey[pageItem.uniqueKey]

                        val isSettledPage = (pageIndex == pagerState.settledPage && !pagerState.isScrollInProgress)
                        LaunchedEffect(pageItem.uniqueKey, pageItem.contentUriString, retryNonce, isSettledPage) {
                            val forceRetry = retryNonce > 0
                            if (!isSettledPage && !forceRetry) {
                                return@LaunchedEffect
                            }
                            val existing = uriStatesByKey[pageItem.uniqueKey]
                            if (!forceRetry && existing is DeviceViewerUriState.Ready &&
                                existing.uri.toString() == pageItem.contentUriString
                            ) {
                                return@LaunchedEffect
                            }
                            if (!forceRetry && hasSeenScroll) {
                                delay(120L)
                                if (pagerState.isScrollInProgress || pagerState.settledPage != pageIndex) {
                                    return@LaunchedEffect
                                }
                            }
                            uriStatesByKey[pageItem.uniqueKey] = DeviceViewerUriState.Checking
                            val nextState: DeviceViewerUriState = try {
                                val recovery = if (onVerifyOrRecoverDeviceItem != null) {
                                    onVerifyOrRecoverDeviceItem(pageItem, forceRetry)
                                } else {
                                    val readable = withContext(Dispatchers.IO) {
                                        ViewerImageCacheHelper.isLocalUriReadableQuick(context, pageItem.contentUriString)
                                    }
                                    if (readable) {
                                        UriRecoveryResult.Valid(pageItem.contentUriString)
                                    } else {
                                        UriRecoveryResult.Unavailable()
                                    }
                                }
                                when (recovery) {
                                    is UriRecoveryResult.Valid -> DeviceViewerUriState.Ready(Uri.parse(recovery.uriString))
                                    is UriRecoveryResult.Recovered -> DeviceViewerUriState.Ready(Uri.parse(recovery.uriString))
                                    is UriRecoveryResult.Unavailable -> DeviceViewerUriState.Unavailable(recovery.reason)
                                }
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                uriStatesByKey.remove(pageItem.uniqueKey)
                                throw ce
                            } catch (_: Throwable) {
                                DeviceViewerUriState.Unavailable(MediaUnavailableReason.MISSING_ENTRY.userMessage)
                            }
                            uriStatesByKey[pageItem.uniqueKey] = nextState
                        }

                        val stableThumbCacheKey = "dev_thumb_${pageItem.uniqueKey}"
                        val memThumbMemoryKey = remember(
                            pageItem.uniqueKey,
                            pageItem.dateModifiedSec,
                            pageItem.sizeBytes,
                            pageItem.volumeName,
                            pageItem.contentUriString,
                            thumbPreloadTick
                        ) {
                            ViewerImageCacheHelper.resolveCachedThumbnailMemoryCacheKeyForItem(
                                context = context,
                                deviceUniqueKey = pageItem.uniqueKey,
                                sizeBytes = pageItem.sizeBytes,
                                dateModifiedSec = pageItem.dateModifiedSec,
                                volumeName = pageItem.volumeName,
                                additionalKeyCandidates = listOf(stableThumbCacheKey),
                                contentUriString = pageItem.contentUriString
                            )
                        }
                        val memThumbBitmap: android.graphics.Bitmap? = remember(
                            pageItem.uniqueKey,
                            memThumbMemoryKey,
                            thumbPreloadTick
                        ) {
                            ViewerImageCacheHelper.getCachedBitmapInMemory(context, memThumbMemoryKey)
                                ?: ViewerImageCacheHelper.getCachedBitmapInMemory(context, stableThumbCacheKey)
                        }
                        val diskThumbFile by produceState<File?>(
                            initialValue = null,
                            pageItem.uniqueKey,
                            pageItem.dateModifiedSec,
                            pageItem.sizeBytes,
                            pageItem.volumeName,
                            pageItem.contentUriString,
                            memThumbBitmap != null
                        ) {
                            if (memThumbBitmap != null) {
                                value = null
                                return@produceState
                            }
                            value = withContext(Dispatchers.IO) {
                                ViewerImageCacheHelper.resolveCachedThumbnailFileForItem(
                                    context = context,
                                    deviceUniqueKey = pageItem.uniqueKey,
                                    sizeBytes = pageItem.sizeBytes,
                                    dateTakenMs = pageItem.sortTimestampMs,
                                    cloudThumbFile = null,
                                    dateModifiedSec = pageItem.dateModifiedSec,
                                    volumeName = pageItem.volumeName
                                )
                            }
                        }
                        val thumbPreviewData: Any? = memThumbBitmap ?: diskThumbFile
                        val resolvedUri = (uriState as? DeviceViewerUriState.Ready)?.uri
                        val isCheckingUri = uriState == null || uriState is DeviceViewerUriState.Checking
                        val unavailableReason = (uriState as? DeviceViewerUriState.Unavailable)?.reason
                        val effectiveUriString = resolvedUri?.toString() ?: pageItem.contentUriString
                        val viewerKey = ViewerImageCacheHelper.buildDeviceViewerBaseKey(
                            item = pageItem,
                            uriString = effectiveUriString,
                            retryNonce = retryNonce
                        )
                        val isCurrentPage = pageIndex == pagerState.currentPage

                        com.example.viewer.SubsampledPhotoCanvas(
                                imageData = resolvedUri,
                                localUriForRegion = resolvedUri?.toString(),
                                thumbnailPreviewData = thumbPreviewData,
                                placeholderMemoryCacheKey = memThumbMemoryKey,
                                thumbCacheKey = stableThumbCacheKey,
                                cacheKey = viewerKey,
                                contentDescription = pageItem.displayName,
                                resetKey = viewerKey,
                                isExternalLoading = isCheckingUri,
                                externalErrorMessage = unavailableReason,
                                isCurrentPage = isCurrentPage,
                                isScrollInProgress = pagerState.isScrollInProgress,
                                onAutoRecover = {
                                    val currentUriKey = effectiveUriString
                                    if (autoRecoverAttemptedUriByKey[pageItem.uniqueKey] != currentUriKey) {
                                        autoRecoverAttemptedUriByKey[pageItem.uniqueKey] = currentUriKey
                                        uriStatesByKey.remove(pageItem.uniqueKey)
                                        retryNonceByKey[pageItem.uniqueKey] = retryNonce + 1
                                    }
                                },
                                onRetry = {
                                    autoRecoverAttemptedUriByKey.remove(pageItem.uniqueKey)
                                    uriStatesByKey.remove(pageItem.uniqueKey)
                                    retryNonceByKey[pageItem.uniqueKey] = retryNonce + 1
                                },
                                onTap = { chromeVisible = !chromeVisible },
                                onSwipeDownDismiss = onBack,
                                onSwipeUpInfo = { showInfoSheet = true },
                                onZoomChanged = { zoomed ->
                                    if (pageIndex == pagerState.currentPage) {
                                        isActiveZoomed = zoomed
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
            }
        }

        // Top floating chrome bar
        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(tween(if (animationsEnabled) 150 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (animationsEnabled) 150 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .background(chromeBg)
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("device_viewer_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = palette.text
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeItem?.displayName ?: "Gallery",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (pagerItems.size > 1) {
                        Text(
                            text = "${currentPageIndex + 1} / ${pagerItems.size}",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.mutedText
                        )
                    }
                }
                if (activeItem != null) {
                    val isBackedUp = activeItem.uniqueKey in backedUpUniqueKeys
                    IconButton(
                        onClick = {
                            if (isBackedUp) {
                                onNotifyUser("Already backed up to TeleVault")
                            } else {
                                onUploadToCloud(listOf(resolvedItemFor(activeItem).contentUri()))
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("device_viewer_upload_button")
                    ) {
                        Icon(
                            imageVector = if (isBackedUp) Icons.Outlined.CloudDone else Icons.Default.CloudUpload,
                            contentDescription = if (isBackedUp) "Backed up to TeleVault" else "Back up to TeleVault",
                            tint = if (isBackedUp) palette.successDot else palette.accent
                        )
                    }
                }
            }
        }

        // Bottom floating quick action bar
        AnimatedVisibility(
            visible = chromeVisible && activeItem != null,
            enter = fadeIn(tween(if (animationsEnabled) 150 else 0, easing = TeleVaultMotion.DefaultEasing)),
            exit = fadeOut(tween(if (animationsEnabled) 150 else 0, easing = TeleVaultMotion.DefaultEasing)),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            val current = activeItem
            if (current != null) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(chromeBg)
                        .navigationBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    DeviceViewerBottomAction(
                        icon = Icons.Default.Share,
                        label = "Share",
                        onClick = { onShareItem(resolvedItemFor(current)) },
                        testTag = "device_viewer_share"
                    )
                    val currentBackedUp = current.uniqueKey in backedUpUniqueKeys
                    DeviceViewerBottomAction(
                        icon = if (currentBackedUp) Icons.Outlined.CloudDone else Icons.Default.CloudUpload,
                        label = if (currentBackedUp) "Backed Up" else "Backup",
                        onClick = {
                            if (currentBackedUp) {
                                onNotifyUser("Already backed up to TeleVault")
                            } else {
                                onUploadToCloud(listOf(resolvedItemFor(current).contentUri()))
                            }
                        },
                        testTag = "device_viewer_backup",
                        tintOverride = if (currentBackedUp) palette.successDot else null
                    )
                    DeviceViewerBottomAction(
                        icon = Icons.Default.Info,
                        label = "Details",
                        onClick = { showInfoSheet = true },
                        testTag = "device_viewer_details"
                    )
                    DeviceViewerBottomAction(
                        icon = Icons.Default.Delete,
                        label = "Delete",
                        isDestructive = true,
                        onClick = { requestDeleteActiveItem() },
                        testTag = "device_viewer_delete"
                    )
                }
            }
        }
    }

    if (showInfoSheet && activeItem != null) {
        ModalBottomSheet(
            onDismissRequest = { showInfoSheet = false },
            containerColor = palette.surface,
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
                    text = if (activeItem.isVideo) "Video Details" else "Photo Details",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                    color = palette.text
                )
                DeviceMetadataRow("Filename", activeItem.displayName)
                DeviceMetadataRow("Folder", activeItem.bucketName)
                if (!activeItem.relativePath.isNullOrBlank()) {
                    DeviceMetadataRow("Location", activeItem.relativePath)
                }
                DeviceMetadataRow("Type", activeItem.mimeType)
                if (activeItem.width > 0 && activeItem.height > 0) {
                    DeviceMetadataRow("Resolution", "${activeItem.width} × ${activeItem.height} px")
                }
                if (activeItem.isVideo && activeItem.durationMs > 0L) {
                    DeviceMetadataRow("Duration", DeviceMediaTimelineHelper.formatVideoDuration(activeItem.durationMs))
                }
                DeviceMetadataRow("File Size", HashUtils.formatBytes(activeItem.sizeBytes))
                if (activeItem.sortTimestampMs > 0L) {
                    DeviceMetadataRow(
                        "Date",
                        DateFormat.getDateTimeInstance().format(Date(activeItem.sortTimestampMs))
                    )
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showLegacyDeleteDialog && activeItem != null) {
        NeuDialog(
            onDismissRequest = { showLegacyDeleteDialog = false },
            title = "Delete '${activeItem.displayName}'?"
        ) {
            Text(
                text = "Remove this item from your device gallery?",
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
                    onClick = { showLegacyDeleteDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                        .background(palette.errorTint)
                        .clickable {
                            val target = activeItem
                            showLegacyDeleteDialog = false
                            performLegacyDelete(target)
                        }
                ) {
                    Text(
                        text = "Delete",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceViewerBottomAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String,
    isDestructive: Boolean = false,
    tintOverride: Color? = null
) {
    val palette = TeleVaultTheme.colors
    val tint = tintOverride ?: if (isDestructive) palette.errorTint else palette.text
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .minimumInteractiveComponentSize()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .testTag(testTag)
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
private fun DeviceMetadataRow(label: String, value: String) {
    val palette = TeleVaultTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = palette.mutedText
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = palette.text
        )
    }
}
