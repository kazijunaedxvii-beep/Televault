package com.example.search.index

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class ObjectLabelOutput(
    val labels: List<DetectedObjectLabel>,
    val indexedText: String,
    val languageTags: String
)

/**
 * Strictly on-device ML Kit Image Labeling wrapper (bundled base model, confidence >= 0.70).
 * Never calls any cloud API or LLM. Always call [close] in a `finally` block.
 */
class OnDeviceObjectLabeler(
    private val minConfidence: Float = ObjectLabelSynonyms.MIN_CONFIDENCE
) : Closeable {

    private val labeler by lazy {
        val opts = ImageLabelerOptions.Builder()
            .setConfidenceThreshold(minConfidence)
            .build()
        ImageLabeling.getClient(opts)
    }

    suspend fun labelBitmap(bitmap: Bitmap): ObjectLabelOutput = withContext(Dispatchers.Default) {
        coroutineContext.ensureActive()
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
            return@withContext ObjectLabelOutput(emptyList(), "", "")
        }
        val raw = runCatching {
            processMlKit(bitmap)
        }.getOrElse { t ->
            if (t is kotlinx.coroutines.CancellationException) throw t
            emptyList()
        }
        val confident = ObjectLabelSynonyms.filterConfidentLabels(raw, minConfidence)
        val indexedText = ObjectLabelSynonyms.buildIndexedLabelText(confident)
        ObjectLabelOutput(
            labels = confident,
            indexedText = indexedText,
            languageTags = SearchTextUtils.detectLanguageTags(indexedText)
        )
    }

    private suspend fun processMlKit(bitmap: Bitmap): List<DetectedObjectLabel> =
        suspendCancellableCoroutine { cont ->
            val input = InputImage.fromBitmap(bitmap, 0)
            labeler.process(input)
                .addOnSuccessListener { labels ->
                    if (cont.isActive) {
                        cont.resume(
                            labels.map { DetectedObjectLabel(text = it.text, confidence = it.confidence) }
                        )
                    }
                }
                .addOnFailureListener { err ->
                    if (cont.isActive) cont.resumeWithException(err)
                }
        }

    override fun close() {
        runCatching { labeler.close() }
    }
}
