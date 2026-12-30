package com.example.search.index

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Normalized (0..1) bounding box for highlighting a matched word directly on a rendered PDF page.
 */
data class NormalizedWordBox(
    val text: String,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

data class OcrPageOutput(
    val text: String,
    val languageTags: String,
    val hasBangla: Boolean,
    val hasLatin: Boolean
)

/**
 * Strictly on-device OCR & text extractor:
 * - Latin text: ML Kit Text Recognition (bundled on-device model).
 * - Bangla text: Tesseract4Android (`ben`) when `ben.traineddata` is installed locally.
 * - PDFs: Android `PdfRenderer`, rendered and recycled strictly one page at a time.
 *
 * Always call [close] in a `finally` block to release native ML Kit / Tesseract memory.
 */
class OnDeviceOcrEngine(
    private val context: Context,
    private val tessDataManager: BanglaTessDataManager
) : Closeable {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val tessMutex = Mutex()
    private var tessApi: TessBaseAPI? = null
    private var tessInitAttempted = false

    private suspend fun ensureTesseract(): TessBaseAPI? = tessMutex.withLock {
        if (tessInitAttempted) return@withLock tessApi
        tessInitAttempted = true
        if (!tessDataManager.isInstalled()) {
            val copied = tessDataManager.ensureBundledAssetCopied()
            if (!copied) return@withLock null
        }
        val initialized = runCatching {
            TessBaseAPI().apply {
                val ok = init(tessDataManager.dataPathForTesseract, "ben")
                if (!ok) {
                    recycle()
                    throw IllegalStateException("TessBaseAPI.init failed for ben")
                }
                pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
            }
        }.getOrNull()
        tessApi = initialized
        initialized
    }

    /**
     * Runs on-device Latin OCR (ML Kit) and, when Bangla traineddata is present and helpful,
     * Bangla OCR (Tesseract) on the given [bitmap]. Does not recycle [bitmap].
     */
    suspend fun recognizeBitmap(bitmap: Bitmap): OcrPageOutput = withContext(Dispatchers.Default) {
        coroutineContext.ensureActive()
        val latinText = runCatching {
            recognizeLatinMlKit(bitmap).text
        }.getOrElse { t ->
            if (t is CancellationException) throw t
            ""
        }

        val hasBen = tessDataManager.isInstalled()
        val banglaText = if (SearchTextUtils.shouldRunBanglaOcr(latinText, hasBanglaModel = hasBen)) {
            runCatching {
                recognizeBanglaTesseract(bitmap)
            }.getOrElse { t ->
                if (t is CancellationException) throw t
                ""
            }
        } else {
            ""
        }

        val merged = SearchTextUtils.mergeOcrOutputs(latinText, banglaText)
        val hasBangla = SearchTextUtils.containsBanglaScript(merged)
        val hasLatin = SearchTextUtils.containsLatinScript(merged)
        OcrPageOutput(
            text = merged,
            languageTags = SearchTextUtils.detectLanguageTags(merged),
            hasBangla = hasBangla,
            hasLatin = hasLatin
        )
    }

    /**
     * Lightweight word-box detector used by the PDF viewer to draw highlight rectangles over
     * matching words on the currently visible page bitmap.
     */
    suspend fun findWordBoxes(
        bitmap: Bitmap,
        query: String
    ): List<NormalizedWordBox> = withContext(Dispatchers.Default) {
        val terms = SearchTextUtils.extractQueryTerms(query)
        if (terms.isEmpty() || bitmap.width <= 0 || bitmap.height <= 0 || bitmap.isRecycled) {
            return@withContext emptyList()
        }
        val loweredTerms = terms.map { it.lowercase(Locale.ROOT) }
        val visionResult = runCatching { recognizeLatinMlKit(bitmap) }.getOrNull()
            ?: return@withContext emptyList()
        val imgW = bitmap.width.toFloat().coerceAtLeast(1f)
        val imgH = bitmap.height.toFloat().coerceAtLeast(1f)
        val boxes = ArrayList<NormalizedWordBox>()
        for (block in visionResult.textBlocks) {
            for (line in block.lines) {
                for (element in line.elements) {
                    val word = element.text
                    val rect = element.boundingBox ?: continue
                    val loweredWord = word.lowercase(Locale.ROOT)
                    if (loweredTerms.any { term -> loweredWord.contains(term) }) {
                        boxes.add(
                            NormalizedWordBox(
                                text = word,
                                left = (rect.left / imgW).coerceIn(0f, 1f),
                                top = (rect.top / imgH).coerceIn(0f, 1f),
                                right = (rect.right / imgW).coerceIn(0f, 1f),
                                bottom = (rect.bottom / imgH).coerceIn(0f, 1f)
                            )
                        )
                    }
                }
            }
        }
        boxes
    }

    /**
     * Recognizes text from a local image file, downsampled safely to avoid OOM.
     */
    suspend fun recognizeImageFile(file: File, maxDimensionPx: Int = 1600): OcrPageOutput? =
        withContext(Dispatchers.IO) {
            if (!file.exists() || !file.isFile || file.length() <= 0L) return@withContext null
            val bmp = decodeDownsampledFile(file, maxDimensionPx) ?: return@withContext null
            try {
                recognizeBitmap(bmp)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

    /**
     * Recognizes text from a local MediaStore/SAF content Uri, downsampled safely.
     */
    suspend fun recognizeImageUri(uri: Uri, maxDimensionPx: Int = 1600): OcrPageOutput? =
        withContext(Dispatchers.IO) {
            val bmp = decodeDownsampledUri(uri, maxDimensionPx) ?: return@withContext null
            try {
                recognizeBitmap(bmp)
            } finally {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

    /**
     * Renders a PDF strictly page-by-page using [PdfRenderer], starting at [startPageIndex] (0-based)
     * so interrupted runs resume cleanly. Each rendered bitmap is recycled immediately after OCR.
     */
    suspend fun indexPdfPages(
        pdfFile: File,
        startPageIndex: Int = 0,
        maxRenderWidthPx: Int = 1400,
        onPageExtracted: suspend (pageNumber1Based: Int, totalPages: Int, output: OcrPageOutput) -> Unit
    ): Int = withContext(Dispatchers.IO) {
        if (!pdfFile.exists() || !pdfFile.isFile || pdfFile.length() <= 0L) return@withContext 0
        ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { renderer ->
                val pageCount = renderer.pageCount
                val startIdx = startPageIndex.coerceIn(0, pageCount)
                for (pageIndex in startIdx until pageCount) {
                    coroutineContext.ensureActive()
                    val bitmap = renderPdfPage(renderer, pageIndex, maxRenderWidthPx) ?: continue
                    val output = try {
                        recognizeBitmap(bitmap)
                    } finally {
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                    onPageExtracted(pageIndex + 1, pageCount, output)
                }
                pageCount
            }
        }
    }

    /**
     * Reads UTF-8 text from plain text / markdown / csv / json files (bounded size).
     */
    suspend fun readPlainTextFile(file: File, maxChars: Int = 200_000): OcrPageOutput? =
        withContext(Dispatchers.IO) {
            if (!file.exists() || !file.isFile || file.length() <= 0L) return@withContext null
            val raw = runCatching {
                file.inputStream().bufferedReader(Charsets.UTF_8).use { reader ->
                    val buffer = CharArray(8_192)
                    val sb = StringBuilder()
                    while (sb.length < maxChars) {
                        coroutineContext.ensureActive()
                        val read = reader.read(buffer, 0, minOf(buffer.size, maxChars - sb.length))
                        if (read < 0) break
                        sb.append(buffer, 0, read)
                    }
                    sb.toString()
                }
            }.getOrNull() ?: return@withContext null
            val clean = SearchTextUtils.normalizeExtractedText(raw, maxChars = maxChars)
            if (clean.isEmpty()) return@withContext null
            OcrPageOutput(
                text = clean,
                languageTags = SearchTextUtils.detectLanguageTags(clean),
                hasBangla = SearchTextUtils.containsBanglaScript(clean),
                hasLatin = SearchTextUtils.containsLatinScript(clean)
            )
        }

    private suspend fun recognizeLatinMlKit(bitmap: Bitmap): Text =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            latinRecognizer.process(input)
                .addOnSuccessListener { result ->
                    if (cont.isActive) cont.resume(result)
                }
                .addOnFailureListener { error ->
                    if (cont.isActive) cont.resumeWithException(error)
                }
        }

    private suspend fun recognizeBanglaTesseract(bitmap: Bitmap): String {
        val api = ensureTesseract() ?: return ""
        return tessMutex.withLock {
            coroutineContext.ensureActive()
            val argbBitmap = if (bitmap.config == Bitmap.Config.ARGB_8888) {
                bitmap
            } else {
                bitmap.copy(Bitmap.Config.ARGB_8888, false)
            }
            try {
                api.setImage(argbBitmap)
                api.utF8Text.orEmpty()
            } finally {
                if (argbBitmap !== bitmap && !argbBitmap.isRecycled) {
                    argbBitmap.recycle()
                }
            }
        }
    }

    private fun renderPdfPage(renderer: PdfRenderer, pageIndex: Int, maxWidthPx: Int): Bitmap? {
        return runCatching {
            renderer.openPage(pageIndex).use { page ->
                val targetWidth = minOf(maxWidthPx, maxOf(page.width * 2, 960)).coerceIn(720, 1800)
                val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1).toFloat()
                val targetHeight = (page.height * scale).toInt().coerceIn(240, 2600)
                val bmp = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
                Canvas(bmp).drawColor(AndroidColor.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                bmp
            }
        }.getOrNull()
    }

    internal fun decodeDownsampledFile(file: File, maxDimensionPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null
            applyExifRotation(raw, readExifOrientation(file.absolutePath))
        }.getOrNull()
    }

    internal fun decodeDownsampledUri(uri: Uri, maxDimensionPx: Int): Bitmap? {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val sampleSize = computeInSampleSize(bounds.outWidth, bounds.outHeight, maxDimensionPx)
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            } ?: return@runCatching null
            val orientation = context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
            applyExifRotation(raw, orientation)
        }.getOrNull()
    }

    private fun readExifOrientation(path: String): Int {
        return runCatching {
            ExifInterface(path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    }

    private fun applyExifRotation(bitmap: Bitmap, orientation: Int): Bitmap {
        val degrees = when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        if (degrees == 0f) return bitmap
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = runCatching {
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        }.getOrNull() ?: return bitmap
        if (rotated !== bitmap && !bitmap.isRecycled) bitmap.recycle()
        return rotated
    }

    private fun computeInSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        val maxSide = maxOf(width, height)
        while ((maxSide / sample) > maxDim * 1.5f) {
            sample *= 2
        }
        return sample.coerceAtLeast(1)
    }

    override fun close() {
        runCatching { latinRecognizer.close() }
        runCatching {
            tessApi?.recycle()
            tessApi = null
        }
    }
}
