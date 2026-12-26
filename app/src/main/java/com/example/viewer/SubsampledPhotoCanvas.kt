package com.example.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import coil.compose.AsyncImage
import coil.decode.DataSource
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.example.gallery.MediaViewerMetadataHelper
import com.example.gallery.ViewerImageCacheHelper
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Full-bleed zoomable & pan-enabled photo surface featuring:
 * - Single-pass full-res image loading over an already-cached thumbnail (no double download)
 * - Smooth transition from thumbnail to full image without blank screen or second spinner
 * - Pinch zoom up to 6x + double-tap toggle (1x <-> 2.5x)
 * - Swipe-down hero shrink transition to dismiss, swipe-up to open Info sheet
 * - Automatic [BitmapRegionDecoder] high-res subsampling when zoomed deep into local or cached photos
 * - Automatic software-decode retry and diagnostic Retry / Open With error recovery
 */
@Composable
fun SubsampledPhotoCanvas(
    imageData: Any?,
    localUriForRegion: String? = null,
    thumbnailPreviewFile: File? = null,
    thumbnailPreviewData: Any? = null,
    placeholderMemoryCacheKey: String? = null,
    thumbCacheKey: String? = null,
    cacheKey: String,
    contentDescription: String,
    resetKey: String,
    isExternalLoading: Boolean = false,
    externalErrorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    onAutoRecover: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    inlinePreviewRotationDeg: Float = 0f,
    isRotationPreview: Boolean = false,
    onTap: () -> Unit,
    onSwipeDownDismiss: () -> Unit,
    onSwipeUpInfo: () -> Unit,
    onHeroDragFractionChanged: (Float) -> Unit = {},
    onZoomChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isCurrentPage: Boolean = true,
    isScrollInProgress: Boolean = false,
    networkTier: NetworkQualityTier = NetworkQualityTier.FAST
) {
    val palette = TeleVaultTheme.colors
    val animationsEnabled = LocalAnimationsEnabled.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var scale by remember(resetKey) { mutableFloatStateOf(1f) }
    var offsetX by remember(resetKey) { mutableFloatStateOf(0f) }
    var offsetY by remember(resetKey) { mutableFloatStateOf(0f) }
    var dismissDragY by remember(resetKey) { mutableFloatStateOf(0f) }
    var activeAnimJob by remember(resetKey) { mutableStateOf<Job?>(null) }
    var fullResPromoted by remember(resetKey) { mutableStateOf(false) }

    LaunchedEffect(resetKey) {
        snapshotFlow { scale > 1.01f }
            .distinctUntilChanged()
            .collect { zoomed ->
                onZoomChanged(zoomed)
            }
    }

    LaunchedEffect(resetKey, scale) {
        if (!fullResPromoted && scale > 1.15f) {
            fullResPromoted = true
        }
    }

    LaunchedEffect(dismissDragY) {
        val frac = (dismissDragY / 380f).coerceIn(0f, 1f)
        onHeroDragFractionChanged(frac)
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            activeAnimJob?.cancel()
            if (scale != 1f || offsetX != 0f || offsetY != 0f || dismissDragY != 0f) {
                scale = 1f
                offsetX = 0f
                offsetY = 0f
                dismissDragY = 0f
                onZoomChanged(false)
            }
        }
    }

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier.clipToBounds()
    ) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val containerHeightPx = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)

        val baseViewerTargetPx = remember(containerWidthPx, containerHeightPx) {
            ViewerImageCacheHelper.computeViewerTargetPx(
                containerWidthPx.toInt(),
                containerHeightPx.toInt()
            )
        }
        val viewerTargetPx = remember(baseViewerTargetPx, networkTier, fullResPromoted, localUriForRegion) {
            // Local files decode cleanly at full display resolution; remote/adaptive images scale with network speed
            // and automatically promote to full resolution when zoomed in.
            val useFull = fullResPromoted || !localUriForRegion.isNullOrBlank()
            NetworkAdaptiveImagePolicy.resolveViewerTargetPx(
                baseMaxPx = baseViewerTargetPx,
                tier = networkTier,
                isZoomedOrFullRequested = useFull
            )
        }
        val fullCacheKey = remember(cacheKey, viewerTargetPx) {
            ViewerImageCacheHelper.buildViewerCacheKey(cacheKey, viewerTargetPx)
        }

        // Use cached thumbnail (File or Bitmap) as progressive preview AND fallback when original is missing.
        // Avoid main-thread File.exists()/length() syscalls: callers verify thumbnail files on Dispatchers.IO.
        val lowResFile = remember(thumbnailPreviewFile, thumbnailPreviewData) {
            when {
                thumbnailPreviewData is File -> thumbnailPreviewData
                thumbnailPreviewFile != null -> thumbnailPreviewFile
                else -> null
            }
        }
        val effectiveThumbCacheKey = remember(thumbCacheKey, fullCacheKey) {
            thumbCacheKey?.takeIf { it.isNotBlank() } ?: "${fullCacheKey}_thumb"
        }
        val lowResBitmap = remember(thumbnailPreviewData, effectiveThumbCacheKey, placeholderMemoryCacheKey, context) {
            (thumbnailPreviewData as? Bitmap)?.takeIf { !it.isRecycled }
                ?: ViewerImageCacheHelper.getCachedBitmapInMemory(context, effectiveThumbCacheKey)
                ?: ViewerImageCacheHelper.getCachedBitmapInMemory(context, placeholderMemoryCacheKey)
        }
        val hasThumbnailPreview = lowResFile != null || lowResBitmap != null

        val lowResRequest = remember(effectiveThumbCacheKey, lowResFile, placeholderMemoryCacheKey, context) {
            lowResFile?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .size(384, 384)
                    .scale(Scale.FIT)
                    .precision(Precision.INEXACT)
                    .allowHardware(false)
                    .memoryCacheKey(effectiveThumbCacheKey)
                    .apply {
                        if (!placeholderMemoryCacheKey.isNullOrBlank()) {
                            placeholderMemoryCacheKey(MemoryCache.Key(placeholderMemoryCacheKey))
                        }
                    }
                    .memoryCachePolicy(CachePolicy.ENABLED)
                    .diskCachePolicy(CachePolicy.DISABLED)
                    .crossfade(false)
                    .build()
            }
        }

        var allowHardwareDecode by remember(fullCacheKey, imageData) { mutableStateOf(true) }
        val fullRequest = remember(
            fullCacheKey,
            imageData,
            viewerTargetPx,
            allowHardwareDecode,
            placeholderMemoryCacheKey,
            context
        ) {
            imageData?.let {
                ViewerImageCacheHelper.buildViewerPhotoRequest(
                    context = context,
                    data = it,
                    cacheKey = if (allowHardwareDecode) fullCacheKey else "${fullCacheKey}_sw",
                    targetPx = viewerTargetPx,
                    disableDiskCache = true,
                    allowHardware = allowHardwareDecode,
                    placeholderMemoryCacheKey = placeholderMemoryCacheKey
                )
            }
        }

        val payloadIdentity = remember(imageData) {
            if (imageData is ByteArray) System.identityHashCode(imageData) else imageData?.toString().orEmpty()
        }
        val initiallyMemoryCached = remember(fullCacheKey, payloadIdentity) {
            imageData != null && ViewerImageCacheHelper.hasViewerBitmapInMemory(context, fullCacheKey)
        }
        var fullLoaded by remember(fullCacheKey, payloadIdentity) { mutableStateOf(initiallyMemoryCached) }
        var resolvedInstantly by remember(fullCacheKey, payloadIdentity) { mutableStateOf(initiallyMemoryCached) }
        var isCoilLoading by remember(fullCacheKey, payloadIdentity) { mutableStateOf(fullRequest != null && !initiallyMemoryCached) }
        var coilErrorDetail by remember(fullCacheKey, payloadIdentity) { mutableStateOf<String?>(null) }
        var fallbackBitmap by remember(fullCacheKey, payloadIdentity) { mutableStateOf<Bitmap?>(null) }
        var didAttemptSafeFallback by remember(fullCacheKey, payloadIdentity) { mutableStateOf(false) }
        var didAttemptAutoRecover by remember(resetKey, payloadIdentity) { mutableStateOf(false) }
        var decodedImageW by remember(fullCacheKey, payloadIdentity) { mutableFloatStateOf(0f) }
        var decodedImageH by remember(fullCacheKey, payloadIdentity) { mutableFloatStateOf(0f) }
        var isGestureActive by remember(resetKey) { mutableStateOf(false) }

        val effectiveRegionUri = remember(localUriForRegion, imageData) {
            when {
                !localUriForRegion.isNullOrBlank() -> localUriForRegion
                imageData is File && imageData.exists() && imageData.length() > 0L -> Uri.fromFile(imageData).toString()
                else -> null
            }
        }
        var regionTile by remember(resetKey, effectiveRegionUri) { mutableStateOf<SharpRegionTile?>(null) }

        val combinedLoading = isExternalLoading || isCoilLoading
        val effectiveError = externalErrorMessage ?: coilErrorDetail
        val activeFallbackBitmap = fallbackBitmap?.takeIf { !it.isRecycled }
        val hasError = effectiveError != null || (!combinedLoading && fullRequest == null && activeFallbackBitmap == null)

        val logCanvasKey = fullCacheKey.hashCode().toUInt().toString(16)
        LaunchedEffect(
            logCanvasKey,
            payloadIdentity,
            isCurrentPage,
            isExternalLoading,
            externalErrorMessage != null,
            hasThumbnailPreview,
            fullRequest != null,
            fullLoaded
        ) {
            val dataType = when (imageData) {
                null -> "null"
                is File -> "File"
                is ByteArray -> "Bytes"
                is Uri -> "Uri"
                is String -> "Str"
                else -> imageData.javaClass.simpleName
            }
            Log.i(
                "TV_VIEWER_PERF",
                "canvasState key=$logCanvasKey cur=$isCurrentPage dataType=$dataType extLoad=$isExternalLoading extErr=${externalErrorMessage != null} hasThumb=$hasThumbnailPreview hasReq=${fullRequest != null} memCached=$initiallyMemoryCached fullLoaded=$fullLoaded errHiddenByThumb=${hasError && !combinedLoading && hasThumbnailPreview}"
            )
        }

        // Smooth 150ms fade reveal over an already-visible thumbnail without blur pop or blank flash;
        // memory-cached frames and thumbnail-less loads remain instant (0ms).
        val transitionMs = if (animationsEnabled && hasThumbnailPreview && !resolvedInstantly) 150 else 0
        val fullRevealAlpha by animateFloatAsState(
            targetValue = if (fullLoaded) 1f else 0f,
            animationSpec = tween(durationMillis = transitionMs, easing = FastOutSlowInEasing),
            label = "fullPhotoRevealAlpha"
        )

        // High-res 1:1 viewport-sharp region decode overlay when zoomed (> 1.55x) on current page only.
        // Waits until active gesture ends so dragging stays locked to 60–120 FPS with zero frame drops.
        LaunchedEffect(
            isCurrentPage,
            isScrollInProgress,
            isGestureActive,
            scale,
            offsetX,
            offsetY,
            effectiveRegionUri,
            isRotationPreview,
            hasError,
            containerWidthPx,
            containerHeightPx
        ) {
            if (!isCurrentPage || scale < 1.55f || isRotationPreview || hasError || effectiveRegionUri.isNullOrBlank()) {
                regionTile = null
                return@LaunchedEffect
            }
            if (isScrollInProgress || isGestureActive) {
                // Keep previous sharp tile visible while finger/pager moves; decode refreshed region on settle.
                return@LaunchedEffect
            }
            val targetUri = effectiveRegionUri
            val snapScale = scale
            val snapX = offsetX
            val snapY = offsetY
            delay(55L)
            val decoded = decodeCenterViewportRegion(
                context = context,
                uriStr = targetUri,
                scale = snapScale,
                offsetX = snapX,
                offsetY = snapY,
                containerW = containerWidthPx,
                containerH = containerHeightPx
            )
            if (targetUri == effectiveRegionUri && isCurrentPage && scale >= 1.55f && !hasError && decoded != null) {
                if (decodedImageW <= 0f || decodedImageH <= 0f) {
                    decodedImageW = decoded.dispW.toFloat()
                    decodedImageH = decoded.dispH.toFloat()
                }
                regionTile = decoded
            }
        }

        DisposableEffect(resetKey, fullCacheKey, effectiveRegionUri) {
            onDispose {
                regionTile = null
            }
        }
        DisposableEffect(resetKey, fullCacheKey) {
            onDispose {
                fallbackBitmap = null
            }
        }

        val heroFraction = (dismissDragY / 420f).coerceIn(0f, 1f)
        val heroScale = 1f - (heroFraction * 0.24f)

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(resetKey, isRotationPreview, containerWidthPx, containerHeightPx) {
                    detectTapGestures(
                        onTap = { onTap() },
                        onDoubleTap = { tapOffset ->
                            if (isRotationPreview) return@detectTapGestures
                            activeAnimJob?.cancel()
                            activeAnimJob = scope.launch {
                                val startScale = scale
                                val startX = offsetX
                                val startY = offsetY
                                val targetScale = PhotoCropMath.resolveDoubleTapTargetScale(startScale)
                                val (targetX, targetY) = MediaViewerMetadataHelper.computeDoubleTapTargetOffset(
                                    tapX = tapOffset.x,
                                    tapY = tapOffset.y,
                                    targetScale = targetScale,
                                    containerWidth = containerWidthPx,
                                    containerHeight = containerHeightPx,
                                    imageWidth = decodedImageW,
                                    imageHeight = decodedImageH
                                )
                                animate(
                                    initialValue = 0f,
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = TeleVaultTheme.FadeDurationMs)
                                ) { fraction, _ ->
                                    scale = startScale + (targetScale - startScale) * fraction
                                    offsetX = startX + (targetX - startX) * fraction
                                    offsetY = startY + (targetY - startY) * fraction
                                }
                            }
                        }
                    )
                }
                .pointerInput(resetKey, containerWidthPx, containerHeightPx, isRotationPreview) {
                    val touchSlopPx = viewConfiguration.touchSlop.coerceAtLeast(10f)
                    val dismissThresholdPx = (containerHeightPx * 0.14f).coerceIn(110f, 210f)
                    val swipeUpThresholdPx = (containerHeightPx * 0.11f).coerceIn(85f, 160f)
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var totalVerticalDelta = 0f
                        var totalHorizontalDelta = 0f
                        var verticalGestureLocked = false
                        var horizontalSwipeActive = false
                        var zoomGestureActive = false
                        var triggeredSwipeUp = false

                        try {
                            do {
                                val event = awaitPointerEvent()
                                val pressedCount = event.changes.count { it.pressed }
                                if (pressedCount > 1 || (zoomGestureActive && pressedCount >= 1) || scale > 1.01f) {
                                    if (!isRotationPreview) {
                                        if (!zoomGestureActive) {
                                            zoomGestureActive = true
                                            isGestureActive = true
                                        }
                                        activeAnimJob?.cancel()
                                        dismissDragY = 0f
                                        verticalGestureLocked = false
                                        horizontalSwipeActive = false
                                        val zoomChange = event.calculateZoom()
                                        val panChange = event.calculatePan()
                                        val centroid = event.calculateCentroid(useCurrent = false)
                                        val (newScale, cx, cy) = MediaViewerMetadataHelper.computeFocalPinchTransform(
                                            oldScale = scale,
                                            oldOffsetX = offsetX,
                                            oldOffsetY = offsetY,
                                            zoomChange = zoomChange,
                                            panChangeX = panChange.x,
                                            panChangeY = panChange.y,
                                            centroidX = centroid.x,
                                            centroidY = centroid.y,
                                            containerWidth = containerWidthPx,
                                            containerHeight = containerHeightPx,
                                            imageWidth = decodedImageW,
                                            imageHeight = decodedImageH
                                        )
                                        val (renderedW, _) = MediaViewerMetadataHelper.computeFitImageSize(
                                            imageWidth = decodedImageW,
                                            imageHeight = decodedImageH,
                                            containerWidth = containerWidthPx,
                                            containerHeight = containerHeightPx
                                        )
                                        val maxX = ((renderedW * newScale - containerWidthPx) * 0.5f).coerceAtLeast(0f)
                                        val atLeftEdge = offsetX >= maxX - 1.5f && panChange.x > 0.5f
                                        val atRightEdge = offsetX <= -maxX + 1.5f && panChange.x < -0.5f
                                        val isEdgePan = pressedCount == 1 && (atLeftEdge || atRightEdge)

                                        scale = newScale
                                        offsetX = cx
                                        offsetY = cy
                                        if (!isEdgePan) {
                                            event.changes.forEach { ch -> if (ch.positionChanged()) ch.consume() }
                                        }
                                    }
                                } else if (!isRotationPreview && pressedCount == 1 && !horizontalSwipeActive) {
                                    val change = event.changes.first()
                                    val delta = change.position - change.previousPosition
                                    totalVerticalDelta += delta.y
                                    totalHorizontalDelta += delta.x

                                    if (!verticalGestureLocked &&
                                        abs(totalHorizontalDelta) > touchSlopPx &&
                                        abs(totalHorizontalDelta) > abs(totalVerticalDelta) * 1.15f
                                    ) {
                                        horizontalSwipeActive = true
                                    } else if (!verticalGestureLocked &&
                                        abs(totalVerticalDelta) > touchSlopPx * 1.5f &&
                                        abs(totalVerticalDelta) > abs(totalHorizontalDelta) * 1.85f &&
                                        abs(totalHorizontalDelta) < touchSlopPx * 1.6f
                                    ) {
                                        verticalGestureLocked = true
                                        isGestureActive = true
                                    }

                                    if (verticalGestureLocked) {
                                        change.consume()
                                        if (totalVerticalDelta > 0f) {
                                            dismissDragY = totalVerticalDelta.coerceAtLeast(0f)
                                        } else if (totalVerticalDelta < -swipeUpThresholdPx && !triggeredSwipeUp) {
                                            triggeredSwipeUp = true
                                            onSwipeUpInfo()
                                        }
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            isGestureActive = false
                        }

                        // Snap near-1x float drift cleanly back to 1f so HorizontalPager never gets stuck locked.
                        if (scale <= 1.04f && (scale != 1f || offsetX != 0f || offsetY != 0f)) {
                            scale = 1f
                            offsetX = 0f
                            offsetY = 0f
                            onZoomChanged(false)
                        }

                        if (verticalGestureLocked && !triggeredSwipeUp) {
                            if (dismissDragY > dismissThresholdPx) {
                                activeAnimJob?.cancel()
                                activeAnimJob = scope.launch {
                                    val startY = dismissDragY
                                    animate(
                                        initialValue = startY,
                                        targetValue = containerHeightPx * 0.55f,
                                        animationSpec = tween(durationMillis = if (animationsEnabled) 150 else 0)
                                    ) { v, _ ->
                                        dismissDragY = v
                                    }
                                    onSwipeDownDismiss()
                                }
                            } else if (dismissDragY > 0f) {
                                activeAnimJob?.cancel()
                                activeAnimJob = scope.launch {
                                    val startY = dismissDragY
                                    animate(
                                        initialValue = startY,
                                        targetValue = 0f,
                                        animationSpec = tween(durationMillis = if (animationsEnabled) TeleVaultTheme.FadeDurationMs else 0)
                                    ) { v, _ ->
                                        dismissDragY = v
                                    }
                                }
                            }
                        }
                    }
                }
        ) {
            val transformModifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val effectiveScale = scale * heroScale
                    scaleX = effectiveScale
                    scaleY = effectiveScale
                    translationX = offsetX
                    translationY = offsetY + dismissDragY
                    rotationZ = inlinePreviewRotationDeg
                }

            // 0. Subtle non-blank fallback placeholder whenever neither a RAM thumbnail nor the full image
            // is ready to draw yet — prevents solid #000000 flashes during fast flings or State.Empty gaps.
            if (!fullLoaded && !hasError && lowResBitmap == null) {
                val placeholderAlpha = if (isCurrentPage && animationsEnabled) {
                    val pulse = rememberInfiniteTransition(label = "viewerPlaceholderPulse")
                    val animatedAlpha by pulse.animateFloat(
                        initialValue = 0.14f,
                        targetValue = 0.28f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "viewerPlaceholderAlpha"
                    )
                    animatedAlpha
                } else {
                    0.18f
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(96.dp)
                        .background(
                            color = palette.surfaceMuted.copy(alpha = placeholderAlpha),
                            shape = RoundedCornerShape(18.dp)
                        )
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Image,
                        contentDescription = null,
                        tint = palette.mutedText.copy(alpha = (placeholderAlpha * 2.2f).coerceAtMost(0.65f)),
                        modifier = Modifier.size(34.dp)
                    )
                }
            }

            // 1. Cached thumbnail visible immediately while full image decodes asynchronously.
            // Stays underneath until the full image crossfade completes (no blank flash).
            if (hasThumbnailPreview && (fullRevealAlpha < 0.99f || hasError)) {
                val basePreviewMod = if (hasError) {
                    // Never allow zooming into a tiny thumbnail preview when original is unavailable
                    Modifier.fillMaxSize()
                } else {
                    transformModifier
                }
                val previewMod = basePreviewMod
                // Draw an already-decoded in-memory bitmap synchronously on frame 0 to prevent black flashes;
                // only fall back to AsyncImage when no thumbnail bitmap is in memory yet.
                if (lowResBitmap != null) {
                    Image(
                        bitmap = lowResBitmap.asImageBitmap(),
                        contentDescription = if (hasError) "$contentDescription (thumbnail)" else null,
                        contentScale = ContentScale.Fit,
                        modifier = previewMod
                    )
                } else if (lowResRequest != null) {
                    AsyncImage(
                        model = lowResRequest,
                        contentDescription = if (hasError) "$contentDescription (thumbnail)" else null,
                        contentScale = ContentScale.Fit,
                        modifier = previewMod
                    )
                }
            }

            // 2. Full-resolution Coil image (or safe software-decoded fallback bitmap)
            val fullImageTransformModifier = transformModifier.graphicsLayer {
                alpha = when {
                    resolvedInstantly -> if (fullLoaded) 1f else 0f
                    lowResBitmap == null && !placeholderMemoryCacheKey.isNullOrBlank() -> 1f
                    !hasThumbnailPreview -> 1f
                    else -> fullRevealAlpha
                }
            }
            if (activeFallbackBitmap != null) {
                LaunchedEffect(activeFallbackBitmap) {
                    if (activeFallbackBitmap.width > 0 && activeFallbackBitmap.height > 0) {
                        decodedImageW = activeFallbackBitmap.width.toFloat()
                        decodedImageH = activeFallbackBitmap.height.toFloat()
                    }
                }
                Image(
                    bitmap = activeFallbackBitmap.asImageBitmap(),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Fit,
                    modifier = fullImageTransformModifier
                )
            } else if (fullRequest != null && externalErrorMessage == null) {
                key(fullCacheKey, payloadIdentity) {
                    val coilStartMs = remember(fullCacheKey, payloadIdentity, allowHardwareDecode) {
                        SystemClock.elapsedRealtime()
                    }
                    AsyncImage(
                        model = fullRequest,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Fit,
                        onLoading = {
                            if (!fullLoaded) {
                                isCoilLoading = true
                                coilErrorDetail = null
                            }
                            Log.i(
                                "TV_VIEWER_PERF",
                                "coilFullLoad=START key=$logCanvasKey cur=$isCurrentPage hw=$allowHardwareDecode hasThumb=$hasThumbnailPreview fullLoaded=$fullLoaded"
                            )
                        },
                        onSuccess = { successState ->
                            val dr = successState.result.drawable
                            if (dr.intrinsicWidth > 0 && dr.intrinsicHeight > 0) {
                                decodedImageW = dr.intrinsicWidth.toFloat()
                                decodedImageH = dr.intrinsicHeight.toFloat()
                            }
                            if (successState.result.dataSource == DataSource.MEMORY_CACHE) {
                                resolvedInstantly = true
                            }
                            isCoilLoading = false
                            fullLoaded = true
                            coilErrorDetail = null
                            Log.i(
                                "TV_VIEWER_PERF",
                                "coilFullLoad=OK key=$logCanvasKey cur=$isCurrentPage src=${successState.result.dataSource} size=${dr.intrinsicWidth}x${dr.intrinsicHeight} hw=$allowHardwareDecode hasThumb=$hasThumbnailPreview ms=${SystemClock.elapsedRealtime() - coilStartMs}"
                            )
                        },
                        onError = { errorResult ->
                            val throwable = errorResult.result.throwable
                            Log.e(
                                "TV_VIEWER_PERF",
                                "coilFullLoad=FAIL key=$logCanvasKey cur=$isCurrentPage err=${throwable.javaClass.simpleName} cause=${throwable.cause?.javaClass?.simpleName} hw=$allowHardwareDecode hasThumb=$hasThumbnailPreview ms=${SystemClock.elapsedRealtime() - coilStartMs}"
                            )
                            Log.e(
                                "SubsampledPhotoCanvas",
                                "Image load failed for '$contentDescription' (key=$fullCacheKey, hw=$allowHardwareDecode): ${throwable.message}",
                                throwable
                            )
                            val isMissingOrUriError = throwable is java.io.FileNotFoundException ||
                                throwable is SecurityException ||
                                throwable.cause is java.io.FileNotFoundException ||
                                throwable.cause is SecurityException
                            if (isMissingOrUriError && onAutoRecover != null && !didAttemptAutoRecover) {
                                didAttemptAutoRecover = true
                                isCoilLoading = true
                                coilErrorDetail = null
                                onAutoRecover()
                            } else if (!isMissingOrUriError && allowHardwareDecode) {
                                allowHardwareDecode = false
                                isCoilLoading = true
                            } else if (!isMissingOrUriError && !didAttemptSafeFallback && imageData != null) {
                                didAttemptSafeFallback = true
                                isCoilLoading = true
                                coilErrorDetail = null
                                scope.launch {
                                    val rescued = try {
                                        ResilientImageDecoder.decodePayloadSafely(
                                            context = context,
                                            payload = imageData,
                                            targetMaxPx = viewerTargetPx
                                        )
                                    } catch (ce: CancellationException) {
                                        isCoilLoading = false
                                        throw ce
                                    } catch (_: Throwable) {
                                        null
                                    }
                                    if (rescued != null && !rescued.isRecycled) {
                                        fallbackBitmap = rescued
                                        fullLoaded = true
                                        coilErrorDetail = null
                                        Log.i("TV_VIEWER_PERF", "coilFallback=OK key=$logCanvasKey size=${rescued.width}x${rescued.height}")
                                    } else {
                                        coilErrorDetail = "Unable to display original image"
                                        Log.e("TV_VIEWER_PERF", "coilFallback=FAIL key=$logCanvasKey errSuppressedByThumb=$hasThumbnailPreview")
                                    }
                                    isCoilLoading = false
                                }
                            } else {
                                isCoilLoading = false
                                coilErrorDetail = if (isMissingOrUriError) {
                                    "Original image unavailable"
                                } else {
                                    "Unable to display original image"
                                }
                                Log.e("TV_VIEWER_PERF", "coilFullLoad=TERMINAL_ERR key=$logCanvasKey missingOrUri=$isMissingOrUriError errSuppressedByThumb=$hasThumbnailPreview")
                            }
                        },
                        modifier = fullImageTransformModifier
                    )
                }
            }

            // 3. Sharp 1:1 viewport-resolution region decode overlay at zoom >= 1.55x
            val activeSharpTile = regionTile?.takeIf { !it.bitmap.isRecycled }
            if (isCurrentPage && activeSharpTile != null && scale >= 1.55f && !isRotationPreview) {
                val sharpImageBitmap = remember(activeSharpTile.bitmap) { activeSharpTile.bitmap.asImageBitmap() }
                Canvas(
                    modifier = transformModifier
                ) {
                    val (fitW, fitH) = MediaViewerMetadataHelper.computeFitImageSize(
                        imageWidth = activeSharpTile.dispW.toFloat(),
                        imageHeight = activeSharpTile.dispH.toFloat(),
                        containerWidth = size.width,
                        containerHeight = size.height
                    )
                    val imgOriginX = (size.width - fitW) * 0.5f
                    val imgOriginY = (size.height - fitH) * 0.5f
                    val normL = activeSharpTile.displayRect.left.toFloat() / activeSharpTile.dispW.toFloat()
                    val normT = activeSharpTile.displayRect.top.toFloat() / activeSharpTile.dispH.toFloat()
                    val normR = activeSharpTile.displayRect.right.toFloat() / activeSharpTile.dispW.toFloat()
                    val normB = activeSharpTile.displayRect.bottom.toFloat() / activeSharpTile.dispH.toFloat()
                    val dstX = (imgOriginX + normL * fitW).roundToInt()
                    val dstY = (imgOriginY + normT * fitH).roundToInt()
                    val dstW = ((normR - normL) * fitW).roundToInt().coerceAtLeast(1)
                    val dstH = ((normB - normT) * fitH).roundToInt().coerceAtLeast(1)
                    drawImage(
                        image = sharpImageBitmap,
                        dstOffset = IntOffset(dstX, dstY),
                        dstSize = IntSize(dstW, dstH),
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.High
                    )
                }
            }

            // Never cover a valid cached preview with modal error cards, cloud messages, or emojis.
            if (hasError && !combinedLoading && !hasThumbnailPreview) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(18.dp),
                    modifier = Modifier
                        .widthIn(max = 260.dp)
                        .padding(horizontal = 24.dp)
                        .testTag("viewer_photo_error_box")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BrokenImage,
                            contentDescription = "Image unavailable",
                            tint = palette.mutedText,
                            modifier = Modifier.size(34.dp)
                        )
                        if (onRetry != null || onOpenExternal != null) {
                            Spacer(Modifier.height(14.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (onRetry != null) {
                                    NeuPillButton(
                                        onClick = {
                                            coilErrorDetail = null
                                            fullLoaded = false
                                            allowHardwareDecode = true
                                            didAttemptAutoRecover = false
                                            onRetry()
                                        },
                                        isAccent = true,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("viewer_photo_retry")
                                    ) {
                                        Text(
                                            text = "Retry",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.onAccent
                                        )
                                    }
                                }
                                if (onOpenExternal != null) {
                                    NeuPillButton(
                                        onClick = onOpenExternal,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("viewer_photo_open_with")
                                    ) {
                                        Text(
                                            text = "Open with",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.text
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

internal data class SharpRegionTile(
    val bitmap: Bitmap,
    val dispW: Int,
    val dispH: Int,
    val displayRect: Rect
)

private suspend fun decodeCenterViewportRegion(
    context: Context,
    uriStr: String,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    containerW: Float,
    containerH: Float
): SharpRegionTile? = withContext(Dispatchers.IO) {
    val uri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return@withContext null
    var ownedTempFile: File? = null
    try {
        val backingFile: File? = if (uri.scheme.equals("file", ignoreCase = true)) {
            uri.path?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        } else {
            null
        }

        if (backingFile != null) {
            return@withContext decodeRegionFromFile(
                file = backingFile,
                scale = scale,
                offsetX = offsetX,
                offsetY = offsetY,
                containerW = containerW,
                containerH = containerH
            )
        }

        // Fast zero-copy path for MediaStore/FileProvider content URIs
        val pfdDecoded = runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val fd = pfd.fileDescriptor ?: return@use null
                if (!fd.valid()) return@use null
                val orient = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ExifInterface(stream).getAttributeInt(
                            ExifInterface.TAG_ORIENTATION,
                            ExifInterface.ORIENTATION_NORMAL
                        )
                    }
                }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
                val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFileDescriptor(fd, null, boundsOpts)
                val rawW = boundsOpts.outWidth
                val rawH = boundsOpts.outHeight
                if (rawW <= 1280 && rawH <= 1280) return@use null
                @Suppress("DEPRECATION")
                val decoder = BitmapRegionDecoder.newInstance(fd, false) ?: return@use null
                try {
                    decodeRegionRectWithDecoder(
                        decoder = decoder,
                        rawW = rawW,
                        rawH = rawH,
                        exifOrientation = orient,
                        scale = scale,
                        offsetX = offsetX,
                        offsetY = offsetY,
                        containerW = containerW,
                        containerH = containerH
                    )
                } finally {
                    decoder.recycle()
                }
            }
        }.getOrNull()
        if (pfdDecoded != null) return@withContext pfdDecoded

        // Unique scoped temp-file fallback for stream-only SAF documents (never shared across pages)
        val dir = File(context.cacheDir, "viewer_region_tmp").apply { mkdirs() }
        val tmp = File.createTempFile("reg_", ".tmp", dir).also { ownedTempFile = it }
        val copied = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { out ->
                    input.copyTo(out)
                    out.flush()
                }
                tmp.exists() && tmp.length() > 0L
            } ?: false
        }.getOrDefault(false)
        if (!copied) return@withContext null

        decodeRegionFromFile(
            file = tmp,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            containerW = containerW,
            containerH = containerH
        )
    } catch (_: Throwable) {
        null
    } finally {
        runCatching { ownedTempFile?.delete() }
    }
}

private fun decodeRegionFromFile(
    file: File,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    containerW: Float,
    containerH: Float
): SharpRegionTile? {
    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
    val rawW = boundsOpts.outWidth
    val rawH = boundsOpts.outHeight
    if (rawW <= 1280 && rawH <= 1280) return null

    val orient = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    @Suppress("DEPRECATION")
    val decoder = BitmapRegionDecoder.newInstance(file.absolutePath, false) ?: return null
    return try {
        decodeRegionRectWithDecoder(
            decoder = decoder,
            rawW = rawW,
            rawH = rawH,
            exifOrientation = orient,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            containerW = containerW,
            containerH = containerH
        )
    } finally {
        decoder.recycle()
    }
}

internal data class RegionDecodePlan(
    val dispW: Int,
    val dispH: Int,
    val displayRect: Rect,
    val rawRect: Rect
)

internal object RegionDecodeGeometry {

    fun isSwappedOrientation(exifOrientation: Int): Boolean =
        exifOrientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            exifOrientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            exifOrientation == ExifInterface.ORIENTATION_TRANSVERSE

    /**
     * Computes exact pixel-aligned source crop rectangles using the true `ContentScale.Fit`
     * rendered dimensions inside `(containerW, containerH)` and maps display coordinates back
     * into raw sensor coordinates for EXIF-oriented `BitmapRegionDecoder` decoding.
     */
    fun computePlan(
        rawW: Int,
        rawH: Int,
        exifOrientation: Int,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        containerW: Float,
        containerH: Float
    ): RegionDecodePlan? {
        if (rawW <= 0 || rawH <= 0 || containerW <= 0f || containerH <= 0f || scale <= 0f) {
            return null
        }
        val swapped = isSwappedOrientation(exifOrientation)
        val dispW = if (swapped) rawH else rawW
        val dispH = if (swapped) rawW else rawH

        val fitScale = min(containerW / dispW.toFloat(), containerH / dispH.toFloat())
        val renderedW = (dispW * fitScale).coerceAtLeast(1f)
        val renderedH = (dispH * fitScale).coerceAtLeast(1f)

        val normCenterX = (0.5f - (offsetX / (renderedW * scale))).coerceIn(0.02f, 0.98f)
        val normCenterY = (0.5f - (offsetY / (renderedH * scale))).coerceIn(0.02f, 0.98f)
        val halfSpanX = (0.575f * containerW / (renderedW * scale)).coerceIn(0.05f, 0.5f)
        val halfSpanY = (0.575f * containerH / (renderedH * scale)).coerceIn(0.05f, 0.5f)

        val dl = ((normCenterX - halfSpanX) * dispW).roundToInt().coerceIn(0, (dispW - 64).coerceAtLeast(0))
        val dt = ((normCenterY - halfSpanY) * dispH).roundToInt().coerceIn(0, (dispH - 64).coerceAtLeast(0))
        val dr = ((normCenterX + halfSpanX) * dispW).roundToInt().coerceIn((dl + 64).coerceAtMost(dispW), dispW)
        val db = ((normCenterY + halfSpanY) * dispH).roundToInt().coerceIn((dt + 64).coerceAtMost(dispH), dispH)

        val dispRect = Rect(dl, dt, dr, db)
        val rawRect = when (exifOrientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL ->
                Rect(rawW - dr, dt, rawW - dl, db)
            ExifInterface.ORIENTATION_ROTATE_180 ->
                Rect(rawW - dr, rawH - db, rawW - dl, rawH - dt)
            ExifInterface.ORIENTATION_FLIP_VERTICAL ->
                Rect(dl, rawH - db, dr, rawH - dt)
            ExifInterface.ORIENTATION_ROTATE_90 ->
                Rect(dt, rawH - dr, db, rawH - dl)
            ExifInterface.ORIENTATION_ROTATE_270 ->
                Rect(rawW - db, dl, rawW - dt, dr)
            ExifInterface.ORIENTATION_TRANSPOSE ->
                Rect(dt, dl, db, dr)
            ExifInterface.ORIENTATION_TRANSVERSE ->
                Rect(rawW - db, rawH - dr, rawW - dt, rawH - dl)
            else ->
                Rect(dl, dt, dr, db)
        }
        val safeRaw = Rect(
            rawRect.left.coerceIn(0, (rawW - 1).coerceAtLeast(0)),
            rawRect.top.coerceIn(0, (rawH - 1).coerceAtLeast(0)),
            rawRect.right.coerceIn(1, rawW),
            rawRect.bottom.coerceIn(1, rawH)
        )
        if (safeRaw.width() <= 0 || safeRaw.height() <= 0) return null
        return RegionDecodePlan(dispW = dispW, dispH = dispH, displayRect = dispRect, rawRect = safeRaw)
    }

    fun applyExifOrientation(bitmap: Bitmap, exifOrientation: Int): Bitmap {
        val matrix = Matrix()
        when (exifOrientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return runCatching {
            val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
            rotated
        }.getOrDefault(bitmap)
    }
}

private fun decodeRegionRectWithDecoder(
    decoder: BitmapRegionDecoder,
    rawW: Int,
    rawH: Int,
    exifOrientation: Int,
    scale: Float,
    offsetX: Float,
    offsetY: Float,
    containerW: Float,
    containerH: Float
): SharpRegionTile? {
    val plan = RegionDecodeGeometry.computePlan(
        rawW = rawW,
        rawH = rawH,
        exifOrientation = exifOrientation,
        scale = scale,
        offsetX = offsetX,
        offsetY = offsetY,
        containerW = containerW,
        containerH = containerH
    ) ?: return null

    // Decode at true viewport resolution (up to 2400px max side) without shrinking back onto a
    // full-aspect 2048px canvas — preserves genuine 1:1 sensor sharpness at 2x–6x deep zoom!
    val targetViewportMaxPx = max(containerW, containerH).roundToInt().coerceIn(1440, 2400)
    var sample = 1
    while (max(plan.rawRect.width() / sample, plan.rawRect.height() / sample) > targetViewportMaxPx) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    val rawRegionBmp = decoder.decodeRegion(plan.rawRect, opts) ?: return null
    val orientedRegionBmp = RegionDecodeGeometry.applyExifOrientation(rawRegionBmp, exifOrientation)
    if (orientedRegionBmp.isRecycled || orientedRegionBmp.width <= 0 || orientedRegionBmp.height <= 0) {
        return null
    }
    return SharpRegionTile(
        bitmap = orientedRegionBmp,
        dispW = plan.dispW,
        dispH = plan.dispH,
        displayRect = plan.displayRect
    )
}
