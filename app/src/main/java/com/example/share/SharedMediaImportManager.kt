package com.example.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.content.IntentCompat
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadDao
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.core.prefs.AppSettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class SharedImportProgress(
    val isImporting: Boolean = false,
    val completed: Int = 0,
    val total: Int = 0,
    val currentFileName: String = ""
)

data class SharedImportResult(
    val importedCount: Int = 0,
    val duplicateCount: Int = 0,
    val failedCount: Int = 0,
    val importedFiles: List<CloudFileEntity> = emptyList(),
    val categoryCounts: Map<SharedFileCategory, Int> = emptyMap()
)

/**
 * Handles incoming Android share-sheet intents (ACTION_SEND / ACTION_SEND_MULTIPLE):
 * - Streams original bytes unmodified into `filesDir/shared_imports/` via atomic `.part` rename
 * - Detects real file types via magic bytes before MIME/extension fallback
 * - Deduplicates via SHA-256 across existing local and cloud records
 * - Extracts and preserves EXIF, video, audio (including artwork), and document metadata
 * - Persists independently per file in Room so items survive restarts and appear immediately
 */
@Singleton
class SharedMediaImportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cloudFileDao: CloudFileDao,
    private val pendingUploadDao: PendingUploadDao,
    private val settingsRepository: AppSettingsRepository,
    private val metadataExtractor: SharedMediaMetadataExtractor
) {
    private val sharedImportsDir by lazy {
        File(context.filesDir, "shared_imports").apply {
            mkdirs()
            CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }
    private val thumbDir by lazy {
        File(context.filesDir, "vault_thumbs").apply {
            mkdirs()
            CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }

    private val _progress = MutableStateFlow(SharedImportProgress())
    val progress: StateFlow<SharedImportProgress> = _progress.asStateFlow()

    fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val action = intent.action ?: return emptyList()
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            return emptyList()
        }
        val uris = LinkedHashSet<Uri>()
        if (action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                uris.add(it)
            }
        } else {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.forEach { uri ->
                if (uri != null) uris.add(uri)
            }
        }
        intent.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { uris.add(it) }
            }
        }
        return uris.toList()
    }

    suspend fun importFromIntent(intent: Intent?): SharedImportResult = withContext(Dispatchers.IO) {
        val uris = extractSharedUris(intent)
        if (uris.isEmpty()) return@withContext SharedImportResult()

        val selectedChannelId = settingsRepository.getSnapshot().selectedChannelId
        val targetChannelId = selectedChannelId ?: LOCAL_IMPORT_CHANNEL_ID
        val declaredIntentMime = intent?.type?.takeIf { !it.equals("*/*", ignoreCase = true) }

        var imported = 0
        var duplicates = 0
        var failed = 0
        val createdEntities = mutableListOf<CloudFileEntity>()
        val categoryCounts = LinkedHashMap<SharedFileCategory, Int>()

        _progress.value = SharedImportProgress(
            isImporting = true,
            completed = 0,
            total = uris.size
        )

        try {
            uris.forEachIndexed { index, uri ->
                var tempPartFile: File? = null
                try {
                    val uriMeta = runCatching {
                        HashUtils.resolveFileMetadata(context.contentResolver, uri)
                    }.getOrNull()
                    val rawName = uriMeta?.name?.takeIf { it.isNotBlank() }
                        ?: "shared_${System.currentTimeMillis()}_${index + 1}"
                    val sanitizedName = HashUtils.sanitizeFilename(rawName)

                    _progress.value = SharedImportProgress(
                        isImporting = true,
                        completed = index,
                        total = uris.size,
                        currentFileName = sanitizedName
                    )

                    val internalId = "share_${UUID.randomUUID()}"
                    val partFile = File(sharedImportsDir, "${internalId}.part").also { tempPartFile = it }

                    val copyResult = context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(partFile).use { out ->
                            HashUtils.sha256AndCopy(input, out)
                        }
                    } ?: run {
                        failed++
                        return@forEachIndexed
                    }

                    if (copyResult.bytesCopied <= 0L || !partFile.exists()) {
                        runCatching { partFile.delete() }
                        failed++
                        return@forEachIndexed
                    }

                    // Deduplicate by SHA-256 across both local imports and cloud-indexed files.
                    val existing = cloudFileDao.findBySha256AnyChannel(copyResult.sha256)
                    if (existing != null) {
                        runCatching { partFile.delete() }
                        duplicates++
                        return@forEachIndexed
                    }

                    // Inspect magic bytes from the unmodified copied file.
                    val header = ByteArray(128)
                    val headerLen = runCatching {
                        partFile.inputStream().use { it.read(header) }.coerceAtLeast(0)
                    }.getOrDefault(0)
                    val trimmedHeader = if (headerLen == header.size) header else header.copyOf(headerLen)
                    val effectiveDeclaredMime = uriMeta?.mimeType?.takeIf {
                        it.isNotBlank() && !it.equals("application/octet-stream", ignoreCase = true)
                    } ?: declaredIntentMime
                    val detected = FileTypeDetector.detect(
                        header = trimmedHeader,
                        declaredMime = effectiveDeclaredMime,
                        fileName = sanitizedName
                    )

                    val finalName = if (!sanitizedName.contains('.') && !detected.suggestedExtension.isNullOrBlank()) {
                        "$sanitizedName.${detected.suggestedExtension}"
                    } else {
                        sanitizedName
                    }
                    val destFile = File(sharedImportsDir, "${internalId}_$finalName")
                    if (!partFile.renameTo(destFile)) {
                        partFile.copyTo(destFile, overwrite = true)
                        partFile.delete()
                    }
                    tempPartFile = null

                    val extracted = metadataExtractor.extract(
                        file = destFile,
                        detected = detected,
                        originalFilename = finalName,
                        thumbDir = thumbDir,
                        internalId = internalId
                    )

                    val categoryFolder = categoryFolderName(detected.category)
                    val timestamp = extracted.captureTimestampMs ?: System.currentTimeMillis()
                    val entity = CloudFileEntity(
                        internalId = internalId,
                        telegramChannelId = targetChannelId,
                        telegramMessageId = 0L,
                        originalFilename = finalName,
                        mimeType = detected.mimeType,
                        fileSize = copyResult.bytesCopied,
                        sha256Hash = copyResult.sha256,
                        uploadTimestamp = timestamp,
                        relativePath = categoryFolder,
                        thumbnailLocalPath = extracted.thumbnailPath,
                        localCachedPath = destFile.absolutePath,
                        isOfflinePinned = true,
                        mediaWidth = extracted.width,
                        mediaHeight = extracted.height,
                        durationSeconds = extracted.durationSeconds,
                        syncStatus = if (selectedChannelId != null) SyncStatus.PENDING.name else SyncStatus.SYNCED.name,
                        ocrText = extracted.extractedTextOrSummary,
                        aiLabels = extracted.tags,
                        exifSummary = extracted.exifSummary
                    )

                    // Persist each file independently so a later failure never rolls back earlier imports.
                    cloudFileDao.upsert(entity)

                    if (selectedChannelId != null) {
                        val pending = PendingUploadEntity(
                            uploadId = UUID.randomUUID().toString(),
                            sourceUri = Uri.fromFile(destFile).toString(),
                            stagedFilePath = destFile.absolutePath,
                            thumbnailPath = extracted.thumbnailPath,
                            originalFilename = finalName,
                            mimeType = detected.mimeType,
                            fileSize = copyResult.bytesCopied,
                            sha256Hash = copyResult.sha256,
                            relativePath = categoryFolder,
                            mediaWidth = extracted.width,
                            mediaHeight = extracted.height,
                            durationSeconds = extracted.durationSeconds,
                            status = SyncStatus.PENDING.name,
                            ocrText = extracted.extractedTextOrSummary,
                            exifSummary = extracted.exifSummary
                        )
                        pendingUploadDao.upsert(pending)
                    }

                    createdEntities.add(entity)
                    categoryCounts[detected.category] = (categoryCounts[detected.category] ?: 0) + 1
                    imported++
                } catch (_: Throwable) {
                    runCatching { tempPartFile?.delete() }
                    failed++
                }
            }
        } finally {
            _progress.value = SharedImportProgress(isImporting = false)
        }

        SharedImportResult(
            importedCount = imported,
            duplicateCount = duplicates,
            failedCount = failed,
            importedFiles = createdEntities,
            categoryCounts = categoryCounts
        )
    }

    companion object {
        const val LOCAL_IMPORT_CHANNEL_ID = 0L

        fun categoryFolderName(category: SharedFileCategory): String = when (category) {
            SharedFileCategory.PHOTO -> "Photos"
            SharedFileCategory.VIDEO -> "Videos"
            SharedFileCategory.AUDIO -> "Music"
            SharedFileCategory.DOCUMENT -> "Documents"
            SharedFileCategory.OTHER -> "Others"
        }

        fun formatCategorySummary(categoryCounts: Map<SharedFileCategory, Int>): String {
            if (categoryCounts.isEmpty()) return ""
            return categoryCounts.entries
                .filter { it.value > 0 }
                .joinToString(", ") { (category, count) ->
                    "${categoryFolderName(category)}: $count"
                }
        }

        fun clearHandledShareIntent(intent: Intent?) {
            if (intent == null) return
            if (intent.action == Intent.ACTION_SEND || intent.action == Intent.ACTION_SEND_MULTIPLE) {
                intent.action = Intent.ACTION_MAIN
                intent.removeExtra(Intent.EXTRA_STREAM)
                intent.clipData = null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    intent.identifier = null
                }
            }
        }
    }
}
