package com.example.search

import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
 * Pure search & filter matcher operating over filenames, relative folder paths,
 * folder names, MIME categories, date ranges, and EXIF camera summary.
 */
object SmartSearchEngine {
    private val whitespaceRegex = Regex("\\s+")

    fun filterFiles(
        files: List<CloudFileEntity>,
        folders: List<VirtualFolderEntity>,
        query: SearchFilterQuery,
        extraTextById: (CloudFileEntity) -> String? = { null }
    ): List<CloudFileEntity> {
        val foldersById = folders.associateBy { it.folderId }
        val normalizedTerms = query.text.trim().lowercase()
            .split(whitespaceRegex)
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
            val extra = extraTextById(file).orEmpty()
            val haystack = buildString {
                append(file.originalFilename).append(' ')
                append(file.relativePath.orEmpty()).append(' ')
                append(folderName).append(' ')
                append(file.mimeType).append(' ')
                append(file.exifSummary.orEmpty())
                if (extra.isNotBlank()) {
                    append(' ').append(extra)
                }
            }.lowercase()

            normalizedTerms.all { term -> haystack.contains(term) }
        }
    }
}

@Singleton
class ContentIndexer @Inject constructor() {

    /**
     * Extracts lightweight on-device EXIF camera details and PDF page metrics
     * strictly from file metadata headers without OCR or object detection.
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
                    camTag(make, model)?.let { tags.add(it) }
                }
            }
            if (originalName.contains("screenshot", ignoreCase = true)) tags.add("screenshot")
            if (originalName.contains("scan", ignoreCase = true)) tags.add("document")

            runCatching {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, opts)
                if (opts.outWidth > 0 && opts.outHeight > 0) {
                    if (opts.outWidth > opts.outHeight) tags.add("landscape")
                    else if (opts.outHeight > opts.outWidth) tags.add("portrait")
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
}
