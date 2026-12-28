package com.example.audio

import android.graphics.Matrix
import android.graphics.Path as AndroidPath
import android.graphics.PathMeasure as AndroidPathMeasure
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.PathParser
import com.example.core.util.HashUtils
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Pure geometry constants and math for the TeleVault 350×72 flight-path progress bar.
 */
object FlightPathGeometry {
    const val VIEWBOX_WIDTH = 350f
    const val VIEWBOX_HEIGHT = 72f
    const val PATH_START_X = 22f
    const val PATH_END_X = 318f
    const val END_MARKER_X = 325f
    const val END_MARKER_Y = 33f
    const val END_RING_RADIUS = 8f
    const val END_DOT_RADIUS = 3f
    const val PLANE_GLOW_RADIUS = 18f

    const val CLOUD_SVG_PATH = "M8 47h19a6 6 0 001-12 9 9 0 00-17-2 7 7 0 00-3 14z"

    /**
     * Exact cubic Bezier conversion of:
     * `M22 40 C66 4 100 10 130 36 C160 62 190 66 220 38 S286 6 318 30`
     * Smooth reflection of `(190,66)` across `(220,38)` is `(250,10)`.
     */
    fun buildLogicalFlightPath(): AndroidPath = AndroidPath().apply {
        moveTo(22f, 40f)
        cubicTo(66f, 4f, 100f, 10f, 130f, 36f)
        cubicTo(160f, 62f, 190f, 66f, 220f, 38f)
        cubicTo(250f, 10f, 286f, 6f, 318f, 30f)
    }

    fun buildLogicalCloudPath(): AndroidPath {
        val parsed = runCatching {
            PathParser.createPathFromPathData(CLOUD_SVG_PATH)
        }.getOrNull()
        return parsed ?: AndroidPath().apply {
            addRoundRect(5f, 34f, 31f, 47f, 6.5f, 6.5f, AndroidPath.Direction.CW)
            addCircle(17f, 34f, 7f, AndroidPath.Direction.CW)
        }
    }

    fun buildPlaneTopHalf(): AndroidPath = AndroidPath().apply {
        moveTo(-11f, -13f)
        lineTo(18f, 0f)
        lineTo(-4f, 0f)
        close()
    }

    fun buildPlaneBottomHalf(): AndroidPath = AndroidPath().apply {
        moveTo(-11f, 13f)
        lineTo(18f, 0f)
        lineTo(-4f, 0f)
        close()
    }

    fun fractionFromTouchX(
        touchX: Float,
        canvasWidth: Float,
        canvasHeight: Float = canvasWidth * (VIEWBOX_HEIGHT / VIEWBOX_WIDTH)
    ): Float {
        if (canvasWidth <= 0f || canvasHeight <= 0f) return 0f
        val uniformScale = minOf(canvasWidth / VIEWBOX_WIDTH, canvasHeight / VIEWBOX_HEIGHT)
        val offsetX = (canvasWidth - VIEWBOX_WIDTH * uniformScale) / 2f
        val startPx = offsetX + PATH_START_X * uniformScale
        val endPx = offsetX + PATH_END_X * uniformScale
        val span = (endPx - startPx).coerceAtLeast(1f)
        return ((touchX - startPx) / span).coerceIn(0f, 1f)
    }

    fun positionFraction(positionMs: Long, durationMs: Long): Float {
        if (durationMs <= 0L) return 0f
        return (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    }
}

/**
 * Flight-path Canvas progress bar with isolated frame-level position reads so updating
 * playback position never recomposes the surrounding Now Playing screen.
 */
@Composable
fun FlightPathProgressBar(
    positionMsProvider: () -> Long,
    durationMs: Long,
    accentColors: ArtworkAccentColors,
    canSeek: Boolean,
    isBuffering: Boolean,
    onSeekToMs: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val flat = currentMusicFlatColors()
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestCanSeek by rememberUpdatedState(canSeek)
    val latestOnSeek by rememberUpdatedState(onSeekToMs)

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }

    val logicalFlightPath = remember { FlightPathGeometry.buildLogicalFlightPath() }
    val logicalCloudPath = remember { FlightPathGeometry.buildLogicalCloudPath() }
    val planeTopHalf = remember { FlightPathGeometry.buildPlaneTopHalf() }
    val planeBottomHalf = remember { FlightPathGeometry.buildPlaneBottomHalf() }
    val composePlaneTop = remember(planeTopHalf) { planeTopHalf.asComposePath() }
    val composePlaneBottom = remember(planeBottomHalf) { planeBottomHalf.asComposePath() }

    val pathMeasure = remember(logicalFlightPath) { AndroidPathMeasure(logicalFlightPath, false) }
    val totalLength = remember(pathMeasure) { pathMeasure.length.coerceAtLeast(1f) }
    val segmentScratch = remember { AndroidPath() }
    val transformScratch = remember { AndroidPath() }
    val cloudScratch = remember { AndroidPath() }
    val scaleMatrix = remember { Matrix() }
    val posScratch = remember { FloatArray(2) }
    val tanScratch = remember { FloatArray(2) }

    // Read live position exclusively inside this bar scope
    val livePositionMs = positionMsProvider()
    val effectiveFraction = if (isDragging) {
        dragFraction
    } else {
        FlightPathGeometry.positionFraction(livePositionMs, durationMs)
    }
    val displayedPositionMs = if (isDragging) {
        (dragFraction * durationMs.coerceAtLeast(0L)).toLong()
    } else {
        livePositionMs.coerceAtLeast(0L)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .semantics {
                    contentDescription = "Playback progress"
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = effectiveFraction,
                        range = 0f..1f
                    )
                }
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (!latestCanSeek || latestDurationMs <= 0L) return@detectTapGestures
                        val fraction = FlightPathGeometry.fractionFromTouchX(
                            touchX = offset.x,
                            canvasWidth = size.width.toFloat(),
                            canvasHeight = size.height.toFloat()
                        )
                        latestOnSeek((fraction * latestDurationMs).toLong())
                    }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (!latestCanSeek || latestDurationMs <= 0L) return@detectHorizontalDragGestures
                            isDragging = true
                            dragFraction = FlightPathGeometry.fractionFromTouchX(
                                touchX = offset.x,
                                canvasWidth = size.width.toFloat(),
                                canvasHeight = size.height.toFloat()
                            )
                        },
                        onDragEnd = {
                            if (isDragging && latestDurationMs > 0L) {
                                latestOnSeek((dragFraction * latestDurationMs).toLong())
                            }
                            isDragging = false
                        },
                        onDragCancel = {
                            isDragging = false
                        },
                        onHorizontalDrag = { change, _ ->
                            if (!isDragging) return@detectHorizontalDragGestures
                            change.consume()
                            dragFraction = FlightPathGeometry.fractionFromTouchX(
                                touchX = change.position.x,
                                canvasWidth = size.width.toFloat(),
                                canvasHeight = size.height.toFloat()
                            )
                        }
                    )
                }
                .testTag("music_flight_path_scrubber")
        ) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
            ) {
                val scaleX = size.width / FlightPathGeometry.VIEWBOX_WIDTH
                val scaleY = size.height / FlightPathGeometry.VIEWBOX_HEIGHT
                val uniformScale = minOf(scaleX, scaleY)
                val offsetX = (size.width - FlightPathGeometry.VIEWBOX_WIDTH * uniformScale) / 2f
                val offsetY = (size.height - FlightPathGeometry.VIEWBOX_HEIGHT * uniformScale) / 2f

                val drawFraction = if (isDragging) {
                    dragFraction
                } else {
                    FlightPathGeometry.positionFraction(positionMsProvider(), durationMs)
                }

                scaleMatrix.reset()
                scaleMatrix.postScale(uniformScale, uniformScale)
                scaleMatrix.postTranslate(offsetX, offsetY)

                // 1) Remaining dashed track in logical coordinates scaled to canvas
                transformScratch.set(logicalFlightPath)
                transformScratch.transform(scaleMatrix)
                val fullComposePath = transformScratch.asComposePath()

                val dashPx = 1.dp.toPx()
                val gapPx = 8.dp.toPx()
                drawPath(
                    path = fullComposePath,
                    color = if (isBuffering) flat.dashedTrack.copy(alpha = 0.55f) else flat.dashedTrack,
                    style = Stroke(
                        width = 3.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f)
                    )
                )

                // 2) Played segment with 10dp glow (22% alpha) + 4dp solid gradient
                val distance = totalLength * drawFraction
                if (distance > 0.5f) {
                    segmentScratch.reset()
                    pathMeasure.getSegment(0f, distance, segmentScratch, true)
                    scaleMatrix.reset()
                    scaleMatrix.postScale(uniformScale, uniformScale)
                    scaleMatrix.postTranslate(offsetX, offsetY)
                    segmentScratch.transform(scaleMatrix)
                    val playedComposePath = segmentScratch.asComposePath()

                    val startPx = Offset(
                        x = offsetX + FlightPathGeometry.PATH_START_X * uniformScale,
                        y = offsetY + 40f * uniformScale
                    )
                    val endPx = Offset(
                        x = offsetX + FlightPathGeometry.PATH_END_X * uniformScale,
                        y = offsetY + 30f * uniformScale
                    )
                    val gradientBrush = Brush.linearGradient(
                        colors = listOf(accentColors.primary, accentColors.secondary),
                        start = startPx,
                        end = endPx
                    )

                    drawPath(
                        path = playedComposePath,
                        color = accentColors.primary.copy(alpha = 0.22f),
                        style = Stroke(
                            width = 10.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                    drawPath(
                        path = playedComposePath,
                        brush = gradientBrush,
                        style = Stroke(
                            width = 4.dp.toPx(),
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }

                // 3) End marker ring (r=8) and center dot (r=3) at (325, 33)
                val endCenter = Offset(
                    x = offsetX + FlightPathGeometry.END_MARKER_X * uniformScale,
                    y = offsetY + FlightPathGeometry.END_MARKER_Y * uniformScale
                )
                drawCircle(
                    color = accentColors.secondary,
                    radius = FlightPathGeometry.END_RING_RADIUS * uniformScale,
                    center = endCenter,
                    style = Stroke(width = 2.dp.toPx())
                )
                drawCircle(
                    color = accentColors.primary,
                    radius = FlightPathGeometry.END_DOT_RADIUS * uniformScale,
                    center = endCenter
                )

                // 4) Cloud drawn over path start
                cloudScratch.set(logicalCloudPath)
                cloudScratch.transform(scaleMatrix)
                drawPath(
                    path = cloudScratch.asComposePath(),
                    color = accentColors.primary
                )

                // 5) Plane positioned along path and rotated to tangent
                pathMeasure.getPosTan(distance.coerceIn(0f, totalLength), posScratch, tanScratch)
                val planeCenter = Offset(
                    x = offsetX + posScratch[0] * uniformScale,
                    y = offsetY + posScratch[1] * uniformScale
                )
                val angleDeg = (atan2(tanScratch[1], tanScratch[0]) * (180.0 / PI)).toFloat()

                // Soft glow circle behind plane (r=18, 16% alpha)
                drawCircle(
                    color = accentColors.primary.copy(alpha = 0.16f),
                    radius = FlightPathGeometry.PLANE_GLOW_RADIUS * uniformScale,
                    center = planeCenter
                )

                withTransform({
                    translate(left = planeCenter.x, top = planeCenter.y)
                    rotate(degrees = angleDeg, pivot = Offset.Zero)
                    scale(scaleX = uniformScale, scaleY = uniformScale, pivot = Offset.Zero)
                }) {
                    drawPath(path = composePlaneTop, color = flat.planePrimary)
                    drawPath(path = composePlaneBottom, color = flat.planeSecondary)
                }
            }
        }

        // Elapsed & total times below scrubber
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = HashUtils.formatDuration((displayedPositionMs / 1000L).toInt()),
                fontFamily = ManropeFontFamily,
                fontWeight = if (isDragging) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontSize = 12.sp,
                color = if (isDragging) flat.accentText else flat.muted,
                modifier = Modifier.testTag("music_elapsed_time")
            )
            Text(
                text = HashUtils.formatDuration((durationMs.coerceAtLeast(0L) / 1000L).toInt()),
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                color = flat.muted,
                modifier = Modifier.testTag("music_total_time")
            )
        }
    }
}
