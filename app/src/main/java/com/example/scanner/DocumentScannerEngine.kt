package com.example.scanner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.pdf.PdfDocument
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.hypot
import kotlin.math.max

data class ScannedPage(
    val id: String,
    val rawFile: File,
    val processedFile: File,
    val rotationDegrees: Int = 0,
    val grayscaleContrast: Boolean = false,
    // Normalized [0..1] corners: TopLeft, TopRight, BottomRight, BottomLeft
    val corners: List<PointF> = defaultCorners()
) {
    companion object {
        fun defaultCorners(): List<PointF> = listOf(
            PointF(0.06f, 0.06f),
            PointF(0.94f, 0.06f),
            PointF(0.94f, 0.94f),
            PointF(0.06f, 0.94f)
        )
    }
}

@Singleton
class DocumentScannerEngine @Inject constructor() {

    /**
     * Applies 4-corner perspective unwarp (using Matrix.setPolyToPoly), user rotation,
     * and optional high-contrast grayscale document enhancement to save a crisp scan page.
     */
    suspend fun processScannedPage(
        rawFile: File,
        outputFile: File,
        corners: List<PointF>,
        rotationDegrees: Int,
        grayscaleContrast: Boolean
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(rawFile.absolutePath, bounds)
            val maxDim = max(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            val sample = if (maxDim > 2200) 2 else 1
            val decoded = BitmapFactory.decodeFile(
                rawFile.absolutePath,
                BitmapFactory.Options().apply { inSampleSize = sample }
            ) ?: throw IllegalStateException("Unable to decode captured page")

            val srcW = decoded.width.toFloat()
            val srcH = decoded.height.toFloat()
            val validCorners = if (corners.size == 4) corners else ScannedPage.defaultCorners()

            val tl = PointF(validCorners[0].x.coerceIn(0f, 1f) * srcW, validCorners[0].y.coerceIn(0f, 1f) * srcH)
            val tr = PointF(validCorners[1].x.coerceIn(0f, 1f) * srcW, validCorners[1].y.coerceIn(0f, 1f) * srcH)
            val br = PointF(validCorners[2].x.coerceIn(0f, 1f) * srcW, validCorners[2].y.coerceIn(0f, 1f) * srcH)
            val bl = PointF(validCorners[3].x.coerceIn(0f, 1f) * srcW, validCorners[3].y.coerceIn(0f, 1f) * srcH)

            val topW = hypot((tr.x - tl.x).toDouble(), (tr.y - tl.y).toDouble()).toFloat()
            val bottomW = hypot((br.x - bl.x).toDouble(), (br.y - bl.y).toDouble()).toFloat()
            val leftH = hypot((bl.x - tl.x).toDouble(), (bl.y - tl.y).toDouble()).toFloat()
            val rightH = hypot((br.x - tr.x).toDouble(), (br.y - tr.y).toDouble()).toFloat()

            val targetW = max(topW, bottomW).toInt().coerceIn(320, 2000)
            val targetH = max(leftH, rightH).toInt().coerceIn(320, 2600)

            val warpMatrix = Matrix()
            val srcPts = floatArrayOf(tl.x, tl.y, tr.x, tr.y, br.x, br.y, bl.x, bl.y)
            val dstPts = floatArrayOf(0f, 0f, targetW.toFloat(), 0f, targetW.toFloat(), targetH.toFloat(), 0f, targetH.toFloat())
            warpMatrix.setPolyToPoly(srcPts, 0, dstPts, 0, 4)

            val warped = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(warped)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            if (grayscaleContrast) {
                val cm = ColorMatrix().apply {
                    setSaturation(0f)
                    val contrast = 1.45f
                    val translate = (-0.5f * contrast + 0.5f) * 255f
                    val cMatrix = ColorMatrix(
                        floatArrayOf(
                            contrast, 0f, 0f, 0f, translate,
                            0f, contrast, 0f, 0f, translate,
                            0f, 0f, contrast, 0f, translate,
                            0f, 0f, 0f, 1f, 0f
                        )
                    )
                    postConcat(cMatrix)
                }
                paint.colorFilter = ColorMatrixColorFilter(cm)
            }
            canvas.drawColor(Color.WHITE)
            canvas.drawBitmap(decoded, warpMatrix, paint)
            decoded.recycle()

            val rotated = if (rotationDegrees % 360 != 0) {
                val rMat = Matrix().apply { postRotate((rotationDegrees % 360).toFloat()) }
                val rBmp = Bitmap.createBitmap(warped, 0, 0, warped.width, warped.height, rMat, true)
                if (rBmp !== warped) warped.recycle()
                rBmp
            } else {
                warped
            }

            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile).use { fos ->
                rotated.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                fos.flush()
            }
            rotated.recycle()
            outputFile
        }
    }

    /**
     * Compiles one or more processed scan page JPEGs into a multi-page A4/page-fitted PDF document.
     */
    suspend fun buildMultiPagePdf(
        pages: List<File>,
        outputPdf: File
    ): Result<File> = withContext(Dispatchers.IO) {
        if (pages.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("No scanned pages to export"))
        }
        runCatching {
            val doc = PdfDocument()
            try {
                pages.forEachIndexed { idx, imgFile ->
                    val bmp = BitmapFactory.decodeFile(imgFile.absolutePath)
                        ?: throw IllegalStateException("Cannot read scanned page ${idx + 1}")
                    try {
                        // Fit cleanly within 1240x1754 PDF page bounds (~150 DPI A4 aspect) preserving ratio
                        val maxW = 1240f
                        val scale = minOf(maxW / bmp.width.coerceAtLeast(1), 1.0f)
                        val pageW = (bmp.width * scale).toInt().coerceAtLeast(300)
                        val pageH = (bmp.height * scale).toInt().coerceAtLeast(300)
                        val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                        val page = doc.startPage(pageInfo)
                        val destRect = android.graphics.Rect(0, 0, pageW, pageH)
                        page.canvas.drawColor(Color.WHITE)
                        page.canvas.drawBitmap(bmp, null, destRect, Paint(Paint.FILTER_BITMAP_FLAG))
                        doc.finishPage(page)
                    } finally {
                        bmp.recycle()
                    }
                }
                outputPdf.parentFile?.mkdirs()
                FileOutputStream(outputPdf).use { fos ->
                    doc.writeTo(fos)
                    fos.flush()
                }
            } finally {
                doc.close()
            }
            outputPdf
        }
    }
}
