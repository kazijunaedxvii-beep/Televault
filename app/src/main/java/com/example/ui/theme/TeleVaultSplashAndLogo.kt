package com.example.ui.theme

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * Exact brand palette for the light neumorphic TeleVault splash screen and logo.
 */
object TeleVaultBrandColors {
    val Background = Color(0xFFE6EBF2)
    val ShadowDark = Color(0xFFBCC5D3)
    val ShadowLight = Color(0xFFFFFFFF)
    val CloudFill = Color(0xFFFFFFFF)
    val CloudOutline = Color(0xFFC5D6EF)
    val PlaneMid = Color(0xFF2F86EB)
    val PlaneLight = Color(0xFF69AEFB)
    val PlaneDark = Color(0xFF1C63BD)
    val Title = Color(0xFF22324A)
    val Tagline = Color(0xFF4D5D75)
    val BarTrack = Color(0xFFD8E0EC)
    val BarFill = Color(0xFF2F86EB)
}

private val SplashEase = CubicBezierEasing(0.45f, 0f, 0.25f, 1f)
private const val SPLASH_DURATION_MS = 4000

private fun seg(tMs: Float, startMs: Float, endMs: Float): Float {
    if (endMs <= startMs) return 1f
    return ((tMs - startMs) / (endMs - startMs)).coerceIn(0f, 1f)
}

private fun lerpF(start: Float, stop: Float, fraction: Float): Float {
    return start + (stop - start) * fraction
}

/**
 * Builds the unified 3-lobe cloud silhouette with a flat bottom baseline inside a [0..100] unit box.
 */
private fun buildUnifiedCloudPath(
    leftX: Float,
    bottomY: Float,
    width: Float,
    height: Float
): Path {
    // Normalized proportions matching the reference cloud silhouette (width ~155, height ~102).
    val leftCx = leftX + width * 0.208f
    val leftR = width * 0.208f
    val leftCy = bottomY - leftR

    val rightR = width * 0.246f
    val rightCx = leftX + width - rightR
    val rightCy = bottomY - rightR

    val centerR = height * 0.470f
    val centerCx = leftX + width * 0.476f
    val centerCy = bottomY - height + centerR

    val leftCircle = Path().apply {
        addOval(Rect(leftCx - leftR, leftCy - leftR, leftCx + leftR, leftCy + leftR))
    }
    val centerCircle = Path().apply {
        addOval(Rect(centerCx - centerR, centerCy - centerR, centerCx + centerR, centerCy + centerR))
    }
    val rightCircle = Path().apply {
        addOval(Rect(rightCx - rightR, rightCy - rightR, rightCx + rightR, rightCy + rightR))
    }
    val baseBridge = Path().apply {
        addRect(
            Rect(
                left = leftCx,
                top = bottomY - minOf(leftR, rightR),
                right = rightCx,
                bottom = bottomY
            )
        )
    }

    val merged1 = Path().apply { op(leftCircle, centerCircle, PathOperation.Union) }
    val merged2 = Path().apply { op(merged1, rightCircle, PathOperation.Union) }
    return Path().apply { op(merged2, baseBridge, PathOperation.Union) }
}

/**
 * Draws the exact 3-facet folded paper plane using normalized logo-tile coordinates scaled
 * around [originX], [originY] with [scale].
 */
private fun DrawScope.drawFoldedPaperPlane(
    noseX: Float,
    noseY: Float,
    leftTipX: Float,
    leftTipY: Float,
    rightTipX: Float,
    rightTipY: Float,
    innerLeftX: Float,
    innerLeftY: Float,
    innerRightX: Float,
    innerRightY: Float,
    tailSpikeX: Float,
    tailSpikeY: Float
) {
    // 1. Light upper-left wing (#69AEFB)
    val leftWing = Path().apply {
        moveTo(leftTipX, leftTipY)
        lineTo(noseX, noseY)
        lineTo(innerLeftX, innerLeftY)
        close()
    }
    // 2. Dark inner keel fold (#1C63BD)
    val keelFold = Path().apply {
        moveTo(innerLeftX, innerLeftY)
        lineTo(noseX, noseY)
        lineTo(innerRightX, innerRightY)
        lineTo(tailSpikeX, tailSpikeY)
        close()
    }
    // 3. Medium lower-right wing (#2F86EB)
    val rightWing = Path().apply {
        moveTo(innerRightX, innerRightY)
        lineTo(noseX, noseY)
        lineTo(rightTipX, rightTipY)
        close()
    }

    drawPath(path = rightWing, color = TeleVaultBrandColors.PlaneMid)
    drawPath(path = keelFold, color = TeleVaultBrandColors.PlaneDark)
    drawPath(path = leftWing, color = TeleVaultBrandColors.PlaneLight)
}

/**
 * Exact rounded-square neumorphic TeleVault logo mark (cloud + 7-dot curved blue flight trail +
 * 3-facet folded paper plane), matching the attached reference logo image.
 */
@Composable
fun TeleVaultLogoMark(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    cornerRadiusFraction: Float = 0.24f,
    showShadow: Boolean = true,
    tileColor: Color = TeleVaultBrandColors.Background,
    darkShadowColor: Color = TeleVaultBrandColors.ShadowDark,
    lightShadowColor: Color = TeleVaultBrandColors.ShadowLight
) {
    val safeCornerFraction = cornerRadiusFraction.coerceIn(0f, 0.5f)
    Canvas(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = "TeleVault logo" }
            .testTag("televault_logo_mark")
    ) {
        val s = this.size.minDimension
        val cornerPx = s * safeCornerFraction
        val offsetX = (this.size.width - s) / 2f
        val offsetY = (this.size.height - s) / 2f

        if (showShadow) {
            val shadowOffset = s * 0.055f
            val blurRadius = (s * 0.09f).coerceAtLeast(1.5f)
            val tilePath = Path().apply {
                addRoundRect(
                    RoundRect(
                        rect = Rect(offsetX, offsetY, offsetX + s, offsetY + s),
                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                    )
                )
            }
            val androidPath = tilePath.asAndroidPath()
            val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = darkShadowColor.toArgb()
                style = AndroidPaint.Style.FILL
                maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = lightShadowColor.toArgb()
                style = AndroidPaint.Style.FILL
                maskFilter = BlurMaskFilter(blurRadius, BlurMaskFilter.Blur.NORMAL)
            }
            val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                color = tileColor.toArgb()
                style = AndroidPaint.Style.FILL
            }
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                if (darkShadowColor.alpha > 0f) {
                    nc.save()
                    nc.translate(shadowOffset, shadowOffset)
                    nc.drawPath(androidPath, darkPaint)
                    nc.restore()
                }
                if (lightShadowColor.alpha > 0f) {
                    nc.save()
                    nc.translate(-shadowOffset, -shadowOffset)
                    nc.drawPath(androidPath, lightPaint)
                    nc.restore()
                }
                nc.drawPath(androidPath, fillPaint)
            }
        } else {
            drawRoundRect(
                color = tileColor,
                topLeft = Offset(offsetX, offsetY),
                size = Size(s, s),
                cornerRadius = CornerRadius(cornerPx, cornerPx)
            )
        }

        // Map exact [0..100] reference coordinates measured from the logo tile.
        val u = s / 100f
        fun px(x: Float) = offsetX + x * u
        fun py(y: Float) = offsetY + y * u

        val cloudPath = buildUnifiedCloudPath(
            leftX = px(12.5f),
            bottomY = py(82.5f),
            width = 67.5f * u,
            height = 43.3f * u
        )
        drawPath(path = cloudPath, color = TeleVaultBrandColors.CloudFill)
        drawPath(
            path = cloudPath,
            color = TeleVaultBrandColors.CloudOutline,
            style = Stroke(width = (1.6f * u).coerceAtLeast(1f), join = StrokeJoin.Round)
        )

        // 7-dot curved blue flight trail emerging up from lower-center of cloud to plane keel.
        val dotRadius = 1.55f * u
        val dots = listOf(
            36.5f to 70.8f,
            38.4f to 64.6f,
            41.0f to 58.6f,
            44.2f to 53.0f,
            48.0f to 48.6f,
            52.4f to 45.6f,
            56.8f to 44.4f
        )
        for ((dx, dy) in dots) {
            drawCircle(
                color = TeleVaultBrandColors.PlaneMid,
                radius = dotRadius,
                center = Offset(px(dx), py(dy))
            )
        }

        // 3-facet folded paper plane
        drawFoldedPaperPlane(
            noseX = px(84.2f),
            noseY = py(14.0f),
            leftTipX = px(42.7f),
            leftTipY = py(29.4f),
            rightTipX = px(73.7f),
            rightTipY = py(51.5f),
            innerLeftX = px(55.2f),
            innerLeftY = py(36.0f),
            innerRightX = px(61.2f),
            innerRightY = py(41.8f),
            tailSpikeX = px(56.2f),
            tailSpikeY = py(48.8f)
        )
    }
}

/**
 * Horizontal TeleVault logo lockup: rounded square neumorphic tile + bold "TeleVault" on the right.
 */
@Composable
fun TeleVaultHorizontalLogo(
    modifier: Modifier = Modifier,
    tileSize: Dp = 44.dp,
    fontSize: TextUnit = 26.sp,
    titleColor: Color = TeleVaultBrandColors.Title,
    showShadow: Boolean = true,
    darkShadowColor: Color = TeleVaultBrandColors.ShadowDark,
    lightShadowColor: Color = TeleVaultBrandColors.ShadowLight
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = modifier.testTag("televault_horizontal_logo")
    ) {
        TeleVaultLogoMark(
            size = tileSize,
            showShadow = showShadow,
            darkShadowColor = darkShadowColor,
            lightShadowColor = lightShadowColor
        )
        Text(
            text = "TeleVault",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = fontSize,
            letterSpacing = (-0.6).sp,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Exact 4.0-second light neumorphic TeleVault launch splash screen.
 * Plays once on app launch and invokes [onFinished] when the exit fade completes.
 */
@Composable
fun TeleVaultSplashScreen(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val timelineMs = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        timelineMs.snapTo(0f)
        timelineMs.animateTo(
            targetValue = SPLASH_DURATION_MS.toFloat(),
            animationSpec = tween(
                durationMillis = SPLASH_DURATION_MS,
                easing = LinearEasing
            )
        )
        onFinished()
    }

    val t = timelineMs.value

    // 0-0.7s: circle fades in, scaling 0.7 -> 1.0
    val circleP = SplashEase.transform(seg(t, 0f, 700f))
    val circleAlpha = circleP
    val circleScale = lerpF(0.7f, 1.0f, circleP)

    // 0.3-0.9s: cloud rises and fades in
    val cloudEnterP = SplashEase.transform(seg(t, 300f, 900f))
    val cloudAlpha = cloudEnterP
    val cloudRiseFraction = lerpF(1f, 0f, cloudEnterP)

    // 1.3-1.9s: cloud squashes, stretches, settles
    val squashU = seg(t, 1300f, 1900f)
    val cloudScaleX: Float
    val cloudScaleY: Float
    when {
        squashU <= 0f || squashU >= 1f -> {
            cloudScaleX = 1f
            cloudScaleY = 1f
        }
        squashU < 0.32f -> {
            val k = SplashEase.transform(squashU / 0.32f)
            cloudScaleX = lerpF(1f, 1.075f, k)
            cloudScaleY = lerpF(1f, 0.90f, k)
        }
        squashU < 0.68f -> {
            val k = SplashEase.transform((squashU - 0.32f) / 0.36f)
            cloudScaleX = lerpF(1.075f, 0.96f, k)
            cloudScaleY = lerpF(0.90f, 1.06f, k)
        }
        else -> {
            val k = SplashEase.transform((squashU - 0.68f) / 0.32f)
            cloudScaleX = lerpF(0.96f, 1f, k)
            cloudScaleY = lerpF(1.06f, 1f, k)
        }
    }

    // 1.1-2.6s: plane emerges small from cloud, tilts, arcs up right, overshoots, settles
    val planeU = seg(t, 1100f, 2600f)
    val exitU = SplashEase.transform(seg(t, 3700f, 4000f))

    val planeAlpha = if (t < 1100f) 0f else SplashEase.transform(seg(t, 1100f, 1300f))
    val planeOffsetX: Float
    val planeOffsetY: Float
    val planeScale: Float
    val planeRotDeg: Float
    when {
        planeU <= 0f -> {
            planeOffsetX = -52f
            planeOffsetY = 48f
            planeScale = 0.22f
            planeRotDeg = -18f
        }
        planeU < 0.62f -> {
            // Emerge from cloud and overshoot up-right
            val k = SplashEase.transform(planeU / 0.62f)
            planeOffsetX = lerpF(-52f, 15f, k)
            planeOffsetY = lerpF(48f, -15f, k)
            planeScale = lerpF(0.22f, 1.08f, k)
            planeRotDeg = lerpF(-18f, 4f, k)
        }
        else -> {
            // Smoothly settle from overshoot into final resting pose
            val k = SplashEase.transform((planeU - 0.62f) / 0.38f)
            planeOffsetX = lerpF(15f, 0f, k)
            planeOffsetY = lerpF(-15f, 0f, k)
            planeScale = lerpF(1.08f, 1f, k)
            planeRotDeg = lerpF(4f, 0f, k)
        }
    }

    // 3.7-4.0s: fade out (plane also drifts further up right)
    val driftX = lerpF(0f, 28f, exitU)
    val driftY = lerpF(0f, -26f, exitU)
    val driftScale = lerpF(1f, 0.94f, exitU)
    val overallAlpha = 1f - exitU

    // 1.3-2.6s: thin blue curved trail draws, gone by 3.2s
    val trailDrawP = SplashEase.transform(seg(t, 1300f, 2600f))
    val trailFadeOutP = SplashEase.transform(seg(t, 2600f, 3200f))
    val trailAlpha = if (t < 1300f) 0f else (1f - trailFadeOutP)

    // 0.8-3.4s: loading bar fills
    val barProgress = SplashEase.transform(seg(t, 800f, 3400f))

    // 2.0-2.6s: name and tagline slide up and fade in
    val textP = SplashEase.transform(seg(t, 2000f, 2600f))
    val textAlpha = textP
    val textSlideY = lerpF(18f, 0f, textP)

    val density = LocalDensity.current
    val themeColors = TeleVaultTheme.colors
    val splashBg = if (themeColors.isFlat) themeColors.background else TeleVaultBrandColors.Background
    val splashCircleFill = if (themeColors.isFlat) themeColors.cardColor else TeleVaultBrandColors.Background
    val splashTitleColor = if (themeColors.isFlat) themeColors.text else TeleVaultBrandColors.Title
    val splashTaglineColor = if (themeColors.isFlat) themeColors.mutedText else TeleVaultBrandColors.Tagline
    val splashBarTrack = if (themeColors.isFlat) themeColors.toggleTrackColor else TeleVaultBrandColors.BarTrack
    val splashBarFill = if (themeColors.isFlat) themeColors.accent else TeleVaultBrandColors.BarFill
    val splashShadowStyle = themeColors.shadowStyle
    val splashShadowDark = if (themeColors.isFlat) themeColors.shadowDark else TeleVaultBrandColors.ShadowDark
    val splashShadowLight = if (themeColors.isFlat) Color.Transparent else TeleVaultBrandColors.ShadowLight

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxSize()
            .background(splashBg)
            .graphicsLayer { alpha = overallAlpha }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            }
            .testTag("televault_splash_screen")
    ) {
        // Scale proportionally relative to the 390x844 reference while preserving clean phone sizing.
        val refScale = (maxWidth / 390.dp).coerceIn(0.85f, 1.25f)
        val circleSize = 260.dp * refScale
        // Generous shadow margin (>= offset 14dp + full BlurMaskFilter Gaussian tail ~43dp)
        // kept INSIDE the animated graphicsLayer so shadows never clip into square edges.
        val shadowPad = 64.dp * refScale
        val barWidth = 140.dp * refScale
        val barHeight = 6.dp * refScale
        val titleSize = (36f * refScale).sp
        val taglineSize = (15f * refScale).sp

        val cachedTrailPath = remember { Path() }
        val cachedTrailSegment = remember { Path() }
        val pathMeasure = remember { PathMeasure() }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxSize()
        ) {
            // 1. 260 px raised neumorphic circle with trail, white cloud, and folded paper plane.
            // Outer Box keeps the exact 260.dp layout slot unchanged while the inner animated
            // layer expands with requiredSize so full shadows fade out unclipped on every frame.
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(circleSize)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .requiredSize(circleSize + shadowPad * 2)
                        .graphicsLayer {
                            alpha = circleAlpha
                            scaleX = circleScale
                            scaleY = circleScale
                            compositingStrategy = CompositingStrategy.Offscreen
                        }
                        .testTag("televault_splash_circle")
                ) {
                    // Circle background respecting active theme shadow style (unclipped 64dp margin)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val radius = circleSize.toPx() / 2f
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val circleAndroidPath = Path().apply {
                            addOval(Rect(center.x - radius, center.y - radius, center.x + radius, center.y + radius))
                        }.asAndroidPath()

                        val fillPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                            color = splashCircleFill.toArgb()
                            style = AndroidPaint.Style.FILL
                        }
                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            when (splashShadowStyle) {
                                SurfaceShadowStyle.NEUMORPHIC -> {
                                    val sOff = 14.dp.toPx() * refScale
                                    val blurPx = (24.dp.toPx() * refScale).coerceAtLeast(1f)
                                    val darkPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                        color = splashShadowDark.toArgb()
                                        style = AndroidPaint.Style.FILL
                                        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                                    }
                                    val lightPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                        color = splashShadowLight.toArgb()
                                        style = AndroidPaint.Style.FILL
                                        maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                                    }
                                    nc.save()
                                    nc.translate(sOff, sOff)
                                    nc.drawPath(circleAndroidPath, darkPaint)
                                    nc.restore()
                                    nc.save()
                                    nc.translate(-sOff, -sOff)
                                    nc.drawPath(circleAndroidPath, lightPaint)
                                    nc.restore()
                                }
                                SurfaceShadowStyle.SOFT, SurfaceShadowStyle.SUBTLE -> {
                                    if (splashShadowDark.alpha > 0f) {
                                        val dropY = (if (splashShadowStyle == SurfaceShadowStyle.SOFT) 10.dp else 6.dp).toPx() * refScale
                                        val dropBlur = (if (splashShadowStyle == SurfaceShadowStyle.SOFT) 24.dp else 18.dp).toPx() * refScale
                                        val dropPaint = AndroidPaint(AndroidPaint.ANTI_ALIAS_FLAG).apply {
                                            color = splashShadowDark.toArgb()
                                            style = AndroidPaint.Style.FILL
                                            maskFilter = BlurMaskFilter(dropBlur.coerceAtLeast(1f), BlurMaskFilter.Blur.NORMAL)
                                        }
                                        nc.save()
                                        nc.translate(0f, dropY)
                                        nc.drawPath(circleAndroidPath, dropPaint)
                                        nc.restore()
                                    }
                                }
                                SurfaceShadowStyle.NONE -> Unit
                            }
                            nc.drawPath(circleAndroidPath, fillPaint)
                        }
                    }

                    // Foreground artwork: trail (behind cloud), cloud, folded paper plane
                    Canvas(modifier = Modifier.size(circleSize)) {
                    val d = size.minDimension
                    val cx = size.width / 2f
                    val cy = size.height / 2f
                    val dpUnit = d / 260f // 1dp in the 390x844 reference circle

                    fun rx(x: Float) = cx + x * dpUnit
                    fun ry(y: Float) = cy + y * dpUnit

                    // Curved blue trail drawn behind the upper-left curve of the cloud (1.3-2.6s, gone by 3.2s)
                    if (trailAlpha > 0.005f && trailDrawP > 0.005f) {
                        cachedTrailPath.reset()
                        cachedTrailPath.moveTo(rx(-56f), ry(8f))
                        cachedTrailPath.cubicTo(
                            rx(-66f), ry(-28f),
                            rx(-38f), ry(-56f),
                            rx(2f), ry(-50f)
                        )
                        pathMeasure.setPath(cachedTrailPath, false)
                        cachedTrailSegment.reset()
                        val segLen = pathMeasure.length * trailDrawP
                        pathMeasure.getSegment(0f, segLen, cachedTrailSegment, true)
                        drawPath(
                            path = cachedTrailSegment,
                            color = TeleVaultBrandColors.PlaneMid.copy(alpha = trailAlpha),
                            style = Stroke(
                                width = (2.4f * dpUnit).coerceAtLeast(1.5f),
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )
                    }

                    // Cloud rising/fading in (0.3-0.9s) and squashing/stretching/settling (1.3-1.9s)
                    if (cloudAlpha > 0.005f) {
                        val cloudBottomY = ry(75f) + (28f * dpUnit * cloudRiseFraction)
                        val cloudCenterX = rx(-3.5f)
                        val cloudW = 155f * dpUnit
                        val cloudH = 102f * dpUnit
                        val cloudPath = buildUnifiedCloudPath(
                            leftX = cloudCenterX - cloudW / 2f,
                            bottomY = cloudBottomY,
                            width = cloudW,
                            height = cloudH
                        )
                        withTransform({
                            scale(
                                scaleX = cloudScaleX,
                                scaleY = cloudScaleY,
                                pivot = Offset(cloudCenterX, cloudBottomY)
                            )
                        }) {
                            drawPath(
                                path = cloudPath,
                                color = TeleVaultBrandColors.CloudFill.copy(alpha = cloudAlpha)
                            )
                            drawPath(
                                path = cloudPath,
                                color = TeleVaultBrandColors.CloudOutline.copy(alpha = cloudAlpha),
                                style = Stroke(
                                    width = (2.4f * dpUnit).coerceAtLeast(1.5f),
                                    join = StrokeJoin.Round
                                )
                            )
                        }
                    }

                    // Paper plane emerging, arcing, overshooting, settling (1.1-2.6s), then drifting up-right (3.7-4.0s)
                    if (planeAlpha > 0.005f) {
                        val totalOffsetX = (planeOffsetX + driftX) * dpUnit
                        val totalOffsetY = (planeOffsetY + driftY) * dpUnit
                        val finalScale = planeScale * driftScale
                        val pivot = Offset(rx(36f), ry(-42f))

                        withTransform({
                            translate(left = totalOffsetX, top = totalOffsetY)
                            rotate(degrees = planeRotDeg, pivot = pivot)
                            scale(scaleX = finalScale, scaleY = finalScale, pivot = pivot)
                        }) {
                            // Subtle alpha fade during initial emergence (1.1-1.3s)
                            val planeDrawAlpha = planeAlpha.coerceIn(0f, 1f)
                            val leftWing = Path().apply {
                                moveTo(rx(-11.0f), ry(-49.0f))
                                lineTo(rx(83.5f), ry(-84.0f))
                                lineTo(rx(17.0f), ry(-33.0f))
                                close()
                            }
                            val keelFold = Path().apply {
                                moveTo(rx(17.0f), ry(-33.0f))
                                lineTo(rx(83.5f), ry(-84.0f))
                                lineTo(rx(31.0f), ry(-20.0f))
                                lineTo(rx(19.0f), ry(-4.5f))
                                close()
                            }
                            val rightWing = Path().apply {
                                moveTo(rx(31.0f), ry(-20.0f))
                                lineTo(rx(83.5f), ry(-84.0f))
                                lineTo(rx(59.5f), ry(1.5f))
                                close()
                            }
                            drawPath(
                                path = rightWing,
                                color = TeleVaultBrandColors.PlaneMid.copy(alpha = planeDrawAlpha)
                            )
                            drawPath(
                                path = keelFold,
                                color = TeleVaultBrandColors.PlaneDark.copy(alpha = planeDrawAlpha)
                            )
                            drawPath(
                                path = leftWing,
                                color = TeleVaultBrandColors.PlaneLight.copy(alpha = planeDrawAlpha)
                            )
                        }
                    }
                    }
                }
            }

            Spacer(modifier = Modifier.height(38.dp * refScale))

            // 2. "TeleVault", bold 36, #22324A + 3. "Your cloud, safely stored", 15, #4D5D75
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .offset {
                        val slidePx = with(density) { (textSlideY.dp * refScale).toPx() }
                        IntOffset(0, slidePx.roundToInt())
                    }
                    .graphicsLayer { alpha = textAlpha }
            ) {
                Text(
                    text = "TeleVault",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = titleSize,
                    letterSpacing = (-0.8).sp,
                    color = splashTitleColor,
                    maxLines = 1
                )
                Spacer(modifier = Modifier.height(10.dp * refScale))
                Text(
                    text = "Your cloud, safely stored",
                    fontSize = taglineSize,
                    fontWeight = FontWeight.Normal,
                    color = splashTaglineColor,
                    maxLines = 1
                )
            }

            Spacer(modifier = Modifier.height(32.dp * refScale))

            // 4. 140x6 loading bar adapting smoothly to Light Neumorphic and flat themes (0.8-3.4s)
            Box(
                modifier = Modifier
                    .size(width = barWidth, height = barHeight)
                    .clip(CircleShape)
                    .background(splashBarTrack)
                    .then(
                        if (!themeColors.isFlat) {
                            Modifier.neuPressed(
                                shape = CircleShape,
                                fillColor = TeleVaultBrandColors.Background,
                                shadowOffset = 1.5.dp * refScale,
                                blurRadius = 3.dp * refScale,
                                lightShadowColor = TeleVaultBrandColors.ShadowLight,
                                darkShadowColor = TeleVaultBrandColors.ShadowDark
                            )
                        } else {
                            Modifier
                        }
                    )
                    .testTag("televault_splash_progress")
            ) {
                if (barProgress > 0f) {
                    Box(
                        modifier = Modifier
                            .width(barWidth * barProgress.coerceIn(0f, 1f))
                            .height(barHeight)
                            .clip(RoundedCornerShape(999.dp))
                            .background(splashBarFill)
                    )
                }
            }
        }
    }
}
