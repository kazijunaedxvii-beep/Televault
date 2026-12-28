package com.example.share

import android.content.ClipData
import android.content.ContentResolver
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
import com.example.database.TransferDirection
import com.example.database.TransferRecordDao
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.core.prefs.AppSettingsRepository
import com.example.storage.TransferMetadataHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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
    val queuedForUploadCount: Int = 0,
    val hasConfiguredChannel: Boolean = false,
    val importedFiles: List<CloudFileEntity> = emptyList(),
    val categoryCounts: Map<SharedFileCategory, Int> = emptyMap(),
    val errorMessages: List<String> = emptyList()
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
    private val transferRecordDao: TransferRecordDao,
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

    private val appImportScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _progress = MutableStateFlow(SharedImportProgress())
    val progress: StateFlow<SharedImportProgress> = _progress.asStateFlow()

    fun enqueueShareImportAsync(
        intent: Intent?,
        onCompleted: suspend (SharedImportResult) -> Unit
    ) {
        val snapshot = intent?.let { Intent(it) } ?: return
        appImportScope.launch {
            val res = importFromIntent(snapshot)
            onCompleted(res)
        }
    }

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
        var queuedForUpload = 0
        val createdEntities = mutableListOf<CloudFileEntity>()
        val categoryCounts = LinkedHashMap<SharedFileCategory, Int>()
        val errorMessages = mutableListOf<String>()

        _progress.value = SharedImportProgress(
            isImporting = true,
            completed = 0,
            total = uris.size
        )

        val persistable = intent?.flags?.and(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION) != 0
        try {
            uris.forEachIndexed { index, uri ->
                var tempPartFile: File? = null
                val uploadId = "share_${UUID.randomUUID()}"
                val internalId = uploadId
                val transferId = "up_$uploadId"
                val now = System.currentTimeMillis()
                var registeredTransferName = "shared_${now}_${index + 1}"
                var registeredMime = declaredIntentMime ?: "application/octet-stream"
                var registeredSize = 0L
                try {
                    if (persistable && uri.scheme == "content") {
                        runCatching {
                            context.contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION
                            )
                        }
                    }

                    val uriMeta = runCatching {
                        HashUtils.resolveFileMetadata(context.contentResolver, uri)
                    }.getOrNull()
                    val rawName = uriMeta?.name?.takeIf { it.isNotBlank() }
                        ?: uri.lastPathSegment?.substringAfterLast('/')?.substringBefore('?')?.takeIf { it.isNotBlank() }
                        ?: "shared_${now}_${index + 1}"
                    val sanitizedName = HashUtils.sanitizeFilename(rawName)
                    registeredTransferName = sanitizedName
                    registeredSize = (uriMeta?.size ?: 0L).coerceAtLeast(0L)
                    registeredMime = uriMeta?.mimeType?.takeIf {
                        it.isNotBlank() && !it.equals("application/octet-stream", ignoreCase = true)
                    } ?: declaredIntentMime ?: "application/octet-stream"

                    // Register persistent transfer record BEFORE copying or uploading begins.
                    val preCategory = TransferMetadataHelper.resolveCategory(registeredMime, sanitizedName)
                    transferRecordDao.upsert(
                        TransferRecordEntity(
                            transferId = transferId,
                            fileInternalId = uploadId,
                            fileName = sanitizedName,
                            mimeType = registeredMime,
                            direction = TransferDirection.UPLOAD.name,
                            totalBytes = registeredSize,
                            transferredBytes = 0L,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.INITIALIZING.name,
                            errorMessage = null,
                            createdAt = now + index,
                            updatedAt = now + index,
                            source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                            destination = preCategory.displayLabel,
                            category = preCategory.name,
                            sourceUri = uri.toString(),
                            idempotencyKey = TransferMetadataHelper.shareIntentIdempotencyKey(listOf(uri.toString()))
                        )
                    )

                    _progress.value = SharedImportProgress(
                        isImporting = true,
                        completed = index,
                        total = uris.size,
                        currentFileName = sanitizedName
                    )

                    val partFile = File(sharedImportsDir, "${internalId}.part").also { tempPartFile = it }

                    val copyResult = context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(partFile).use { out ->
                            HashUtils.sha256AndCopy(input, out)
                        }
                    } ?: run {
                    val openError = "Unable to open $sanitizedName"
                        transferRecordDao.upsert(
                            TransferRecordEntity(
                                transferId = transferId,
                                fileInternalId = uploadId,
                                fileName = sanitizedName,
                                mimeType = registeredMime,
                                direction = TransferDirection.UPLOAD.name,
                                totalBytes = registeredSize,
                                transferredBytes = 0L,
                                speedBytesPerSec = 0L,
                                status = TransferStatus.FAILED.name,
                                errorMessage = openError,
                                createdAt = now + index,
                                updatedAt = System.currentTimeMillis(),
                                source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                                destination = preCategory.displayLabel,
                                category = preCategory.name,
                                sourceUri = uri.toString()
                            )
                        )
                        errorMessages.add(openError)
                        failed++
                        return@forEachIndexed
                    }

                    if (copyResult.bytesCopied <= 0L || !partFile.exists()) {
                        runCatching { partFile.delete() }
                        val emptyError = "Shared file \"$sanitizedName\" is empty"
                        transferRecordDao.upsert(
                            TransferRecordEntity(
                                transferId = transferId,
                                fileInternalId = uploadId,
                                fileName = sanitizedName,
                                mimeType = registeredMime,
                                direction = TransferDirection.UPLOAD.name,
                                totalBytes = 0L,
                                transferredBytes = 0L,
                                speedBytesPerSec = 0L,
                                status = TransferStatus.FAILED.name,
                                errorMessage = emptyError,
                                createdAt = now + index,
                                updatedAt = System.currentTimeMillis(),
                                source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                                destination = preCategory.displayLabel,
                                category = preCategory.name,
                                sourceUri = uri.toString()
                            )
                        )
                        errorMessages.add(emptyError)
                        failed++
                        return@forEachIndexed
                    }

                    // Deduplicate by SHA-256 only against verified cloud-backed-up items or already-queued uploads.
                    val existingCloud = cloudFileDao.findBackedUpBySha256AnyChannel(copyResult.sha256)
                    val existingPending = pendingUploadDao.findBySha256(copyResult.sha256)
                    if (existingCloud != null || existingPending != null) {
                        runCatching { partFile.delete() }
                        transferRecordDao.deleteById(transferId)
                        duplicates++
                        return@forEachIndexed
                    }

                    // Inspect 512-byte magic header (supports POSIX TAR at offset 257 and all media/docs/archives).
                    val header = ByteArray(512)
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
                    val vaultRootPrefix = sharedImportsDir.canonicalPath + File.separator
                    if (!destFile.canonicalPath.startsWith(vaultRootPrefix)) {
                        throw SecurityException("Unsafe shared filename resolved outside vault directory")
                    }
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
                    val categoryLabel = TransferMetadataHelper.resolveCategory(detected.mimeType, finalName)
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
                        isOfflinePinned = false,
                        mediaWidth = extracted.width,
                        mediaHeight = extracted.height,
                        durationSeconds = extracted.durationSeconds,
                        // Always mark newly shared local files NOT backed up until Telegram confirms upload.
                        syncStatus = SyncStatus.PENDING.name,
                        ocrText = extracted.extractedTextOrSummary,
                        aiLabels = extracted.tags,
                        exifSummary = extracted.exifSummary
                    )

                    // Persist local DB record + pending upload + transfer row independently per file
                    // BEFORE triggering network upload (survives cold start while Telegram initializes).
                    cloudFileDao.upsert(entity)

                    val shareIdempKey = TransferMetadataHelper.shareIntentIdempotencyKey(
                        uriStrings = listOf(uri.toString()),
                        sha256 = copyResult.sha256
                    )

                    val pending = PendingUploadEntity(
                        uploadId = uploadId,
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
                    transferRecordDao.upsert(
                        TransferRecordEntity(
                            transferId = transferId,
                            fileInternalId = internalId,
                            fileName = finalName,
                            mimeType = detected.mimeType,
                            direction = TransferDirection.UPLOAD.name,
                            totalBytes = copyResult.bytesCopied,
                            transferredBytes = 0L,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.PENDING.name,
                            errorMessage = null,
                            createdAt = now + index,
                            updatedAt = System.currentTimeMillis(),
                            source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                            destination = categoryLabel.displayLabel,
                            category = categoryLabel.name,
                            sourceUri = uri.toString(),
                            localOutputPath = destFile.absolutePath,
                            idempotencyKey = shareIdempKey
                        )
                    )
                    queuedForUpload++

                    createdEntities.add(entity)
                    categoryCounts[detected.category] = (categoryCounts[detected.category] ?: 0) + 1
                    imported++
                } catch (t: Throwable) {
                    Log.e("SharedMediaImport", "Share import failed for $uri", t)
                    runCatching { tempPartFile?.delete() }
                    val failMsg = t.message?.takeIf { it.isNotBlank() } ?: "Share import failed"
                    errorMessages.add(failMsg)
                    runCatching {
                        val fallbackCat = TransferMetadataHelper.resolveCategory(registeredMime, registeredTransferName)
                        transferRecordDao.upsert(
                            TransferRecordEntity(
                                transferId = transferId,
                                fileInternalId = uploadId,
                                fileName = registeredTransferName,
                                mimeType = registeredMime,
                                direction = TransferDirection.UPLOAD.name,
                                totalBytes = registeredSize,
                                transferredBytes = 0L,
                                speedBytesPerSec = 0L,
                                status = TransferStatus.FAILED.name,
                                errorMessage = failMsg,
                                createdAt = now + index,
                                updatedAt = System.currentTimeMillis(),
                                source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                                destination = fallbackCat.displayLabel,
                                category = fallbackCat.name,
                                sourceUri = uri.toString()
                            )
                        )
                    }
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
            queuedForUploadCount = queuedForUpload,
            hasConfiguredChannel = selectedChannelId != null,
            importedFiles = createdEntities,
            categoryCounts = categoryCounts,
            errorMessages = errorMessages
        )
    }

    companion object {
        const val LOCAL_IMPORT_CHANNEL_ID = 0L

        fun categoryFolderName(category: SharedFileCategory): String = when (category) {
            SharedFileCategory.PHOTO -> "Photos"
            SharedFileCategory.VIDEO -> "Videos"
            SharedFileCategory.AUDIO -> "Music"
            SharedFileCategory.DOCUMENT -> "Documents"
            SharedFileCategory.ARCHIVE -> "Archives"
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
                intent.removeExtra(Intent.EXTRA_TEXT)
                intent.removeExtra(Intent.EXTRA_SUBJECT)
                intent.clipData = null
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    intent.identifier = null
                }
            }
        }
    }
}

/**
 * Shared outgoing Android Share Sheet / Open-with intent builder.
 * Attaches ClipData and FLAG_GRANT_READ_URI_PERMISSION on both the inner intent
 * and the chooser wrapper so Android 10–15 previews render reliably and target apps
 * never hit SecurityException / "Unable to attach file" on single or multi-file shares.
 */
object ShareSheetHelper {

    fun resolveCommonMimeType(mimeTypes: List<String>, fallback: String = "*/*"): String {
        val cleaned = mimeTypes
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() && it != "*/*" && it != "application/octet-stream" }
            .distinct()
        if (cleaned.isEmpty()) return fallback
        if (cleaned.size == 1) return cleaned.first()
        val topLevels = cleaned.map { it.substringBefore('/') }.distinct()
        return if (topLevels.size == 1 && topLevels.first() in setOf("image", "video", "audio", "text")) {
            "${topLevels.first()}/*"
        } else {
            "*/*"
        }
    }

    fun buildSendChooserIntent(
        uris: List<Uri>,
        mimeType: String,
        title: String,
        contentResolver: ContentResolver? = null
    ): Intent {
        val resolvedMime = mimeType.ifBlank { "*/*" }
        val clip = buildClipData(uris, title, contentResolver)
        val inner = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = resolvedMime
                putExtra(Intent.EXTRA_STREAM, uris.first())
                if (clip != null) clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = resolvedMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
                if (clip != null) clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return Intent.createChooser(inner, title).apply {
            if (clip != null) clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun buildViewChooserIntent(
        uri: Uri,
        mimeType: String,
        title: String,
        contentResolver: ContentResolver? = null
    ): Intent {
        val resolvedMime = mimeType.ifBlank { "*/*" }
        val clip = buildClipData(listOf(uri), title, contentResolver)
        val inner = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, resolvedMime)
            if (clip != null) clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(inner, title).apply {
            if (clip != null) clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun buildClipData(
        uris: List<Uri>,
        label: String,
        contentResolver: ContentResolver?
    ): ClipData? {
        if (uris.isEmpty()) return null
        val first = uris.first()
        val clip = if (contentResolver != null) {
            runCatching { ClipData.newUri(contentResolver, label, first) }
                .getOrElse { ClipData.newRawUri(label, first) }
        } else {
            ClipData.newRawUri(label, first)
        }
        for (i in 1 until uris.size) {
            clip.addItem(ClipData.Item(uris[i]))
        }
        return clip
    }
}

