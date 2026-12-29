package com.example.ui.transfer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.core.util.HashUtils
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.RobotoFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sin

enum class PaperPlaneDirection {
    DOWNLOAD,
    UPLOAD
}

enum class PaperPlaneStatus {
    IN_PROGRESS,
    SUCCEEDED,
    FAILED
}

data class TransferLaunchEvent(
    val id: Long,
    val direction: PaperPlaneDirection,
    val label: String,
    val thumbnailModel: Any? = null
)

data class TransferOriginPoint(
    val x: Float,
    val y: Float,
    val thumbnailModel: Any? = null
)

/**
 * Lightweight tracker capturing the window center of the last tapped thumbnail or file icon
 * so the paper plane animation originates right where the user initiated the transfer.
 */
class TransferOriginTracker {
    private val lastOrigin = AtomicReference<TransferOriginPoint?>(null)

    fun record(x: Float, y: Float, thumbnailModel: Any? = null) {
        if (x.isFinite() && y.isFinite()) {
            lastOrigin.set(TransferOriginPoint(x, y, thumbnailModel))
        }
    }

    fun consumeOrNull(): TransferOriginPoint? = lastOrigin.getAndSet(null)
    fun peek(): TransferOriginPoint? = lastOrigin.get()
}

val LocalTransferOriginTracker = staticCompositionLocalOf { TransferOriginTracker() }

data class CombinedTransferBatchState(
    val progress: Float,
    val status: PaperPlaneStatus,
    val activeCount: Int,
    val hasAny: Boolean
)

/**
 * Pure geometry, easing, and batch progress helpers for the Paper Plane Transfer animation.
 * Kept framework-agnostic so JVM unit tests can validate every curve and timing invariant.
 */
object PaperPlaneMath {
    const val THUMB_END_MS = 350f
    const val FLIGHT_START_MS = 350f
    const val FLIGHT_END_MS = 1600f
    const val BUTTON_SCALE_IN_MS = 300f
    const val BOUNCE_START_MS = 1500f
    const val BOUNCE_END_MS = 1800f
    const val PILL_SHOW_MS = 1600f
    const val AUTO_HIDE_DELAY_MS = 3_000L
    const val REVEAL_DURATION_MS = 500
    const val TRAIL_DOT_COUNT = 15
    const val TRAIL_DOT_STEP = 0.028f

    const val THUMB_BASE_DP = 48f
    const val PLANE_BASE_DP = 42f
    const val PLANE_PEAK_DP = 60f
    const val FLOATING_BUTTON_DP = 56f
    const val FLOATING_BUTTON_END_MARGIN_DP = 16f
    const val RING_STROKE_DP = 4f
    const val DOWNLOAD_CONTROL_ABOVE_DP = 94f
    const val UPLOAD_CONTROL_ABOVE_DP = 300f

    /** Cubic smooth-step easing: 3t² - 2t³ clamped to [0, 1]. */
    fun smoothStep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /** Thumbnail lift & shrink curve for 0–350 ms: 1 + 0.25·sin(k·π) - 0.55·k. */
    fun thumbnailScale(k: Float): Float {
        val c = k.coerceIn(0f, 1f)
        return (1f + 0.25f * sin(c * PI.toFloat()) - 0.55f * c).coerceAtLeast(0.1f)
    }

    /**
     * Paper plane size in dp across flight progress [flightT] in [0, 1]:
     * starts at 42dp, swells to 60dp mid-flight, shrinks by 55% over the last quarter.
     */
    fun planeSizeDp(flightT: Float): Float {
        val t = flightT.coerceIn(0f, 1f)
        val swell = PLANE_BASE_DP + (PLANE_PEAK_DP - PLANE_BASE_DP) * sin(t * PI.toFloat())
        val endShrink = if (t > 0.75f) {
            val q = (t - 0.75f) / 0.25f
            1f - 0.55f * q
        } else {
            1f
        }
        return (swell * endShrink).coerceAtLeast(10f)
    }

    /** Evaluates a quadratic Bezier curve at parameter [t] in [0, 1]. */
    fun bezierPoint(p0: Offset, p1: Offset, p2: Offset, t: Float): Offset {
        val u = 1f - t
        val x = u * u * p0.x + 2f * u * t * p1.x + t * t * p2.x
        val y = u * u * p0.y + 2f * u * t * p1.y + t * t * p2.y
        return Offset(x, y)
    }

    /** Tangent angle in radians along a quadratic Bezier curve at [t]. */
    fun bezierTangentAngleRad(p0: Offset, p1: Offset, p2: Offset, t: Float): Float {
        val u = 1f - t
        val dx = 2f * u * (p1.x - p0.x) + 2f * t * (p2.x - p1.x)
        val dy = 2f * u * (p1.y - p0.y) + 2f * t * (p2.y - p1.y)
        return atan2(dy, dx)
    }

    /** Floating circular button scale across elapsed ms: scales in 0–300ms, bounces to 120% at 1500–1800ms. */
    fun floatingButtonScale(elapsedMs: Float): Float = when {
        elapsedMs <= 0f -> 0f
        elapsedMs < BUTTON_SCALE_IN_MS -> smoothStep(elapsedMs / BUTTON_SCALE_IN_MS)
        elapsedMs in BOUNCE_START_MS..BOUNCE_END_MS -> {
            val u = (elapsedMs - BOUNCE_START_MS) / (BOUNCE_END_MS - BOUNCE_START_MS)
            1f + 0.20f * sin(u * PI.toFloat())
        }
        else -> 1f
    }

    /** Trail dot radius in dp from 3.0dp (closest) down to 0.5dp (oldest). */
    fun trailDotRadiusDp(dotIndex: Int): Float {
        if (TRAIL_DOT_COUNT <= 1) return 3f
        val f = dotIndex.coerceIn(0, TRAIL_DOT_COUNT - 1).toFloat() / (TRAIL_DOT_COUNT - 1).toFloat()
        return 3.0f - (2.5f * f)
    }

    fun computeControlPoint(
        start: Offset,
        direction: PaperPlaneDirection,
        containerWidthPx: Float,
        edgeInsetPx: Float,
        downloadAbovePx: Float,
        uploadAbovePx: Float
    ): Offset = when (direction) {
        PaperPlaneDirection.DOWNLOAD -> Offset(
            x = (containerWidthPx - edgeInsetPx).coerceAtLeast(start.x),
            y = (start.y - downloadAbovePx).coerceAtLeast(edgeInsetPx)
        )
        PaperPlaneDirection.UPLOAD -> Offset(
            x = edgeInsetPx.coerceAtMost(containerWidthPx),
            y = (start.y - uploadAbovePx).coerceAtLeast(edgeInsetPx)
        )
    }

    fun pillLabel(direction: PaperPlaneDirection, status: PaperPlaneStatus): String = when (status) {
        PaperPlaneStatus.FAILED -> "Failed"
        PaperPlaneStatus.SUCCEEDED -> if (direction == PaperPlaneDirection.DOWNLOAD) "Saved to phone" else "Backed up to cloud"
        PaperPlaneStatus.IN_PROGRESS -> if (direction == PaperPlaneDirection.DOWNLOAD) "Downloading…" else "Uploading…"
    }

    /**
     * Combines real transfer state across the active batch for [direction] using TeleVault's
     * single-source-of-truth Room / StateFlow records (never simulated progress).
     */
    fun computeBatchState(
        direction: PaperPlaneDirection,
        pendingUploads: List<PendingUploadEntity>,
        transferRecords: List<TransferRecordEntity>,
        uploadProgressMap: Map<String, Float>,
        batchStartedAtMs: Long
    ): CombinedTransferBatchState {
        val targetDir = if (direction == PaperPlaneDirection.DOWNLOAD) {
            TransferDirection.DOWNLOAD.name
        } else {
            TransferDirection.UPLOAD.name
        }
        val relevantRecords = transferRecords.filter { rec ->
            rec.direction == targetDir &&
                (rec.updatedAt >= batchStartedAtMs - 1_500L ||
                    rec.status == TransferStatus.ACTIVE.name ||
                    rec.status == TransferStatus.INITIALIZING.name ||
                    rec.status == TransferStatus.PENDING.name ||
                    rec.status == TransferStatus.RETRYING.name ||
                    rec.status == TransferStatus.WAITING_FOR_NETWORK.name ||
                    rec.status == TransferStatus.PAUSED.name)
        }
        val relevantUploads = if (direction == PaperPlaneDirection.UPLOAD) {
            pendingUploads.filter { up ->
                up.createdAt >= batchStartedAtMs - 1_500L ||
                    up.status == SyncStatus.UPLOADING.name ||
                    up.status == SyncStatus.PENDING.name
            }
        } else {
            emptyList()
        }

        if (relevantRecords.isEmpty() && relevantUploads.isEmpty()) {
            return CombinedTransferBatchState(
                progress = 0f,
                status = PaperPlaneStatus.IN_PROGRESS,
                activeCount = 0,
                hasAny = false
            )
        }

        var activeCount = 0
        var failedCount = 0
        var completedCount = 0
        var weightedDone = 0.0
        var weightedTotal = 0.0

        val seenUploadIds = HashSet<String>(relevantUploads.size)
        for (up in relevantUploads) {
            seenUploadIds.add(up.uploadId)
            val total = up.fileSize.coerceAtLeast(1L).toDouble()
            val liveFrac = uploadProgressMap[up.uploadId]?.coerceIn(0f, 1f)?.toDouble()
            when (up.status) {
                SyncStatus.FAILED.name -> {
                    failedCount++
                    weightedTotal += total
                }
                SyncStatus.SYNCED.name -> {
                    completedCount++
                    weightedTotal += total
                    weightedDone += total
                }
                else -> {
                    activeCount++
                    weightedTotal += total
                    val doneBytes = liveFrac?.let { it * total }
                        ?: up.bytesUploaded.coerceIn(0L, up.fileSize.coerceAtLeast(0L)).toDouble()
                    weightedDone += doneBytes
                }
            }
        }

        for (rec in relevantRecords) {
            val matchedPending = rec.fileInternalId in seenUploadIds ||
                rec.transferId in seenUploadIds ||
                rec.transferId.removePrefix("up_") in seenUploadIds
            if (direction == PaperPlaneDirection.UPLOAD && matchedPending) {
                continue
            }
            val total = rec.totalBytes.coerceAtLeast(1L).toDouble()
            when (rec.status) {
                TransferStatus.FAILED.name -> {
                    failedCount++
                    weightedTotal += total
                }
                TransferStatus.COMPLETED.name -> {
                    completedCount++
                    weightedTotal += total
                    weightedDone += total
                }
                TransferStatus.CANCELLED.name -> Unit
                else -> {
                    activeCount++
                    weightedTotal += total
                    weightedDone += rec.transferredBytes.coerceIn(0L, rec.totalBytes.coerceAtLeast(0L)).toDouble()
                }
            }
        }

        val status = when {
            activeCount > 0 -> PaperPlaneStatus.IN_PROGRESS
            failedCount > 0 -> PaperPlaneStatus.FAILED
            completedCount > 0 -> PaperPlaneStatus.SUCCEEDED
            else -> PaperPlaneStatus.IN_PROGRESS
        }
        val combinedProgress = if (status == PaperPlaneStatus.SUCCEEDED) {
            1f
        } else if (weightedTotal > 0.0) {
            (weightedDone / weightedTotal).toFloat().coerceIn(0f, 1f)
        } else {
            0f
        }
        return CombinedTransferBatchState(
            progress = combinedProgress,
            status = status,
            activeCount = activeCount,
            hasAny = (activeCount + failedCount + completedCount) > 0
        )
    }

    // Exact normalized wing & fold polygons (nose pointing right)
    val TopWing = arrayOf(
        0.7f to 0.0f,
        -0.6f to -0.5f,
        -0.3f to 0.0f
    )
    val BottomWing = arrayOf(
        0.7f to 0.0f,
        -0.3f to 0.0f,
        -0.6f to 0.5f
    )
    val FoldWing = arrayOf(
        -0.3f to 0.0f,
        -0.45f to 0.2f,
        0.7f to 0.0f
    )
}

@Composable
fun PaperPlaneTransferOverlay(
    launchEvent: TransferLaunchEvent?,
    pendingUploads: List<PendingUploadEntity>,
    transferRecords: List<TransferRecordEntity>,
    uploadProgressMap: Map<String, Float>,
    themePreference: ThemePreference,
    bottomClearance: Dp,
    onOpenTransfers: () -> Unit,
    modifier: Modifier = Modifier,
    visible: Boolean = true
) {
    val colors = TeleVaultTheme.colors
    val tokens = TeleVaultTheme.paperPlaneColorsFor(colors, themePreference)
    val animationsEnabled = LocalAnimationsEnabled.current
    val originTracker = LocalTransferOriginTracker.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var activeEvent by remember { mutableStateOf<TransferLaunchEvent?>(null) }
    var activeOrigin by remember { mutableStateOf<TransferOriginPoint?>(null) }
    var batchStartMs by remember { mutableLongStateOf(0L) }
    var showOverlay by remember { mutableStateOf(false) }

    val elapsedMsAnim = remember { Animatable(0f) }
    val revealProgress = remember { Animatable(0f) }
    var isRevealing by remember { mutableStateOf(false) }

    LaunchedEffect(visible) {
        if (!visible && !isRevealing) {
            showOverlay = false
            activeEvent = null
        }
    }

    val batchState = remember(activeEvent, pendingUploads, transferRecords, uploadProgressMap, batchStartMs) {
        val evt = activeEvent ?: return@remember CombinedTransferBatchState(0f, PaperPlaneStatus.IN_PROGRESS, 0, false)
        PaperPlaneMath.computeBatchState(
            direction = evt.direction,
            pendingUploads = pendingUploads,
            transferRecords = transferRecords,
            uploadProgressMap = uploadProgressMap,
            batchStartedAtMs = batchStartMs
        )
    }

    LaunchedEffect(launchEvent?.id) {
        val evt = launchEvent ?: return@LaunchedEffect
        val capturedOrigin = originTracker.consumeOrNull()
        activeEvent = evt
        activeOrigin = capturedOrigin
        batchStartMs = System.currentTimeMillis()
        showOverlay = true
        if (!animationsEnabled) {
            elapsedMsAnim.snapTo(PaperPlaneMath.BOUNCE_END_MS + 1f)
        } else {
            elapsedMsAnim.snapTo(0f)
            elapsedMsAnim.animateTo(
                targetValue = PaperPlaneMath.BOUNCE_END_MS + 1f,
                animationSpec = tween(
                    durationMillis = (PaperPlaneMath.BOUNCE_END_MS + 1f).toInt(),
                    easing = LinearEasing
                )
            )
        }
    }

    // Auto-hide 3 seconds after batch completion when not opening Transfers
    LaunchedEffect(showOverlay, batchState.status, batchState.hasAny, isRevealing) {
        if (showOverlay && !isRevealing && batchState.hasAny && batchState.status == PaperPlaneStatus.SUCCEEDED) {
            delay(PaperPlaneMath.AUTO_HIDE_DELAY_MS)
            showOverlay = false
            activeEvent = null
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        val evt = activeEvent
        if (visible && showOverlay && evt != null && containerSize.width > 0 && containerSize.height > 0) {
            val wPx = containerSize.width.toFloat()
            val hPx = containerSize.height.toFloat()
            val btnSizePx = with(density) { PaperPlaneMath.FLOATING_BUTTON_DP.dp.toPx() }
            val endMarginPx = with(density) { PaperPlaneMath.FLOATING_BUTTON_END_MARGIN_DP.dp.toPx() }
            val bottomPx = with(density) { bottomClearance.toPx() }
            val targetCenter = Offset(
                x = wPx - endMarginPx - btnSizePx / 2f,
                y = (hPx - bottomPx - btnSizePx / 2f).coerceAtLeast(btnSizePx)
            )
            val startCenter = activeOrigin?.let {
                Offset(it.x.coerceIn(24f, wPx - 24f), it.y.coerceIn(80f, hPx - 80f))
            } ?: if (evt.direction == PaperPlaneDirection.DOWNLOAD) {
                Offset(wPx * 0.22f, hPx * 0.36f)
            } else {
                Offset(wPx * 0.50f, hPx * 0.52f)
            }
            val controlPt = PaperPlaneMath.computeControlPoint(
                start = startCenter,
                direction = evt.direction,
                containerWidthPx = wPx,
                edgeInsetPx = with(density) { 18.dp.toPx() },
                downloadAbovePx = with(density) { PaperPlaneMath.DOWNLOAD_CONTROL_ABOVE_DP.dp.toPx() },
                uploadAbovePx = with(density) { PaperPlaneMath.UPLOAD_CONTROL_ABOVE_DP.dp.toPx() }
            )

            val elapsed = elapsedMsAnim.value
            val thumbModel = evt.thumbnailModel ?: activeOrigin?.thumbnailModel

            // 1. 0–350 ms thumbnail lift & shrink copy (skipped under reduced motion)
            if (animationsEnabled && elapsed < PaperPlaneMath.THUMB_END_MS) {
                val k = (elapsed / PaperPlaneMath.THUMB_END_MS).coerceIn(0f, 1f)
                val thumbScale = PaperPlaneMath.thumbnailScale(k)
                val thumbPx = with(density) { PaperPlaneMath.THUMB_BASE_DP.dp.toPx() }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .graphicsLayer {
                            translationX = startCenter.x - thumbPx / 2f
                            translationY = startCenter.y - thumbPx / 2f
                            scaleX = thumbScale
                            scaleY = thumbScale
                        }
                        .size(PaperPlaneMath.THUMB_BASE_DP.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, RoundedCornerShape(10.dp))
                ) {
                    if (thumbModel != null) {
                        AsyncImage(
                            model = thumbModel,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            // 2. 350–1600 ms paper plane Bezier flight + 15 fading trail dots
            if (animationsEnabled && elapsed in PaperPlaneMath.FLIGHT_START_MS..PaperPlaneMath.FLIGHT_END_MS) {
                val rawT = (elapsed - PaperPlaneMath.FLIGHT_START_MS) /
                    (PaperPlaneMath.FLIGHT_END_MS - PaperPlaneMath.FLIGHT_START_MS)
                val easedT = PaperPlaneMath.smoothStep(rawT)
                val topPath = remember { Path() }
                val bottomPath = remember { Path() }
                val foldPath = remember { Path() }

                Canvas(modifier = Modifier.fillMaxSize()) {
                    // Draw up to 15 fading trail dots spaced 0.028 behind plane
                    for (i in PaperPlaneMath.TRAIL_DOT_COUNT - 1 downTo 1) {
                        val dotT = (easedT - i * PaperPlaneMath.TRAIL_DOT_STEP)
                        if (dotT <= 0f) continue
                        val dotPos = PaperPlaneMath.bezierPoint(startCenter, controlPt, targetCenter, dotT)
                        val dotAlpha = (1f - i.toFloat() / PaperPlaneMath.TRAIL_DOT_COUNT.toFloat()) * 0.72f
                        val radiusPx = PaperPlaneMath.trailDotRadiusDp(i).dp.toPx()
                        drawCircle(
                            color = tokens.accent.copy(alpha = dotAlpha),
                            radius = radiusPx,
                            center = dotPos
                        )
                    }

                    val planePos = PaperPlaneMath.bezierPoint(startCenter, controlPt, targetCenter, easedT)
                    val angleDeg = Math.toDegrees(
                        PaperPlaneMath.bezierTangentAngleRad(startCenter, controlPt, targetCenter, easedT).toDouble()
                    ).toFloat()
                    val planeSizePx = PaperPlaneMath.planeSizeDp(easedT).dp.toPx()

                    withTransform({
                        translate(left = planePos.x, top = planePos.y)
                        rotate(degrees = angleDeg, pivot = Offset.Zero)
                    }) {
                        fun fillTri(path: Path, pts: Array<Pair<Float, Float>>, color: Color) {
                            path.reset()
                            path.moveTo(pts[0].first * planeSizePx, pts[0].second * planeSizePx)
                            path.lineTo(pts[1].first * planeSizePx, pts[1].second * planeSizePx)
                            path.lineTo(pts[2].first * planeSizePx, pts[2].second * planeSizePx)
                            path.close()
                            drawPath(path = path, color = color)
                        }
                        fillTri(bottomPath, PaperPlaneMath.BottomWing, tokens.wingBottom)
                        fillTri(topPath, PaperPlaneMath.TopWing, tokens.wingTop)
                        fillTri(foldPath, PaperPlaneMath.FoldWing, tokens.fold)
                    }
                }
            }

            // 3. Floating circular 56dp button + 4dp real progress ring + pill message
            val buttonScale = PaperPlaneMath.floatingButtonScale(elapsed)
            val showPill = !animationsEnabled || elapsed >= PaperPlaneMath.PILL_SHOW_MS
            val ringColor = when (batchState.status) {
                PaperPlaneStatus.SUCCEEDED -> tokens.success
                PaperPlaneStatus.FAILED -> tokens.error
                PaperPlaneStatus.IN_PROGRESS -> tokens.accent
            }
            val pillMessage = PaperPlaneMath.pillLabel(evt.direction, batchState.status)
            val triggerOpenTransfers: () -> Unit = {
                if (!isRevealing) {
                    if (!animationsEnabled) {
                        showOverlay = false
                        activeEvent = null
                        onOpenTransfers()
                    } else {
                        isRevealing = true
                        scope.launch {
                            revealProgress.snapTo(0f)
                            revealProgress.animateTo(
                                targetValue = 1f,
                                animationSpec = tween(
                                    durationMillis = PaperPlaneMath.REVEAL_DURATION_MS,
                                    easing = LinearEasing
                                )
                            )
                            onOpenTransfers()
                            showOverlay = false
                            activeEvent = null
                            isRevealing = false
                            revealProgress.snapTo(0f)
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = PaperPlaneMath.FLOATING_BUTTON_END_MARGIN_DP.dp, bottom = bottomClearance)
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = showPill,
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140))
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = tokens.surface,
                        border = BorderStroke(1.dp, tokens.border),
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(role = Role.Button, onClick = triggerOpenTransfers)
                            .testTag("paper_plane_status_pill")
                    ) {
                        Text(
                            text = pillMessage,
                            fontFamily = RobotoFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = if (batchState.status == PaperPlaneStatus.FAILED) tokens.error else tokens.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                        )
                    }
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(PaperPlaneMath.FLOATING_BUTTON_DP.dp)
                        .graphicsLayer {
                            scaleX = buttonScale
                            scaleY = buttonScale
                        }
                        .shadow(8.dp, CircleShape)
                        .clip(CircleShape)
                        .background(tokens.surface)
                        .border(1.dp, tokens.border, CircleShape)
                        .clickable(role = Role.Button, onClick = triggerOpenTransfers)
                        .semantics { contentDescription = "Open Transfers queue" }
                        .testTag("paper_plane_fab")
                ) {
                    val progressSweep = when (batchState.status) {
                        PaperPlaneStatus.SUCCEEDED -> 360f
                        PaperPlaneStatus.FAILED -> 360f
                        PaperPlaneStatus.IN_PROGRESS -> (batchState.progress.coerceIn(0.05f, 1f)) * 360f
                    }
                    Canvas(modifier = Modifier.fillMaxSize().padding(2.dp)) {
                        val strokePx = PaperPlaneMath.RING_STROKE_DP.dp.toPx()
                        val inset = strokePx / 2f
                        val arcSize = Size(size.width - strokePx, size.height - strokePx)
                        drawArc(
                            color = tokens.border.copy(alpha = 0.5f),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = progressSweep,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                    Icon(
                        imageVector = when (batchState.status) {
                            PaperPlaneStatus.SUCCEEDED -> Icons.Rounded.Check
                            PaperPlaneStatus.FAILED -> Icons.Rounded.Close
                            PaperPlaneStatus.IN_PROGRESS -> {
                                if (evt.direction == PaperPlaneDirection.DOWNLOAD) {
                                    Icons.Rounded.ArrowDownward
                                } else {
                                    Icons.Rounded.ArrowUpward
                                }
                            }
                        },
                        contentDescription = null,
                        tint = ringColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            // 4. 500ms circular reveal overlay expanding from floating button center
            if (isRevealing) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val p = PaperPlaneMath.smoothStep(revealProgress.value)
                    val maxRadius = hypot(size.width, size.height)
                    drawCircle(
                        color = colors.background,
                        radius = (maxRadius * p).coerceAtLeast(1f),
                        center = targetCenter
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedFileConfirmBottomSheet(
    displayName: String,
    totalSizeBytes: Long,
    itemCount: Int,
    previewUri: Any?,
    onConfirmUpload: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val tokens = TeleVaultTheme.paperPlaneColorsFor(colors)
    val originTracker = LocalTransferOriginTracker.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var previewCenter by remember { mutableStateOf(Offset.Zero) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.cardColor,
        contentColor = colors.text,
        modifier = Modifier.testTag("shared_file_confirm_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(colors.surfaceMuted)
                        .onGloballyPositioned { coords ->
                            val rect = coords.boundsInWindow()
                            previewCenter = rect.center
                        }
                ) {
                    if (previewUri != null) {
                        AsyncImage(
                            model = previewUri,
                            contentDescription = displayName,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.Description,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (itemCount > 1) "$itemCount files" else displayName,
                        fontFamily = RobotoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        color = colors.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (totalSizeBytes > 0L) {
                            HashUtils.formatBytes(totalSizeBytes)
                        } else {
                            "Ready to upload"
                        },
                        fontFamily = RobotoFontFamily,
                        fontWeight = FontWeight.Light,
                        fontSize = 13.sp,
                        color = colors.mutedText
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            Button(
                onClick = {
                    if (previewCenter != Offset.Zero) {
                        originTracker.record(previewCenter.x, previewCenter.y, previewUri)
                    }
                    onConfirmUpload()
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accent,
                    contentColor = TeleVaultTheme.PaperPlaneTransfer.DarkText
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("shared_file_upload_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowUpward,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Upload to TeleVault",
                    fontFamily = RobotoFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp
                )
            }

            Spacer(Modifier.height(8.dp))

            TextButton(
                onClick = onDismiss,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = colors.mutedText
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
