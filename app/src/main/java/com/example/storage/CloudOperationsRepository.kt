package com.example.storage

import android.content.Context
import android.net.Uri
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.HashUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.FileVersionDao
import com.example.database.FileVersionEntity
import com.example.database.PendingUploadDao
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordDao
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.search.ContentIndexer
import com.example.telegram.TdLibGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import android.util.Log
import com.example.core.util.VerifiedMediaPathCache
import com.example.database.MediaItemDao
import com.example.gallery.DeviceMediaThumbnailFetcher
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates Favorites, Recycle Bin (soft delete/restore/permanent delete), File Versions,
 * Copy, Private Vault locking, Offline folder caching, Local copy removal, Share Links,
 * Scanned PDF uploads, and Transfer History management.
 */
@Singleton
class CloudOperationsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tdLibGateway: TdLibGateway,
    private val cloudFileDao: CloudFileDao,
    private val fileVersionDao: FileVersionDao,
    private val pendingUploadDao: PendingUploadDao,
    private val transferRecordDao: TransferRecordDao,
    private val settingsRepository: AppSettingsRepository,
    private val storageRepository: StorageRepository,
    private val cryptoManager: KeystoreCryptoManager,
    private val contentIndexer: ContentIndexer,
    private val tombstoneStore: DeletedMediaTombstoneStore
) {
    private val scanUploadTempDir by lazy { File(context.cacheDir, "tdlib_upload_tmp").apply { mkdirs() } }
    private val captionSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val captionSyncSemaphore = Semaphore(4)
    @Volatile
    private var attachedMediaItemDao: MediaItemDao? = null

    fun attachMediaItemDao(dao: MediaItemDao) {
        attachedMediaItemDao = dao
    }

    fun observeFavoriteFiles(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            if (id == null) flowOf(emptyList()) else cloudFileDao.observeFavoriteFiles(id)
        }

    fun observeRecentlyViewed(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            if (id == null) flowOf(emptyList()) else cloudFileDao.observeRecentlyViewed(id)
        }

    fun observeDeletedFiles(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            if (id == null) flowOf(emptyList()) else cloudFileDao.observeDeletedFiles(id)
        }

    fun observeVaultFiles(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            if (id == null) flowOf(emptyList()) else cloudFileDao.observeVaultFiles(id)
        }

    fun observeOfflinePinnedFiles(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            if (id == null) flowOf(emptyList()) else cloudFileDao.observeOfflinePinnedFiles(id)
        }

    fun observeTransferRecords(): Flow<List<TransferRecordEntity>> = transferRecordDao.observeAll()

    fun observeVersions(fileInternalId: String): Flow<List<FileVersionEntity>> =
        fileVersionDao.observeVersions(fileInternalId)

    suspend fun toggleFavorite(internalId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val file = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        val updated = file.copy(isFavorite = !file.isFavorite)
        cloudFileDao.upsert(updated)
        storageRepository.syncFileCaptionToTelegram(updated)
        Result.success(updated.isFavorite)
    }

    suspend fun moveToRecycleBin(ids: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext Result.success(0)
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return@withContext Result.success(0)
        val now = System.currentTimeMillis()
        val entities = distinctIds.chunked(500).flatMap { cloudFileDao.getFilesByIds(it) }
        val toUpdate = mutableListOf<CloudFileEntity>()
        val deletedPairs = mutableListOf<Pair<Long, Long>>()
        for (file in entities) {
            if (file.telegramChannelId != 0L && file.telegramMessageId > 0L) {
                deletedPairs.add(file.telegramChannelId to file.telegramMessageId)
            }
            if (!file.isDeleted) {
                toUpdate.add(file.copy(isDeleted = true, deletedAt = now))
            }
            // Cancel any pending cloud download and evict thumbnail/path caches immediately
            runCatching { storageRepository.cancelActiveDownload(file.internalId) }
            DeviceMediaThumbnailFetcher.invalidateCloudThumbnailsFor(
                context = context,
                internalId = file.internalId,
                candidatePaths = listOf(file.thumbnailLocalPath, file.localCachedPath)
            )
        }
        if (toUpdate.isNotEmpty()) {
            cloudFileDao.upsertAll(toUpdate)
        }
        tombstoneStore.markCloudDeleted(internalIds = distinctIds, channelMessagePairs = deletedPairs)
        attachedMediaItemDao?.let { dao ->
            runCatching {
                distinctIds.chunked(200).forEach { chunk ->
                    dao.trashByCloudIds(chunk, now, "CLOUD_ONLY")
                }
            }.onFailure { err ->
                Log.w("CloudOpsRepo", "Failed to mirror Recycle Bin trash to media_items", err)
            }
        }

        if (toUpdate.isNotEmpty()) {
            val snapshot = toUpdate.toList()
            captionSyncScope.launch {
                for (updated in snapshot) {
                    launch {
                        captionSyncSemaphore.withPermit {
                            runCatching { storageRepository.syncFileCaptionToTelegram(updated) }
                                .onFailure { err ->
                                    Log.w("CloudOpsRepo", "Deferred trash caption sync failed for ${updated.internalId}", err)
                                }
                        }
                    }
                }
            }
        }
        Result.success(toUpdate.size)
    }

    suspend fun restoreFromRecycleBin(ids: List<String>): Result<Int> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext Result.success(0)
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        if (distinctIds.isEmpty()) return@withContext Result.success(0)
        val entities = distinctIds.chunked(500).flatMap { cloudFileDao.getFilesByIds(it) }
        val toRestore = mutableListOf<CloudFileEntity>()
        val restoredPairs = mutableListOf<Pair<Long, Long>>()
        for (file in entities) {
            if (file.telegramChannelId != 0L && file.telegramMessageId > 0L) {
                restoredPairs.add(file.telegramChannelId to file.telegramMessageId)
            }
            if (file.isDeleted) {
                toRestore.add(file.copy(isDeleted = false, deletedAt = null))
            }
        }
        if (toRestore.isNotEmpty()) {
            cloudFileDao.upsertAll(toRestore)
        }
        tombstoneStore.unmarkCloudDeleted(internalIds = distinctIds, channelMessagePairs = restoredPairs)
        attachedMediaItemDao?.let { dao ->
            val now = System.currentTimeMillis()
            runCatching {
                distinctIds.chunked(200).forEach { chunk ->
                    dao.restoreByCloudIds(chunk, now)
                }
            }.onFailure { err ->
                Log.w("CloudOpsRepo", "Failed to mirror Recycle Bin restore to media_items", err)
            }
        }

        if (toRestore.isNotEmpty()) {
            val snapshot = toRestore.toList()
            captionSyncScope.launch {
                for (updated in snapshot) {
                    launch {
                        captionSyncSemaphore.withPermit {
                            runCatching { storageRepository.syncFileCaptionToTelegram(updated) }
                                .onFailure { err ->
                                    Log.w("CloudOpsRepo", "Deferred restore caption sync failed for ${updated.internalId}", err)
                                }
                        }
                    }
                }
            }
        }
        Result.success(toRestore.size)
    }

    suspend fun permanentlyDeleteFromRecycleBin(ids: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext Result.success(Unit)
        ids.chunked(500).forEach { chunk ->
            fileVersionDao.deleteForFiles(chunk)
        }
        storageRepository.deleteFiles(ids)
    }

    suspend fun setVaultLocked(ids: List<String>, locked: Boolean): Result<Int> = withContext(Dispatchers.IO) {
        var count = 0
        for (id in ids) {
            val file = cloudFileDao.getFileById(id) ?: continue
            val updated = file.copy(isVaultLocked = locked)
            cloudFileDao.upsert(updated)
            storageRepository.syncFileCaptionToTelegram(updated)
            count++
        }
        Result.success(count)
    }

    suspend fun copyFilesToFolder(ids: List<String>, targetFolderId: String?): Result<Int> =
        withContext(Dispatchers.IO) {
            val channelId = settingsRepository.getSnapshot().selectedChannelId
                ?: return@withContext Result.failure(IllegalStateException("No active Telegram channel"))
            var copied = 0
            for (id in ids) {
                val src = cloudFileDao.getFileById(id) ?: continue
                val localDownloaded = storageRepository.downloadFile(src.internalId, pinOffline = false).getOrNull()
                    ?: continue
                val uploadId = UUID.randomUUID().toString()
                val baseName = src.originalFilename.substringBeforeLast('.')
                val ext = src.originalFilename.substringAfterLast('.', "")
                val copyName = if (src.folderId == targetFolderId) {
                    if (ext.isNotBlank()) "${baseName}_copy.$ext" else "${src.originalFilename}_copy"
                } else {
                    src.originalFilename
                }
                val tempCopy = File(scanUploadTempDir, "${uploadId}_$copyName")
                localDownloaded.copyTo(tempCopy, overwrite = true)

                val payload = FileMetadataPayload(
                    internalId = uploadId,
                    originalFilename = copyName,
                    mimeType = src.mimeType,
                    fileSize = tempCopy.length(),
                    sha256Hash = src.sha256Hash.ifBlank { HashUtils.sha256(tempCopy) },
                    uploadTimestamp = System.currentTimeMillis(),
                    folderId = targetFolderId,
                    mediaWidth = src.mediaWidth,
                    mediaHeight = src.mediaHeight,
                    durationSeconds = src.durationSeconds
                )
                val caption = CloudMetadataCodec.encodeFileCaption(payload)
                val sent = tdLibGateway.uploadDocumentMessage(
                    chatId = channelId,
                    localFilePath = tempCopy.absolutePath,
                    thumbnailPath = src.thumbnailLocalPath,
                    caption = caption
                )
                tempCopy.delete()
                sent.onSuccess { msg ->
                    cloudFileDao.upsert(
                        CloudFileEntity(
                            internalId = uploadId,
                            telegramChannelId = channelId,
                            telegramMessageId = msg.messageId,
                            telegramFileId = msg.fileId,
                            telegramRemoteFileId = msg.remoteFileId,
                            originalFilename = copyName,
                            mimeType = src.mimeType,
                            fileSize = src.fileSize,
                            sha256Hash = payload.sha256Hash,
                            uploadTimestamp = payload.uploadTimestamp,
                            folderId = targetFolderId,
                            thumbnailLocalPath = src.thumbnailLocalPath,
                            thumbnailFileId = msg.thumbnailFileId,
                            thumbnailRemoteFileId = msg.thumbnailRemoteFileId,
                            mediaWidth = src.mediaWidth,
                            mediaHeight = src.mediaHeight,
                            durationSeconds = src.durationSeconds,
                            syncStatus = SyncStatus.SYNCED.name
                        )
                    )
                    copied++
                }
            }
            Result.success(copied)
        }

    suspend fun downloadFolderOffline(folderId: String?): Result<Int> = withContext(Dispatchers.IO) {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("No active channel"))
        val targets = cloudFileDao.getAllFilesForChannel(channelId)
            .filter { it.isCloudBackedUp && !it.isVaultLocked && it.folderId == folderId }
            .map { it.internalId }
        if (targets.isEmpty()) return@withContext Result.success(0)
        val enqueued = storageRepository.enqueueDownloads(
            internalIds = targets,
            exportToGallery = false,
            pinOffline = true
        )
        Result.success(enqueued.queuedCount + enqueued.alreadyActiveCount)
    }

    /**
     * Deletes ONLY the local device copy / cache & clears offline pin without touching Telegram cloud.
     */
    suspend fun removeLocalCopyOnly(internalId: String): Result<Long> = withContext(Dispatchers.IO) {
        val file = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        if (!file.isCloudBackedUp) {
            return@withContext Result.failure(
                IllegalStateException("File is not backed up to Telegram yet — keeping local copy")
            )
        }
        var freed = 0L
        file.localCachedPath?.let { path ->
            VerifiedMediaPathCache.invalidate(path)
            val f = File(path)
            if (f.exists()) {
                freed = f.length()
                f.delete()
            }
        }
        DeviceMediaThumbnailFetcher.invalidateCloudThumbnailsFor(
            context = context,
            internalId = internalId,
            candidatePaths = listOf(file.localCachedPath)
        )
        cloudFileDao.updateLocalCachePath(internalId, null, null)
        cloudFileDao.setOfflinePinned(internalId, false)
        Result.success(freed)
    }

    suspend fun stageScannedPdfForUpload(
        pdfFile: File,
        displayFilename: String,
        folderId: String?,
        ocrText: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        if (!pdfFile.exists()) return@withContext Result.failure(IllegalStateException("Scanned PDF not found"))
        val uploadId = UUID.randomUUID().toString()
        val safeName = HashUtils.sanitizeFilename(
            if (displayFilename.endsWith(".pdf", true)) displayFilename else "$displayFilename.pdf"
        )
        val stagedFile = File(scanUploadTempDir, "${uploadId}_$safeName")
        val copyResult = pdfFile.inputStream().use { input ->
            FileOutputStream(stagedFile).use { out ->
                HashUtils.sha256AndCopy(input, out)
            }
        }
        val meta = contentIndexer.extractOnDeviceMetadata(stagedFile, "application/pdf", safeName)
        val combinedOcr = listOfNotNull(ocrText?.takeIf { it.isNotBlank() }, meta.extractedTextOrSummary)
            .joinToString(" • ")
            .ifBlank { null }

        val pending = PendingUploadEntity(
            uploadId = uploadId,
            sourceUri = Uri.fromFile(stagedFile).toString(),
            stagedFilePath = stagedFile.absolutePath,
            originalFilename = safeName,
            mimeType = "application/pdf",
            fileSize = stagedFile.length(),
            sha256Hash = copyResult.sha256,
            folderId = folderId,
            status = SyncStatus.PENDING.name,
            ocrText = combinedOcr
        )
        pendingUploadDao.upsert(pending)
        transferRecordDao.upsert(
            TransferRecordEntity(
                transferId = "up_$uploadId",
                fileInternalId = uploadId,
                fileName = safeName,
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = stagedFile.length(),
                status = TransferStatus.PENDING.name
            )
        )
        Result.success(uploadId)
    }

    suspend fun restoreVersion(versionId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val version = fileVersionDao.findById(versionId)
            ?: return@withContext Result.failure(IllegalArgumentException("Version not found"))
        val current = cloudFileDao.getFileById(version.fileInternalId)
            ?: return@withContext Result.failure(IllegalArgumentException("Target file not found"))

        // Snapshot current active file first so zero history is lost
        fileVersionDao.insert(
            FileVersionEntity(
                versionId = UUID.randomUUID().toString(),
                fileInternalId = current.internalId,
                versionNumber = current.versionNumber,
                telegramChannelId = current.telegramChannelId,
                telegramMessageId = current.telegramMessageId,
                telegramFileId = current.telegramFileId,
                telegramRemoteFileId = current.telegramRemoteFileId,
                originalFilename = current.originalFilename,
                mimeType = current.mimeType,
                fileSize = current.fileSize,
                sha256Hash = current.sha256Hash,
                createdAt = current.uploadTimestamp,
                isClientEncrypted = current.isClientEncrypted,
                note = "Before rollback to v${version.versionNumber}"
            )
        )

        // Evict stale local cache and thumbnail before switching pointer back to historical message
        current.localCachedPath?.let { runCatching { File(it).delete() } }
        current.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
        val restored = current.copy(
            telegramMessageId = version.telegramMessageId,
            telegramFileId = version.telegramFileId,
            telegramRemoteFileId = version.telegramRemoteFileId,
            originalFilename = version.originalFilename,
            fileSize = version.fileSize,
            sha256Hash = version.sha256Hash,
            isClientEncrypted = version.isClientEncrypted,
            localCachedPath = null,
            thumbnailLocalPath = null,
            versionNumber = current.versionNumber + 1
        )
        cloudFileDao.upsert(restored)
        storageRepository.syncFileCaptionToTelegram(restored)
        Result.success(Unit)
    }

    suspend fun getTelegramShareLink(internalId: String): Result<String> = withContext(Dispatchers.IO) {
        val file = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        if (!file.isCloudBackedUp) {
            return@withContext Result.failure(
                IllegalStateException("Telegram link is available after backup completes")
            )
        }
        tdLibGateway.getMessageLink(file.telegramChannelId, file.telegramMessageId)
    }

    suspend fun enrichFileSearchMetadata(
        internalId: String,
        useCloudGeminiIfConfigured: Boolean
    ): Result<String> = withContext(Dispatchers.IO) {
        val file = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        val local = storageRepository.prepareFileForViewing(internalId).getOrNull()
            ?: return@withContext Result.failure(IllegalStateException("Download file first to inspect metadata"))

        val extracted = contentIndexer.extractOnDeviceMetadata(local, file.mimeType, file.originalFilename)
        var aiTags = extracted.visualTags
        if (useCloudGeminiIfConfigured && file.isImage) {
            val apiKey = cryptoManager.readEncryptedString(KeystoreCryptoManager.KEY_GEMINI_API_KEY)
            if (!apiKey.isNullOrBlank()) {
                contentIndexer.enrichImageWithUserGeminiKey(local, apiKey).onSuccess { geminiTags ->
                    aiTags = geminiTags
                }
            }
        }
        cloudFileDao.updateSearchEnrichment(
            internalId = internalId,
            ocrText = extracted.extractedTextOrSummary ?: file.ocrText,
            aiLabels = aiTags ?: file.aiLabels,
            exifSummary = extracted.exifSummary ?: file.exifSummary
        )
        val summary = listOfNotNull(extracted.exifSummary, aiTags, extracted.extractedTextOrSummary)
            .joinToString(" • ")
            .ifBlank { "No additional EXIF or document metadata found" }
        Result.success(summary)
    }

    suspend fun clearCompletedTransfers() {
        transferRecordDao.clearCompleted()
    }
}
