package com.example.ui.theme

import android.graphics.BlurMaskFilter
import android.graphics.Paint as AndroidPaint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Exact brand palette for the TeleVault logo.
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
 * Draws the exact 3-facet folded paper plane using normalized logo-tile coordinates.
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
 * 3-facet folded paper plane).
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
