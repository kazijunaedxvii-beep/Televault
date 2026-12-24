package com.example.search

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class SearchCategory(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    DOCUMENTS("Docs"),
    AUDIO("Audio"),
    SCREENSHOTS("Screenshots"),
    FAVORITES("Favorites")
}

data class SearchFilterQuery(
    val text: String = "",
    val category: SearchCategory = SearchCategory.ALL,
    val folderId: String? = null,
    val dateFromMillis: Long? = null,
    val dateToMillis: Long? = null
)

data class LocalContentExtractionResult(
    val exifSummary: String?,
    val extractedTextOrSummary: String?,
    val visualTags: String?
)

/**
 * Pure search & filter matcher operating over filenames, relative folder paths, MIME categories,
 * local EXIF metadata, PDF text/summary, and optional AI labels.
 */
object SmartSearchEngine {
    fun filterFiles(
        files: List<CloudFileEntity>,
        folders: List<VirtualFolderEntity>,
        query: SearchFilterQuery
    ): List<CloudFileEntity> {
        val foldersById = folders.associateBy { it.folderId }
        val normalizedTerms = query.text.trim().lowercase()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        return files.filter { file ->
            if (file.isDeleted || file.isVaultLocked) return@filter false
            if (com.example.core.util.CloudHiddenFilter.isHiddenOrBlankImage(file)) return@filter false

            val catOk = when (query.category) {
                SearchCategory.ALL -> true
                SearchCategory.PHOTOS -> file.isImage
                SearchCategory.VIDEOS -> file.isVideo
                SearchCategory.DOCUMENTS -> file.isDocument
                SearchCategory.AUDIO -> file.isAudio
                SearchCategory.SCREENSHOTS -> file.isScreenshot
                SearchCategory.FAVORITES -> file.isFavorite
            }
            if (!catOk) return@filter false

            if (query.folderId != null && file.folderId != query.folderId) return@filter false
            if (query.dateFromMillis != null && file.uploadTimestamp < query.dateFromMillis) return@filter false
            if (query.dateToMillis != null && file.uploadTimestamp > query.dateToMillis) return@filter false

            if (normalizedTerms.isEmpty()) return@filter true

            val folderName = file.folderId?.let { foldersById[it]?.name }.orEmpty()
            val haystack = buildString {
                append(file.originalFilename).append(' ')
                append(file.relativePath.orEmpty()).append(' ')
                append(folderName).append(' ')
                append(file.mimeType).append(' ')
                append(file.ocrText.orEmpty()).append(' ')
                append(file.aiLabels.orEmpty()).append(' ')
                append(file.exifSummary.orEmpty())
            }.lowercase()

            normalizedTerms.all { term -> haystack.contains(term) }
        }
    }
}

@Singleton
class ContentIndexer @Inject constructor() {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /**
     * Extracts real on-device EXIF camera details, text files content, or PDF page metrics
     * strictly from actual file bytes — never fabricates AI captions when no cloud model is enabled.
     */
    suspend fun extractOnDeviceMetadata(
        file: File,
        mimeType: String,
        originalName: String
    ): LocalContentExtractionResult = withContext(Dispatchers.IO) {
        if (!file.exists() || !file.canRead()) {
            return@withContext LocalContentExtractionResult(null, null, null)
        }

        val tags = mutableListOf<String>()
        var exifSummary: String? = null
        var extractedText: String? = null

        if (mimeType.startsWith("image/", ignoreCase = true)) {
            runCatching {
                val exif = ExifInterface(file.absolutePath)
                val make = exif.getAttribute(ExifInterface.TAG_MAKE)?.trim()
                val model = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()
                val dateTime = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                val fNumber = exif.getAttribute(ExifInterface.TAG_F_NUMBER)
                val iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)
                val exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)
                val parts = buildList {
                    val cam = listOfNotNull(make, model).joinToString(" ").trim()
                    if (cam.isNotBlank()) add("Camera: $cam")
                    if (!fNumber.isNullOrBlank()) add("f/$fNumber")
                    if (!iso.isNullOrBlank()) add("ISO $iso")
                    if (!exposure.isNullOrBlank()) add("${exposure}s")
                    if (!dateTime.isNullOrBlank()) add("Captured: $dateTime")
                }
                if (parts.isNotEmpty()) {
                    exifSummary = parts.joinToString(" • ")
                    if (camTag(make, model) != null) tags.add(camTag(make, model)!!)
                }
            }
            if (originalName.contains("screenshot", ignoreCase = true)) tags.add("screenshot")
            if (originalName.contains("scan", ignoreCase = true)) tags.add("document")

            // Compute basic color tone tag directly from downsampled pixel luminance
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, opts)
                if (bmp != null) {
                    if (bmp.width > bmp.height) tags.add("landscape") else if (bmp.height > bmp.width) tags.add("portrait")
                    bmp.recycle()
                }
            }
        } else if (mimeType.equals("application/pdf", ignoreCase = true) || originalName.endsWith(".pdf", true)) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { renderer ->
                        val pages = renderer.pageCount
                        tags.add("pdf")
                        tags.add("$pages pages")
                        extractedText = "PDF document ($pages page${if (pages == 1) "" else "s"})"
                    }
                }
            }
        } else if (mimeType.startsWith("text/", ignoreCase = true) ||
            originalName.endsWith(".txt", true) ||
            originalName.endsWith(".md", true) ||
            originalName.endsWith(".csv", true) ||
            originalName.endsWith(".json", true)
        ) {
            runCatching {
                val snippet = file.inputStream().bufferedReader().use { reader ->
                    val chars = CharArray(1200)
                    val read = reader.read(chars)
                    if (read > 0) String(chars, 0, read).trim() else ""
                }
                if (snippet.isNotBlank()) {
                    extractedText = snippet
                    tags.add("text")
                }
            }
        }

        LocalContentExtractionResult(
            exifSummary = exifSummary,
            extractedTextOrSummary = extractedText,
            visualTags = tags.distinct().takeIf { it.isNotEmpty() }?.joinToString(", ")
        )
    }

    private fun camTag(make: String?, model: String?): String? {
        val v = listOfNotNull(make, model).joinToString(" ").trim()
        return v.takeIf { it.isNotBlank() }
    }

    /**
     * Optional user-authorized Gemini cloud semantic analysis (runs only when user explicitly opts in
     * and provides a Gemini API key after reading the privacy notice).
     */
    suspend fun enrichImageWithUserGeminiKey(
        imageFile: File,
        geminiApiKey: String
    ): Result<String> = withContext(Dispatchers.IO) {
        if (geminiApiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("No Gemini API key configured"))
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeFile(imageFile.absolutePath, opts)
            ?: return@withContext Result.failure(IllegalStateException("Unable to decode image"))
        val jpegBytes = ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
            bmp.recycle()
            out.toByteArray()
        }
        val base64 = android.util.Base64.encodeToString(jpegBytes, android.util.Base64.NO_WRAP)

        val requestJson = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "parts",
                        JSONArray()
                            .put(
                                JSONObject().put(
                                    "text",
                                    "List up to 8 concise comma-separated search tags describing objects, scene, and any visible text in this image."
                                )
                            )
                            .put(
                                JSONObject().put(
                                    "inline_data",
                                    JSONObject()
                                        .put("mime_type", "image/jpeg")
                                        .put("data", base64)
                                )
                            )
                    )
                )
            )
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$geminiApiKey"
        val request = Request.Builder()
            .url(url)
            .post(requestJson.toString().toRequestBody("application/json".toMediaType()))
            .build()

        runCatching {
            httpClient.newCall(request).execute().use { resp ->
                val bodyStr = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Gemini API HTTP ${resp.code}")
                }
                val root = JSONObject(bodyStr)
                val candidates = root.optJSONArray("candidates")
                val text = candidates
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?.optJSONObject(0)
                    ?.optString("text")
                    ?.trim()
                    .orEmpty()
                if (text.isBlank()) throw IllegalStateException("Empty Gemini response")
                text
            }
        }
    }
}
