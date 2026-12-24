package com.example.viewer

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.exifinterface.media.ExifInterface
import com.example.ui.theme.NeuChip
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class CropDragTarget {
    NONE,
    CENTER,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    LEFT_EDGE,
    RIGHT_EDGE,
    TOP_EDGE,
    BOTTOM_EDGE
}

/**
 * Full-screen interactive Photo Crop & Straighten editor overlay matching the liquid-glass
 * TeleVault design tokens: draggable corners/edges, rule-of-thirds overlay, aspect ratio presets,
 * straighten slider (-45°..+45°), 90° rotation, and full-res crop output.
 */
@Composable
fun PhotoCropEditorOverlay(
    localUriString: String?,
    displayName: String,
    isProcessingSave: Boolean = false,
    onCancel: () -> Unit,
    onApplyCrop: (NormalizedCropRect, Int, Float) -> Unit
) {
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current
    var previewBitmap by remember(localUriString) { mutableStateOf<Bitmap?>(null) }
    var cropRect by remember(localUriString) { mutableStateOf(NormalizedCropRect()) }
    var selectedPreset by remember(localUriString) { mutableStateOf(CropAspectPreset.FREE) }
    var rotationSteps by remember(localUriString) { mutableIntStateOf(0) }
    var straightenDegrees by remember(localUriString) { mutableFloatStateOf(0f) }

    LaunchedEffect(localUriString) {
        previewBitmap = withContext(Dispatchers.IO) {
            decodePreviewBitmapForCrop(context, localUriString)
        }
    }

    val effectiveImgW = remember(previewBitmap, rotationSteps) {
        val bmp = previewBitmap ?: return@remember 1f
        if (rotationSteps % 2 == 1) bmp.height.toFloat() else bmp.width.toFloat()
    }
    val effectiveImgH = remember(previewBitmap, rotationSteps) {
        val bmp = previewBitmap ?: return@remember 1f
        if (rotationSteps % 2 == 1) bmp.width.toFloat() else bmp.height.toFloat()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Top Neumorphic Bar
        GlassSurface(
            shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("crop_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel crop",
                        tint = palette.textPrimary
                    )
                }
                Text(
                    text = "Crop • $displayName",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    onClick = {
                        cropRect = NormalizedCropRect()
                        selectedPreset = CropAspectPreset.FREE
                        rotationSteps = 0
                        straightenDegrees = 0f
                    },
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("crop_reset_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Reset crop",
                        tint = palette.textPrimary
                    )
                }
                IconButton(
                    enabled = previewBitmap != null && !isProcessingSave,
                    onClick = { onApplyCrop(cropRect, rotationSteps, straightenDegrees) },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(palette.accent, CircleShape)
                        .testTag("crop_done_button")
                ) {
                    if (isProcessingSave) {
                        CircularProgressIndicator(
                            color = palette.onAccent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = "Apply crop",
                            tint = palette.onAccent
                        )
                    }
                }
            }
        }

        // Interactive Crop Frame Canvas
        BoxWithConstraints(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 86.dp, bottom = 190.dp, start = 20.dp, end = 20.dp)
        ) {
            val bmp = previewBitmap
            if (bmp == null) {
                CircularProgressIndicator(color = palette.accent)
            } else {
                val density = LocalDensity.current
                val boxW = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
                val boxH = with(density) { maxHeight.toPx() }.coerceAtLeast(1f)
                val imgAspect = effectiveImgW / effectiveImgH
                val boxAspect = boxW / boxH
                val (drawW, drawH) = if (imgAspect > boxAspect) {
                    boxW to (boxW / imgAspect)
                } else {
                    (boxH * imgAspect) to boxH
                }
                val drawWDp = with(density) { drawW.toDp() }
                val drawHDp = with(density) { drawH.toDp() }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(drawWDp, drawHDp)
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Crop preview",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                rotationZ = (rotationSteps * 90f) + straightenDegrees
                            }
                    )

                    var dragTarget by remember { mutableStateOf(CropDragTarget.NONE) }
                    val accentColor = palette.accent

                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .pointerInput(drawW, drawH, selectedPreset, effectiveImgW, effectiveImgH) {
                                detectDragGestures(
                                    onDragStart = { startOffset ->
                                        val nx = (startOffset.x / drawW).coerceIn(0f, 1f)
                                        val ny = (startOffset.y / drawH).coerceIn(0f, 1f)
                                        val tol = 0.085f
                                        val nearL = abs(nx - cropRect.left) < tol
                                        val nearR = abs(nx - cropRect.right) < tol
                                        val nearT = abs(ny - cropRect.top) < tol
                                        val nearB = abs(ny - cropRect.bottom) < tol
                                        dragTarget = when {
                                            nearL && nearT -> CropDragTarget.TOP_LEFT
                                            nearR && nearT -> CropDragTarget.TOP_RIGHT
                                            nearL && nearB -> CropDragTarget.BOTTOM_LEFT
                                            nearR && nearB -> CropDragTarget.BOTTOM_RIGHT
                                            nearL && ny in cropRect.top..cropRect.bottom -> CropDragTarget.LEFT_EDGE
                                            nearR && ny in cropRect.top..cropRect.bottom -> CropDragTarget.RIGHT_EDGE
                                            nearT && nx in cropRect.left..cropRect.right -> CropDragTarget.TOP_EDGE
                                            nearB && nx in cropRect.left..cropRect.right -> CropDragTarget.BOTTOM_EDGE
                                            nx in cropRect.left..cropRect.right && ny in cropRect.top..cropRect.bottom -> CropDragTarget.CENTER
                                            else -> CropDragTarget.NONE
                                        }
                                    },
                                    onDragEnd = { dragTarget = CropDragTarget.NONE },
                                    onDragCancel = { dragTarget = CropDragTarget.NONE },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        val dx = dragAmount.x / drawW
                                        val dy = dragAmount.y / drawH
                                        val minS = PhotoCropMath.MIN_CROP_SIZE
                                        val cur = cropRect
                                        val nextRaw = when (dragTarget) {
                                            CropDragTarget.CENTER -> {
                                                val w = cur.width
                                                val h = cur.height
                                                val nl = (cur.left + dx).coerceIn(0f, 1f - w)
                                                val nt = (cur.top + dy).coerceIn(0f, 1f - h)
                                                NormalizedCropRect(nl, nt, nl + w, nt + h)
                                            }
                                            CropDragTarget.TOP_LEFT -> cur.copy(
                                                left = (cur.left + dx).coerceIn(0f, cur.right - minS),
                                                top = (cur.top + dy).coerceIn(0f, cur.bottom - minS)
                                            )
                                            CropDragTarget.TOP_RIGHT -> cur.copy(
                                                right = (cur.right + dx).coerceIn(cur.left + minS, 1f),
                                                top = (cur.top + dy).coerceIn(0f, cur.bottom - minS)
                                            )
                                            CropDragTarget.BOTTOM_LEFT -> cur.copy(
                                                left = (cur.left + dx).coerceIn(0f, cur.right - minS),
                                                bottom = (cur.bottom + dy).coerceIn(cur.top + minS, 1f)
                                            )
                                            CropDragTarget.BOTTOM_RIGHT -> cur.copy(
                                                right = (cur.right + dx).coerceIn(cur.left + minS, 1f),
                                                bottom = (cur.bottom + dy).coerceIn(cur.top + minS, 1f)
                                            )
                                            CropDragTarget.LEFT_EDGE -> cur.copy(
                                                left = (cur.left + dx).coerceIn(0f, cur.right - minS)
                                            )
                                            CropDragTarget.RIGHT_EDGE -> cur.copy(
                                                right = (cur.right + dx).coerceIn(cur.left + minS, 1f)
                                            )
                                            CropDragTarget.TOP_EDGE -> cur.copy(
                                                top = (cur.top + dy).coerceIn(0f, cur.bottom - minS)
                                            )
                                            CropDragTarget.BOTTOM_EDGE -> cur.copy(
                                                bottom = (cur.bottom + dy).coerceIn(cur.top + minS, 1f)
                                            )
                                            CropDragTarget.NONE -> cur
                                        }
                                        val targetAspect = when (selectedPreset) {
                                            CropAspectPreset.FREE -> null
                                            CropAspectPreset.ORIGINAL -> effectiveImgW / effectiveImgH
                                            else -> selectedPreset.ratio
                                        }
                                        cropRect = if (dragTarget == CropDragTarget.CENTER || targetAspect == null) {
                                            PhotoCropMath.clampRect(nextRaw)
                                        } else {
                                            PhotoCropMath.applyAspectRatio(
                                                current = nextRaw,
                                                targetAspect = targetAspect,
                                                imageWidth = effectiveImgW,
                                                imageHeight = effectiveImgH
                                            )
                                        }
                                    }
                                )
                            }
                    ) {
                        val l = cropRect.left * size.width
                        val t = cropRect.top * size.height
                        val r = cropRect.right * size.width
                        val b = cropRect.bottom * size.height
                        val rw = r - l
                        val rh = b - t

                        // Dim outer region
                        drawRect(color = Color.Black.copy(alpha = 0.56f))
                        drawRect(
                            color = Color.Transparent,
                            topLeft = Offset(l, t),
                            size = Size(rw, rh),
                            blendMode = BlendMode.Clear
                        )

                        // Rule-of-thirds grid lines
                        val gridColor = Color(0xFFE6EBF2).copy(alpha = 0.40f)
                        val thirdW = rw / 3f
                        val thirdH = rh / 3f
                        for (i in 1..2) {
                            drawLine(gridColor, Offset(l + thirdW * i, t), Offset(l + thirdW * i, b), strokeWidth = 1.dp.toPx())
                            drawLine(gridColor, Offset(l, t + thirdH * i), Offset(r, t + thirdH * i), strokeWidth = 1.dp.toPx())
                        }

                        // Crop rectangle border
                        drawRect(
                            color = Color(0xFFE6EBF2).copy(alpha = 0.92f),
                            topLeft = Offset(l, t),
                            size = Size(rw, rh),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.2.dp.toPx())
                        )

                        // Accent corner brackets
                        val cornerLen = 18.dp.toPx()
                        val cornerStroke = 3.dp.toPx()
                        // Top-left
                        drawLine(accentColor, Offset(l, t), Offset(l + cornerLen, t), cornerStroke)
                        drawLine(accentColor, Offset(l, t), Offset(l, t + cornerLen), cornerStroke)
                        // Top-right
                        drawLine(accentColor, Offset(r - cornerLen, t), Offset(r, t), cornerStroke)
                        drawLine(accentColor, Offset(r, t), Offset(r, t + cornerLen), cornerStroke)
                        // Bottom-left
                        drawLine(accentColor, Offset(l, b), Offset(l + cornerLen, b), cornerStroke)
                        drawLine(accentColor, Offset(l, b - cornerLen), Offset(l, b), cornerStroke)
                        // Bottom-right
                        drawLine(accentColor, Offset(r - cornerLen, b), Offset(r, b), cornerStroke)
                        drawLine(accentColor, Offset(r, b - cornerLen), Offset(r, b), cornerStroke)
                    }
                }
            }
        }

        // Bottom Controls Card (Straighten Slider + Rotate 90 + Aspect Ratio Presets)
        GlassSurface(
            shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Straighten ${straightenDegrees.roundToInt()}°",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.textPrimary,
                        modifier = Modifier.width(96.dp)
                    )
                    Slider(
                        value = straightenDegrees,
                        onValueChange = { straightenDegrees = it },
                        valueRange = -45f..45f,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accent,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = palette.shadowDark.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("crop_straighten_slider")
                    )
                    IconButton(
                        onClick = { rotationSteps = (rotationSteps + 1) % 4 },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("crop_rotate_90_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.RotateRight,
                            contentDescription = "Rotate 90 degrees",
                            tint = palette.textPrimary
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                ) {
                    CropAspectPreset.entries.forEach { preset ->
                        val active = selectedPreset == preset
                        NeuChip(
                            label = preset.label,
                            selected = active,
                            onClick = {
                                selectedPreset = preset
                                val aspect = when (preset) {
                                    CropAspectPreset.FREE -> null
                                    CropAspectPreset.ORIGINAL -> effectiveImgW / effectiveImgH
                                    else -> preset.ratio
                                }
                                if (aspect != null) {
                                    cropRect = PhotoCropMath.applyAspectRatio(
                                        current = cropRect,
                                        targetAspect = aspect,
                                        imageWidth = effectiveImgW,
                                        imageHeight = effectiveImgH
                                    )
                                }
                            },
                            modifier = Modifier.testTag("crop_aspect_${preset.name.lowercase()}")
                        )
                    }
                }
            }
        }
    }
}

private fun decodePreviewBitmapForCrop(context: android.content.Context, uriStr: String?): Bitmap? {
    val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() } ?: return null
    val tmpFile = File(context.cacheDir, "crop_preview_tmp.img")
    return runCatching {
        val copied = if (uri.scheme == "file") {
            val f = uri.path?.let(::File)
            if (f != null && f.exists()) {
                f.copyTo(tmpFile, overwrite = true)
                true
            } else false
        } else {
            context.contentResolver.openInputStream(uri)?.use { input ->
                tmpFile.outputStream().use { out -> input.copyTo(out) }
                true
            } ?: false
        }
        if (!copied || !tmpFile.exists()) return null

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(tmpFile.absolutePath, bounds)
        val rawW = bounds.outWidth.coerceAtLeast(1)
        val rawH = bounds.outHeight.coerceAtLeast(1)
        var sample = 1
        while (max(rawW / sample, rawH / sample) > 1600) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(tmpFile.absolutePath, opts) ?: return null
        val exifRot = runCatching {
            when (ExifInterface(tmpFile.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        }.getOrDefault(0f)
        if (abs(exifRot) > 0.1f) {
            val m = Matrix().apply { postRotate(exifRot) }
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true).also {
                if (it !== bmp) bmp.recycle()
            }
        } else bmp
    }.getOrNull().also {
        runCatching { if (tmpFile.exists()) tmpFile.delete() }
    }
}
