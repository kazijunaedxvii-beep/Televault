package com.example.storage

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.example.R
import com.example.backup.SingleMediaBackupWorker
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemDao
import com.example.database.MediaItemEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordDao
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.DeviceMediaRepository
import com.example.telegram.TdLibGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

enum class MediaTransferKind {
    DOWNLOAD_TO_GALLERY,
    BACKUP_UPLOAD,
    SHARE_PREPARE
}

enum class MediaTransferStatus {
    IDLE,
    QUEUED,
    RUNNING,
    SUCCEEDED,
    FAILED,
    CANCELLED
}

data class MediaTransferState(
    val mediaId: String,
    val kind: MediaTransferKind,
    val status: MediaTransferStatus,
    val progressPercent: Int = 0,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val message: String? = null,
    val savedGalleryUri: Uri? = null
)

sealed interface DownloadToGalleryOutcome {
    data class AlreadyOnDevice(val uri: Uri?) : DownloadToGalleryOutcome
    data class SavedToGallery(val uri: Uri, val displayName: String) : DownloadToGalleryOutcome
    data class Failure(
        val message: String,
        val isNetworkError: Boolean = false,
        val isStorageFull: Boolean = false
    ) : DownloadToGalleryOutcome
}

data class PreparedSharePayload(
    val contentUri: Uri,
    val mimeType: String,
    val tempCacheFile: File? = null
)

enum class EditedSaveMode {
    SAVE_AS_COPY,
    REPLACE_ORIGINAL
}

data class SavedEditResult(
    val newUri: Uri,
    val displayName: String,
    val undoBackupFile: File?,
    val replacedOriginalUri: Uri?
)

@Singleton
class TransferManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaItemDao: MediaItemDao,
    private val cloudFileDao: CloudFileDao,
    private val transferRecordDao: TransferRecordDao,
    private val storageRepository: StorageRepository,
    private val deviceMediaRepository: DeviceMediaRepository,
    private val tdLibGateway: TdLibGateway,
    private val settingsRepository: AppSettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val shareCacheDir by lazy { File(context.cacheDir, "share_tmp").apply { mkdirs() } }
    private val editBackupDir by lazy { File(context.cacheDir, "edit_undo_tmp").apply { mkdirs() } }

    private val _transferStates = MutableStateFlow<Map<String, MediaTransferState>>(emptyMap())
    val transferStates: StateFlow<Map<String, MediaTransferState>> = _transferStates.asStateFlow()

    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()
    private val activeShareJobs = ConcurrentHashMap<String, Job>()
    private val speedTracker = TransferSpeedTracker()

    companion object {
        const val TRANSFER_CHANNEL_ID = "televault_transfers"
        private const val SHARE_CACHE_MAX_AGE_MS = 15 * 60 * 1000L
    }

    init {
        ensureNotificationChannel()
        cleanupStaleTempFiles()
        observeCloudDownloadProgress()
    }

    private fun observeCloudDownloadProgress() {
        scope.launch {
            storageRepository.activeDownloadProgress.collectLatest { dlMap ->
                if (dlMap.isEmpty()) return@collectLatest
                val currentStates = _transferStates.value
                val updated = currentStates.toMutableMap()
                var changed = false
                for ((mediaId, state) in currentStates) {
                    if (state.status != MediaTransferStatus.RUNNING) continue
                    val item = mediaItemDao.getById(mediaId) ?: continue
                    val fileId = item.telegramFileId ?: continue
                    val frac = dlMap[fileId] ?: continue
                    val pct = (frac * 100f).toInt().coerceIn(0, 99)
                    if (pct != state.progressPercent) {
                        updated[mediaId] = state.copy(
                            progressPercent = pct,
                            bytesTransferred = (item.size * frac).toLong()
                        )
                        changed = true
                        postTransferNotification(
                            mediaId = mediaId,
                            title = item.displayName,
                            text = if (state.kind == MediaTransferKind.SHARE_PREPARE) {
                                "Preparing to share ($pct%)"
                            } else {
                                "Downloading from Telegram ($pct%)"
                            },
                            progressPercent = pct,
                            ongoing = true
                        )
                    }
                }
                if (changed) {
                    _transferStates.value = updated
                }
            }
        }
    }

    fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null && nm.getNotificationChannel(TRANSFER_CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    TRANSFER_CHANNEL_ID,
                    "TeleVault Transfers",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Photo & video uploads, downloads, and share preparation"
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    fun isNetworkAvailable(requireUnmetered: Boolean = false): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        if (!hasInternet) return false
        return if (requireUnmetered) {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } else {
            true
        }
    }

    fun hasEnoughDiskSpace(requiredBytes: Long): Boolean {
        if (requiredBytes <= 0L) return true
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            val avail = stat.availableBytes
            avail > requiredBytes + 16L * 1024L * 1024L
        }.getOrDefault(true)
    }

    /**
     * Prepares a `content://` FileProvider or MediaStore URI for sharing.
     * Cloud-only files download into `cacheDir/share_tmp/` with live cancelable progress.
     */
    suspend fun prepareSharePayload(
        item: MediaItemEntity,
        onProgress: (Int) -> Unit = {}
    ): Result<PreparedSharePayload> = withContext(Dispatchers.IO) {
        val localUriStr = item.localUri
        if (!localUriStr.isNullOrBlank()) {
            val parsed = runCatching { Uri.parse(localUriStr) }.getOrNull()
            if (parsed != null) {
                val shareableUri = if (parsed.scheme == "file") {
                    val file = parsed.path?.let(::File)
                    if (file != null && file.exists() && file.length() > 0L) {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                    } else null
                } else {
                    val readable = runCatching {
                        context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { true } ?: false
                    }.getOrDefault(false)
                    if (readable) parsed else null
                }
                if (shareableUri != null) {
                    return@withContext Result.success(
                        PreparedSharePayload(
                            contentUri = shareableUri,
                            mimeType = item.mimeType.ifBlank {
                                if (item.isVideo) "video/*" else "image/*"
                            },
                            tempCacheFile = null
                        )
                    )
                }
            }
        }

        val cloudId = item.cloudInternalId
            ?: return@withContext Result.failure(IllegalStateException("Media source unavailable"))
        if (!isNetworkAvailable()) {
            return@withContext Result.failure(IllegalStateException("No network connection"))
        }
        if (!hasEnoughDiskSpace(item.size)) {
            return@withContext Result.failure(IllegalStateException("Not enough storage space to prepare file"))
        }

        val job = coroutineContext[Job]
        if (job != null) activeShareJobs[item.id] = job

        updateTransferState(
            MediaTransferState(
                mediaId = item.id,
                kind = MediaTransferKind.SHARE_PREPARE,
                status = MediaTransferStatus.RUNNING,
                progressPercent = 0,
                totalBytes = item.size
            )
        )
        onProgress(0)

        try {
            val fetched = storageRepository.prepareFileForViewing(cloudId).getOrElse { err ->
                updateTransferState(
                    MediaTransferState(
                        mediaId = item.id,
                        kind = MediaTransferKind.SHARE_PREPARE,
                        status = MediaTransferStatus.FAILED,
                        message = err.message ?: "Download failed"
                    )
                )
                return@withContext Result.failure(err)
            }
            val safeName = HashUtils.sanitizeFilename(item.displayName)
            val shareTemp = File(shareCacheDir, "${UUID.randomUUID().toString().take(8)}_$safeName")
            fetched.copyTo(shareTemp, overwrite = true)
            storageRepository.releaseTemporaryViewCache(cloudId)

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                shareTemp
            )
            onProgress(100)
            updateTransferState(
                MediaTransferState(
                    mediaId = item.id,
                    kind = MediaTransferKind.SHARE_PREPARE,
                    status = MediaTransferStatus.SUCCEEDED,
                    progressPercent = 100
                )
            )
            Result.success(
                PreparedSharePayload(
                    contentUri = contentUri,
                    mimeType = item.mimeType.ifBlank {
                        if (item.isVideo) "video/*" else "image/*"
                    },
                    tempCacheFile = shareTemp
                )
            )
        } catch (ce: CancellationException) {
            storageRepository.cancelActiveDownload(cloudId)
            updateTransferState(
                MediaTransferState(
                    mediaId = item.id,
                    kind = MediaTransferKind.SHARE_PREPARE,
                    status = MediaTransferStatus.CANCELLED
                )
            )
            Result.failure(ce)
        } finally {
            activeShareJobs.remove(item.id)
        }
    }

    fun cancelSharePreparation(mediaId: String, cloudInternalId: String?) {
        activeShareJobs.remove(mediaId)?.cancel()
        if (cloudInternalId != null) {
            scope.launch {
                storageRepository.cancelActiveDownload(cloudInternalId)
            }
        }
        updateTransferState(
            MediaTransferState(
                mediaId = mediaId,
                kind = MediaTransferKind.SHARE_PREPARE,
                status = MediaTransferStatus.CANCELLED
            )
        )
    }

    fun cleanupShareTempFile(tempFile: File?) {
        if (tempFile == null) return
        scope.launch {
            // Give target app ample time to read via FileProvider before cleanup
            kotlinx.coroutines.delay(120_000L)
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    /**
     * Downloads original photo/video from Telegram via TDLib into MediaStore:
     * `Pictures/TeleVault` for images, `Movies/TeleVault` for videos.
     */
    suspend fun downloadToGallery(item: MediaItemEntity): DownloadToGalleryOutcome = withContext(Dispatchers.IO) {
        val existingUri = item.localUri?.takeIf { it.isNotBlank() && isUriPresentOnDevice(it) }
        if (existingUri != null) {
            return@withContext DownloadToGalleryOutcome.AlreadyOnDevice(Uri.parse(existingUri))
        }

        val cloudId = item.cloudInternalId
            ?: return@withContext DownloadToGalleryOutcome.Failure("No Telegram cloud source found.")

        if (!isNetworkAvailable()) {
            return@withContext DownloadToGalleryOutcome.Failure(
                message = "No network connection available.",
                isNetworkError = true
            )
        }
        if (!hasEnoughDiskSpace(item.size)) {
            return@withContext DownloadToGalleryOutcome.Failure(
                message = "Not enough free device storage space.",
                isStorageFull = true
            )
        }

        val job = coroutineContext[Job]
        if (job != null) activeDownloadJobs[item.id] = job

        updateTransferState(
            MediaTransferState(
                mediaId = item.id,
                kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                status = MediaTransferStatus.RUNNING,
                progressPercent = 0,
                totalBytes = item.size
            )
        )
        postTransferNotification(
            mediaId = item.id,
            title = item.displayName,
            text = "Downloading original to TeleVault Gallery...",
            progressPercent = 0,
            ongoing = true
        )

        try {
            val fetchedFile = storageRepository.downloadFile(
                internalId = cloudId,
                pinOffline = false,
                priority = 24,
                trackInTransfers = true,
                exportToGallery = false
            ).getOrElse { err ->
                val msg = err.localizedMessage ?: "Download failed"
                updateTransferState(
                    MediaTransferState(
                        mediaId = item.id,
                        kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                        status = MediaTransferStatus.FAILED,
                        message = msg
                    )
                )
                postTransferNotification(
                    mediaId = item.id,
                    title = item.displayName,
                    text = "Download failed: $msg",
                    progressPercent = 0,
                    ongoing = false
                )
                return@withContext DownloadToGalleryOutcome.Failure(
                    message = msg,
                    isNetworkError = !isNetworkAvailable()
                )
            }

            val savedUri = exportFileToTeleVaultMediaStore(
                sourceFile = fetchedFile,
                displayName = item.displayName,
                mimeType = item.mimeType,
                isVideo = item.isVideo
            ).getOrElse { err ->
                val msg = err.localizedMessage ?: "Unable to save to Gallery"
                val dlTransferId = "dl_$cloudId"
                val existingRec = transferRecordDao.findById(dlTransferId)
                if (existingRec != null) {
                    transferRecordDao.upsert(
                        existingRec.copy(
                            status = TransferStatus.FAILED.name,
                            speedBytesPerSec = 0L,
                            errorMessage = msg,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                updateTransferState(
                    MediaTransferState(
                        mediaId = item.id,
                        kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                        status = MediaTransferStatus.FAILED,
                        message = msg
                    )
                )
                return@withContext DownloadToGalleryOutcome.Failure(msg)
            }

            val dlTransferId = "dl_$cloudId"
            val galleryDest = if (item.isVideo) "Movies/TeleVault" else "Pictures/TeleVault"
            val existingDlRec = transferRecordDao.findById(dlTransferId)
            val resolvedCategory = TransferMetadataHelper.resolveCategory(item.mimeType, item.displayName).name
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = dlTransferId,
                    fileInternalId = cloudId,
                    fileName = item.displayName,
                    mimeType = item.mimeType,
                    direction = TransferDirection.DOWNLOAD.name,
                    totalBytes = maxOf(item.size, existingDlRec?.totalBytes ?: 0L),
                    transferredBytes = maxOf(item.size, existingDlRec?.totalBytes ?: 0L),
                    speedBytesPerSec = 0L,
                    status = TransferStatus.COMPLETED.name,
                    errorMessage = null,
                    createdAt = existingDlRec?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis(),
                    source = TransferMetadataHelper.SOURCE_CLOUD,
                    destination = galleryDest,
                    category = resolvedCategory,
                    isKeepOffline = false,
                    localOutputPath = savedUri.toString(),
                    idempotencyKey = TransferMetadataHelper.downloadIdempotencyKey(cloudId)
                )
            )

            storageRepository.releaseTemporaryViewCache(cloudId)
            mediaItemDao.updateLocalUri(item.id, savedUri.toString())
            deviceMediaRepository.refreshAsync()

            updateTransferState(
                MediaTransferState(
                    mediaId = item.id,
                    kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                    status = MediaTransferStatus.SUCCEEDED,
                    progressPercent = 100,
                    bytesTransferred = item.size,
                    totalBytes = item.size,
                    message = "Saved to Gallery",
                    savedGalleryUri = savedUri
                )
            )
            postTransferNotification(
                mediaId = item.id,
                title = item.displayName,
                text = "Saved to Gallery (TeleVault)",
                progressPercent = 100,
                ongoing = false
            )
            DownloadToGalleryOutcome.SavedToGallery(savedUri, item.displayName)
        } catch (ce: CancellationException) {
            storageRepository.cancelActiveDownload(cloudId)
            updateTransferState(
                MediaTransferState(
                    mediaId = item.id,
                    kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                    status = MediaTransferStatus.CANCELLED,
                    message = "Download cancelled"
                )
            )
            cancelTransferNotification(item.id)
            DownloadToGalleryOutcome.Failure("Download cancelled")
        } finally {
            activeDownloadJobs.remove(item.id)
        }
    }

    fun cancelGalleryDownload(mediaId: String, cloudInternalId: String?) {
        activeDownloadJobs.remove(mediaId)?.cancel()
        if (cloudInternalId != null) {
            scope.launch {
                storageRepository.cancelActiveDownload(cloudInternalId)
            }
        }
        updateTransferState(
            MediaTransferState(
                mediaId = mediaId,
                kind = MediaTransferKind.DOWNLOAD_TO_GALLERY,
                status = MediaTransferStatus.CANCELLED
            )
        )
        cancelTransferNotification(mediaId)
    }

    /**
     * Enqueues a WorkManager upload for a single local photo/video, preserving original quality
     * (uploads as TDLib document) and syncing progress/state back to Room `media_items`.
     */
    suspend fun enqueueSingleBackup(item: MediaItemEntity): Result<String> = withContext(Dispatchers.IO) {
        if (item.parsedBackupState == MediaBackupState.BACKED_UP) {
            return@withContext Result.success("Already backed up")
        }
        val localUriStr = item.localUri
            ?: return@withContext Result.failure(IllegalStateException("No local file found to back up"))
        val settings = settingsRepository.getSnapshot()
        if (settings.selectedChannelId == null) {
            return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first"))
        }

        val internalId = item.cloudInternalId ?: item.id
        val transferId = "up_$internalId"
        val now = System.currentTimeMillis()
        val hasNetwork = isNetworkAvailable(requireUnmetered = settings.wifiOnlyBackup)
        val initialStatus = if (hasNetwork) TransferStatus.PENDING.name else TransferStatus.WAITING_FOR_NETWORK.name
        val category = TransferMetadataHelper.resolveCategory(item.mimeType, item.displayName)
        val destination = TransferMetadataHelper.resolveUploadDestination(item.mimeType, item.displayName)
        val existingRec = transferRecordDao.findById(transferId)
        transferRecordDao.upsert(
            TransferRecordEntity(
                transferId = transferId,
                fileInternalId = internalId,
                fileName = HashUtils.sanitizeFilename(item.displayName),
                mimeType = item.mimeType,
                direction = TransferDirection.UPLOAD.name,
                totalBytes = item.size.coerceAtLeast(0L),
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                status = initialStatus,
                errorMessage = if (hasNetwork) null else "Waiting for network connection",
                createdAt = existingRec?.createdAt ?: now,
                updatedAt = now,
                source = TransferMetadataHelper.SOURCE_DEVICE,
                destination = destination,
                category = category.name,
                isKeepOffline = false,
                retryCount = existingRec?.retryCount ?: 0,
                sourceUri = localUriStr,
                idempotencyKey = TransferMetadataHelper.uploadIdempotencyKey(internalId, item.hash)
            )
        )

        mediaItemDao.upsert(item.copy(backupState = MediaBackupState.UPLOADING.name, uploadProgress = 0, lastError = null))
        updateTransferState(
            MediaTransferState(
                mediaId = item.id,
                kind = MediaTransferKind.BACKUP_UPLOAD,
                status = MediaTransferStatus.QUEUED,
                progressPercent = 0,
                totalBytes = item.size
            )
        )

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (settings.wifiOnlyBackup) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()

        val workRequest = OneTimeWorkRequestBuilder<SingleMediaBackupWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setInputData(
                workDataOf(
                    SingleMediaBackupWorker.KEY_MEDIA_ID to item.id,
                    SingleMediaBackupWorker.KEY_SOURCE_URI to localUriStr
                )
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "single_backup_${item.id}",
            ExistingWorkPolicy.KEEP,
            workRequest
        )
        Result.success("Backing up ${item.displayName}")
    }

    /**
     * Called inside [SingleMediaBackupWorker] to hash, deduplicate, and upload original quality via TDLib document.
     */
    suspend fun performSingleItemBackup(mediaId: String, sourceUriStr: String): Result<Unit> = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getSnapshot()
        val channelId = settings.selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("No Telegram channel configured"))

        val item = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item missing"))
        val uri = Uri.parse(sourceUriStr)
        val safeName = HashUtils.sanitizeFilename(item.displayName)
        val tempFile = File(context.cacheDir, "tdlib_upload_tmp/${UUID.randomUUID().toString().take(8)}_$safeName")
        tempFile.parentFile?.mkdirs()

        try {
            val hashResult = context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { out ->
                    HashUtils.sha256AndCopy(input, out)
                }
            } ?: return@withContext Result.failure(IllegalStateException("Cannot read device file"))

            val sha = hashResult.sha256
            val internalId = item.cloudInternalId ?: item.id
            val transferId = "up_$internalId"
            val existingRec = transferRecordDao.findById(transferId)
            val transferCreatedAt = existingRec?.createdAt ?: System.currentTimeMillis()
            val uploadCategory = TransferMetadataHelper.resolveCategory(item.mimeType, safeName)
            val uploadDest = TransferMetadataHelper.resolveUploadDestination(item.mimeType, safeName)
            val uploadIdempKey = TransferMetadataHelper.uploadIdempotencyKey(internalId, sha)

            val existingCloud = cloudFileDao.findBackedUpBySha256(channelId, sha)
            if (existingCloud != null) {
                mediaItemDao.updateBackupState(
                    id = mediaId,
                    state = MediaBackupState.BACKED_UP.name,
                    progress = 100,
                    telegramFileId = existingCloud.telegramFileId,
                    telegramMessageId = existingCloud.telegramMessageId,
                    lastError = null
                )
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = transferId,
                        fileInternalId = existingCloud.internalId,
                        fileName = safeName,
                        mimeType = item.mimeType,
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = tempFile.length(),
                        transferredBytes = tempFile.length(),
                        speedBytesPerSec = 0L,
                        status = TransferStatus.COMPLETED.name,
                        errorMessage = null,
                        createdAt = transferCreatedAt,
                        updatedAt = System.currentTimeMillis(),
                        source = TransferMetadataHelper.SOURCE_DEVICE,
                        destination = uploadDest,
                        category = uploadCategory.name,
                        sourceUri = sourceUriStr,
                        idempotencyKey = uploadIdempKey
                    )
                )
                tempFile.delete()
                return@withContext Result.success(Unit)
            }

            mediaItemDao.updateBackupState(
                id = mediaId,
                state = MediaBackupState.UPLOADING.name,
                progress = 8,
                lastError = null
            )
            updateTransferState(
                MediaTransferState(
                    mediaId = mediaId,
                    kind = MediaTransferKind.BACKUP_UPLOAD,
                    status = MediaTransferStatus.RUNNING,
                    progressPercent = 8,
                    totalBytes = tempFile.length()
                )
            )

            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    fileInternalId = internalId,
                    fileName = safeName,
                    mimeType = item.mimeType,
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = tempFile.length(),
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.INITIALIZING.name,
                    errorMessage = null,
                    createdAt = transferCreatedAt,
                    updatedAt = System.currentTimeMillis(),
                    source = TransferMetadataHelper.SOURCE_DEVICE,
                    destination = uploadDest,
                    category = uploadCategory.name,
                    retryCount = existingRec?.retryCount ?: 0,
                    sourceUri = sourceUriStr,
                    idempotencyKey = uploadIdempKey
                )
            )
            val payload = FileMetadataPayload(
                internalId = internalId,
                originalFilename = safeName,
                mimeType = item.mimeType,
                fileSize = tempFile.length(),
                sha256Hash = sha,
                uploadTimestamp = item.dateTaken.takeIf { it > 0L } ?: System.currentTimeMillis(),
                mediaWidth = item.width,
                mediaHeight = item.height,
                durationSeconds = (item.durationMs / 1000L).toInt().coerceAtLeast(0),
                isFavorite = item.favorite,
                isVaultLocked = item.isVaultLocked
            )
            val caption = CloudMetadataCodec.encodeFileCaption(payload)

            val expectedUploadPath = runCatching { tempFile.canonicalPath }.getOrDefault(tempFile.absolutePath)
            val progressListener = scope.launch {
                var lastDbWriteMs = 0L
                tdLibGateway.updates.collect { event ->
                    if (event is com.example.telegram.TdLibUpdateEvent.FileProgress &&
                        (event.isUploadingActive || event.isUploadingCompleted)
                    ) {
                        val eventPath = event.localPath.takeIf { it.isNotBlank() }?.let { path ->
                            runCatching { File(path).canonicalPath }.getOrDefault(path)
                        }
                        if (eventPath == null || eventPath != expectedUploadPath) {
                            return@collect
                        }
                        val total = maxOf(event.expectedSize, tempFile.length()).coerceAtLeast(1L)
                        val uploaded = if (event.isUploadingCompleted) total else event.uploadedSize.coerceIn(0L, total)
                        val pct = ((uploaded.toFloat() / total.toFloat()) * 100f).toInt().coerceIn(8, 99)
                        val now = System.currentTimeMillis()
                        if (event.isUploadingCompleted || now - lastDbWriteMs >= 350L) {
                            lastDbWriteMs = now
                            val speed = if (event.isUploadingCompleted) {
                                speedTracker.remove(transferId)
                                0L
                            } else {
                                speedTracker.recordAndComputeBps(transferId, uploaded, now)
                            }
                            mediaItemDao.updateBackupState(
                                id = mediaId,
                                state = MediaBackupState.UPLOADING.name,
                                progress = pct,
                                lastError = null
                            )
                            transferRecordDao.upsert(
                                TransferRecordEntity(
                                    transferId = transferId,
                                    fileInternalId = internalId,
                                    fileName = safeName,
                                    mimeType = item.mimeType,
                                    direction = TransferDirection.UPLOAD.name,
                                    totalBytes = total,
                                    transferredBytes = uploaded,
                                    speedBytesPerSec = speed,
                                    status = TransferStatus.ACTIVE.name,
                                    errorMessage = null,
                                    createdAt = transferCreatedAt,
                                    updatedAt = now,
                                    source = TransferMetadataHelper.SOURCE_DEVICE,
                                    destination = uploadDest,
                                    category = uploadCategory.name,
                                    retryCount = existingRec?.retryCount ?: 0,
                                    sourceUri = sourceUriStr,
                                    idempotencyKey = uploadIdempKey
                                )
                            )
                        }
                        updateTransferState(
                            MediaTransferState(
                                mediaId = mediaId,
                                kind = MediaTransferKind.BACKUP_UPLOAD,
                                status = MediaTransferStatus.RUNNING,
                                progressPercent = pct,
                                bytesTransferred = uploaded,
                                totalBytes = total
                            )
                        )
                    }
                }
            }

            val uploadOutcome = try {
                tdLibGateway.uploadDocumentMessage(
                    chatId = channelId,
                    localFilePath = tempFile.absolutePath,
                    thumbnailPath = null,
                    caption = caption
                )
            } finally {
                progressListener.cancel()
            }

            val sent = uploadOutcome.getOrElse { err ->
                val msg = err.localizedMessage ?: "Upload failed"
                val isNetErr = TransferMetadataHelper.isNetworkFailure(err)
                speedTracker.remove(transferId)
                mediaItemDao.updateBackupState(
                    id = mediaId,
                    state = MediaBackupState.FAILED.name,
                    progress = 0,
                    lastError = msg
                )
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = transferId,
                        fileInternalId = internalId,
                        fileName = safeName,
                        mimeType = item.mimeType,
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = tempFile.length(),
                        transferredBytes = 0L,
                        speedBytesPerSec = 0L,
                        status = if (isNetErr) TransferStatus.WAITING_FOR_NETWORK.name else TransferStatus.FAILED.name,
                        errorMessage = msg,
                        createdAt = transferCreatedAt,
                        updatedAt = System.currentTimeMillis(),
                        source = TransferMetadataHelper.SOURCE_DEVICE,
                        destination = uploadDest,
                        category = uploadCategory.name,
                        retryCount = (existingRec?.retryCount ?: 0) + 1,
                        sourceUri = sourceUriStr,
                        idempotencyKey = uploadIdempKey
                    )
                )
                updateTransferState(
                    MediaTransferState(
                        mediaId = mediaId,
                        kind = MediaTransferKind.BACKUP_UPLOAD,
                        status = MediaTransferStatus.FAILED,
                        message = msg
                    )
                )
                postTransferNotification(mediaId, item.displayName, "Backup failed: $msg", 0, false)
                return@withContext Result.failure(err)
            }

            val localSize = tempFile.length()
            if (sent.fileSize > 0L && localSize > 0L && sent.fileSize != localSize) {
                val msg = "Integrity verification failed: size mismatch (${sent.fileSize} vs $localSize bytes)"
                mediaItemDao.updateBackupState(
                    id = mediaId,
                    state = MediaBackupState.FAILED.name,
                    progress = 0,
                    lastError = msg
                )
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = transferId,
                        fileInternalId = internalId,
                        fileName = safeName,
                        mimeType = item.mimeType,
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = localSize,
                        transferredBytes = localSize,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.FAILED.name,
                        errorMessage = msg,
                        createdAt = transferCreatedAt,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                updateTransferState(
                    MediaTransferState(
                        mediaId = mediaId,
                        kind = MediaTransferKind.BACKUP_UPLOAD,
                        status = MediaTransferStatus.FAILED,
                        message = msg
                    )
                )
                postTransferNotification(mediaId, item.displayName, "Backup failed: $msg", 0, false)
                return@withContext Result.failure(IllegalStateException(msg))
            }

            val cloudEntity = CloudFileEntity(
                internalId = internalId,
                telegramChannelId = channelId,
                telegramMessageId = sent.messageId,
                telegramFileId = sent.fileId,
                telegramRemoteFileId = sent.remoteFileId,
                originalFilename = safeName,
                mimeType = item.mimeType,
                fileSize = localSize,
                sha256Hash = sha,
                uploadTimestamp = payload.uploadTimestamp,
                albumId = item.albumId,
                mediaWidth = item.width,
                mediaHeight = item.height,
                durationSeconds = payload.durationSeconds,
                syncStatus = SyncStatus.SYNCED.name,
                isFavorite = item.favorite,
                isVaultLocked = item.isVaultLocked
            )
            cloudFileDao.upsert(cloudEntity)

            mediaItemDao.upsert(
                item.copy(
                    cloudInternalId = internalId,
                    telegramChannelId = channelId,
                    telegramMessageId = sent.messageId,
                    telegramFileId = sent.fileId,
                    hash = sha,
                    backupState = MediaBackupState.BACKED_UP.name,
                    uploadProgress = 100,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
            speedTracker.remove(transferId)
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    fileInternalId = internalId,
                    fileName = safeName,
                    mimeType = item.mimeType,
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = localSize,
                    transferredBytes = localSize,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.COMPLETED.name,
                    errorMessage = null,
                    createdAt = transferCreatedAt,
                    updatedAt = System.currentTimeMillis(),
                    source = TransferMetadataHelper.SOURCE_DEVICE,
                    destination = uploadDest,
                    category = uploadCategory.name,
                    retryCount = existingRec?.retryCount ?: 0,
                    sourceUri = sourceUriStr,
                    idempotencyKey = uploadIdempKey
                )
            )
            updateTransferState(
                MediaTransferState(
                    mediaId = mediaId,
                    kind = MediaTransferKind.BACKUP_UPLOAD,
                    status = MediaTransferStatus.SUCCEEDED,
                    progressPercent = 100,
                    bytesTransferred = localSize,
                    totalBytes = localSize,
                    message = "Backed up"
                )
            )
            postTransferNotification(mediaId, item.displayName, "Backed up to TeleVault", 100, false)
            Result.success(Unit)
        } finally {
            runCatching { if (tempFile.exists()) tempFile.delete() }
        }
    }

    /**
     * Rotates an image by [rotationDegreesCw] (90/180/270):
     * - For JPEG: attempts lossless EXIF orientation tag transformation first when writing a file or
     *   updating local copy.
     * - For other formats (PNG/WEBP/HEIC): re-encodes at JPEG quality 95.
     */
    suspend fun saveRotatedImage(
        item: MediaItemEntity,
        rotationDegreesCw: Int,
        mode: EditedSaveMode
    ): Result<SavedEditResult> = withContext(Dispatchers.IO) {
        val normalized = ((rotationDegreesCw % 360) + 360) % 360
        if (normalized == 0) {
            return@withContext Result.failure(IllegalArgumentException("No rotation applied"))
        }
        val sourceFile = resolveEditableLocalFile(item)
            ?: return@withContext Result.failure(IllegalStateException("Original image unavailable on device"))

        val undoFile = File(editBackupDir, "undo_${UUID.randomUUID().toString().take(8)}_${sourceFile.name}")
        runCatching { sourceFile.copyTo(undoFile, overwrite = true) }

        val isJpeg = item.mimeType.equals("image/jpeg", true) ||
            item.displayName.endsWith(".jpg", true) ||
            item.displayName.endsWith(".jpeg", true)

        val tempEdited = File(context.cacheDir, "edited_${UUID.randomUUID().toString().take(8)}.jpg")
        try {
            if (isJpeg) {
                sourceFile.copyTo(tempEdited, overwrite = true)
                val exif = ExifInterface(tempEdited.absolutePath)
                val currentOrient = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
                val steps = (normalized / 90).coerceIn(1, 3)
                var nextOrient = currentOrient
                repeat(steps) {
                    nextOrient = rotateExifOrientationCw90(nextOrient)
                }
                exif.setAttribute(ExifInterface.TAG_ORIENTATION, nextOrient.toString())
                exif.saveAttributes()
            } else {
                val bitmap = BitmapFactory.decodeFile(sourceFile.absolutePath)
                    ?: return@withContext Result.failure(IllegalStateException("Unable to decode image"))
                val matrix = android.graphics.Matrix().apply { postRotate(normalized.toFloat()) }
                val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated !== bitmap) bitmap.recycle()
                FileOutputStream(tempEdited).use { out ->
                    rotated.compress(Bitmap.CompressFormat.JPEG, 95, out)
                }
                rotated.recycle()
            }

            commitEditedFile(
                item = item,
                editedTempFile = tempEdited,
                undoBackupFile = undoFile,
                suffix = "rotated",
                mode = mode
            )
        } finally {
            runCatching { if (tempEdited.exists()) tempEdited.delete() }
        }
    }

    suspend fun saveCroppedBitmap(
        item: MediaItemEntity,
        croppedBitmap: Bitmap,
        mode: EditedSaveMode
    ): Result<SavedEditResult> = withContext(Dispatchers.IO) {
        val sourceFile = resolveEditableLocalFile(item)
        val undoFile = sourceFile?.let { src ->
            File(editBackupDir, "undo_${UUID.randomUUID().toString().take(8)}_${src.name}").also { dst ->
                runCatching { src.copyTo(dst, overwrite = true) }
            }
        }
        val tempEdited = File(context.cacheDir, "cropped_${UUID.randomUUID().toString().take(8)}.jpg")
        try {
            val usePng = item.mimeType.equals("image/png", true) && croppedBitmap.hasAlpha()
            FileOutputStream(tempEdited).use { out ->
                croppedBitmap.compress(
                    if (usePng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    if (usePng) 100 else 95,
                    out
                )
            }
            commitEditedFile(
                item = item,
                editedTempFile = tempEdited,
                undoBackupFile = undoFile,
                suffix = "cropped",
                mode = mode,
                mimeOverride = if (usePng) "image/png" else "image/jpeg"
            )
        } finally {
            runCatching { if (tempEdited.exists()) tempEdited.delete() }
        }
    }

    suspend fun restoreUndoEdit(result: SavedEditResult, mediaId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val backup = result.undoBackupFile?.takeIf { it.exists() }
            ?: return@withContext Result.failure(IllegalStateException("Undo snapshot expired"))
        val originalUri = result.replacedOriginalUri
        if (originalUri != null) {
            context.contentResolver.openOutputStream(originalUri, "wt")?.use { out ->
                backup.inputStream().use { it.copyTo(out) }
            }
        } else {
            runCatching { context.contentResolver.delete(result.newUri, null, null) }
        }
        runCatching { backup.delete() }
        deviceMediaRepository.refreshAsync()
        mediaItemDao.getById(mediaId)?.let { mediaItemDao.upsert(it.copy(updatedAt = System.currentTimeMillis())) }
        Result.success(Unit)
    }

    private suspend fun commitEditedFile(
        item: MediaItemEntity,
        editedTempFile: File,
        undoBackupFile: File?,
        suffix: String,
        mode: EditedSaveMode,
        mimeOverride: String? = null
    ): Result<SavedEditResult> {
        val baseName = item.displayName.substringBeforeLast('.')
        val outMime = mimeOverride ?: if (item.mimeType.startsWith("image/", true)) item.mimeType else "image/jpeg"
        val outExt = if (outMime.contains("png", true)) "png" else "jpg"
        val outName = "${baseName}_${suffix}_${System.currentTimeMillis()}.$outExt"

        val originalUri = item.localUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
        if (mode == EditedSaveMode.REPLACE_ORIGINAL && originalUri != null && originalUri.scheme == ContentResolver.SCHEME_CONTENT) {
            val wroteOriginal = runCatching {
                context.contentResolver.openOutputStream(originalUri, "wt")?.use { out ->
                    editedTempFile.inputStream().use { it.copyTo(out) }
                } != null
            }.getOrDefault(false)

            if (wroteOriginal) {
                deviceMediaRepository.refreshAsync()
                mediaItemDao.updateLocalUri(item.id, originalUri.toString())
                return Result.success(
                    SavedEditResult(
                        newUri = originalUri,
                        displayName = item.displayName,
                        undoBackupFile = undoBackupFile,
                        replacedOriginalUri = originalUri
                    )
                )
            }
        }

        val savedUri = exportFileToTeleVaultMediaStore(
            sourceFile = editedTempFile,
            displayName = outName,
            mimeType = outMime,
            isVideo = false
        ).getOrElse { return Result.failure(it) }

        deviceMediaRepository.refreshAsync()
        return Result.success(
            SavedEditResult(
                newUri = savedUri,
                displayName = outName,
                undoBackupFile = undoBackupFile,
                replacedOriginalUri = null
            )
        )
    }

    private suspend fun resolveEditableLocalFile(item: MediaItemEntity): File? {
        val localUriStr = item.localUri
        if (!localUriStr.isNullOrBlank()) {
            val uri = Uri.parse(localUriStr)
            if (uri.scheme == "file") {
                val f = uri.path?.let(::File)
                if (f != null && f.exists() && f.length() > 0L) return f
            } else {
                val tmp = File(context.cacheDir, "edit_src_${UUID.randomUUID().toString().take(8)}")
                val copied = runCatching {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(tmp).use { input.copyTo(it) }
                    } != null
                }.getOrDefault(false)
                if (copied && tmp.exists() && tmp.length() > 0L) return tmp
            }
        }
        val cloudId = item.cloudInternalId ?: return null
        return storageRepository.prepareFileForViewing(cloudId).getOrNull()
    }

    private fun exportFileToTeleVaultMediaStore(
        sourceFile: File,
        displayName: String,
        mimeType: String,
        isVideo: Boolean
    ): Result<Uri> = MediaStoreExporter.exportToTeleVaultMediaStore(
        context = context,
        sourceFile = sourceFile,
        displayName = displayName,
        mimeType = mimeType,
        isVideo = isVideo
    )

    private fun isUriPresentOnDevice(uriStr: String): Boolean = runCatching {
        val uri = Uri.parse(uriStr)
        if (uri.scheme == "file") {
            val f = uri.path?.let(::File)
            f != null && f.exists() && f.length() > 0L
        } else {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }
    }.getOrDefault(false)

    private fun updateTransferState(state: MediaTransferState) {
        val next = _transferStates.value.toMutableMap()
        next[state.mediaId] = state
        _transferStates.value = next
    }

    private fun postTransferNotification(
        mediaId: String,
        title: String,
        text: String,
        progressPercent: Int,
        ongoing: Boolean
    ) {
        runCatching {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val builder = NotificationCompat.Builder(context, TRANSFER_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_televault_notification)
                .setContentTitle(com.example.core.util.NotificationTextFormatter.bold(title))
                .setContentText(com.example.core.util.NotificationTextFormatter.bold(text))
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing)
                .setPriority(NotificationCompat.PRIORITY_LOW)
            if (ongoing && progressPercent in 1..99) {
                builder.setProgress(100, progressPercent, false)
            } else if (ongoing) {
                builder.setProgress(0, 0, true)
            } else {
                builder.setProgress(0, 0, false).setAutoCancel(true)
            }
            nm.notify(mediaId.hashCode(), builder.build())
        }
    }

    private fun cancelTransferNotification(mediaId: String) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(mediaId.hashCode())
        }
    }

    private fun cleanupStaleTempFiles() {
        val cutoff = System.currentTimeMillis() - SHARE_CACHE_MAX_AGE_MS
        shareCacheDir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) runCatching { f.delete() }
        }
        editBackupDir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) runCatching { f.delete() }
        }
    }

    private fun rotateExifOrientationCw90(current: Int): Int = when (current) {
        ExifInterface.ORIENTATION_NORMAL, ExifInterface.ORIENTATION_UNDEFINED -> ExifInterface.ORIENTATION_ROTATE_90
        ExifInterface.ORIENTATION_ROTATE_90 -> ExifInterface.ORIENTATION_ROTATE_180
        ExifInterface.ORIENTATION_ROTATE_180 -> ExifInterface.ORIENTATION_ROTATE_270
        ExifInterface.ORIENTATION_ROTATE_270 -> ExifInterface.ORIENTATION_NORMAL
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> ExifInterface.ORIENTATION_TRANSVERSE
        ExifInterface.ORIENTATION_TRANSVERSE -> ExifInterface.ORIENTATION_FLIP_VERTICAL
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> ExifInterface.ORIENTATION_TRANSPOSE
        ExifInterface.ORIENTATION_TRANSPOSE -> ExifInterface.ORIENTATION_FLIP_HORIZONTAL
        else -> ExifInterface.ORIENTATION_ROTATE_90
    }
}
