package com.example.storage

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.StatFs
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.documentfile.provider.DocumentFile
import androidx.exifinterface.media.ExifInterface
import coil.imageLoader
import com.example.core.network.AndroidNetworkConnectivityMonitor
import com.example.core.network.NetworkConnectivityMonitor
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.VaultCryptoManager
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.core.util.MediaIdentityUtils
import com.example.database.BackupEventType
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderDao
import com.example.database.BackupHistoryDao
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileDao
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.FileVersionDao
import com.example.database.FileVersionEntity
import com.example.database.PendingUploadDao
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumDao
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordDao
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.database.VirtualFolderDao
import com.example.database.VirtualFolderEntity
import com.example.gallery.AddToFolderHelper
import com.example.gallery.AddToFolderResult
import com.example.gallery.BulkFolderExecutor
import com.example.gallery.BulkFolderProgress
import com.example.gallery.DefaultMediaComparator
import com.example.gallery.MediaViewerMetadataHelper
import com.example.search.ContentIndexer
import com.example.ui.theme.FolderColorPalette
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibFileTransferCoordinator
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramMessageRecord
import com.example.viewer.DocumentParsers
import com.example.viewer.DocumentViewerKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

data class EnqueueResult(
    val uploadedCount: Int,
    val duplicateSkippedCount: Int,
    val queuedIds: List<String>,
    val existingDuplicateFileId: String? = null,
    val existingDuplicateFileName: String? = null
)

data class EnqueueDownloadResult(
    val queuedCount: Int,
    val alreadyActiveCount: Int,
    val skippedCount: Int
)

data class RestoreSummary(
    val restoredCount: Int,
    val verifiedCount: Int,
    val failedCount: Int
)

sealed interface VideoPlayTarget {
    data class LocalFile(val file: File, val isTemporaryUnpinned: Boolean) : VideoPlayTarget
    data class CloudStream(
        val fileId: Int,
        val fileSize: Long,
        val mimeType: String,
        val fileName: String
    ) : VideoPlayTarget
}

sealed interface CloudViewTarget {
    val internalId: String
    val tdLibFileId: Int?
    val isOfflinePinned: Boolean

    data class LocalFileTarget(
        override val internalId: String,
        override val tdLibFileId: Int?,
        override val isOfflinePinned: Boolean,
        val file: File,
        val isEphemeralTemp: Boolean
    ) : CloudViewTarget

    data class CloudImageMemory(
        override val internalId: String,
        override val tdLibFileId: Int?,
        override val isOfflinePinned: Boolean = false,
        val bytes: ByteArray
    ) : CloudViewTarget

    data class CloudVideoStream(
        override val internalId: String,
        override val tdLibFileId: Int,
        override val isOfflinePinned: Boolean = false,
        val fileSize: Long,
        val mimeType: String,
        val fileName: String
    ) : CloudViewTarget

    data class CloudPdfStream(
        override val internalId: String,
        override val tdLibFileId: Int,
        override val isOfflinePinned: Boolean = false,
        val fileSize: Long,
        val fileName: String
    ) : CloudViewTarget
}

@Singleton
class StorageRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val tdLibGateway: TdLibGateway,
    private val cloudFileDao: CloudFileDao,
    private val virtualFolderDao: VirtualFolderDao,
    private val photoAlbumDao: PhotoAlbumDao,
    private val pendingUploadDao: PendingUploadDao,
    private val fileVersionDao: FileVersionDao,
    private val transferRecordDao: TransferRecordDao,
    private val backupFolderDao: BackupFolderDao,
    private val backupTrackedFileDao: BackupTrackedFileDao,
    private val backupHistoryDao: BackupHistoryDao,
    private val settingsRepository: AppSettingsRepository,
    private val cryptoManager: KeystoreCryptoManager,
    private val contentIndexer: ContentIndexer,
    private val tombstoneStore: DeletedMediaTombstoneStore,
    private val networkMonitor: NetworkConnectivityMonitor = AndroidNetworkConnectivityMonitor(context),
    private val transferCoordinator: TdLibFileTransferCoordinator = TdLibFileTransferCoordinator.shared,
    private val vaultCryptoManager: VaultCryptoManager? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val appScope: CoroutineScope get() = scope
    private val indexPublishMutex = Mutex()
    private val uploadProcessingMutex = Mutex()
    private val downloadProcessingMutex = Mutex()
    private val promotionMutex = Mutex()
    private val duplicateDeletionMutex = Mutex()

    @Volatile
    var attachedFingerprintDao: com.example.database.CloudFileFingerprintDao? = null
    @Volatile
    var attachedCheckpointDao: com.example.database.CloudDuplicateCheckpointDao? = null
    @Volatile
    var attachedDeleteLogDao: com.example.database.CloudDuplicateDeleteLogDao? = null
    @Volatile
    var attachedAudioMetadataReader: com.example.audio.AudioMetadataReader? = null
    private val galleryExportPrefs by lazy {
        context.getSharedPreferences("transfer_gallery_exports_v1", Context.MODE_PRIVATE)
    }

    // Ephemeral upload, decrypted vault & viewing temp caches in context.cacheDir
    // Permanent pinned offline copies live separately in context.filesDir/vault_offline
    private val uploadTempDir by lazy { File(context.cacheDir, "tdlib_upload_tmp").apply { mkdirs() } }
    private val vaultDecryptedTempDir by lazy { File(context.cacheDir, "vault_decrypted_tmp").apply { mkdirs() } }
    private val viewTempDir by lazy { File(context.cacheDir, "cloud_view_tmp").apply { mkdirs() } }
    private val viewerImageCacheDir by lazy { File(context.cacheDir, "viewer_image_cache").apply { mkdirs() } }
    private val legacyStagingDir by lazy { File(context.filesDir, "staged_uploads") }
    private val legacyCacheDir by lazy { File(context.filesDir, "vault_cache") }
    private val thumbDir by lazy {
        File(context.filesDir, "vault_thumbs").apply {
            mkdirs()
            CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }
    private val audioThumbsDir by lazy {
        File(context.filesDir, ThumbnailCacheKeyBuilder.AUDIO_THUMBS_DIR_NAME).apply {
            mkdirs()
            CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }
    private val offlineDir by lazy { File(context.filesDir, "vault_offline").apply { mkdirs() } }

    private val _activeDownloadProgress = MutableStateFlow<Map<Int, Float>>(emptyMap())
    val activeDownloadProgress: StateFlow<Map<Int, Float>> = _activeDownloadProgress.asStateFlow()

    private val _activeUploadProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val activeUploadProgress: StateFlow<Map<String, Float>> = _activeUploadProgress.asStateFlow()

    private data class ActiveUploadMeta(
        val chatId: Long,
        val tempMessageId: Long,
        val fileId: Int?
    )

    private val speedTracker = TransferSpeedTracker()
    private val downloadFileIdToInternalId = ConcurrentHashMap<Int, String>()
    private val downloadDbThrottleMs = ConcurrentHashMap<String, Long>()
    private val trackedDownloadIds = ConcurrentHashMap.newKeySet<String>()
    private val uploadFileIdToMeta = ConcurrentHashMap<Int, Pair<String, Long>>()
    private val uploadDbThrottleMs = ConcurrentHashMap<String, Long>()
    private val activeUploadIds = ConcurrentHashMap.newKeySet<String>()
    private val activeUploadJobs = ConcurrentHashMap<String, Job>()
    private val activeUploadCancelMeta = ConcurrentHashMap<String, ActiveUploadMeta>()
    private val pausedUploadIds = ConcurrentHashMap.newKeySet<String>()
    private val inFlightUploadHashes = ConcurrentHashMap.newKeySet<String>()
    private val inFlightDownloads = ConcurrentHashMap<String, CompletableDeferred<Result<File>>>()
    private val inFlightViewerUniqueDownloads = ConcurrentHashMap<String, CompletableDeferred<Result<File>>>()
    private val activeDownloadJobs = ConcurrentHashMap<String, Job>()
    private val activeDownloadFileIds = ConcurrentHashMap<String, Int>()
    private val inFlightThumbs = ConcurrentHashMap<String, CompletableDeferred<String?>>()
    private val activeThumbFileIds = ConcurrentHashMap<String, Int>()

    @VisibleForTesting
    internal var stallTimeoutMs: Long = DEFAULT_STALL_TIMEOUT_MS
    @VisibleForTesting
    internal var stallCheckIntervalMs: Long = DEFAULT_STALL_CHECK_INTERVAL_MS
    @VisibleForTesting
    internal var retryBackoffBaseMs: Long = DEFAULT_RETRY_BACKOFF_BASE_MS
    private val apiMetadataSemaphore = Semaphore(3)
    private val thumbDownloadSemaphore = Semaphore(6)
    private val resolvedFileIdCache = ResolvedFileIdCache()
    private val persistentNegativeThumbStore by lazy {
        PersistentNegativeThumbnailStore(File(context.filesDir, "thumb_negative_cache.tsv"))
    }
    private val microThumbnailStore by lazy {
        MicroThumbnailStore(diskDir = File(context.filesDir, "vault_minithumbs"))
    }
    private val thumbnailEventBus = ThumbnailEventBus()

    val thumbnailReadyEvents = thumbnailEventBus.events

    fun peekReadyThumbnailPath(internalId: String): String? =
        thumbnailEventBus.peekReadyPath(internalId)

    private fun microThumbKeyFor(file: CloudFileEntity): String =
        ThumbnailCacheKeyBuilder.buildMicroThumbKey(
            channelId = file.telegramChannelId,
            messageId = file.telegramMessageId,
            thumbnailRemoteFileId = file.thumbnailRemoteFileId,
            telegramRemoteFileId = file.telegramRemoteFileId
        )

    private fun negativeThumbKeyFor(file: CloudFileEntity): String =
        ThumbnailCacheKeyBuilder.buildStableThumbnailKey(
            thumbnailRemoteFileId = file.thumbnailRemoteFileId,
            telegramRemoteFileId = file.telegramRemoteFileId,
            channelId = file.telegramChannelId,
            messageId = file.telegramMessageId,
            versionNumber = file.versionNumber,
            sizeBucketPx = 320
        )

    fun peekMicroThumbnailBytes(file: CloudFileEntity): ByteArray? {
        val key = microThumbKeyFor(file)
        return MicroThumbnailStore.shared.get(key) ?: microThumbnailStore.get(key)
    }

    fun isThumbnailPermanentlyMissing(file: CloudFileEntity): Boolean =
        persistentNegativeThumbStore.isPermanentMissing(negativeThumbKeyFor(file))

    fun markThumbnailTransientFailure(file: CloudFileEntity, reason: String = "error") {
        persistentNegativeThumbStore.markTransientFailure(negativeThumbKeyFor(file), reason = reason)
    }

    fun trimThumbnailCaches(aggressive: Boolean) {
        microThumbnailStore.trimMemory(aggressive = aggressive)
        MicroThumbnailStore.shared.trimMemory(aggressive = aggressive)
        persistentNegativeThumbStore.clearTransientOnly()
        if (aggressive) {
            resolvedFileIdCache.clear()
        }
    }

    suspend fun cancelActiveThumbnailDownload(internalId: String) {
        val fid = activeThumbFileIds.remove(internalId) ?: return
        runCatching { tdLibGateway.cancelDownloadFile(fid) }
    }

    private fun updateActiveUploadProgress(uploadId: String, progress: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val current = _activeUploadProgress.value
        val existing = current[uploadId]
        if (existing != null && kotlin.math.abs(existing - clamped) < 0.004f && clamped < 1f) {
            return
        }
        val next = current.toMutableMap()
        next[uploadId] = clamped
        _activeUploadProgress.value = next
    }

    private fun clearActiveUploadProgress(uploadId: String, telegramFileId: Int? = null) {
        uploadDbThrottleMs.remove(uploadId)
        if (telegramFileId != null) {
            uploadFileIdToMeta.remove(telegramFileId)
        } else {
            val iter = uploadFileIdToMeta.entries.iterator()
            while (iter.hasNext()) {
                if (iter.next().value.first == uploadId) {
                    iter.remove()
                }
            }
        }
        if (_activeUploadProgress.value.containsKey(uploadId)) {
            val next = _activeUploadProgress.value.toMutableMap()
            next.remove(uploadId)
            _activeUploadProgress.value = next
        }
    }

    private suspend fun upsertUploadTransferPreservingMeta(
        transferId: String,
        fileInternalId: String,
        fileName: String,
        mimeType: String,
        totalBytes: Long,
        transferredBytes: Long,
        speedBytesPerSec: Long,
        status: String,
        errorMessage: String? = null,
        createdAt: Long,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        val existing = transferRecordDao.findById(transferId)
        transferRecordDao.upsert(
            if (existing != null) {
                existing.copy(
                    fileInternalId = fileInternalId,
                    fileName = fileName,
                    mimeType = mimeType,
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = totalBytes,
                    transferredBytes = transferredBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    status = status,
                    errorMessage = errorMessage,
                    updatedAt = updatedAt
                )
            } else {
                TransferRecordEntity(
                    transferId = transferId,
                    fileInternalId = fileInternalId,
                    fileName = fileName,
                    mimeType = mimeType,
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = totalBytes,
                    transferredBytes = transferredBytes,
                    speedBytesPerSec = speedBytesPerSec,
                    status = status,
                    errorMessage = errorMessage,
                    createdAt = createdAt,
                    updatedAt = updatedAt
                )
            }
        )
    }

    private val cacheMaintenanceMutex = Mutex()

    @Volatile
    private var activeAudioStreamInternalId: String? = null

    @Volatile
    private var activeVideoStreamInternalId: String? = null

    @Volatile
    private var activeVideoStreamTdLibFileId: Int? = null

    fun setActiveAudioStreamId(internalId: String?) {
        activeAudioStreamInternalId = internalId
    }

    fun setActiveVideoStream(internalId: String?, tdLibFileId: Int? = null) {
        activeVideoStreamInternalId = internalId
        activeVideoStreamTdLibFileId = tdLibFileId
    }

    init {
        observeTdLibUpdates()
    }

    private fun observeTdLibUpdates() {
        scope.launch {
            tdLibGateway.updates.collect { event ->
                when (event) {
                    is TdLibUpdateEvent.FileProgress -> handleFileProgress(event)
                    is TdLibUpdateEvent.MessageSendSucceeded -> handleMessageSendSucceeded(event)
                    is TdLibUpdateEvent.MessageSendFailed -> handleMessageSendFailed(event)
                    is TdLibUpdateEvent.MessagesDeleted -> {
                        val existingDeletedIds = event.messageIds.mapNotNull { msgId ->
                            cloudFileDao.findByMessageId(event.chatId, msgId)?.internalId
                        }
                        cloudFileDao.deleteByMessageIds(event.chatId, event.messageIds)
                        if (existingDeletedIds.isNotEmpty()) {
                            backupTrackedFileDao.clearCloudLinksForDeleted(existingDeletedIds)
                        }
                    }
                    is TdLibUpdateEvent.NewChannelMessage -> {
                        val activeChannel = settingsRepository.getSnapshot().selectedChannelId
                        if (activeChannel != null && event.message.chatId == activeChannel && !event.message.isSending) {
                            ingestRemoteChannelMessage(event.message)
                        }
                    }
                    is TdLibUpdateEvent.MessageEdited -> {
                        val activeChannel = settingsRepository.getSnapshot().selectedChannelId
                        if (activeChannel != null && event.message.chatId == activeChannel && !event.message.isSending) {
                            ingestRemoteChannelMessage(event.message)
                        }
                    }
                    is TdLibUpdateEvent.ApiError,
                    is TdLibUpdateEvent.ProfileUpdated -> Unit
                }
            }
        }
    }

    private suspend fun handleFileProgress(event: TdLibUpdateEvent.FileProgress) {
        val now = System.currentTimeMillis()
        if (event.isUploadingActive || event.isUploadingCompleted) {
            val cachedMeta = uploadFileIdToMeta[event.fileId]
            val pending = if (cachedMeta == null) {
                pendingUploadDao.findByTelegramFileId(event.fileId)?.also {
                    uploadFileIdToMeta[event.fileId] = it.uploadId to it.fileSize
                }
            } else {
                null
            }
            val uploadId = cachedMeta?.first ?: pending?.uploadId
            val knownSize = maxOf(cachedMeta?.second ?: pending?.fileSize ?: 0L, event.expectedSize)
            if (uploadId != null) {
                val fraction = when {
                    event.isUploadingCompleted -> 1f
                    knownSize > 0L -> (event.uploadedSize.toFloat() / knownSize.toFloat()).coerceIn(0f, 1f)
                    else -> 0f
                }
                updateActiveUploadProgress(uploadId, fraction)

                val lastWriteMs = uploadDbThrottleMs[uploadId] ?: 0L
                val shouldFlushDb = event.isUploadingCompleted || (now - lastWriteMs >= 450L)
                if (shouldFlushDb) {
                    uploadDbThrottleMs[uploadId] = now
                    val resolvedPending = pending ?: pendingUploadDao.findById(uploadId)
                    val isPendingTerminal = resolvedPending?.status == SyncStatus.SYNCED.name ||
                        resolvedPending?.status == SyncStatus.FAILED.name
                    if (resolvedPending != null && !isPendingTerminal && resolvedPending.uploadId !in pausedUploadIds) {
                        val speedKey = "up_${resolvedPending.uploadId}"
                        val existingRec = transferRecordDao.findById(speedKey)
                        val isRecTerminalOrPaused = existingRec?.status == TransferStatus.COMPLETED.name ||
                            existingRec?.status == TransferStatus.FAILED.name ||
                            existingRec?.status == TransferStatus.CANCELLED.name ||
                            existingRec?.status == TransferStatus.PAUSED.name
                        if (!isRecTerminalOrPaused) {
                            pendingUploadDao.updateProgress(
                                uploadId = resolvedPending.uploadId,
                                status = SyncStatus.UPLOADING.name,
                                bytesUploaded = event.uploadedSize
                            )
                            val speed = if (event.isUploadingCompleted) {
                                speedTracker.remove(speedKey)
                                0L
                            } else {
                                speedTracker.recordAndComputeBps(speedKey, event.uploadedSize, now)
                            }
                            val resolvedTransferred = if (event.isUploadingCompleted && resolvedPending.fileSize > 0L) {
                                resolvedPending.fileSize
                            } else {
                                event.uploadedSize.coerceAtLeast(0L)
                            }
                            upsertUploadTransferPreservingMeta(
                                transferId = speedKey,
                                fileInternalId = resolvedPending.uploadId,
                                fileName = resolvedPending.originalFilename,
                                mimeType = resolvedPending.mimeType,
                                totalBytes = resolvedPending.fileSize,
                                transferredBytes = resolvedTransferred,
                                speedBytesPerSec = speed,
                                status = TransferStatus.ACTIVE.name,
                                errorMessage = null,
                                createdAt = existingRec?.createdAt ?: resolvedPending.createdAt,
                                updatedAt = now
                            )
                        }
                    }
                }
            }
        }
        if (event.isDownloadingActive || event.isDownloadingCompleted) {
            val current = _activeDownloadProgress.value.toMutableMap()
            val mappedInternalId = downloadFileIdToInternalId[event.fileId]
            val dlTransferId = if (mappedInternalId != null) "dl_$mappedInternalId" else "dl_${event.fileId}"
            if (event.isDownloadingCompleted || event.expectedSize <= 0L) {
                current.remove(event.fileId)
            } else {
                current[event.fileId] = (event.downloadedSize.toFloat() / event.expectedSize.toFloat()).coerceIn(0f, 1f)
            }
            _activeDownloadProgress.value = current

            val speed = if (event.isDownloadingCompleted) {
                speedTracker.remove(dlTransferId)
                downloadDbThrottleMs.remove(dlTransferId)
                0L
            } else {
                speedTracker.recordAndComputeBps(dlTransferId, event.downloadedSize, now)
            }
            val lastWriteMs = downloadDbThrottleMs[dlTransferId] ?: 0L
            val shouldFlushDb = event.isDownloadingCompleted || (now - lastWriteMs >= 280L)
            if (shouldFlushDb) {
                if (!event.isDownloadingCompleted) {
                    downloadDbThrottleMs[dlTransferId] = now
                }
                val existingRec = transferRecordDao.findById(dlTransferId)
                    ?: transferRecordDao.findById("dl_${event.fileId}")
                existingRec?.let { rec ->
                    val isTerminalOrPaused = rec.status == TransferStatus.CANCELLED.name ||
                        rec.status == TransferStatus.PAUSED.name ||
                        rec.status == TransferStatus.COMPLETED.name ||
                        rec.status == TransferStatus.FAILED.name
                    if (!isTerminalOrPaused) {
                        val isManagedTracked = mappedInternalId != null && mappedInternalId in trackedDownloadIds
                        val resolvedTotal = maxOf(rec.totalBytes, event.expectedSize, event.downloadedSize)
                        val resolvedTransferred = if (event.isDownloadingCompleted && resolvedTotal > 0L) {
                            resolvedTotal
                        } else {
                            event.downloadedSize.coerceAtLeast(0L)
                        }
                        val nextStatus = if (event.isDownloadingCompleted && !isManagedTracked) {
                            TransferStatus.COMPLETED.name
                        } else {
                            TransferStatus.ACTIVE.name
                        }
                        transferRecordDao.upsert(
                            rec.copy(
                                transferredBytes = resolvedTransferred,
                                totalBytes = resolvedTotal,
                                speedBytesPerSec = speed,
                                status = nextStatus,
                                updatedAt = now
                            )
                        )
                    }
                }
            }
        }
    }

    private suspend fun handleMessageSendSucceeded(event: TdLibUpdateEvent.MessageSendSucceeded) {
        val pending = pendingUploadDao.findByTempMessageId(event.oldMessageId)
            ?: pendingUploadDao.findByTempMessageId(event.message.messageId)
            ?: return

        promotePendingUpload(pending, event.message)
    }

    private suspend fun handleMessageSendFailed(event: TdLibUpdateEvent.MessageSendFailed) {
        val pending = pendingUploadDao.findByTempMessageId(event.oldMessageId) ?: return
        clearActiveUploadProgress(pending.uploadId, pending.telegramFileId)
        pendingUploadDao.upsert(
            pending.copy(
                status = SyncStatus.FAILED.name,
                retryCount = pending.retryCount + 1,
                lastError = event.errorMessage
            )
        )
        speedTracker.remove("up_${pending.uploadId}")
        upsertUploadTransferPreservingMeta(
            transferId = "up_${pending.uploadId}",
            fileInternalId = pending.uploadId,
            fileName = pending.originalFilename,
            mimeType = pending.mimeType,
            totalBytes = pending.fileSize,
            transferredBytes = pending.bytesUploaded,
            speedBytesPerSec = 0L,
            status = TransferStatus.FAILED.name,
            errorMessage = event.errorMessage,
            createdAt = pending.createdAt,
            updatedAt = System.currentTimeMillis()
        )
        cleanupPendingTempArtifacts(pending)

        val tracked = backupTrackedFileDao.findByPendingUploadId(pending.uploadId)
        if (tracked != null) {
            backupTrackedFileDao.upsert(
                tracked.copy(
                    status = BackupFileStatus.FAILED.name,
                    lastError = event.errorMessage,
                    updatedAt = System.currentTimeMillis()
                )
            )
            backupHistoryDao.insert(
                BackupHistoryEntity(
                    historyId = UUID.randomUUID().toString(),
                    eventType = BackupEventType.FAILED.name,
                    fileName = tracked.fileName,
                    relativePath = tracked.relativePath,
                    fileSize = tracked.fileSize,
                    status = "FAILED",
                    detail = event.errorMessage
                )
            )
        }
    }

    fun observeAllFiles(): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId
            val sourceFlow = if (id == null) {
                cloudFileDao.observeLocalOnlyFiles()
            } else {
                cloudFileDao.observeFilesForChannelOrLocal(id)
            }
            sourceFlow.map { list ->
                list.distinctBy { it.internalId }
                    .distinctBy { file ->
                        if (file.telegramMessageId > 0L) file.telegramChannelId to file.telegramMessageId
                        else file.internalId to 0L
                    }
                    .sortedWith(DefaultMediaComparator)
            }
        }

    fun observeImages(): Flow<List<CloudFileEntity>> =
        observeAllFiles().map { list ->
            list.filter { file ->
                !file.isVideo && !file.isAudio &&
                    CloudHiddenFilter.isGenuinePhotoCandidate(
                        mimeType = file.mimeType,
                        fileName = file.originalFilename,
                        relativePath = file.relativePath
                    )
            }
        }

    fun observeVideos(): Flow<List<CloudFileEntity>> =
        observeAllFiles().map { list -> list.filter { it.isVideo } }

    fun observeAlbumFiles(albumId: String): Flow<List<CloudFileEntity>> =
        settingsRepository.settingsFlow.flatMapLatest { settings ->
            val id = settings.selectedChannelId ?: 0L
            cloudFileDao.observeFilesByAlbum(id, albumId)
        }

    fun observeFolders(): Flow<List<VirtualFolderEntity>> = virtualFolderDao.observeAllFolders()

    fun observeAlbums(): Flow<List<PhotoAlbumEntity>> = photoAlbumDao.observeAllAlbums()

    fun observePendingUploads(): Flow<List<PendingUploadEntity>> = pendingUploadDao.observeAll()

    fun observeFileById(internalId: String): Flow<CloudFileEntity?> = cloudFileDao.observeFileById(internalId)

    /**
     * Stages user-picked URIs (e.g., Photo Picker / Document Picker) in 64KB chunks.
     * For SAF folder backups that hold persistent URI permissions, [BackupEngine] creates
     * lazy-streaming PendingUploadEntity rows with empty stagedFilePath so zero phone space
     * is consumed until each individual file is actually uploaded.
     */
    suspend fun stageUrisForUpload(
        uris: List<Uri>,
        folderId: String? = null,
        albumId: String? = null,
        isVaultLocked: Boolean = false,
        encryptClientSide: Boolean = false,
        replaceExistingFileId: String? = null
    ): Result<EnqueueResult> = withContext(Dispatchers.IO) {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first."))

        val queuedIds = mutableListOf<String>()
        var duplicates = 0
        var firstExistingDupId: String? = null
        var firstExistingDupName: String? = null

        for (uri in uris) {
            val existingByUri = pendingUploadDao.findBySourceUri(uri.toString())
            if (replaceExistingFileId == null && existingByUri != null && existingByUri.status != SyncStatus.FAILED.name) {
                duplicates++
                if (firstExistingDupName == null) firstExistingDupName = existingByUri.originalFilename
                continue
            }

            val meta = HashUtils.resolveFileMetadata(context.contentResolver, uri)
            if (CloudHiddenFilter.isHiddenDotEntry(meta.name)) {
                continue
            }
            val safeName = HashUtils.sanitizeFilename(meta.name)
            val uploadId = UUID.randomUUID().toString()
            val stagedPlain = File(uploadTempDir, "${uploadId}_raw_$safeName")

            val plainHash = runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(stagedPlain).use { output ->
                        HashUtils.sha256AndCopy(input, output)
                    }
                } ?: throw IllegalStateException("Cannot open selected file")
            }.getOrElse {
                stagedPlain.delete()
                continue
            }

            if (CloudHiddenFilter.isBlankImageFile(stagedPlain, meta.mimeType, safeName)) {
                stagedPlain.delete()
                continue
            }

            // Fast early duplicate check BEFORE expensive thumbnail/OCR/EXIF extraction (non-encrypted)
            val plainSha = plainHash.sha256.trim().lowercase()
            if (!encryptClientSide && replaceExistingFileId == null && plainSha.isNotBlank()) {
                val alreadyInCloud = cloudFileDao.findBackedUpBySha256(channelId, plainSha)
                val alreadyQueued = pendingUploadDao.findBySha256(plainSha)
                if (alreadyInCloud != null || alreadyQueued != null || !inFlightUploadHashes.add("$channelId:$plainSha")) {
                    stagedPlain.delete()
                    duplicates++
                    if (alreadyInCloud != null && firstExistingDupId == null) {
                        firstExistingDupId = alreadyInCloud.internalId
                        firstExistingDupName = alreadyInCloud.originalFilename
                    } else if (firstExistingDupName == null) {
                        firstExistingDupName = alreadyQueued?.originalFilename ?: safeName
                    }
                    continue
                }
            }

            val reservedHashKey = if (!encryptClientSide && replaceExistingFileId == null && plainSha.isNotBlank()) {
                "$channelId:$plainSha"
            } else null

            try {
                val mediaInfo = if (!encryptClientSide) extractMediaInfo(stagedPlain, meta.mimeType, uploadId) else ExtractedMediaInfo(0, 0, 0, null)
                val indexedMeta = if (!encryptClientSide) {
                    contentIndexer.extractOnDeviceMetadata(stagedPlain, meta.mimeType, safeName)
                } else null
                val resolvedExifSummary = resolveExifSummaryWithCaptureDate(
                    uri = uri,
                    baseSummary = indexedMeta?.exifSummary
                )

                val finalFile: File
                val finalSha: String
                if (encryptClientSide) {
                    val encFile = File(uploadTempDir, "${uploadId}_${safeName}.tve")
                    finalSha = stagedPlain.inputStream().use { input ->
                        FileOutputStream(encFile).use { out ->
                            cryptoManager.encryptVaultStream(input, out)
                        }
                    }
                    stagedPlain.delete()
                    finalFile = encFile
                } else {
                    finalFile = stagedPlain
                    finalSha = plainSha
                }

                if (encryptClientSide && replaceExistingFileId == null && finalSha.isNotBlank()) {
                    val alreadyInCloud = cloudFileDao.findBackedUpBySha256(channelId, finalSha)
                    val alreadyQueued = pendingUploadDao.findBySha256(finalSha)
                    if (alreadyInCloud != null || alreadyQueued != null) {
                        finalFile.delete()
                        duplicates++
                        if (alreadyInCloud != null && firstExistingDupId == null) {
                            firstExistingDupId = alreadyInCloud.internalId
                            firstExistingDupName = alreadyInCloud.originalFilename
                        } else if (firstExistingDupName == null) {
                            firstExistingDupName = alreadyQueued?.originalFilename ?: safeName
                        }
                        continue
                    }
                }

                val pending = PendingUploadEntity(
                    uploadId = uploadId,
                    sourceUri = uri.toString(),
                    stagedFilePath = finalFile.absolutePath,
                    thumbnailPath = mediaInfo.thumbnailPath,
                    originalFilename = safeName,
                    mimeType = meta.mimeType,
                    fileSize = finalFile.length(),
                    sha256Hash = finalSha,
                    folderId = folderId,
                    relativePath = null,
                    albumId = albumId,
                    mediaWidth = mediaInfo.width,
                    mediaHeight = mediaInfo.height,
                    durationSeconds = mediaInfo.durationSeconds,
                    status = SyncStatus.PENDING.name,
                    isVaultLocked = isVaultLocked,
                    isClientEncrypted = encryptClientSide,
                    replaceExistingFileId = replaceExistingFileId,
                    ocrText = indexedMeta?.extractedTextOrSummary,
                    exifSummary = resolvedExifSummary
                )
                pendingUploadDao.upsert(pending)
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = "up_$uploadId",
                        fileInternalId = uploadId,
                        fileName = safeName,
                        mimeType = meta.mimeType,
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = finalFile.length(),
                        transferredBytes = 0L,
                        status = TransferStatus.PENDING.name
                    )
                )
                queuedIds.add(uploadId)
            } finally {
                if (reservedHashKey != null) {
                    inFlightUploadHashes.remove(reservedHashKey)
                }
            }
        }

        Result.success(
            EnqueueResult(
                uploadedCount = queuedIds.size,
                duplicateSkippedCount = duplicates,
                queuedIds = queuedIds,
                existingDuplicateFileId = firstExistingDupId,
                existingDuplicateFileName = firstExistingDupName
            )
        )
    }

    private data class TreePickedFile(
        val uri: Uri,
        val fileName: String,
        val mimeType: String,
        val directorySegments: List<String>,
        val relativePath: String
    )

    /**
     * Uploads an entire picked folder tree with its subfolders, preserving the exact nested
     * [VirtualFolderEntity] hierarchy and filenames/extensions, while preventing duplicates.
     */
    suspend fun stageFolderTreeForUpload(
        treeUri: Uri,
        targetParentFolderId: String? = null,
        isVaultLocked: Boolean = false,
        encryptClientSide: Boolean = false
    ): Result<EnqueueResult> = withContext(Dispatchers.IO) {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withContext Result.failure(IllegalStateException("Select a Telegram storage channel first."))

        val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
            ?: return@withContext Result.failure(IllegalArgumentException("Cannot access selected folder."))
        val rootName = (rootDoc.name ?: treeUri.lastPathSegment ?: "Uploaded Folder")
            .substringAfterLast(':')
            .substringAfterLast('/')
            .trim()
            .ifBlank { "Uploaded Folder" }

        val discoveredDirs = linkedSetOf<List<String>>()
        discoveredDirs.add(listOf(rootName))
        val discoveredFiles = mutableListOf<TreePickedFile>()
        collectPickedTreeRecursive(
            treeUri = treeUri,
            rootDoc = rootDoc,
            rootSegments = listOf(rootName),
            outDirs = discoveredDirs,
            outFiles = discoveredFiles
        )

        var createdFolders = false
        val folderCache = mutableMapOf<List<String>, VirtualFolderEntity?>()
        for (dirSegments in discoveredDirs) {
            val existedBefore = virtualFolderDao.findByNameAndParent(
                name = dirSegments.last(),
                parentId = if (dirSegments.size <= 1) targetParentFolderId else folderCache[dirSegments.dropLast(1)]?.folderId
            )
            val resolved = ensureFolderHierarchy(
                pathSegments = dirSegments,
                publishToCloud = false,
                baseParentFolderId = targetParentFolderId
            )
            folderCache[dirSegments] = resolved
            if (existedBefore == null && resolved != null) {
                createdFolders = true
            }
        }

        val queuedIds = mutableListOf<String>()
        var duplicates = 0
        var firstExistingDupId: String? = null
        var firstExistingDupName: String? = null

        for (entry in discoveredFiles) {
            val existingByUri = pendingUploadDao.findBySourceUri(entry.uri.toString())
            if (existingByUri != null && existingByUri.status != SyncStatus.FAILED.name) {
                duplicates++
                if (firstExistingDupName == null) {
                    firstExistingDupName = existingByUri.originalFilename
                }
                continue
            }
            val safeName = HashUtils.sanitizeFilename(entry.fileName)
            if (CloudHiddenFilter.isHiddenDotEntry(safeName, entry.relativePath)) {
                continue
            }
            val uploadId = UUID.randomUUID().toString()
            val stagedPlain = File(uploadTempDir, "${uploadId}_raw_$safeName")
            val plainHash = runCatching {
                context.contentResolver.openInputStream(entry.uri)?.use { input ->
                    FileOutputStream(stagedPlain).use { output ->
                        HashUtils.sha256AndCopy(input, output)
                    }
                } ?: throw IllegalStateException("Cannot read ${entry.fileName}")
            }.getOrElse {
                stagedPlain.delete()
                continue
            }

            if (CloudHiddenFilter.isBlankImageFile(stagedPlain, entry.mimeType, safeName)) {
                stagedPlain.delete()
                continue
            }

            val plainSha = plainHash.sha256
            if (!encryptClientSide && plainSha.isNotBlank()) {
                val exactCloudDup = cloudFileDao.findBackedUpBySha256AndRelativePath(channelId, plainSha, entry.relativePath)
                    ?: cloudFileDao.findBackedUpBySha256(channelId, plainSha)
                val queuedDup = pendingUploadDao.findBySha256(plainSha)
                if (exactCloudDup != null || queuedDup != null || !inFlightUploadHashes.add("$channelId:$plainSha")) {
                    stagedPlain.delete()
                    duplicates++
                    if (exactCloudDup != null && firstExistingDupId == null) {
                        firstExistingDupId = exactCloudDup.internalId
                        firstExistingDupName = exactCloudDup.originalFilename
                    } else if (firstExistingDupName == null) {
                        firstExistingDupName = queuedDup?.originalFilename ?: safeName
                    }
                    continue
                }
            }

            val reservedHashKey = if (!encryptClientSide && plainSha.isNotBlank()) {
                "$channelId:$plainSha"
            } else null

            try {
                val mediaInfo = if (!encryptClientSide) extractMediaInfo(stagedPlain, entry.mimeType, uploadId) else ExtractedMediaInfo(0, 0, 0, null)
                val indexedMeta = if (!encryptClientSide) {
                    contentIndexer.extractOnDeviceMetadata(stagedPlain, entry.mimeType, safeName)
                } else null

                val finalFile: File
                val finalSha: String
                if (encryptClientSide) {
                    val encFile = File(uploadTempDir, "${uploadId}_${safeName}.tve")
                    finalSha = stagedPlain.inputStream().use { input ->
                        FileOutputStream(encFile).use { out ->
                            cryptoManager.encryptVaultStream(input, out)
                        }
                    }
                    stagedPlain.delete()
                    finalFile = encFile
                } else {
                    finalFile = stagedPlain
                    finalSha = plainSha
                }

                if (encryptClientSide && finalSha.isNotBlank()) {
                    val exactCloudDup = cloudFileDao.findBackedUpBySha256AndRelativePath(channelId, finalSha, entry.relativePath)
                        ?: cloudFileDao.findBackedUpBySha256(channelId, finalSha)
                    val queuedDup = pendingUploadDao.findBySha256(finalSha)
                    if (exactCloudDup != null || queuedDup != null) {
                        finalFile.delete()
                        duplicates++
                        if (exactCloudDup != null && firstExistingDupId == null) {
                            firstExistingDupId = exactCloudDup.internalId
                            firstExistingDupName = exactCloudDup.originalFilename
                        } else if (firstExistingDupName == null) {
                            firstExistingDupName = queuedDup?.originalFilename ?: safeName
                        }
                        continue
                    }
                }

                val leafFolder = folderCache[entry.directorySegments]
                    ?: ensureFolderHierarchy(
                        pathSegments = entry.directorySegments,
                        publishToCloud = false,
                        baseParentFolderId = targetParentFolderId
                    ).also { folderCache[entry.directorySegments] = it }

                val pending = PendingUploadEntity(
                    uploadId = uploadId,
                    sourceUri = entry.uri.toString(),
                    stagedFilePath = finalFile.absolutePath,
                    thumbnailPath = mediaInfo.thumbnailPath,
                    originalFilename = safeName,
                    mimeType = entry.mimeType,
                    fileSize = finalFile.length(),
                    sha256Hash = finalSha,
                    folderId = leafFolder?.folderId ?: targetParentFolderId,
                    relativePath = entry.relativePath,
                    albumId = null,
                    mediaWidth = mediaInfo.width,
                    mediaHeight = mediaInfo.height,
                    durationSeconds = mediaInfo.durationSeconds,
                    status = SyncStatus.PENDING.name,
                    isVaultLocked = isVaultLocked,
                    isClientEncrypted = encryptClientSide,
                    ocrText = indexedMeta?.extractedTextOrSummary,
                    exifSummary = indexedMeta?.exifSummary
                )
                pendingUploadDao.upsert(pending)
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = "up_$uploadId",
                        fileInternalId = uploadId,
                        fileName = safeName,
                        mimeType = entry.mimeType,
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = finalFile.length(),
                        transferredBytes = 0L,
                        status = TransferStatus.PENDING.name
                    )
                )
                queuedIds.add(uploadId)
            } finally {
                if (reservedHashKey != null) {
                    inFlightUploadHashes.remove(reservedHashKey)
                }
            }
        }

        if (createdFolders) {
            publishCloudIndexToTelegram()
        }

        Result.success(
            EnqueueResult(
                uploadedCount = queuedIds.size,
                duplicateSkippedCount = duplicates,
                queuedIds = queuedIds,
                existingDuplicateFileId = firstExistingDupId,
                existingDuplicateFileName = firstExistingDupName
            )
        )
    }

    private fun collectPickedTreeRecursive(
        treeUri: Uri,
        rootDoc: DocumentFile,
        rootSegments: List<String>,
        outDirs: MutableSet<List<String>>,
        outFiles: MutableList<TreePickedFile>
    ) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId == null) {
            collectPickedTreeFallback(rootDoc, rootSegments, outDirs, outFiles)
            return
        }

        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.add(rootDocId to rootSegments)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        var anyCursorSuccess = false
        while (queue.isNotEmpty()) {
            val (docId, currentSegments) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val queryOk = runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    anyCursorSuccess = true
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val childName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                        val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        if (CloudHiddenFilter.isHiddenDotEntry(childName)) continue
                        if (rawMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            val nextSegments = currentSegments + childName
                            outDirs.add(nextSegments)
                            queue.add(childId to nextSegments)
                        } else {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            val relPath = (currentSegments + childName).joinToString("/")
                            val mime = CloudHiddenFilter.inferMimeType(rawMime, childName)
                            outFiles.add(
                                TreePickedFile(
                                    uri = fileUri,
                                    fileName = childName,
                                    mimeType = mime,
                                    directorySegments = currentSegments,
                                    relativePath = relPath
                                )
                            )
                        }
                    }
                }
            }.isSuccess
            if (!queryOk && !anyCursorSuccess) {
                outFiles.clear()
                collectPickedTreeFallback(rootDoc, rootSegments, outDirs, outFiles)
                return
            }
        }
    }

    private fun collectPickedTreeFallback(
        dir: DocumentFile,
        currentSegments: List<String>,
        outDirs: MutableSet<List<String>>,
        outFiles: MutableList<TreePickedFile>
    ) {
        if (!dir.canRead()) return
        val children = runCatching { dir.listFiles() }.getOrElse { emptyArray() }
        for (child in children) {
            val childName = child.name ?: continue
            if (CloudHiddenFilter.isHiddenDotEntry(childName)) continue
            if (child.isDirectory) {
                val nextSegments = currentSegments + childName
                outDirs.add(nextSegments)
                collectPickedTreeFallback(child, nextSegments, outDirs, outFiles)
            } else if (child.isFile) {
                val relPath = (currentSegments + childName).joinToString("/")
                val mime = CloudHiddenFilter.inferMimeType(child.type, childName)
                outFiles.add(
                    TreePickedFile(
                        uri = child.uri,
                        fileName = childName,
                        mimeType = mime,
                        directorySegments = currentSegments,
                        relativePath = relPath
                    )
                )
            }
        }
    }

    /**
     * Checks available device RAM before streaming/uploading a file to avoid OOM on large videos.
     */
    fun hasSafeAvailableRam(): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return true
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return !info.lowMemory && info.availMem >= 24L * 1024L * 1024L
    }

    fun isNetworkAvailable(wifiOnly: Boolean = false): Boolean =
        networkMonitor.isOnline(wifiOnly = wifiOnly)

    private suspend fun syncTdLibNetworkType() {
        runCatching {
            tdLibGateway.setNetworkType(networkMonitor.currentTdNetworkType())
        }
    }

    /**
     * Checks live device connectivity via [NetworkConnectivityMonitor]. When Android reports an
     * active internet connection while TDLib still holds a stale `WAITING_FOR_NETWORK` state,
     * pushes `SetNetworkType` and gives TDLib a short wake window before classifying the transfer
     * as offline, preventing false-positive `WAITING_FOR_NETWORK` stalls.
     */
    private suspend fun ensureNetworkAvailableForTransfer(wifiOnly: Boolean): Boolean {
        if (!networkMonitor.isOnline(wifiOnly = wifiOnly)) {
            return false
        }
        if (tdLibGateway.connectionStatus.value == ConnectionStatus.WAITING_FOR_NETWORK) {
            syncTdLibNetworkType()
            val deadline = System.currentTimeMillis() + TDLIB_WAKE_WAIT_MS
            while (tdLibGateway.connectionStatus.value == ConnectionStatus.WAITING_FOR_NETWORK &&
                System.currentTimeMillis() < deadline
            ) {
                delay(100L)
                if (!networkMonitor.isOnline(wifiOnly = wifiOnly)) {
                    return false
                }
            }
            if (tdLibGateway.connectionStatus.value == ConnectionStatus.WAITING_FOR_NETWORK) {
                return false
            }
        }
        return true
    }

    suspend fun hasActionableUploads(): Boolean = withContext(Dispatchers.IO) {
        pendingUploadDao.getActionableUploads().isNotEmpty()
    }

    suspend fun resumeNetworkWaitingTransfers(): Pair<Boolean, Boolean> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        var hasUploads = false
        var hasDownloads = false
        val records = transferRecordDao.getAllTransfers()
        for (rec in records) {
            if (rec.status != TransferStatus.WAITING_FOR_NETWORK.name) continue
            if (rec.direction == TransferDirection.UPLOAD.name) {
                val uploadId = rec.transferId.removePrefix("up_")
                pendingUploadDao.findById(uploadId)?.let { pending ->
                    if (pending.status != SyncStatus.SYNCED.name) {
                        pendingUploadDao.upsert(
                            pending.copy(
                                status = SyncStatus.PENDING.name,
                                lastError = null
                            )
                        )
                    }
                }
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAt = now
                    )
                )
                hasUploads = true
            } else if (rec.direction == TransferDirection.DOWNLOAD.name) {
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAt = now
                    )
                )
                hasDownloads = true
            }
        }
        if (!hasUploads) {
            hasUploads = pendingUploadDao.getActionableUploads().any { it.status == SyncStatus.PENDING.name }
        }
        if (!hasDownloads) {
            hasDownloads = records.any {
                it.direction == TransferDirection.DOWNLOAD.name && it.status == TransferStatus.PENDING.name
            }
        }
        hasUploads to hasDownloads
    }

    suspend fun enqueueLocalCloudFileForUpload(internalId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val file = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        if (file.isCloudBackedUp) {
            return@withContext Result.success(Unit)
        }
        val existingPending = pendingUploadDao.findById(internalId)
        val transferId = "up_$internalId"
        val existingRec = transferRecordDao.findById(transferId)
        val localFile = file.localCachedPath?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?.takeIf { it.exists() && it.length() > 0L }
            ?: existingRec?.localOutputPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                ?.takeIf { it.exists() && it.length() > 0L }

        if (existingPending != null) {
            pausedUploadIds.remove(internalId)
            pendingUploadDao.upsert(
                existingPending.copy(
                    stagedFilePath = localFile?.absolutePath ?: existingPending.stagedFilePath,
                    status = SyncStatus.PENDING.name,
                    lastError = null
                )
            )
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    fileInternalId = internalId,
                    fileName = file.originalFilename,
                    mimeType = file.mimeType,
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = file.fileSize.coerceAtLeast(existingPending.fileSize),
                    transferredBytes = existingPending.bytesUploaded,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.PENDING.name,
                    errorMessage = null,
                    createdAt = existingRec?.createdAt ?: existingPending.createdAt,
                    updatedAt = System.currentTimeMillis(),
                    source = existingRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_DEVICE } ?: TransferMetadataHelper.SOURCE_DEVICE,
                    destination = TransferMetadataHelper.resolveUploadDestination(file.mimeType, file.originalFilename),
                    category = TransferMetadataHelper.resolveCategory(file.mimeType, file.originalFilename).name,
                    retryCount = existingRec?.retryCount ?: existingPending.retryCount,
                    sourceUri = existingRec?.sourceUri ?: existingPending.sourceUri,
                    localOutputPath = localFile?.absolutePath ?: existingRec?.localOutputPath,
                    idempotencyKey = existingRec?.idempotencyKey
                        ?: TransferMetadataHelper.uploadIdempotencyKey(internalId, file.sha256Hash)
                )
            )
            return@withContext processPendingUploads().map { }
        }

        val fallbackSourceUri = localFile?.let { Uri.fromFile(it).toString() }
            ?: existingRec?.sourceUri?.takeIf { it.isNotBlank() }
            ?: return@withContext Result.failure(IllegalStateException("Local copy unavailable for upload"))

        val pending = PendingUploadEntity(
            uploadId = internalId,
            sourceUri = fallbackSourceUri,
            stagedFilePath = localFile?.absolutePath.orEmpty(),
            thumbnailPath = file.thumbnailLocalPath,
            originalFilename = file.originalFilename,
            mimeType = file.mimeType,
            fileSize = localFile?.length() ?: file.fileSize,
            sha256Hash = file.sha256Hash,
            folderId = file.folderId,
            relativePath = file.relativePath,
            albumId = file.albumId,
            mediaWidth = file.mediaWidth,
            mediaHeight = file.mediaHeight,
            durationSeconds = file.durationSeconds,
            status = SyncStatus.PENDING.name,
            isVaultLocked = file.isVaultLocked,
            isClientEncrypted = file.isClientEncrypted,
            ocrText = file.ocrText,
            exifSummary = file.exifSummary
        )
        pendingUploadDao.upsert(pending)
        transferRecordDao.upsert(
            TransferRecordEntity(
                transferId = transferId,
                fileInternalId = internalId,
                fileName = file.originalFilename,
                mimeType = file.mimeType,
                direction = TransferDirection.UPLOAD.name,
                totalBytes = pending.fileSize,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                status = TransferStatus.PENDING.name,
                errorMessage = null,
                createdAt = existingRec?.createdAt ?: file.uploadTimestamp,
                updatedAt = System.currentTimeMillis(),
                source = existingRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_DEVICE } ?: TransferMetadataHelper.SOURCE_DEVICE,
                destination = TransferMetadataHelper.resolveUploadDestination(file.mimeType, file.originalFilename),
                category = TransferMetadataHelper.resolveCategory(file.mimeType, file.originalFilename).name,
                sourceUri = fallbackSourceUri,
                localOutputPath = localFile?.absolutePath,
                idempotencyKey = TransferMetadataHelper.uploadIdempotencyKey(internalId, file.sha256Hash)
            )
        )
        processPendingUploads().map { }
    }

    /**
     * Uploads actionable queued items using bounded concurrency (`settings.maxConcurrentTransfers`,
     * 1..5 simultaneous streams), isolating per-item errors so one failure never stops sibling files,
     * verifying size/integrity, and wiping temporary staging files after Telegram confirmation.
     */
    suspend fun processPendingUploads(): Result<Int> = uploadProcessingMutex.withLock {
        withContext(Dispatchers.IO) {
            val settings = settingsRepository.getSnapshot()
            if (settings.backupPaused) {
                return@withContext Result.success(0)
            }
            val channelId = settings.selectedChannelId
                ?: return@withContext Result.failure(IllegalStateException("No storage channel configured."))

            cleanupOrphanedUploadTempFiles()

            val foldersMap = virtualFolderDao.getAllFolders().associateBy { it.folderId }
            val albumsMap = photoAlbumDao.getAllAlbums().associateBy { it.albumId }
            val actionable = pendingUploadDao.getActionableUploads()
                .filter { it.uploadId !in pausedUploadIds && it.status != SyncStatus.FAILED.name }
            // Keep upload queue bounded to max 2 active items so parallel sends don't saturate carrier
            // sockets or starve concurrent downloads in the separate download queue.
            val concurrency = settings.maxConcurrentTransfers.coerceIn(1, MAX_CONCURRENT_ACTIVE_UPLOADS)
            val semaphore = Semaphore(concurrency)
            val succeeded = AtomicInteger(0)

            coroutineScope {
                val jobs = actionable.map { item ->
                    async(Dispatchers.IO) {
                        if (!activeUploadIds.add(item.uploadId)) return@async
                        activeUploadJobs[item.uploadId] = coroutineContext.job
                        try {
                            semaphore.withPermit {
                                val ok = processSinglePendingUpload(
                                    item = item,
                                    channelId = channelId,
                                    foldersMap = foldersMap,
                                    albumsMap = albumsMap
                                )
                                if (ok) succeeded.incrementAndGet()
                            }
                        } finally {
                            activeUploadJobs.remove(item.uploadId)
                            activeUploadCancelMeta.remove(item.uploadId)
                            activeUploadIds.remove(item.uploadId)
                        }
                    }
                }
                jobs.awaitAll()
            }
            Result.success(succeeded.get())
        }
    }

    private suspend fun processSinglePendingUpload(
        item: PendingUploadEntity,
        channelId: Long,
        foldersMap: Map<String, VirtualFolderEntity>,
        albumsMap: Map<String, PhotoAlbumEntity>
    ): Boolean {
        val currentSettings = settingsRepository.getSnapshot()
        if (currentSettings.backupPaused || item.uploadId in pausedUploadIds) return false

        if (!ensureNetworkAvailableForTransfer(wifiOnly = currentSettings.wifiOnlyBackup)) {
            val waitMsg = if (currentSettings.wifiOnlyBackup) {
                "Waiting for Wi-Fi connection"
            } else {
                "Waiting for network connection"
            }
            pendingUploadDao.upsert(item.copy(status = SyncStatus.PENDING.name, lastError = waitMsg))
            upsertUploadTransferPreservingMeta(
                transferId = "up_${item.uploadId}",
                fileInternalId = item.uploadId,
                fileName = item.originalFilename,
                mimeType = item.mimeType,
                totalBytes = item.fileSize,
                transferredBytes = item.bytesUploaded.coerceAtMost(item.fileSize),
                speedBytesPerSec = 0L,
                status = TransferStatus.WAITING_FOR_NETWORK.name,
                errorMessage = waitMsg,
                createdAt = item.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            return false
        }

        if (!hasSafeAvailableRam()) {
            val lowMemMsg = "Low available RAM — pausing upload concurrency safely for retry"
            pendingUploadDao.upsert(item.copy(status = SyncStatus.PENDING.name, lastError = lowMemMsg))
            upsertUploadTransferPreservingMeta(
                transferId = "up_${item.uploadId}",
                fileInternalId = item.uploadId,
                fileName = item.originalFilename,
                mimeType = item.mimeType,
                totalBytes = item.fileSize,
                transferredBytes = item.bytesUploaded,
                speedBytesPerSec = 0L,
                status = TransferStatus.PAUSED.name,
                errorMessage = lowMemMsg,
                createdAt = item.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            return false
        }

        val tracked = backupTrackedFileDao.findByPendingUploadId(item.uploadId)

        // Deduplicate ONLY against verified cloud-backed-up items (messageId > 0, SYNCED)
        val exactMatch = if (item.sha256Hash.isNotBlank()) {
            if (!item.relativePath.isNullOrBlank()) {
                cloudFileDao.findBackedUpBySha256AndRelativePath(channelId, item.sha256Hash, item.relativePath)
            } else {
                cloudFileDao.findBackedUpBySha256(channelId, item.sha256Hash)
            }
        } else null
        val existing = exactMatch ?: if (item.sha256Hash.isNotBlank() && !item.relativePath.isNullOrBlank()) {
            cloudFileDao.findBackedUpBySha256(channelId, item.sha256Hash)?.takeIf {
                it.originalFilename.equals(item.originalFilename, ignoreCase = true) ||
                    it.relativePath.isNullOrBlank()
            }
        } else null

        if (existing != null && tracked?.status != BackupFileStatus.MODIFIED.name && item.replaceExistingFileId == null) {
            cleanupPendingTempArtifacts(item)
            pendingUploadDao.deleteById(item.uploadId)
            transferRecordDao.deleteById("up_${item.uploadId}")
            val orphanedPlaceholder = cloudFileDao.getFileById(item.uploadId)
            if (orphanedPlaceholder != null && orphanedPlaceholder.internalId != existing.internalId && orphanedPlaceholder.telegramMessageId == 0L) {
                cloudFileDao.deleteByIds(listOf(orphanedPlaceholder.internalId))
                orphanedPlaceholder.localCachedPath?.takeIf { it != existing.localCachedPath }?.let { path ->
                    if (path.contains("shared_imports")) runCatching { File(path).delete() }
                }
            }
            if (!item.relativePath.isNullOrBlank() && existing.relativePath.isNullOrBlank()) {
                val linked = existing.copy(
                    folderId = item.folderId ?: existing.folderId,
                    relativePath = item.relativePath
                )
                cloudFileDao.upsert(linked)
                syncFileCaptionToTelegram(linked)
            }
            if (tracked != null) {
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        cloudFileInternalId = existing.internalId,
                        telegramMessageId = existing.telegramMessageId,
                        telegramFileId = existing.telegramFileId,
                        pendingUploadId = null,
                        status = BackupFileStatus.BACKED_UP.name,
                        lastError = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            return false
        }

        if (CloudHiddenFilter.isHiddenOrBlankPending(item)) {
            cleanupPendingTempArtifacts(item)
            pendingUploadDao.deleteById(item.uploadId)
            transferRecordDao.deleteById("up_${item.uploadId}")
            tracked?.let { backupTrackedFileDao.deleteBySourceUri(it.sourceUri) }
            return false
        }

        val preparedFileAndThumb = when (val outcome = prepareLocalFileForUpload(item)) {
            is PrepareOutcome.Ready -> outcome.data
            PrepareOutcome.BlankOrHiddenSkip -> {
                cleanupPendingTempArtifacts(item)
                pendingUploadDao.deleteById(item.uploadId)
                transferRecordDao.deleteById("up_${item.uploadId}")
                tracked?.let { backupTrackedFileDao.deleteBySourceUri(it.sourceUri) }
                return false
            }
            PrepareOutcome.MissingSource -> null
        }
        if (preparedFileAndThumb == null) {
            val missingErr = "Source file is no longer accessible on device"
            pendingUploadDao.upsert(
                item.copy(
                    status = SyncStatus.FAILED.name,
                    retryCount = item.retryCount + 1,
                    lastError = missingErr
                )
            )
            upsertUploadTransferPreservingMeta(
                transferId = "up_${item.uploadId}",
                fileInternalId = item.uploadId,
                fileName = item.originalFilename,
                mimeType = item.mimeType,
                totalBytes = item.fileSize,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                status = TransferStatus.FAILED.name,
                errorMessage = missingErr,
                createdAt = item.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            if (tracked != null) {
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        status = BackupFileStatus.FAILED.name,
                        lastError = missingErr,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            return false
        }

        val (localFile, thumbPath, actualSha256, mediaInfo, exifSummary, ocrText) = preparedFileAndThumb
        val fileBytes = localFile.length()
        if (fileBytes > MAX_TELEGRAM_UPLOAD_BYTES) {
            val limitMsg = "Exceeds Telegram's 2 GB file size limit (${HashUtils.formatBytes(fileBytes)})"
            clearActiveUploadProgress(item.uploadId, item.telegramFileId)
            cleanupPendingTempArtifacts(item)
            speedTracker.remove("up_${item.uploadId}")
            pendingUploadDao.upsert(
                item.copy(
                    stagedFilePath = if (item.sourceUri.isNotBlank()) "" else item.stagedFilePath,
                    status = SyncStatus.FAILED.name,
                    retryCount = item.retryCount + 1,
                    lastError = limitMsg
                )
            )
            upsertUploadTransferPreservingMeta(
                transferId = "up_${item.uploadId}",
                fileInternalId = item.uploadId,
                fileName = item.originalFilename,
                mimeType = item.mimeType,
                totalBytes = fileBytes,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                status = TransferStatus.FAILED.name,
                errorMessage = limitMsg,
                createdAt = item.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            if (tracked != null) {
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        status = BackupFileStatus.FAILED.name,
                        lastError = limitMsg,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.FAILED.name,
                        fileName = tracked.fileName,
                        relativePath = tracked.relativePath,
                        fileSize = fileBytes,
                        status = "FAILED",
                        detail = limitMsg
                    )
                )
            }
            return false
        }

        val activeItem = item.copy(
            stagedFilePath = localFile.absolutePath,
            thumbnailPath = thumbPath ?: item.thumbnailPath,
            fileSize = fileBytes,
            sha256Hash = actualSha256,
            mediaWidth = if (mediaInfo.width > 0) mediaInfo.width else item.mediaWidth,
            mediaHeight = if (mediaInfo.height > 0) mediaInfo.height else item.mediaHeight,
            durationSeconds = if (mediaInfo.durationSeconds > 0) mediaInfo.durationSeconds else item.durationSeconds,
            exifSummary = exifSummary ?: item.exifSummary,
            ocrText = ocrText ?: item.ocrText,
            status = SyncStatus.UPLOADING.name,
            lastError = null
        )
        pendingUploadDao.upsert(activeItem)
        upsertUploadTransferPreservingMeta(
            transferId = "up_${activeItem.uploadId}",
            fileInternalId = activeItem.uploadId,
            fileName = activeItem.originalFilename,
            mimeType = activeItem.mimeType,
            totalBytes = activeItem.fileSize,
            transferredBytes = activeItem.bytesUploaded.coerceAtMost(activeItem.fileSize),
            speedBytesPerSec = speedTracker.getLastSpeedBps("up_${activeItem.uploadId}"),
            status = TransferStatus.ACTIVE.name,
            errorMessage = null,
            createdAt = activeItem.createdAt,
            updatedAt = System.currentTimeMillis()
        )
        if (tracked != null) {
            backupTrackedFileDao.upsert(
                tracked.copy(
                    status = BackupFileStatus.UPLOADING.name,
                    sha256Hash = actualSha256,
                    fileSize = localFile.length(),
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

        val existingTarget = activeItem.replaceExistingFileId?.let { cloudFileDao.getFileById(it) }
        val payload = FileMetadataPayload(
            internalId = existingTarget?.internalId ?: activeItem.uploadId,
            originalFilename = activeItem.originalFilename,
            mimeType = activeItem.mimeType,
            fileSize = activeItem.fileSize,
            sha256Hash = activeItem.sha256Hash,
            uploadTimestamp = activeItem.createdAt,
            folderId = activeItem.folderId ?: existingTarget?.folderId,
            folderName = (activeItem.folderId ?: existingTarget?.folderId)?.let { foldersMap[it]?.name },
            relativePath = activeItem.relativePath ?: existingTarget?.relativePath,
            albumId = activeItem.albumId ?: existingTarget?.albumId,
            albumName = (activeItem.albumId ?: existingTarget?.albumId)?.let { albumsMap[it]?.name },
            mediaWidth = activeItem.mediaWidth,
            mediaHeight = activeItem.mediaHeight,
            durationSeconds = activeItem.durationSeconds,
            isFavorite = existingTarget?.isFavorite ?: false,
            isDeleted = false,
            deletedAt = null,
            isVaultLocked = activeItem.isVaultLocked || (existingTarget?.isVaultLocked ?: false),
            isClientEncrypted = activeItem.isClientEncrypted,
            versionNumber = existingTarget?.let { it.versionNumber + 1 } ?: 1,
            capturedTimestamp = MediaViewerMetadataHelper.extractCapturedTimestampMs(activeItem.exifSummary)
        )
        val caption = CloudMetadataCodec.encodeFileCaption(payload)

        var finalOutcome: Result<TelegramMessageRecord> = Result.failure(IllegalStateException("Upload did not run"))
        var stallAttempt = 0

        while (true) {
            val attemptPaused = settingsRepository.getSnapshot().backupPaused || activeItem.uploadId in pausedUploadIds
            if (attemptPaused) {
                finalOutcome = Result.failure(PauseRequestedException())
                break
            }
            val wifiOnlyAttempt = settingsRepository.getSnapshot().wifiOnlyBackup
            if (!ensureNetworkAvailableForTransfer(wifiOnly = wifiOnlyAttempt)) {
                finalOutcome = Result.failure(
                    NetworkOfflineException(
                        if (wifiOnlyAttempt) "Waiting for Wi-Fi connection" else "Waiting for network connection to resume upload"
                    )
                )
                break
            }

            val tempMsgIdRef = AtomicLong(0L)
            val fileIdRef = AtomicLong(0L)
            val uploadedBytesRef = AtomicLong(activeItem.bytesUploaded.coerceAtLeast(0L))
            val lastHealthyMs = AtomicLong(System.currentTimeMillis())
            val windowStartMs = AtomicLong(System.currentTimeMillis())
            val windowStartBytes = AtomicLong(uploadedBytesRef.get())
            val completionDeferred = CompletableDeferred<Result<TelegramMessageRecord>>()

            val attemptOutcome: Result<TelegramMessageRecord> = coroutineScope {
                val watcherJob = launch(start = CoroutineStart.UNDISPATCHED) {
                    tdLibGateway.updates.collect { event ->
                        when (event) {
                            is TdLibUpdateEvent.FileProgress -> {
                                val targetFileId = fileIdRef.get()
                                if (targetFileId != 0L && event.fileId.toLong() == targetFileId) {
                                    val nowMs = System.currentTimeMillis()
                                    val prev = uploadedBytesRef.get()
                                    val cur = maxOf(prev, event.uploadedSize)
                                    uploadedBytesRef.set(cur)
                                    if (event.isUploadingCompleted || cur > prev) {
                                        val wStart = windowStartMs.get()
                                        val wBytes = windowStartBytes.get()
                                        val dt = nowMs - wStart
                                        val dBytes = cur - wBytes
                                        val throughputBps = if (dt >= 500L) (dBytes * 1000L) / dt else Long.MAX_VALUE
                                        if (event.isUploadingCompleted || throughputBps >= STALL_MIN_BYTES_PER_SEC) {
                                            lastHealthyMs.set(nowMs)
                                            if (dt >= 1_000L) {
                                                windowStartMs.set(nowMs)
                                                windowStartBytes.set(cur)
                                            }
                                        }
                                    }
                                }
                            }
                            is TdLibUpdateEvent.MessageSendSucceeded -> {
                                val expectedId = tempMsgIdRef.get()
                                if (expectedId != 0L &&
                                    (event.oldMessageId == expectedId || event.message.messageId == expectedId)
                                ) {
                                    completionDeferred.complete(Result.success(event.message))
                                }
                            }
                            is TdLibUpdateEvent.MessageSendFailed -> {
                                val expectedId = tempMsgIdRef.get()
                                if (expectedId != 0L && event.oldMessageId == expectedId) {
                                    completionDeferred.complete(
                                        Result.failure(IllegalStateException(event.errorMessage))
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                val sendResult = try {
                    tdLibGateway.uploadDocumentMessage(
                        chatId = channelId,
                        localFilePath = activeItem.stagedFilePath,
                        thumbnailPath = activeItem.thumbnailPath,
                        caption = caption
                    )
                } catch (ce: CancellationException) {
                    watcherJob.cancel()
                    throw ce
                } catch (t: Throwable) {
                    watcherJob.cancel()
                    Result.failure(t)
                }

                sendResult.fold(
                    onSuccess = { initialMsg ->
                        val updatedPending = activeItem.copy(
                            tempMessageId = initialMsg.messageId,
                            telegramFileId = initialMsg.fileId,
                            status = SyncStatus.UPLOADING.name
                        )
                        initialMsg.fileId?.let { fid ->
                            uploadFileIdToMeta[fid] = activeItem.uploadId to activeItem.fileSize
                        }
                        activeUploadCancelMeta[activeItem.uploadId] = ActiveUploadMeta(
                            chatId = channelId,
                            tempMessageId = initialMsg.messageId,
                            fileId = initialMsg.fileId
                        )
                        updateActiveUploadProgress(
                            activeItem.uploadId,
                            if (activeItem.fileSize > 0L) (activeItem.bytesUploaded.toFloat() / activeItem.fileSize.toFloat()).coerceIn(0f, 1f) else 0f
                        )
                        pendingUploadDao.upsert(updatedPending)

                        if (!initialMsg.isSending) {
                            watcherJob.cancel()
                            Result.success(initialMsg)
                        } else {
                            tempMsgIdRef.set(initialMsg.messageId)
                            fileIdRef.set(initialMsg.fileId?.toLong() ?: 0L)
                            val resetNow = System.currentTimeMillis()
                            lastHealthyMs.set(resetNow)
                            windowStartMs.set(resetNow)
                            windowStartBytes.set(uploadedBytesRef.get())

                            val alreadyPromoted = pendingUploadDao.findById(updatedPending.uploadId) == null
                            if (alreadyPromoted) {
                                watcherJob.cancel()
                                Result.success(initialMsg.copy(isSending = false))
                            } else {
                                val checkInterval = stallCheckIntervalMs.coerceIn(40L, 2_000L)
                                val stallWatchdog = launch {
                                    while (!completionDeferred.isCompleted) {
                                        delay(checkInterval)
                                        if (settingsRepository.getSnapshot().backupPaused || updatedPending.uploadId in pausedUploadIds) {
                                            completionDeferred.complete(Result.failure(PauseRequestedException()))
                                            break
                                        }
                                        if (pendingUploadDao.findById(updatedPending.uploadId) == null) {
                                            completionDeferred.complete(Result.failure(CancellationException("Upload cancelled")))
                                            break
                                        }
                                        val nowMs = System.currentTimeMillis()
                                        val curSettings = settingsRepository.getSnapshot()
                                        if (!networkMonitor.isOnline(wifiOnly = curSettings.wifiOnlyBackup)) {
                                            completionDeferred.complete(Result.failure(NetworkOfflineException()))
                                            break
                                        }

                                        // Evaluate window rate against active bytes in DB or update events
                                        val curFileId = fileIdRef.get().toInt().takeIf { it > 0 }
                                        val polledBytes = maxOf(
                                            uploadedBytesRef.get(),
                                            pendingUploadDao.findById(updatedPending.uploadId)?.bytesUploaded ?: 0L
                                        )
                                        uploadedBytesRef.set(polledBytes)

                                        val dtWindow = nowMs - windowStartMs.get()
                                        val dWindowBytes = polledBytes - windowStartBytes.get()
                                        if (dtWindow >= 1_000L) {
                                            val rateBps = (dWindowBytes * 1000L) / dtWindow.coerceAtLeast(1L)
                                            if (rateBps >= STALL_MIN_BYTES_PER_SEC) {
                                                lastHealthyMs.set(nowMs)
                                            }
                                            windowStartMs.set(nowMs)
                                            windowStartBytes.set(polledBytes)
                                        }

                                        val conn = tdLibGateway.connectionStatus.value
                                        val stalledDuration = nowMs - lastHealthyMs.get()
                                        val expectedTotal = activeItem.fileSize
                                        val notYetUploaded = expectedTotal <= 0L || polledBytes < expectedTotal
                                        if (stalledDuration >= stallTimeoutMs && notYetUploaded) {
                                            if (conn == ConnectionStatus.WAITING_FOR_NETWORK && !networkMonitor.isOnline(wifiOnly = false)) {
                                                completionDeferred.complete(Result.failure(NetworkOfflineException()))
                                            } else {
                                                Log.w(
                                                    TAG,
                                                    "Upload stall detected uploadId=${activeItem.uploadId} fileId=$curFileId tempMsg=${initialMsg.messageId} uploaded=$polledBytes/$expectedTotal conn=$conn stalledMs=$stalledDuration attempt=${stallAttempt + 1}"
                                                )
                                                completionDeferred.complete(
                                                    Result.failure(StallRetryException("Upload stalled while network healthy"))
                                                )
                                            }
                                            break
                                        }
                                    }
                                }
                                try {
                                    completionDeferred.await()
                                } finally {
                                    stallWatchdog.cancel()
                                    watcherJob.cancel()
                                }
                            }
                        }
                    },
                    onFailure = { err ->
                        watcherJob.cancel()
                        Result.failure(err)
                    }
                )
            }

            activeUploadCancelMeta.remove(activeItem.uploadId)
            val err = attemptOutcome.exceptionOrNull()
            if (err is StallRetryException) {
                val curTempMsg = tempMsgIdRef.get()
                val curFid = fileIdRef.get().toInt().takeIf { it > 0 }
                runCatching { tdLibGateway.cancelUploadFile(channelId, curTempMsg, curFid) }
                clearActiveUploadProgress(activeItem.uploadId, curFid)
                speedTracker.remove("up_${activeItem.uploadId}")
                stallAttempt++
                if (stallAttempt < MAX_STALL_RETRY_ATTEMPTS) {
                    val keptBytes = maxOf(
                        activeItem.bytesUploaded,
                        uploadedBytesRef.get(),
                        pendingUploadDao.findById(activeItem.uploadId)?.bytesUploaded ?: 0L
                    ).coerceAtMost(activeItem.fileSize)
                    pendingUploadDao.upsert(
                        activeItem.copy(
                            bytesUploaded = keptBytes,
                            status = SyncStatus.PENDING.name,
                            lastError = "Retrying after stall"
                        )
                    )
                    upsertUploadTransferPreservingMeta(
                        transferId = "up_${activeItem.uploadId}",
                        fileInternalId = activeItem.uploadId,
                        fileName = activeItem.originalFilename,
                        mimeType = activeItem.mimeType,
                        totalBytes = activeItem.fileSize,
                        transferredBytes = keptBytes,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.RETRYING.name,
                        errorMessage = "Retrying after stall",
                        createdAt = activeItem.createdAt,
                        updatedAt = System.currentTimeMillis()
                    )
                    syncTdLibNetworkType()
                    val backoffMs = (retryBackoffBaseMs shl (stallAttempt - 1)).coerceAtMost(12_000L)
                    delay(backoffMs)
                    continue
                } else {
                    finalOutcome = Result.failure(
                        IllegalStateException("Upload stalled after $MAX_STALL_RETRY_ATTEMPTS retry attempts")
                    )
                    break
                }
            }

            if (err is PauseRequestedException || err is NetworkOfflineException || err is CancellationException) {
                val curTempMsg = tempMsgIdRef.get()
                val curFid = fileIdRef.get().toInt().takeIf { it > 0 }
                runCatching { tdLibGateway.cancelUploadFile(channelId, curTempMsg, curFid) }
            }
            finalOutcome = attemptOutcome
            break
        }

        val pausedOrOffline = finalOutcome.exceptionOrNull()
        if (pausedOrOffline is CancellationException) {
            clearActiveUploadProgress(activeItem.uploadId, activeItem.telegramFileId)
            val pausedNow = activeItem.uploadId in pausedUploadIds ||
                transferRecordDao.findById("up_${activeItem.uploadId}")?.status == TransferStatus.PAUSED.name
            if (!pausedNow) {
                cleanupPendingTempArtifacts(activeItem)
            }
            speedTracker.remove("up_${activeItem.uploadId}")
            return false
        }
        if (pausedOrOffline is PauseRequestedException || pausedOrOffline is NetworkOfflineException) {
            clearActiveUploadProgress(activeItem.uploadId, activeItem.telegramFileId)
            cleanupPendingTempArtifacts(activeItem)
            speedTracker.remove("up_${activeItem.uploadId}")
            val latestBytes = maxOf(
                activeItem.bytesUploaded,
                pendingUploadDao.findById(activeItem.uploadId)?.bytesUploaded ?: 0L
            ).coerceAtMost(activeItem.fileSize)
            val isOffline = pausedOrOffline is NetworkOfflineException
            val pauseMsg = if (activeItem.uploadId in pausedUploadIds) null else pausedOrOffline.message
            pendingUploadDao.upsert(
                activeItem.copy(
                    stagedFilePath = if (activeItem.sourceUri.isNotBlank()) "" else activeItem.stagedFilePath,
                    bytesUploaded = latestBytes,
                    status = SyncStatus.PENDING.name,
                    lastError = pauseMsg
                )
            )
            upsertUploadTransferPreservingMeta(
                transferId = "up_${activeItem.uploadId}",
                fileInternalId = activeItem.uploadId,
                fileName = activeItem.originalFilename,
                mimeType = activeItem.mimeType,
                totalBytes = activeItem.fileSize,
                transferredBytes = latestBytes,
                speedBytesPerSec = 0L,
                status = if (isOffline) TransferStatus.WAITING_FOR_NETWORK.name else TransferStatus.PAUSED.name,
                errorMessage = pauseMsg,
                createdAt = activeItem.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            if (tracked != null) {
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        status = BackupFileStatus.QUEUED.name,
                        lastError = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            return false
        }

        var itemSucceeded = false
        finalOutcome.fold(
            onSuccess = { confirmedMsg ->
                val latestPending = pendingUploadDao.findById(activeItem.uploadId) ?: activeItem.copy(
                    tempMessageId = confirmedMsg.messageId,
                    telegramFileId = confirmedMsg.fileId ?: activeItem.telegramFileId
                )
                promotePendingUpload(latestPending, confirmedMsg)
                itemSucceeded = true
            },
            onFailure = { err ->
                val rawMsg = err.message ?: "Upload failed"
                val rateLimitSec = com.example.telegram.TdLibRateLimitParser.parseRetryAfterSeconds(
                    code = (err as? com.example.telegram.TdLibException)?.code ?: 0,
                    message = rawMsg
                )
                val msg = if (rateLimitSec != null) {
                    "Telegram rate limit — queued to retry after ${rateLimitSec}s"
                } else {
                    rawMsg
                }
                val nextStatus = if (rateLimitSec != null) SyncStatus.PENDING.name else SyncStatus.FAILED.name
                val nextTransferStatus = if (rateLimitSec != null) TransferStatus.PAUSED.name else TransferStatus.FAILED.name
                clearActiveUploadProgress(activeItem.uploadId, activeItem.telegramFileId)
                cleanupPendingTempArtifacts(activeItem)
                speedTracker.remove("up_${activeItem.uploadId}")
                pendingUploadDao.upsert(
                    activeItem.copy(
                        stagedFilePath = if (activeItem.sourceUri.isNotBlank()) "" else activeItem.stagedFilePath,
                        status = nextStatus,
                        retryCount = activeItem.retryCount + 1,
                        lastError = msg
                    )
                )
                upsertUploadTransferPreservingMeta(
                    transferId = "up_${activeItem.uploadId}",
                    fileInternalId = activeItem.uploadId,
                    fileName = activeItem.originalFilename,
                    mimeType = activeItem.mimeType,
                    totalBytes = activeItem.fileSize,
                    transferredBytes = activeItem.bytesUploaded,
                    speedBytesPerSec = 0L,
                    status = nextTransferStatus,
                    errorMessage = msg,
                    createdAt = activeItem.createdAt,
                    updatedAt = System.currentTimeMillis()
                )
                if (tracked != null) {
                    backupTrackedFileDao.upsert(
                        tracked.copy(
                            status = if (rateLimitSec != null) BackupFileStatus.QUEUED.name else BackupFileStatus.FAILED.name,
                            lastError = msg,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    backupHistoryDao.insert(
                        BackupHistoryEntity(
                            historyId = UUID.randomUUID().toString(),
                            eventType = BackupEventType.FAILED.name,
                            fileName = tracked.fileName,
                            relativePath = tracked.relativePath,
                            fileSize = tracked.fileSize,
                            status = if (rateLimitSec != null) "RETRY_QUEUED" else "FAILED",
                            detail = msg
                        )
                    )
                }
            }
        )
        return itemSucceeded
    }

    private class PauseRequestedException : Exception("Backup paused by user")
    private class StallRetryException(message: String) : Exception(message)
    private class NetworkOfflineException(
        message: String = "Waiting for network connection to resume upload"
    ) : Exception(message)

    private data class PreparedUpload(
        val file: File,
        val thumbnailPath: String?,
        val sha256: String,
        val mediaInfo: ExtractedMediaInfo,
        val exifSummary: String? = null,
        val ocrText: String? = null
    )

    private sealed interface PrepareOutcome {
        data class Ready(val data: PreparedUpload) : PrepareOutcome
        data object BlankOrHiddenSkip : PrepareOutcome
        data object MissingSource : PrepareOutcome
    }

    private suspend fun prepareLocalFileForUpload(item: PendingUploadEntity): PrepareOutcome {
        if (CloudHiddenFilter.isHiddenOrBlankPending(item)) {
            return PrepareOutcome.BlankOrHiddenSkip
        }
        if (item.stagedFilePath.isNotBlank()) {
            val existing = File(item.stagedFilePath)
            if (existing.exists() && existing.length() > 0L) {
                if (!item.isClientEncrypted && CloudHiddenFilter.isBlankImageFile(existing, item.mimeType, item.originalFilename)) {
                    return PrepareOutcome.BlankOrHiddenSkip
                }
                val sha = item.sha256Hash.ifBlank { HashUtils.sha256(existing) }
                val mediaInfo = ExtractedMediaInfo(item.mediaWidth, item.mediaHeight, item.durationSeconds, item.thumbnailPath)
                return PrepareOutcome.Ready(
                    PreparedUpload(existing, item.thumbnailPath, sha, mediaInfo, item.exifSummary, item.ocrText)
                )
            }
        }
        val uri = runCatching { Uri.parse(item.sourceUri) }.getOrNull() ?: return PrepareOutcome.MissingSource
        val safeName = HashUtils.sanitizeFilename(item.originalFilename)
        val tempFile = File(uploadTempDir, "${item.uploadId}_$safeName")

        val copyResult = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    HashUtils.sha256AndCopy(input, output)
                }
            } ?: throw IllegalStateException("Cannot open source URI")
        }.getOrElse {
            tempFile.delete()
            return PrepareOutcome.MissingSource
        }

        if (!item.isClientEncrypted && CloudHiddenFilter.isBlankImageFile(tempFile, item.mimeType, safeName)) {
            tempFile.delete()
            return PrepareOutcome.BlankOrHiddenSkip
        }

        val mediaInfo = extractMediaInfo(tempFile, item.mimeType, item.uploadId)
        val indexedMeta = if (!item.isClientEncrypted) {
            contentIndexer.extractOnDeviceMetadata(tempFile, item.mimeType, safeName)
        } else null
        val resolvedExif = resolveExifSummaryWithCaptureDate(
            uri = uri,
            baseSummary = indexedMeta?.exifSummary ?: item.exifSummary
        )
        return PrepareOutcome.Ready(
            PreparedUpload(
                file = tempFile,
                thumbnailPath = mediaInfo.thumbnailPath,
                sha256 = copyResult.sha256,
                mediaInfo = mediaInfo,
                exifSummary = resolvedExif,
                ocrText = indexedMeta?.extractedTextOrSummary ?: item.ocrText
            )
        )
    }

    private suspend fun promotePendingUpload(
        pending: PendingUploadEntity,
        msg: TelegramMessageRecord
    ): Unit = promotionMutex.withLock {
        // Ensure promotion happens at most once across sequential loop and async update listener
        if (pendingUploadDao.findById(pending.uploadId) == null) return@withLock
        val tracked = backupTrackedFileDao.findByPendingUploadId(pending.uploadId)

        // Integrity verification: check Telegram-reported byte size matches local original when > 0
        if (msg.fileSize > 0L && pending.fileSize > 0L && msg.fileSize != pending.fileSize) {
            val mismatchError = "Integrity verification failed: size mismatch (${msg.fileSize} vs ${pending.fileSize} bytes)"
            cleanupPendingTempArtifacts(pending)
            clearActiveUploadProgress(pending.uploadId, pending.telegramFileId)
            speedTracker.remove("up_${pending.uploadId}")
            pendingUploadDao.upsert(
                pending.copy(
                    stagedFilePath = if (pending.sourceUri.isNotBlank()) "" else pending.stagedFilePath,
                    status = SyncStatus.FAILED.name,
                    retryCount = pending.retryCount + 1,
                    lastError = mismatchError
                )
            )
            upsertUploadTransferPreservingMeta(
                transferId = "up_${pending.uploadId}",
                fileInternalId = pending.uploadId,
                fileName = pending.originalFilename,
                mimeType = pending.mimeType,
                totalBytes = pending.fileSize,
                transferredBytes = pending.bytesUploaded.coerceIn(0L, pending.fileSize.coerceAtLeast(pending.bytesUploaded)),
                speedBytesPerSec = 0L,
                status = TransferStatus.FAILED.name,
                errorMessage = mismatchError,
                createdAt = pending.createdAt,
                updatedAt = System.currentTimeMillis()
            )
            if (tracked != null) {
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        status = BackupFileStatus.FAILED.name,
                        lastError = mismatchError,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.FAILED.name,
                        fileName = tracked.fileName,
                        relativePath = tracked.relativePath,
                        fileSize = pending.fileSize,
                        status = "FAILED",
                        detail = mismatchError
                    )
                )
            }
            return@withLock
        }

        val existingByMsg = cloudFileDao.findByMessageId(msg.chatId, msg.messageId)
        val existingSharePlaceholder = if (pending.replaceExistingFileId == null && existingByMsg == null) {
            cloudFileDao.getFileById(pending.uploadId)?.takeIf { it.telegramMessageId == 0L }
        } else null
        val existingTarget = pending.replaceExistingFileId?.let { cloudFileDao.getFileById(it) }
            ?: existingByMsg
            ?: existingSharePlaceholder
        if (existingTarget != null && pending.replaceExistingFileId != null) {
            fileVersionDao.insert(
                FileVersionEntity(
                    versionId = UUID.randomUUID().toString(),
                    fileInternalId = existingTarget.internalId,
                    versionNumber = existingTarget.versionNumber,
                    telegramChannelId = existingTarget.telegramChannelId,
                    telegramMessageId = existingTarget.telegramMessageId,
                    telegramFileId = existingTarget.telegramFileId,
                    telegramRemoteFileId = existingTarget.telegramRemoteFileId,
                    originalFilename = existingTarget.originalFilename,
                    mimeType = existingTarget.mimeType,
                    fileSize = existingTarget.fileSize,
                    sha256Hash = existingTarget.sha256Hash,
                    createdAt = existingTarget.uploadTimestamp,
                    isClientEncrypted = existingTarget.isClientEncrypted,
                    note = "Snapshot before upload v${existingTarget.versionNumber + 1}"
                )
            )
        }

        val resolvedId = pending.replaceExistingFileId ?: existingTarget?.internalId ?: pending.uploadId
        val nextVersion = if (pending.replaceExistingFileId != null && existingTarget != null) {
            existingTarget.versionNumber + 1
        } else {
            existingTarget?.versionNumber ?: 1
        }
        if (existingByMsg != null && existingByMsg.internalId != resolvedId) {
            cloudFileDao.deleteByIds(listOf(existingByMsg.internalId))
        }
        val isReplacingVersion = pending.replaceExistingFileId != null && existingTarget != null
        if (isReplacingVersion) {
            existingTarget?.localCachedPath?.let { runCatching { File(it).delete() } }
            if (!pending.thumbnailPath.isNullOrBlank()) {
                existingTarget?.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
            }
        }
        val resolvedThumbPath = if (isReplacingVersion) {
            pending.thumbnailPath ?: existingTarget?.thumbnailLocalPath
        } else {
            pending.thumbnailPath ?: existingTarget?.thumbnailLocalPath
        }
        val resolvedCachedPath = if (isReplacingVersion) null else existingTarget?.localCachedPath

        val cloudFile = CloudFileEntity(
            internalId = resolvedId,
            telegramChannelId = msg.chatId,
            telegramMessageId = msg.messageId,
            telegramFileId = msg.fileId ?: pending.telegramFileId,
            telegramRemoteFileId = msg.remoteFileId,
            originalFilename = pending.originalFilename,
            mimeType = pending.mimeType,
            fileSize = pending.fileSize,
            sha256Hash = pending.sha256Hash,
            uploadTimestamp = pending.createdAt,
            folderId = pending.folderId ?: existingTarget?.folderId,
            relativePath = pending.relativePath ?: existingTarget?.relativePath,
            albumId = pending.albumId ?: existingTarget?.albumId,
            thumbnailLocalPath = resolvedThumbPath,
            thumbnailFileId = msg.thumbnailFileId,
            thumbnailRemoteFileId = msg.thumbnailRemoteFileId,
            localCachedPath = resolvedCachedPath,
            isOfflinePinned = existingTarget?.isOfflinePinned ?: false,
            mediaWidth = if (pending.mediaWidth > 0) pending.mediaWidth else existingTarget?.mediaWidth ?: msg.width,
            mediaHeight = if (pending.mediaHeight > 0) pending.mediaHeight else existingTarget?.mediaHeight ?: msg.height,
            durationSeconds = if (pending.durationSeconds > 0) pending.durationSeconds else existingTarget?.durationSeconds ?: msg.durationSeconds,
            syncStatus = SyncStatus.SYNCED.name,
            isFavorite = existingTarget?.isFavorite ?: false,
            isVaultLocked = pending.isVaultLocked || (existingTarget?.isVaultLocked ?: false),
            isClientEncrypted = pending.isClientEncrypted,
            ocrText = pending.ocrText,
            exifSummary = pending.exifSummary,
            versionNumber = nextVersion
        )
        cloudFileDao.upsert(cloudFile)
        // Save upload-time SHA-256 and perceptual photo fingerprint so Duplicate Finder avoids re-downloading new uploads
        attachedFingerprintDao?.let { fpDao ->
            runCatching {
                val photoFp = if (cloudFile.isImage && !cloudFile.isClientEncrypted) {
                    val sourceFile = cloudFile.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    sourceFile?.let {
                        com.example.backup.PerceptualImageHasher.computeFingerprintFromFile(
                            file = it,
                            knownWidth = cloudFile.mediaWidth,
                            knownHeight = cloudFile.mediaHeight
                        )
                    }
                } else null
                if (cloudFile.sha256Hash.isNotBlank() || photoFp != null) {
                    val isVerifiedSha = cloudFile.sha256Hash.length == 64 &&
                        cloudFile.sha256Hash.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' }
                    val idxStatus = when {
                        isVerifiedSha && (!cloudFile.isImage || photoFp != null) ->
                            com.example.database.DuplicateIndexStatus.VERIFIED_EXACT.name
                        photoFp != null ->
                            com.example.database.DuplicateIndexStatus.INDEXED_THUMBNAIL.name
                        else ->
                            com.example.database.DuplicateIndexStatus.INDEXED_METADATA.name
                    }
                    fpDao.upsert(
                        com.example.database.CloudFileFingerprintEntity(
                            internalId = cloudFile.internalId,
                            telegramChannelId = cloudFile.telegramChannelId,
                            fileSize = cloudFile.fileSize,
                            versionNumber = cloudFile.versionNumber,
                            sha256Hash = cloudFile.sha256Hash,
                            photoPHash = photoFp?.pHash,
                            photoDHash = photoFp?.dHash,
                            photoNormHash = photoFp?.normHash,
                            photoAspectRatio = photoFp?.aspectRatio ?: 0f,
                            photoWidth = photoFp?.widthPx ?: cloudFile.mediaWidth,
                            photoHeight = photoFp?.heightPx ?: cloudFile.mediaHeight,
                            fingerprintVersion = com.example.backup.MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                            status = if (cloudFile.isImage && photoFp == null) {
                                com.example.database.FingerprintStatus.PENDING.name
                            } else if (cloudFile.isVideo || cloudFile.isAudio || cloudFile.isDocument) {
                                com.example.database.FingerprintStatus.PENDING.name
                            } else {
                                com.example.database.FingerprintStatus.OK.name
                            },
                            updatedAt = System.currentTimeMillis(),
                            telegramMessageId = cloudFile.telegramMessageId,
                            mimeType = cloudFile.mimeType,
                            uploadTimestamp = cloudFile.uploadTimestamp,
                            indexStatus = idxStatus,
                            sha256Verified = isVerifiedSha,
                            lastVerifiedAt = if (isVerifiedSha) System.currentTimeMillis() else 0L,
                            pHashBand0 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.pHash, 0) },
                            pHashBand1 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.pHash, 1) },
                            pHashBand2 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.pHash, 2) },
                            pHashBand3 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.pHash, 3) },
                            dHashBand0 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.dHash, 0) },
                            dHashBand1 = photoFp?.let { com.example.backup.PerceptualImageHasher.hashBand(it.dHash, 1) },
                            aspectBucket = photoFp?.let { com.example.backup.PerceptualImageHasher.aspectBucket(it.aspectRatio) } ?: 0
                        )
                    )
                }
            }
        }
        pendingUploadDao.deleteById(pending.uploadId)
        clearActiveUploadProgress(pending.uploadId, pending.telegramFileId)
        cleanupPendingTempArtifacts(pending)
        speedTracker.remove("up_${pending.uploadId}")
        upsertUploadTransferPreservingMeta(
            transferId = "up_${pending.uploadId}",
            fileInternalId = cloudFile.internalId,
            fileName = cloudFile.originalFilename,
            mimeType = cloudFile.mimeType,
            totalBytes = cloudFile.fileSize,
            transferredBytes = cloudFile.fileSize,
            speedBytesPerSec = 0L,
            status = TransferStatus.COMPLETED.name,
            errorMessage = null,
            createdAt = pending.createdAt,
            updatedAt = System.currentTimeMillis()
        )

        if (tracked != null) {
            val isModification = tracked.status == BackupFileStatus.MODIFIED.name
            backupTrackedFileDao.upsert(
                tracked.copy(
                    cloudFileInternalId = cloudFile.internalId,
                    telegramMessageId = msg.messageId,
                    telegramFileId = msg.fileId ?: pending.telegramFileId,
                    pendingUploadId = null,
                    status = BackupFileStatus.BACKED_UP.name,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
            val allTrackedInFolder = backupTrackedFileDao.getByTreeUri(tracked.treeUri)
            val backedUpFiles = allTrackedInFolder.filter { it.status == BackupFileStatus.BACKED_UP.name }
            backupFolderDao.getByTreeUri(tracked.treeUri)?.let { folderCfg ->
                backupFolderDao.upsert(
                    folderCfg.copy(
                        totalFilesDetected = allTrackedInFolder.count { it.status != BackupFileStatus.LOCAL_DELETED.name },
                        backedUpFilesCount = backedUpFiles.size,
                        totalBackedUpBytes = backedUpFiles.sumOf { it.fileSize }
                    )
                )
            }
            backupHistoryDao.insert(
                BackupHistoryEntity(
                    historyId = UUID.randomUUID().toString(),
                    eventType = if (isModification) BackupEventType.MODIFIED.name else BackupEventType.UPLOADED.name,
                    fileName = pending.originalFilename,
                    relativePath = tracked.relativePath,
                    fileSize = pending.fileSize,
                    status = "SUCCESS",
                    detail = "Verified ${HashUtils.formatBytes(pending.fileSize)} • SHA-256 ${pending.sha256Hash.take(12)}...",
                    telegramMessageId = msg.messageId
                )
            )
            settingsRepository.setLastBackupTimestamp(System.currentTimeMillis())
        }
    }

    private fun cleanupPendingTempArtifacts(pending: PendingUploadEntity) {
        if (pending.stagedFilePath.isNotBlank()) {
            val f = File(pending.stagedFilePath)
            // Only delete files inside our app cache/staging dirs — never touch original user files!
            if (f.absolutePath.startsWith(uploadTempDir.absolutePath) ||
                f.absolutePath.startsWith(legacyStagingDir.absolutePath)
            ) {
                f.delete()
            }
        }
    }

    fun cleanupOrphanedUploadTempFiles() {
        val cutoff = System.currentTimeMillis() - (2 * 60 * 60 * 1000L)
        uploadTempDir.listFiles()?.forEach { file ->
            if (file.lastModified() < cutoff) file.delete()
        }
        if (legacyStagingDir.exists()) {
            legacyStagingDir.listFiles()?.forEach { file ->
                if (file.lastModified() < cutoff) file.delete()
            }
        }
    }

    /**
     * Downloads files from Telegram storage channel, verifies SHA-256 checksums,
     * and writes them to a SAF destination directory preserving their exact original
     * folder hierarchy (`Documents/University/Notes.pdf`) and filenames.
     */
    suspend fun restoreFilesToTree(
        files: List<CloudFileEntity>,
        destinationTreeUri: Uri,
        onProgress: (completed: Int, total: Int, currentName: String) -> Unit = { _, _, _ -> }
    ): Result<RestoreSummary> = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, destinationTreeUri)
            ?: return@withContext Result.failure(IllegalArgumentException("Cannot access selected destination folder"))

        val foldersMap = virtualFolderDao.getAllFolders().associateBy { it.folderId }
        var restored = 0
        var verified = 0
        var failed = 0

        files.forEachIndexed { index, entity ->
            onProgress(index, files.size, entity.originalFilename)
            val downloaded = downloadFile(entity.internalId, pinOffline = false).getOrNull()
            if (downloaded == null || !downloaded.exists()) {
                failed++
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.FAILED.name,
                        fileName = entity.originalFilename,
                        relativePath = entity.relativePath ?: entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = "FAILED",
                        detail = "Restore download from Telegram failed"
                    )
                )
                return@forEachIndexed
            }

            // Verify SHA-256 checksum when present
            var checksumOk = true
            if (entity.sha256Hash.isNotBlank()) {
                val downloadedSha = HashUtils.sha256(downloaded)
                checksumOk = downloadedSha.equals(entity.sha256Hash, ignoreCase = true)
            }
            if (!checksumOk) {
                failed++
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.FAILED.name,
                        fileName = entity.originalFilename,
                        relativePath = entity.relativePath ?: entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = "FAILED",
                        detail = "SHA-256 verification failed during restore"
                    )
                )
                return@forEachIndexed
            }
            verified++

            val directorySegments = resolveDirectorySegments(entity, foldersMap)
            var targetDir = rootDoc
            for (segment in directorySegments) {
                val existing = targetDir.findFile(segment)
                targetDir = if (existing != null && existing.isDirectory) {
                    existing
                } else {
                    targetDir.createDirectory(segment) ?: targetDir
                }
            }

            val existingTarget = targetDir.findFile(entity.originalFilename)
            existingTarget?.delete()
            val outDoc = targetDir.createFile(entity.mimeType, entity.originalFilename)
            if (outDoc == null) {
                failed++
                return@forEachIndexed
            }

            val writeOk = runCatching {
                context.contentResolver.openOutputStream(outDoc.uri)?.use { out ->
                    downloaded.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        var read = input.read(buffer)
                        while (read >= 0) {
                            if (read > 0) out.write(buffer, 0, read)
                            read = input.read(buffer)
                        }
                        out.flush()
                    }
                } ?: throw IllegalStateException("Cannot write destination file")
            }.isSuccess

            if (writeOk) {
                restored++
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.RESTORED.name,
                        fileName = entity.originalFilename,
                        relativePath = entity.relativePath ?: entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = "SUCCESS",
                        detail = "Restored & SHA-256 verified",
                        telegramMessageId = entity.telegramMessageId
                    )
                )
            } else {
                failed++
            }
        }

        evictCacheIfExceedsLimit()
        onProgress(files.size, files.size, "")
        Result.success(RestoreSummary(restoredCount = restored, verifiedCount = verified, failedCount = failed))
    }

    private fun resolveDirectorySegments(
        entity: CloudFileEntity,
        foldersMap: Map<String, VirtualFolderEntity>
    ): List<String> {
        val rel = entity.relativePath
        if (!rel.isNullOrBlank()) {
            val parts = rel.split('/').filter { it.isNotBlank() }
            if (parts.size > 1) {
                return parts.dropLast(1)
            }
        }
        val chain = mutableListOf<String>()
        var cursorId = entity.folderId
        val visited = mutableSetOf<String>()
        while (cursorId != null && visited.add(cursorId)) {
            val folder = foldersMap[cursorId] ?: break
            chain.add(0, folder.name)
            cursorId = folder.parentFolderId
        }
        return chain
    }

    suspend fun cancelActiveDownload(internalId: String) {
        val fileId = activeDownloadFileIds.remove(internalId)
        if (fileId != null) {
            downloadFileIdToInternalId.remove(fileId)
            transferCoordinator.cancelFullDownloadIfNoStream(
                tdLibGateway = tdLibGateway,
                fileId = fileId,
                deleteIncompleteFile = false
            )
            val current = _activeDownloadProgress.value.toMutableMap()
            current.remove(fileId)
            _activeDownloadProgress.value = current
        }
        val dlTransferId = "dl_$internalId"
        speedTracker.remove(dlTransferId)
        downloadDbThrottleMs.remove(dlTransferId)
        trackedDownloadIds.remove(internalId)
        clearDownloadIntent(internalId)
        transferRecordDao.findById(dlTransferId)?.let { rec ->
            if (rec.status == TransferStatus.ACTIVE.name ||
                rec.status == TransferStatus.PENDING.name ||
                rec.status == TransferStatus.INITIALIZING.name ||
                rec.status == TransferStatus.RETRYING.name
            ) {
                transferRecordDao.upsert(
                    rec.copy(
                        speedBytesPerSec = 0L,
                        status = TransferStatus.CANCELLED.name,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        activeDownloadJobs.remove(internalId)?.cancel()
        inFlightDownloads.remove(internalId)?.complete(
            Result.failure(CancellationException("Download cancelled"))
        )
    }

    private fun cancelViewerOnlyDownload(internalId: String, cause: CancellationException) {
        if (trackedDownloadIds.contains(internalId)) return
        val fileId = activeDownloadFileIds.remove(internalId)
        if (fileId != null) {
            downloadFileIdToInternalId.remove(fileId)
            scope.launch {
                transferCoordinator.cancelFullDownloadIfNoStream(
                    tdLibGateway = tdLibGateway,
                    fileId = fileId,
                    deleteIncompleteFile = false
                )
            }
            val current = _activeDownloadProgress.value.toMutableMap()
            if (current.remove(fileId) != null) {
                _activeDownloadProgress.value = current
            }
        }
        activeDownloadJobs.remove(internalId)?.cancel(cause)
        inFlightDownloads.remove(internalId)?.cancel(cause)
    }

    private fun saveDownloadIntent(internalId: String, mode: String) {
        galleryExportPrefs.edit().putString("mode_$internalId", mode).apply()
    }

    private fun getDownloadIntent(internalId: String): String? =
        galleryExportPrefs.getString("mode_$internalId", null)

    private fun clearDownloadIntent(internalId: String) {
        galleryExportPrefs.edit().remove("mode_$internalId").apply()
    }

    /**
     * Immediately registers one or more downloads in the central Transfer Manager (`transfer_records`)
     * before any network initialization begins, preventing duplicate entries on repeated taps
     * and scheduling durable background execution via [TransferDownloadWorker].
     */
    suspend fun enqueueDownloads(
        internalIds: List<String>,
        exportToGallery: Boolean = false,
        pinOffline: Boolean = !exportToGallery
    ): EnqueueDownloadResult = withContext(Dispatchers.IO) {
        val uniqueIds = internalIds.asSequence().filter { it.isNotBlank() }.distinct().toList()
        if (uniqueIds.isEmpty()) return@withContext EnqueueDownloadResult(0, 0, 0)

        var queuedCount = 0
        var alreadyActiveCount = 0
        var skippedCount = 0
        val now = System.currentTimeMillis()
        val intentMode = when {
            exportToGallery && pinOffline -> INTENT_BOTH
            exportToGallery -> INTENT_GALLERY
            else -> INTENT_OFFLINE
        }

        for ((index, internalId) in uniqueIds.withIndex()) {
            if (tombstoneStore.isCloudDeleted(internalId)) {
                skippedCount++
                continue
            }
            val entity = cloudFileDao.getFileById(internalId)
            if (entity == null || !entity.isCloudBackedUp) {
                skippedCount++
                continue
            }

            val dlTransferId = "dl_$internalId"
            val idempKey = TransferMetadataHelper.downloadIdempotencyKey(internalId)
            val existingRec = transferRecordDao.findById(dlTransferId)
                ?: transferRecordDao.findByIdempotencyKey(idempKey)
            val alreadyRunning = inFlightDownloads.containsKey(internalId) ||
                existingRec?.status == TransferStatus.PENDING.name ||
                existingRec?.status == TransferStatus.INITIALIZING.name ||
                existingRec?.status == TransferStatus.ACTIVE.name ||
                existingRec?.status == TransferStatus.RETRYING.name ||
                existingRec?.status == TransferStatus.WAITING_FOR_NETWORK.name

            if (alreadyRunning) {
                alreadyActiveCount++
                if (exportToGallery && getDownloadIntent(internalId) != INTENT_BOTH) {
                    saveDownloadIntent(internalId, INTENT_BOTH)
                }
                continue
            }

            val category = TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename)
            val destination = TransferMetadataHelper.resolveDownloadDestination(
                mimeType = entity.mimeType,
                fileName = entity.originalFilename,
                pinOffline = pinOffline,
                exportToGallery = exportToGallery
            )
            saveDownloadIntent(internalId, intentMode)
            trackedDownloadIds.add(internalId)
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = dlTransferId,
                    fileInternalId = entity.internalId,
                    fileName = entity.originalFilename,
                    mimeType = entity.mimeType,
                    direction = TransferDirection.DOWNLOAD.name,
                    totalBytes = entity.fileSize.coerceAtLeast(0L),
                    transferredBytes = 0L,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.PENDING.name,
                    errorMessage = null,
                    createdAt = existingRec?.createdAt ?: (now + index),
                    updatedAt = now + index,
                    source = TransferMetadataHelper.SOURCE_CLOUD,
                    destination = destination,
                    category = category.name,
                    isKeepOffline = pinOffline,
                    retryCount = existingRec?.retryCount ?: 0,
                    localOutputPath = null,
                    idempotencyKey = idempKey
                )
            )
            queuedCount++
        }

        if (queuedCount > 0) {
            TransferDownloadWorker.enqueue(context)
            scope.launch(Dispatchers.IO) {
                processPendingDownloads()
            }
        }
        EnqueueDownloadResult(
            queuedCount = queuedCount,
            alreadyActiveCount = alreadyActiveCount,
            skippedCount = skippedCount
        )
    }

    data class FolderDownloadRequestResult(
        val queuedCount: Int,
        val alreadyOnDeviceCount: Int,
        val skippedNotInFolderCount: Int,
        val skippedStorageFullCount: Int,
        val alreadyActiveCount: Int = 0
    )

    /**
     * Strictly intersects [selectedIds] with members of [folderId], skips intact local copies,
     * checks device free storage via [StatFs], and queues only cloud-only items into the existing
     * Scoped Storage download manager (preserving filename, extension, MIME, and timestamp).
     */
    suspend fun enqueueFolderScopedDownloads(
        folderId: String?,
        selectedIds: List<String>,
        availableBytesOverride: Long? = null
    ): FolderDownloadRequestResult = withContext(Dispatchers.IO) {
        val uniqueIds = selectedIds.asSequence().filter { it.isNotBlank() }.distinct().toList()
        if (uniqueIds.isEmpty()) {
            return@withContext FolderDownloadRequestResult(0, 0, 0, 0)
        }

        val fetchedById = HashMap<String, CloudFileEntity>(uniqueIds.size)
        for (chunk in uniqueIds.chunked(400)) {
            for (entity in cloudFileDao.getFilesByIds(chunk)) {
                fetchedById[entity.internalId] = entity
            }
        }

        val folderMembers = uniqueIds.mapNotNull { id ->
            val entity = fetchedById[id] ?: return@mapNotNull null
            if (entity.isDeleted || entity.isVaultLocked) return@mapNotNull null
            if (entity.folderId != folderId) return@mapNotNull null
            entity
        }
        val skippedNotInFolder = uniqueIds.size - folderMembers.size

        var alreadyOnDevice = 0
        val cloudOnlyTargets = ArrayList<CloudFileEntity>()
        for (entity in folderMembers) {
            val localFile = entity.localCachedPath?.takeIf { it.isNotBlank() }?.let(::File)
            val intactLocal = localFile != null && MediaIdentityUtils.validateCachedMediaFile(
                file = localFile,
                expectedSize = entity.fileSize,
                expectedSha256 = entity.sha256Hash,
                verifySha256 = false
            )
            if (intactLocal || !entity.isCloudBackedUp) {
                alreadyOnDevice++
            } else {
                cloudOnlyTargets.add(entity)
            }
        }

        if (cloudOnlyTargets.isEmpty()) {
            return@withContext FolderDownloadRequestResult(
                queuedCount = 0,
                alreadyOnDeviceCount = alreadyOnDevice,
                skippedNotInFolderCount = skippedNotInFolder,
                skippedStorageFullCount = 0
            )
        }

        val safetyReserveBytes = 50L * 1024L * 1024L
        var remainingFreeBytes = availableBytesOverride ?: runCatching {
            StatFs(context.filesDir.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)

        val fitsIds = ArrayList<String>(cloudOnlyTargets.size)
        var skippedStorageFull = 0
        for (entity in cloudOnlyTargets) {
            val needed = entity.fileSize.coerceAtLeast(0L)
            if (remainingFreeBytes == Long.MAX_VALUE || (needed > 0L && remainingFreeBytes - needed >= safetyReserveBytes) || needed == 0L) {
                fitsIds.add(entity.internalId)
                if (remainingFreeBytes != Long.MAX_VALUE) {
                    remainingFreeBytes = (remainingFreeBytes - needed).coerceAtLeast(0L)
                }
            } else {
                skippedStorageFull++
            }
        }

        if (fitsIds.isEmpty()) {
            return@withContext FolderDownloadRequestResult(
                queuedCount = 0,
                alreadyOnDeviceCount = alreadyOnDevice,
                skippedNotInFolderCount = skippedNotInFolder,
                skippedStorageFullCount = skippedStorageFull
            )
        }

        val enqueueRes = enqueueDownloads(
            internalIds = fitsIds,
            exportToGallery = true,
            pinOffline = false
        )
        FolderDownloadRequestResult(
            queuedCount = enqueueRes.queuedCount,
            alreadyOnDeviceCount = alreadyOnDevice,
            skippedNotInFolderCount = skippedNotInFolder,
            skippedStorageFullCount = skippedStorageFull,
            alreadyActiveCount = enqueueRes.alreadyActiveCount
        )
    }

    suspend fun hasActionableDownloads(): Boolean = withContext(Dispatchers.IO) {
        transferRecordDao.getAllTransfers().any { rec ->
            rec.direction == TransferDirection.DOWNLOAD.name &&
                (rec.status == TransferStatus.PENDING.name ||
                    rec.status == TransferStatus.INITIALIZING.name ||
                    rec.status == TransferStatus.ACTIVE.name ||
                    rec.status == TransferStatus.WAITING_FOR_NETWORK.name ||
                    rec.status == TransferStatus.RETRYING.name)
        }
    }

    suspend fun reconcileInterruptedDownloadsOnStartup() = withContext(Dispatchers.IO) {
        val records = transferRecordDao.getAllTransfers()
        val now = System.currentTimeMillis()
        var needsWorker = false
        val pendingById = pendingUploadDao.getActionableUploads().associateBy { it.uploadId }

        // Clean up any stale SYNCED pending uploads that finished before process exit.
        for (pending in pendingById.values) {
            if (pending.status == SyncStatus.SYNCED.name) {
                val existingCloud = pending.sha256Hash.takeIf { it.isNotBlank() }?.let {
                    cloudFileDao.findBackedUpBySha256AnyChannel(it)
                }
                if (existingCloud != null) {
                    pendingUploadDao.deleteById(pending.uploadId)
                    clearActiveUploadProgress(pending.uploadId, pending.telegramFileId)
                    upsertUploadTransferPreservingMeta(
                        transferId = "up_${pending.uploadId}",
                        fileInternalId = existingCloud.internalId,
                        fileName = pending.originalFilename,
                        mimeType = pending.mimeType,
                        totalBytes = pending.fileSize,
                        transferredBytes = pending.fileSize,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.COMPLETED.name,
                        errorMessage = null,
                        createdAt = pending.createdAt,
                        updatedAt = now
                    )
                }
            }
        }

        for (rec in records) {
            if (rec.direction == TransferDirection.UPLOAD.name) {
                if (rec.status == TransferStatus.ACTIVE.name || rec.status == TransferStatus.INITIALIZING.name) {
                    val uploadId = rec.transferId.removePrefix("up_")
                    val stillPending = pendingUploadDao.findById(uploadId)
                    val cloudMatch = rec.fileInternalId?.let { cloudFileDao.getFileById(it) }
                        ?.takeIf { it.syncStatus == SyncStatus.SYNCED.name && it.telegramMessageId > 0L }
                    when {
                        cloudMatch != null || stillPending?.status == SyncStatus.SYNCED.name -> {
                            transferRecordDao.upsert(
                                rec.copy(
                                    status = TransferStatus.COMPLETED.name,
                                    transferredBytes = maxOf(rec.transferredBytes, rec.totalBytes),
                                    speedBytesPerSec = 0L,
                                    errorMessage = null,
                                    updatedAt = now
                                )
                            )
                        }
                        stillPending == null -> {
                            transferRecordDao.upsert(
                                rec.copy(
                                    status = TransferStatus.FAILED.name,
                                    speedBytesPerSec = 0L,
                                    errorMessage = rec.errorMessage ?: "Upload interrupted — tap Retry",
                                    updatedAt = now
                                )
                            )
                        }
                        else -> {
                            transferRecordDao.upsert(
                                rec.copy(
                                    status = TransferStatus.PENDING.name,
                                    speedBytesPerSec = 0L,
                                    updatedAt = now
                                )
                            )
                        }
                    }
                }
                continue
            }

            if (rec.direction != TransferDirection.DOWNLOAD.name) continue
            val internalId = rec.fileInternalId ?: rec.transferId.removePrefix("dl_")
            if (rec.status == TransferStatus.COMPLETED.name || rec.status == TransferStatus.CANCELLED.name) {
                continue
            }
            if (rec.status == TransferStatus.ACTIVE.name ||
                rec.status == TransferStatus.INITIALIZING.name ||
                rec.status == TransferStatus.RETRYING.name
            ) {
                if (!inFlightDownloads.containsKey(internalId)) {
                    val entity = cloudFileDao.getFileById(internalId)
                    val cachedFile = entity?.localCachedPath?.takeIf { it.isNotBlank() }?.let { File(it) }
                    val isAlreadyVerified = entity != null && cachedFile != null &&
                        MediaIdentityUtils.doesCachePathMatchEntityVersion(cachedFile.absolutePath, entity) &&
                        MediaIdentityUtils.validateCachedMediaFile(
                            file = cachedFile,
                            expectedSize = entity.fileSize,
                            expectedSha256 = entity.sha256Hash,
                            verifySha256 = !entity.isClientEncrypted && entity.sha256Hash.isNotBlank() && entity.fileSize <= 32L * 1024L * 1024L
                        )
                    if (isAlreadyVerified && cachedFile != null) {
                        val size = cachedFile.length().coerceAtLeast(rec.totalBytes)
                        transferRecordDao.upsert(
                            rec.copy(
                                transferredBytes = size,
                                totalBytes = size,
                                speedBytesPerSec = 0L,
                                status = TransferStatus.COMPLETED.name,
                                errorMessage = null,
                                localOutputPath = cachedFile.absolutePath,
                                updatedAt = now
                            )
                        )
                    } else {
                        transferRecordDao.upsert(
                            rec.copy(
                                status = TransferStatus.PENDING.name,
                                speedBytesPerSec = 0L,
                                updatedAt = now
                            )
                        )
                        needsWorker = true
                    }
                }
            } else if (rec.status == TransferStatus.PENDING.name ||
                rec.status == TransferStatus.WAITING_FOR_NETWORK.name
            ) {
                needsWorker = true
            }
        }
        if (needsWorker) {
            TransferDownloadWorker.enqueue(context)
        }
    }

    suspend fun processPendingDownloads() = downloadProcessingMutex.withLock {
        withContext(Dispatchers.IO) {
            val semaphore = Semaphore(MAX_CONCURRENT_ACTIVE_DOWNLOADS)
            val attemptedThisCall = HashSet<String>()
            while (true) {
                if (!ensureNetworkAvailableForTransfer(wifiOnly = false)) {
                    val waiting = transferRecordDao.getAllTransfers().filter { rec ->
                        rec.direction == TransferDirection.DOWNLOAD.name &&
                            (rec.status == TransferStatus.PENDING.name || rec.status == TransferStatus.RETRYING.name)
                    }
                    val now = System.currentTimeMillis()
                    for (rec in waiting) {
                        transferRecordDao.upsert(
                            rec.copy(
                                status = TransferStatus.WAITING_FOR_NETWORK.name,
                                errorMessage = "Waiting for network",
                                speedBytesPerSec = 0L,
                                updatedAt = now
                            )
                        )
                    }
                    break
                }
                val pending = transferRecordDao.getAllTransfers()
                    .filter { rec ->
                        rec.transferId !in attemptedThisCall &&
                            rec.direction == TransferDirection.DOWNLOAD.name &&
                            (rec.status == TransferStatus.PENDING.name ||
                                rec.status == TransferStatus.WAITING_FOR_NETWORK.name ||
                                rec.status == TransferStatus.RETRYING.name)
                    }
                    .sortedBy { it.createdAt }
                if (pending.isEmpty()) break

                coroutineScope {
                    pending.map { rec ->
                        attemptedThisCall.add(rec.transferId)
                        async {
                            semaphore.withPermit {
                                val internalId = rec.fileInternalId ?: rec.transferId.removePrefix("dl_")
                                val latest = transferRecordDao.findById(rec.transferId)
                                if (latest?.status == TransferStatus.PAUSED.name ||
                                    latest?.status == TransferStatus.CANCELLED.name ||
                                    latest?.status == TransferStatus.COMPLETED.name
                                ) {
                                    return@withPermit
                                }
                                val intent = getDownloadIntent(internalId)
                                val pinOffline = intent == INTENT_OFFLINE || intent == INTENT_BOTH
                                val exportGallery = intent == INTENT_GALLERY || intent == INTENT_BOTH
                                downloadFile(
                                    internalId = internalId,
                                    pinOffline = pinOffline,
                                    priority = 24,
                                    trackInTransfers = true,
                                    exportToGallery = exportGallery
                                )
                            }
                        }
                    }.awaitAll()
                }
            }
        }
    }

    private suspend fun recordDownloadFailure(
        dlTransferId: String,
        entity: CloudFileEntity?,
        fallbackInternalId: String,
        error: Throwable,
        createdAtHint: Long
    ) {
        speedTracker.remove(dlTransferId)
        downloadDbThrottleMs.remove(dlTransferId)
        trackedDownloadIds.remove(entity?.internalId ?: fallbackInternalId)
        val existingRec = transferRecordDao.findById(dlTransferId)
        val pausedByUser = existingRec?.status == TransferStatus.PAUSED.name
        val cancelledByUser = !pausedByUser && (
            error is CancellationException ||
                existingRec?.status == TransferStatus.CANCELLED.name
            )
        val isNetworkErr = !pausedByUser && !cancelledByUser && TransferMetadataHelper.isNetworkFailure(error)
        val preservedBytes = existingRec?.transferredBytes ?: 0L
        val nextStatus = when {
            pausedByUser -> TransferStatus.PAUSED.name
            cancelledByUser -> TransferStatus.CANCELLED.name
            isNetworkErr -> TransferStatus.WAITING_FOR_NETWORK.name
            else -> TransferStatus.FAILED.name
        }
        val fileName = entity?.originalFilename ?: existingRec?.fileName ?: "Download"
        val mimeType = entity?.mimeType ?: existingRec?.mimeType ?: "application/octet-stream"
        val nextRetryCount = if (pausedByUser || cancelledByUser) {
            existingRec?.retryCount ?: 0
        } else {
            (existingRec?.retryCount ?: 0) + 1
        }
        transferRecordDao.upsert(
            TransferRecordEntity(
                transferId = dlTransferId,
                fileInternalId = entity?.internalId ?: existingRec?.fileInternalId ?: fallbackInternalId,
                fileName = fileName,
                mimeType = mimeType,
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = entity?.fileSize ?: existingRec?.totalBytes ?: 0L,
                transferredBytes = if (pausedByUser || cancelledByUser || isNetworkErr) preservedBytes else 0L,
                speedBytesPerSec = 0L,
                status = nextStatus,
                errorMessage = when {
                    pausedByUser || cancelledByUser -> null
                    isNetworkErr -> error.message ?: "Waiting for network connection"
                    else -> error.message ?: "Download failed"
                },
                createdAt = existingRec?.createdAt ?: createdAtHint,
                updatedAt = System.currentTimeMillis(),
                source = existingRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_CLOUD } ?: TransferMetadataHelper.SOURCE_CLOUD,
                destination = existingRec?.destination.orEmpty(),
                category = existingRec?.category?.ifBlank { TransferMetadataHelper.resolveCategory(mimeType, fileName).name }
                    ?: TransferMetadataHelper.resolveCategory(mimeType, fileName).name,
                isKeepOffline = existingRec?.isKeepOffline ?: false,
                retryCount = nextRetryCount,
                localOutputPath = existingRec?.localOutputPath,
                idempotencyKey = existingRec?.idempotencyKey
                    ?: TransferMetadataHelper.downloadIdempotencyKey(entity?.internalId ?: fallbackInternalId)
            )
        )
    }

    suspend fun downloadFile(
        internalId: String,
        pinOffline: Boolean = false,
        priority: Int = 24,
        trackInTransfers: Boolean = pinOffline,
        exportToGallery: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        val shouldTrack = trackInTransfers || pinOffline || exportToGallery
        val entity = cloudFileDao.getFileById(internalId)
        if (entity == null) {
            if (shouldTrack) {
                recordDownloadFailure(
                    dlTransferId = "dl_$internalId",
                    entity = null,
                    fallbackInternalId = internalId,
                    error = IllegalArgumentException("File not found"),
                    createdAtHint = System.currentTimeMillis()
                )
            }
            return@withContext Result.failure(IllegalArgumentException("File not found"))
        }
        if (!entity.isCloudBackedUp) {
            val localOnlyErr = IllegalStateException("File is local-only and not yet backed up to Telegram")
            if (shouldTrack) {
                recordDownloadFailure(
                    dlTransferId = "dl_$internalId",
                    entity = entity,
                    fallbackInternalId = internalId,
                    error = localOnlyErr,
                    createdAtHint = System.currentTimeMillis()
                )
            }
            return@withContext Result.failure(localOnlyErr)
        }

        val dlTransferId = "dl_$internalId"
        val now = System.currentTimeMillis()
        val category = TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename)
        val destination = TransferMetadataHelper.resolveDownloadDestination(
            mimeType = entity.mimeType,
            fileName = entity.originalFilename,
            pinOffline = pinOffline,
            exportToGallery = exportToGallery
        )
        val idempKey = TransferMetadataHelper.downloadIdempotencyKey(entity.internalId)
        if (shouldTrack) {
            trackedDownloadIds.add(internalId)
            val existingRec = transferRecordDao.findById(dlTransferId)
            if (existingRec == null ||
                existingRec.status == TransferStatus.PENDING.name ||
                existingRec.status == TransferStatus.FAILED.name ||
                existingRec.status == TransferStatus.CANCELLED.name ||
                existingRec.status == TransferStatus.COMPLETED.name ||
                existingRec.status == TransferStatus.PAUSED.name ||
                existingRec.status == TransferStatus.WAITING_FOR_NETWORK.name ||
                existingRec.status == TransferStatus.RETRYING.name
            ) {
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = dlTransferId,
                        fileInternalId = entity.internalId,
                        fileName = entity.originalFilename,
                        mimeType = entity.mimeType,
                        direction = TransferDirection.DOWNLOAD.name,
                        totalBytes = entity.fileSize.coerceAtLeast(0L),
                        transferredBytes = existingRec?.takeIf {
                            it.status == TransferStatus.PAUSED.name || it.status == TransferStatus.WAITING_FOR_NETWORK.name
                        }?.transferredBytes ?: 0L,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.INITIALIZING.name,
                        errorMessage = null,
                        createdAt = existingRec?.createdAt ?: now,
                        updatedAt = now,
                        source = TransferMetadataHelper.SOURCE_CLOUD,
                        destination = destination,
                        category = category.name,
                        isKeepOffline = pinOffline,
                        retryCount = existingRec?.retryCount ?: 0,
                        idempotencyKey = idempKey
                    )
                )
            }
        }

        val existingPath = entity.localCachedPath
        if (!existingPath.isNullOrBlank()) {
            val cached = File(existingPath)
            val isValidCached = MediaIdentityUtils.doesCachePathMatchEntityVersion(existingPath, entity) &&
                MediaIdentityUtils.validateCachedMediaFile(
                    file = cached,
                    expectedSize = entity.fileSize,
                    expectedSha256 = entity.sha256Hash,
                    verifySha256 = !entity.isClientEncrypted && entity.sha256Hash.isNotBlank() && entity.fileSize <= 32L * 1024L * 1024L
                )
            if (isValidCached) {
                var finalFile = cached
                if (exportToGallery) {
                    val exportTarget = if (entity.isClientEncrypted) {
                        decryptIntoEphemeralTemp(entity, cached).getOrElse { err ->
                            if (shouldTrack) {
                                recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                            }
                            return@withContext Result.failure(err)
                        }
                    } else cached
                    val exportRes = MediaStoreExporter.exportToTeleVaultMediaStore(
                        context = context,
                        sourceFile = exportTarget,
                        displayName = entity.originalFilename,
                        mimeType = entity.mimeType,
                        isVideo = entity.isVideo
                    )
                    if (exportRes.isFailure) {
                        val err = exportRes.exceptionOrNull() ?: IllegalStateException("Unable to save to Gallery")
                        if (shouldTrack) {
                            recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                        }
                        return@withContext Result.failure(err)
                    }
                    clearDownloadIntent(internalId)
                }
                if (pinOffline) {
                    val pinnedFile = ensureFileInOfflineDir(entity, cached)
                    cloudFileDao.updateLocalCachePath(internalId, pinnedFile.absolutePath, entity.telegramFileId, pinnedFile.length())
                    if (!entity.isOfflinePinned) {
                        cloudFileDao.setOfflinePinned(internalId, true)
                    }
                    finalFile = pinnedFile
                    exportOfflineDownloadPubliclyIfApplicable(entity, pinnedFile)
                }
                if (shouldTrack) {
                    val size = finalFile.length().coerceAtLeast(entity.fileSize)
                    val rec = transferRecordDao.findById(dlTransferId)
                    transferRecordDao.upsert(
                        TransferRecordEntity(
                            transferId = dlTransferId,
                            fileInternalId = entity.internalId,
                            fileName = entity.originalFilename,
                            mimeType = entity.mimeType,
                            direction = TransferDirection.DOWNLOAD.name,
                            totalBytes = size,
                            transferredBytes = size,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.COMPLETED.name,
                            errorMessage = null,
                            createdAt = rec?.createdAt ?: now,
                            updatedAt = System.currentTimeMillis(),
                            source = TransferMetadataHelper.SOURCE_CLOUD,
                            destination = destination,
                            category = category.name,
                            isKeepOffline = pinOffline,
                            retryCount = rec?.retryCount ?: 0,
                            localOutputPath = finalFile.absolutePath,
                            idempotencyKey = idempKey
                        )
                    )
                    trackedDownloadIds.remove(internalId)
                    speedTracker.remove(dlTransferId)
                    downloadDbThrottleMs.remove(dlTransferId)
                }
                return@withContext Result.success(finalFile)
            } else {
                runCatching { cached.delete() }
                cloudFileDao.updateLocalCachePath(internalId, null, null)
            }
        }

        val newDeferred = CompletableDeferred<Result<File>>()
        val existingDeferred = inFlightDownloads.putIfAbsent(internalId, newDeferred)
        if (existingDeferred != null) {
            val awaited: Result<File> = try {
                existingDeferred.await()
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Result.failure(t)
            }
            if (awaited.isSuccess && pinOffline) {
                val resFile = awaited.getOrNull()
                if (resFile != null) {
                    val pinned = ensureFileInOfflineDir(entity, resFile)
                    cloudFileDao.updateLocalCachePath(internalId, pinned.absolutePath, entity.telegramFileId, pinned.length())
                }
                cloudFileDao.setOfflinePinned(internalId, true)
            }
            return@withContext awaited
        }

        val workerJob = scope.launch(Dispatchers.IO) {
            val outcome = try {
                executeDownloadInternal(internalId, pinOffline, priority, shouldTrack, exportToGallery)
            } catch (ce: CancellationException) {
                if (shouldTrack) {
                    recordDownloadFailure(dlTransferId, entity, internalId, ce, now)
                }
                Result.failure(ce)
            } catch (t: Throwable) {
                if (shouldTrack) {
                    recordDownloadFailure(dlTransferId, entity, internalId, t, now)
                }
                Result.failure(t)
            }
            newDeferred.complete(outcome)
            inFlightDownloads.remove(internalId, newDeferred)
            activeDownloadJobs.remove(internalId)
            activeDownloadFileIds.remove(internalId)?.let { downloadFileIdToInternalId.remove(it) }
            trackedDownloadIds.remove(internalId)
        }
        activeDownloadJobs[internalId] = workerJob

        try {
            newDeferred.await()
        } catch (ce: CancellationException) {
            throw ce
        }
    }

    private fun ensureFileInOfflineDir(entity: CloudFileEntity, source: File): File {
        if (source.absolutePath.startsWith(offlineDir.absolutePath)) return source
        val target = File(offlineDir, MediaIdentityUtils.buildDiskCacheFilename(entity))
        if (!target.exists() || target.length() != source.length()) {
            val tempPart = File(offlineDir, "${target.name}.${UUID.randomUUID().toString().take(8)}.part")
            source.copyTo(tempPart, overwrite = true)
            if (target.exists()) target.delete()
            if (!tempPart.renameTo(target)) {
                tempPart.copyTo(target, overwrite = true)
                tempPart.delete()
            }
            if (source.absolutePath.startsWith(viewTempDir.absolutePath)) {
                runCatching { source.delete() }
            }
        }
        return target
    }

    private suspend fun exportOfflineDownloadPubliclyIfApplicable(
        entity: CloudFileEntity,
        offlineFile: File
    ) {
        if (entity.isVaultLocked) return
        if (entity.isImage || entity.isVideo) return
        if (!offlineFile.exists() || offlineFile.length() <= 0L) return

        var tempDecrypted: File? = null
        try {
            val exportSource = if (entity.isClientEncrypted) {
                val decrypted = decryptIntoEphemeralTemp(entity, offlineFile).getOrNull() ?: return
                tempDecrypted = decrypted
                decrypted
            } else {
                offlineFile
            }
            PublicMediaStoreExporter.exportDownloadedFileToPublicStorage(
                context = context,
                sourceFile = exportSource,
                displayName = entity.originalFilename,
                mimeType = entity.mimeType
            ).onFailure { err ->
                Log.w(TAG, "Public export skipped/failed for ${entity.originalFilename}: ${err.message}")
            }
        } finally {
            if (tempDecrypted != null) {
                runCatching { tempDecrypted.delete() }
            }
        }
    }

    private suspend fun executeDownloadInternal(
        internalId: String,
        pinOffline: Boolean,
        priority: Int,
        trackInTransfers: Boolean = pinOffline,
        exportToGallery: Boolean = false
    ): Result<File> {
        val dlTransferId = "dl_$internalId"
        val now = System.currentTimeMillis()
        val entity = cloudFileDao.getFileById(internalId)
        if (entity == null) {
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, null, internalId, IllegalArgumentException("File not found"), now)
            }
            return Result.failure(IllegalArgumentException("File not found"))
        }

        val existingPath = entity.localCachedPath
        if (!existingPath.isNullOrBlank()) {
            val cached = File(existingPath)
            val isValidCached = MediaIdentityUtils.doesCachePathMatchEntityVersion(existingPath, entity) &&
                MediaIdentityUtils.validateCachedMediaFile(
                    file = cached,
                    expectedSize = entity.fileSize,
                    expectedSha256 = entity.sha256Hash,
                    verifySha256 = !entity.isClientEncrypted && entity.sha256Hash.isNotBlank() && entity.fileSize <= 32L * 1024L * 1024L
                )
            if (isValidCached) {
                var finalTarget = cached
                if (exportToGallery) {
                    val exportSource = if (entity.isClientEncrypted) {
                        decryptIntoEphemeralTemp(entity, cached).getOrElse { err ->
                            if (trackInTransfers) {
                                recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                            }
                            return Result.failure(err)
                        }
                    } else cached
                    MediaStoreExporter.exportToTeleVaultMediaStore(
                        context = context,
                        sourceFile = exportSource,
                        displayName = entity.originalFilename,
                        mimeType = entity.mimeType,
                        isVideo = entity.isVideo
                    ).onFailure { err ->
                        if (trackInTransfers) {
                            recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                        }
                        return Result.failure(err)
                    }
                    clearDownloadIntent(internalId)
                }
                if (pinOffline) {
                    val pinned = ensureFileInOfflineDir(entity, cached)
                    cloudFileDao.updateLocalCachePath(internalId, pinned.absolutePath, entity.telegramFileId, pinned.length())
                    if (!entity.isOfflinePinned) {
                        cloudFileDao.setOfflinePinned(internalId, true)
                    }
                    finalTarget = pinned
                    exportOfflineDownloadPubliclyIfApplicable(entity, pinned)
                }
                if (trackInTransfers) {
                    val finalBytes = finalTarget.length().coerceAtLeast(entity.fileSize)
                    val existingRec = transferRecordDao.findById(dlTransferId)
                    val resolvedDest = TransferMetadataHelper.resolveDownloadDestination(
                        mimeType = entity.mimeType,
                        fileName = entity.originalFilename,
                        pinOffline = pinOffline,
                        exportToGallery = exportToGallery
                    )
                    transferRecordDao.upsert(
                        TransferRecordEntity(
                            transferId = dlTransferId,
                            fileInternalId = entity.internalId,
                            fileName = entity.originalFilename,
                            mimeType = entity.mimeType,
                            direction = TransferDirection.DOWNLOAD.name,
                            totalBytes = finalBytes,
                            transferredBytes = finalBytes,
                            speedBytesPerSec = 0L,
                            status = TransferStatus.COMPLETED.name,
                            errorMessage = null,
                            createdAt = existingRec?.createdAt ?: now,
                            updatedAt = System.currentTimeMillis(),
                            source = existingRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_CLOUD } ?: TransferMetadataHelper.SOURCE_CLOUD,
                            destination = existingRec?.destination?.ifBlank { resolvedDest } ?: resolvedDest,
                            category = existingRec?.category?.ifBlank {
                                TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename).name
                            } ?: TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename).name,
                            isKeepOffline = pinOffline || (existingRec?.isKeepOffline == true),
                            retryCount = existingRec?.retryCount ?: 0,
                            localOutputPath = finalTarget.absolutePath,
                            idempotencyKey = existingRec?.idempotencyKey
                                ?: TransferMetadataHelper.downloadIdempotencyKey(entity.internalId)
                        )
                    )
                    speedTracker.remove(dlTransferId)
                    downloadDbThrottleMs.remove(dlTransferId)
                }
                return Result.success(finalTarget)
            } else {
                runCatching { cached.delete() }
                cloudFileDao.updateLocalCachePath(internalId, null, null)
            }
        }

        if (!ensureNetworkAvailableForTransfer(wifiOnly = false)) {
            val offlineErr = NetworkOfflineException("Waiting for network connection to resume download")
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, entity, internalId, offlineErr, now)
            }
            return Result.failure(offlineErr)
        }

        val dlCategory = TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename)
        val dlDestination = TransferMetadataHelper.resolveDownloadDestination(
            mimeType = entity.mimeType,
            fileName = entity.originalFilename,
            pinOffline = pinOffline,
            exportToGallery = exportToGallery
        )
        val dlIdempKey = TransferMetadataHelper.downloadIdempotencyKey(entity.internalId)
        val initialRec = if (trackInTransfers) transferRecordDao.findById(dlTransferId) else null
        if (trackInTransfers) {
            trackedDownloadIds.add(entity.internalId)
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = dlTransferId,
                    fileInternalId = entity.internalId,
                    fileName = entity.originalFilename,
                    mimeType = entity.mimeType,
                    direction = TransferDirection.DOWNLOAD.name,
                    totalBytes = entity.fileSize.coerceAtLeast(0L),
                    transferredBytes = initialRec?.transferredBytes ?: 0L,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.INITIALIZING.name,
                    errorMessage = null,
                    createdAt = initialRec?.createdAt ?: now,
                    updatedAt = now,
                    source = initialRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_CLOUD } ?: TransferMetadataHelper.SOURCE_CLOUD,
                    destination = initialRec?.destination?.ifBlank { dlDestination } ?: dlDestination,
                    category = initialRec?.category?.ifBlank { dlCategory.name } ?: dlCategory.name,
                    isKeepOffline = pinOffline || (initialRec?.isKeepOffline == true),
                    retryCount = initialRec?.retryCount ?: 0,
                    idempotencyKey = initialRec?.idempotencyKey ?: dlIdempKey
                )
            )
        }

        var resolvedFileId = entity.telegramFileId ?: entity.telegramRemoteFileId?.let { remoteId ->
            tdLibGateway.resolveRemoteFileId(remoteId).getOrNull()
        }
        if (resolvedFileId == null && entity.telegramMessageId > 0L) {
            val freshMsg = tdLibGateway.getMessageFresh(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
            if (freshMsg != null) {
                cloudFileDao.updateTelegramHandles(
                    internalId = entity.internalId,
                    fileId = freshMsg.fileId,
                    remoteFileId = freshMsg.remoteFileId,
                    thumbFileId = freshMsg.thumbnailFileId,
                    thumbRemoteFileId = freshMsg.thumbnailRemoteFileId,
                    fileSize = freshMsg.fileSize
                )
                resolvedFileId = freshMsg.fileId ?: freshMsg.remoteFileId?.let {
                    tdLibGateway.refreshRemoteFileId(it).getOrNull()
                }
            }
        }

        var activeFileId = resolvedFileId ?: run {
            val missingErr = IllegalStateException("Telegram file reference unavailable")
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, entity, internalId, missingErr, now)
            }
            return Result.failure(missingErr)
        }

        if (trackInTransfers) {
            val latestRec = transferRecordDao.findById(dlTransferId)
            if (latestRec?.status == TransferStatus.PAUSED.name) {
                return Result.failure(CancellationException("Download paused"))
            }
            if (latestRec?.status == TransferStatus.CANCELLED.name) {
                return Result.failure(CancellationException("Download cancelled"))
            }
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = dlTransferId,
                    fileInternalId = entity.internalId,
                    fileName = entity.originalFilename,
                    mimeType = entity.mimeType,
                    direction = TransferDirection.DOWNLOAD.name,
                    totalBytes = entity.fileSize.coerceAtLeast(0L),
                    transferredBytes = latestRec?.transferredBytes ?: 0L,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.ACTIVE.name,
                    errorMessage = null,
                    createdAt = latestRec?.createdAt ?: now,
                    updatedAt = System.currentTimeMillis(),
                    source = latestRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_CLOUD } ?: TransferMetadataHelper.SOURCE_CLOUD,
                    destination = latestRec?.destination?.ifBlank { dlDestination } ?: dlDestination,
                    category = latestRec?.category?.ifBlank { dlCategory.name } ?: dlCategory.name,
                    isKeepOffline = pinOffline || (latestRec?.isKeepOffline == true),
                    retryCount = latestRec?.retryCount ?: 0,
                    idempotencyKey = latestRec?.idempotencyKey ?: dlIdempKey
                )
            )
        }

        val coordinatedOutcome = downloadWithCoordinationAndWatchdog(
            entity = entity,
            initialFileId = activeFileId,
            priority = priority,
            trackInTransfers = trackInTransfers,
            dlTransferId = dlTransferId,
            createdAtHint = now
        )
        activeFileId = coordinatedOutcome.resolvedFileId

        val downloadedPath = coordinatedOutcome.result.getOrElse { err ->
            Log.e(TAG, "downloadFile failed permanently for ${entity.internalId} (${entity.originalFilename}): ${err.message}", err)
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, entity, internalId, err, now)
            } else {
                speedTracker.remove(dlTransferId)
            }
            return Result.failure(err)
        }

        var source = File(downloadedPath)
        val hasExactSha = !entity.isClientEncrypted && entity.sha256Hash.isNotBlank()
        val shouldCheckSha = hasExactSha && entity.fileSize <= 64L * 1024L * 1024L
        var matchesIdentity = !MediaIdentityUtils.isLikelyCorruptTextErrorPayload(source) && if (hasExactSha) {
            MediaIdentityUtils.validateCachedMediaFile(
                file = source,
                expectedSize = entity.fileSize,
                expectedSha256 = entity.sha256Hash,
                verifySha256 = shouldCheckSha
            )
        } else {
            source.exists() && source.length() > 0L && (entity.fileSize <= 0L || source.length() == entity.fileSize)
        }

        if (!matchesIdentity && entity.telegramMessageId > 0L) {
            Log.w(TAG, "Downloaded file ${source.name} failed identity/corruption check; refreshing TDLib reference for ${entity.internalId}")
            runCatching { source.delete() }
            val freshMsg = tdLibGateway.getMessageFresh(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
            val refreshedId = freshMsg?.fileId ?: freshMsg?.remoteFileId?.let {
                tdLibGateway.refreshRemoteFileId(it).getOrNull()
            }
            if (freshMsg != null) {
                cloudFileDao.updateTelegramHandles(
                    internalId = entity.internalId,
                    fileId = freshMsg.fileId ?: refreshedId,
                    remoteFileId = freshMsg.remoteFileId,
                    thumbFileId = freshMsg.thumbnailFileId,
                    thumbRemoteFileId = freshMsg.thumbnailRemoteFileId,
                    fileSize = freshMsg.fileSize
                )
            }
            if (refreshedId != null && refreshedId != activeFileId) {
                downloadFileIdToInternalId.remove(activeFileId)
                activeFileId = refreshedId
                activeDownloadFileIds[entity.internalId] = activeFileId
                downloadFileIdToInternalId[activeFileId] = entity.internalId
                val retryPath = tdLibGateway.downloadFile(activeFileId, priority = priority).getOrNull()
                if (retryPath != null) {
                    source = File(retryPath)
                    matchesIdentity = !MediaIdentityUtils.isLikelyCorruptTextErrorPayload(source) && if (hasExactSha) {
                        MediaIdentityUtils.validateCachedMediaFile(
                            file = source,
                            expectedSize = entity.fileSize,
                            expectedSha256 = entity.sha256Hash,
                            verifySha256 = shouldCheckSha
                        )
                    } else {
                        source.exists() && source.length() > 0L
                    }
                }
            } else if (!hasExactSha && freshMsg != null && refreshedId == activeFileId &&
                source.exists() && source.length() > 0L && !MediaIdentityUtils.isLikelyCorruptTextErrorPayload(source)
            ) {
                matchesIdentity = true
            }
        }

        if (!source.exists() || source.length() <= 0L) {
            runCatching { source.delete() }
            val err = IllegalStateException("Downloaded media file is empty")
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, entity, internalId, err, now)
            }
            return Result.failure(err)
        }
        if (!matchesIdentity) {
            runCatching { source.delete() }
            val err = IllegalStateException("Downloaded file failed integrity verification")
            if (trackInTransfers) {
                recordDownloadFailure(dlTransferId, entity, internalId, err, now)
            }
            return Result.failure(err)
        }

        if (exportToGallery) {
            val exportSource = if (entity.isClientEncrypted) {
                decryptIntoEphemeralTemp(entity, source).getOrElse { err ->
                    if (trackInTransfers) {
                        recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                    }
                    return Result.failure(err)
                }
            } else source
            val exportRes = MediaStoreExporter.exportToTeleVaultMediaStore(
                context = context,
                sourceFile = exportSource,
                displayName = entity.originalFilename,
                mimeType = entity.mimeType,
                isVideo = entity.isVideo
            )
            if (exportRes.isFailure) {
                val err = exportRes.exceptionOrNull() ?: IllegalStateException("Unable to save to Gallery")
                if (trackInTransfers) {
                    recordDownloadFailure(dlTransferId, entity, internalId, err, now)
                }
                return Result.failure(err)
            }
            clearDownloadIntent(internalId)
        }

        val target: File
        val finalSize: Long
        if (pinOffline) {
            val destTarget = File(offlineDir, MediaIdentityUtils.buildDiskCacheFilename(entity))
            if (source.absolutePath != destTarget.absolutePath) {
                val tempPart = File(offlineDir, "${destTarget.name}.${UUID.randomUUID().toString().take(8)}.part")
                source.copyTo(tempPart, overwrite = true)
                if (destTarget.exists()) destTarget.delete()
                if (!tempPart.renameTo(destTarget)) {
                    tempPart.copyTo(destTarget, overwrite = true)
                    tempPart.delete()
                }
            }
            target = destTarget
            finalSize = target.length()
            cloudFileDao.updateLocalCachePath(
                internalId = entity.internalId,
                localPath = target.absolutePath,
                fileId = activeFileId,
                resolvedSize = finalSize
            )
            cloudFileDao.setOfflinePinned(entity.internalId, true)
            exportOfflineDownloadPubliclyIfApplicable(entity, target)
            evictCacheIfExceedsLimit()
        } else {
            target = source
            finalSize = source.length()
            cloudFileDao.updateTelegramHandles(
                internalId = entity.internalId,
                fileId = activeFileId,
                remoteFileId = entity.telegramRemoteFileId,
                thumbFileId = entity.thumbnailFileId,
                thumbRemoteFileId = entity.thumbnailRemoteFileId,
                fileSize = finalSize
            )
        }

        if (trackInTransfers) {
            val existingRec = transferRecordDao.findById(dlTransferId)
            val reportedTotal = finalSize.coerceAtLeast(entity.fileSize)
            val resolvedDest = TransferMetadataHelper.resolveDownloadDestination(
                mimeType = entity.mimeType,
                fileName = entity.originalFilename,
                pinOffline = pinOffline,
                exportToGallery = exportToGallery
            )
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = dlTransferId,
                    fileInternalId = entity.internalId,
                    fileName = entity.originalFilename,
                    mimeType = entity.mimeType,
                    direction = TransferDirection.DOWNLOAD.name,
                    totalBytes = reportedTotal,
                    transferredBytes = reportedTotal,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.COMPLETED.name,
                    errorMessage = null,
                    createdAt = existingRec?.createdAt ?: now,
                    updatedAt = System.currentTimeMillis(),
                    source = TransferMetadataHelper.SOURCE_CLOUD,
                    destination = existingRec?.destination?.ifBlank { resolvedDest } ?: resolvedDest,
                    category = TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename).name,
                    isKeepOffline = pinOffline || (existingRec?.isKeepOffline == true),
                    retryCount = existingRec?.retryCount ?: 0,
                    localOutputPath = target.absolutePath,
                    idempotencyKey = existingRec?.idempotencyKey
                        ?: TransferMetadataHelper.downloadIdempotencyKey(entity.internalId)
                )
            )
            downloadDbThrottleMs.remove(dlTransferId)
        }
        speedTracker.remove(dlTransferId)
        return Result.success(target)
    }

    private data class CoordinatedDownloadOutcome(
        val resolvedFileId: Int,
        val result: Result<String>
    )

    private suspend fun refreshDownloadFileId(entity: CloudFileEntity, currentFileId: Int): Int? {
        val remoteRefreshedId = entity.telegramRemoteFileId?.let {
            tdLibGateway.refreshRemoteFileId(it).getOrNull()
        }
        val messageRefreshed = if (entity.telegramMessageId > 0L) {
            tdLibGateway.getMessageFresh(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
        } else null

        val candidateId = messageRefreshed?.fileId
            ?: remoteRefreshedId?.takeIf { it != currentFileId }
            ?: messageRefreshed?.remoteFileId?.let { tdLibGateway.refreshRemoteFileId(it).getOrNull() }

        if (messageRefreshed != null) {
            cloudFileDao.updateTelegramHandles(
                internalId = entity.internalId,
                fileId = messageRefreshed.fileId ?: candidateId,
                remoteFileId = messageRefreshed.remoteFileId,
                thumbFileId = messageRefreshed.thumbnailFileId,
                thumbRemoteFileId = messageRefreshed.thumbnailRemoteFileId,
                fileSize = messageRefreshed.fileSize
            )
        }
        return candidateId
    }

    /**
     * Drives a full-file TDLib download under [TdLibFileTransferCoordinator] using event-driven
     * `updateFile` progress + `getFileStatus` verification + stall detection (`< 5 KB/s` or 0 progress
     * delta for [stallTimeoutMs] while network is healthy) and exponential backoff retries from
     * TDLib's valid downloaded prefix.
     */
    private suspend fun downloadWithCoordinationAndWatchdog(
        entity: CloudFileEntity,
        initialFileId: Int,
        priority: Int,
        trackInTransfers: Boolean,
        dlTransferId: String,
        createdAtHint: Long
    ): CoordinatedDownloadOutcome {
        var activeFileId = initialFileId
        var refreshedOnce = false
        var stallAttempt = 0

        activeDownloadFileIds[entity.internalId] = activeFileId
        downloadFileIdToInternalId[activeFileId] = entity.internalId
        transferCoordinator.beginFullDownload(activeFileId, priority)

        try {
            while (true) {
                if (!ensureNetworkAvailableForTransfer(wifiOnly = false)) {
                    return CoordinatedDownloadOutcome(
                        resolvedFileId = activeFileId,
                        result = Result.failure(NetworkOfflineException("Waiting for network connection to resume download"))
                    )
                }

                // Re-assert continuous full-file download (offset=prefix, limit=0) so any prior stream
                // range limit does not strand the download partway.
                val preStatus = tdLibGateway.getFileStatus(activeFileId).getOrNull()
                if (preStatus != null &&
                    preStatus.isDownloadingCompleted &&
                    preStatus.localPath.isNotBlank() &&
                    File(preStatus.localPath).let { it.exists() && it.length() > 0L }
                ) {
                    return CoordinatedDownloadOutcome(activeFileId, Result.success(preStatus.localPath))
                }
                val resumeOffset = preStatus?.takeIf { it.downloadOffset == 0L }?.downloadedPrefixSize ?: 0L
                transferCoordinator.ensureFullDownloadContinuous(
                    tdLibGateway = tdLibGateway,
                    fileId = activeFileId,
                    priority = priority,
                    offset = resumeOffset
                )

                val downloadedBytesRef = AtomicLong(resumeOffset)
                val lastHealthyMs = AtomicLong(System.currentTimeMillis())
                val windowStartMs = AtomicLong(System.currentTimeMillis())
                val windowStartBytes = AtomicLong(resumeOffset)
                val abortDeferred = CompletableDeferred<Throwable>()

                val attemptResult: Result<String> = coroutineScope {
                    val dlDeferred = async {
                        tdLibGateway.downloadFile(activeFileId, priority = priority)
                    }

                    val progressWatcher = launch(start = CoroutineStart.UNDISPATCHED) {
                        tdLibGateway.updates.collect { event ->
                            if (event is TdLibUpdateEvent.FileProgress && event.fileId == activeFileId) {
                                val nowMs = System.currentTimeMillis()
                                val prev = downloadedBytesRef.get()
                                val cur = maxOf(prev, event.downloadedSize)
                                downloadedBytesRef.set(cur)
                                if (event.isDownloadingCompleted || cur > prev) {
                                    val wStart = windowStartMs.get()
                                    val wBytes = windowStartBytes.get()
                                    val dt = nowMs - wStart
                                    val dBytes = cur - wBytes
                                    val rateBps = if (dt >= 500L) (dBytes * 1000L) / dt else Long.MAX_VALUE
                                    if (event.isDownloadingCompleted || rateBps >= STALL_MIN_BYTES_PER_SEC) {
                                        lastHealthyMs.set(nowMs)
                                        if (dt >= 1_000L) {
                                            windowStartMs.set(nowMs)
                                            windowStartBytes.set(cur)
                                        }
                                    }
                                }
                                if (event.isDownloadingCompleted &&
                                    event.localPath.isNotBlank() &&
                                    File(event.localPath).let { it.exists() && it.length() > 0L }
                                ) {
                                    lastHealthyMs.set(nowMs)
                                }
                            }
                        }
                    }

                    val checkInterval = stallCheckIntervalMs.coerceIn(40L, 2_000L)
                    val watchdogJob = launch {
                        while (dlDeferred.isActive) {
                            delay(checkInterval)
                            if (trackInTransfers) {
                                val rec = transferRecordDao.findById(dlTransferId)
                                if (rec?.status == TransferStatus.PAUSED.name) {
                                    abortDeferred.complete(CancellationException("Download paused"))
                                    break
                                }
                                if (rec?.status == TransferStatus.CANCELLED.name) {
                                    abortDeferred.complete(CancellationException("Download cancelled"))
                                    break
                                }
                            }
                            if (!networkMonitor.isOnline(wifiOnly = false)) {
                                abortDeferred.complete(
                                    NetworkOfflineException("Waiting for network connection to resume download")
                                )
                                break
                            }

                            val status = tdLibGateway.getFileStatus(activeFileId).getOrNull()
                            val nowMs = System.currentTimeMillis()
                            if (status != null) {
                                val verifiedCur = maxOf(
                                    downloadedBytesRef.get(),
                                    status.downloadedSize,
                                    if (status.downloadOffset == 0L) status.downloadedPrefixSize else 0L
                                )
                                downloadedBytesRef.set(verifiedCur)

                                val expectedTotal = maxOf(entity.fileSize, status.expectedSize, status.size)
                                if (status.isDownloadingCompleted &&
                                    status.localPath.isNotBlank() &&
                                    File(status.localPath).let { it.exists() && it.length() > 0L }
                                ) {
                                    lastHealthyMs.set(nowMs)
                                    // Give synchronous completion a short moment to deliver Result cleanly
                                    delay(250L)
                                    if (dlDeferred.isActive) {
                                        abortDeferred.complete(CompletedViaStatusException(status.localPath))
                                        break
                                    }
                                }

                                // Recover automatically if a stream range request paused full download
                                if (!status.isDownloadingCompleted &&
                                    !status.isDownloadingActive &&
                                    !transferCoordinator.hasActiveStream(activeFileId)
                                ) {
                                    val nextOffset = if (status.downloadOffset == 0L) status.downloadedPrefixSize else 0L
                                    transferCoordinator.ensureFullDownloadContinuous(
                                        tdLibGateway = tdLibGateway,
                                        fileId = activeFileId,
                                        priority = priority,
                                        offset = nextOffset
                                    )
                                }

                                if (trackInTransfers && verifiedCur > 0L && expectedTotal > 0L) {
                                    val curProgress = _activeDownloadProgress.value.toMutableMap()
                                    curProgress[activeFileId] = (verifiedCur.toFloat() / expectedTotal.toFloat()).coerceIn(0f, 1f)
                                    _activeDownloadProgress.value = curProgress
                                }

                                val dtWindow = nowMs - windowStartMs.get()
                                val dWindowBytes = verifiedCur - windowStartBytes.get()
                                if (dtWindow >= 1_000L) {
                                    val rateBps = (dWindowBytes * 1000L) / dtWindow.coerceAtLeast(1L)
                                    if (rateBps >= STALL_MIN_BYTES_PER_SEC) {
                                        lastHealthyMs.set(nowMs)
                                    }
                                    if (trackInTransfers && dWindowBytes > 0L) {
                                        val lastWrite = downloadDbThrottleMs[dlTransferId] ?: 0L
                                        if (nowMs - lastWrite >= 350L) {
                                            downloadDbThrottleMs[dlTransferId] = nowMs
                                            val computedSpeed = speedTracker.recordAndComputeBps(dlTransferId, verifiedCur, nowMs)
                                            transferRecordDao.findById(dlTransferId)?.let { curRec ->
                                                if (curRec.status == TransferStatus.ACTIVE.name || curRec.status == TransferStatus.INITIALIZING.name) {
                                                    transferRecordDao.upsert(
                                                        curRec.copy(
                                                            transferredBytes = verifiedCur.coerceAtMost(expectedTotal.coerceAtLeast(verifiedCur)),
                                                            totalBytes = maxOf(curRec.totalBytes, expectedTotal),
                                                            speedBytesPerSec = computedSpeed,
                                                            status = TransferStatus.ACTIVE.name,
                                                            updatedAt = nowMs
                                                        )
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    windowStartMs.set(nowMs)
                                    windowStartBytes.set(verifiedCur)
                                }
                            }

                            val stalledMs = nowMs - lastHealthyMs.get()
                            if (stalledMs >= stallTimeoutMs) {
                                if (tdLibGateway.connectionStatus.value == ConnectionStatus.WAITING_FOR_NETWORK &&
                                    !networkMonitor.isOnline(wifiOnly = false)
                                ) {
                                    abortDeferred.complete(
                                        NetworkOfflineException("Waiting for network connection to resume download")
                                    )
                                } else {
                                    Log.w(
                                        TAG,
                                        "Download stall detected internalId=${entity.internalId} fileId=$activeFileId bytes=${downloadedBytesRef.get()}/${entity.fileSize} conn=${tdLibGateway.connectionStatus.value} stalledMs=$stalledMs attempt=${stallAttempt + 1}"
                                    )
                                    abortDeferred.complete(
                                        StallRetryException("Download stalled while network healthy")
                                    )
                                }
                                break
                            }
                        }
                    }

                    val outcome = try {
                        kotlinx.coroutines.selects.select<Result<String>> {
                            dlDeferred.onAwait { res -> res }
                            abortDeferred.onAwait { reason ->
                                if (reason is CompletedViaStatusException) {
                                    Result.success(reason.localPath)
                                } else {
                                    dlDeferred.cancel()
                                    Result.failure(reason)
                                }
                            }
                        }
                    } finally {
                        watchdogJob.cancel()
                        progressWatcher.cancel()
                        if (dlDeferred.isActive) dlDeferred.cancel()
                    }
                    outcome
                }

                val err = attemptResult.exceptionOrNull()
                if (err is CancellationException || err is NetworkOfflineException) {
                    transferCoordinator.cancelFullDownloadIfNoStream(
                        tdLibGateway = tdLibGateway,
                        fileId = activeFileId,
                        deleteIncompleteFile = false
                    )
                    return CoordinatedDownloadOutcome(activeFileId, Result.failure(err))
                }

                if (err is StallRetryException) {
                    stallAttempt++
                    transferCoordinator.cancelFullDownloadIfNoStream(
                        tdLibGateway = tdLibGateway,
                        fileId = activeFileId,
                        deleteIncompleteFile = false
                    )
                    if (stallAttempt < MAX_STALL_RETRY_ATTEMPTS) {
                        if (trackInTransfers) {
                            val curRec = transferRecordDao.findById(dlTransferId)
                            transferRecordDao.upsert(
                                TransferRecordEntity(
                                    transferId = dlTransferId,
                                    fileInternalId = entity.internalId,
                                    fileName = entity.originalFilename,
                                    mimeType = entity.mimeType,
                                    direction = TransferDirection.DOWNLOAD.name,
                                    totalBytes = entity.fileSize.coerceAtLeast(curRec?.totalBytes ?: 0L),
                                    transferredBytes = maxOf(curRec?.transferredBytes ?: 0L, downloadedBytesRef.get()),
                                    speedBytesPerSec = 0L,
                                    status = TransferStatus.RETRYING.name,
                                    errorMessage = "Retrying after stall",
                                    createdAt = curRec?.createdAt ?: createdAtHint,
                                    updatedAt = System.currentTimeMillis(),
                                    source = curRec?.source?.ifBlank { TransferMetadataHelper.SOURCE_CLOUD } ?: TransferMetadataHelper.SOURCE_CLOUD,
                                    destination = curRec?.destination.orEmpty(),
                                    category = curRec?.category?.ifBlank { TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename).name }
                                        ?: TransferMetadataHelper.resolveCategory(entity.mimeType, entity.originalFilename).name,
                                    isKeepOffline = curRec?.isKeepOffline ?: false,
                                    retryCount = (curRec?.retryCount ?: 0) + 1,
                                    idempotencyKey = curRec?.idempotencyKey ?: TransferMetadataHelper.downloadIdempotencyKey(entity.internalId)
                                )
                            )
                        }
                        syncTdLibNetworkType()
                        val candidateId = refreshDownloadFileId(entity, activeFileId)
                        if (candidateId != null && candidateId != activeFileId) {
                            transferCoordinator.endFullDownload(activeFileId)
                            downloadFileIdToInternalId.remove(activeFileId)
                            activeFileId = candidateId
                            activeDownloadFileIds[entity.internalId] = activeFileId
                            downloadFileIdToInternalId[activeFileId] = entity.internalId
                            transferCoordinator.beginFullDownload(activeFileId, priority)
                        }
                        val backoffMs = (retryBackoffBaseMs shl (stallAttempt - 1)).coerceAtMost(12_000L)
                        delay(backoffMs)
                        if (trackInTransfers) {
                            transferRecordDao.findById(dlTransferId)?.let { rec ->
                                if (rec.status == TransferStatus.RETRYING.name) {
                                    transferRecordDao.upsert(
                                        rec.copy(
                                            status = TransferStatus.ACTIVE.name,
                                            errorMessage = null,
                                            updatedAt = System.currentTimeMillis()
                                        )
                                    )
                                }
                            }
                        }
                        continue
                    }
                    return CoordinatedDownloadOutcome(
                        resolvedFileId = activeFileId,
                        result = Result.failure(
                            IllegalStateException("Download stalled after $MAX_STALL_RETRY_ATTEMPTS retry attempts")
                        )
                    )
                }

                // Expired fileId / remote ref refresh once on non-stall error
                if (attemptResult.isFailure && !refreshedOnce) {
                    refreshedOnce = true
                    Log.w(TAG, "Initial downloadFile failed for ${entity.internalId} (fileId=$activeFileId): ${err?.message}")
                    val candidateId = refreshDownloadFileId(entity, activeFileId)
                    if (candidateId != null) {
                        if (candidateId != activeFileId) {
                            transferCoordinator.endFullDownload(activeFileId)
                            downloadFileIdToInternalId.remove(activeFileId)
                            activeFileId = candidateId
                            activeDownloadFileIds[entity.internalId] = activeFileId
                            downloadFileIdToInternalId[activeFileId] = entity.internalId
                            transferCoordinator.beginFullDownload(activeFileId, priority)
                        }
                        continue
                    }
                }

                return CoordinatedDownloadOutcome(activeFileId, attemptResult)
            }
        } finally {
            withContext(kotlinx.coroutines.NonCancellable) {
                transferCoordinator.endFullDownload(activeFileId)
            }
        }
    }

    private class CompletedViaStatusException(val localPath: String) : Exception()

    private suspend fun resolveLiveTdLibFile(
        entity: CloudFileEntity,
        forceRefresh: Boolean = false
    ): Pair<Int, Long>? {
        var resolvedFileId: Int? = if (!forceRefresh) {
            entity.telegramFileId ?: entity.telegramRemoteFileId?.let {
                tdLibGateway.resolveRemoteFileId(it).getOrNull()
            }
        } else {
            entity.telegramRemoteFileId?.let {
                tdLibGateway.refreshRemoteFileId(it).getOrNull()
            }
        }
        if ((resolvedFileId == null || forceRefresh) && entity.telegramMessageId > 0L) {
            val msg = if (forceRefresh) {
                tdLibGateway.getMessageFresh(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
            } else {
                tdLibGateway.getMessage(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
            }
            if (msg != null) {
                cloudFileDao.updateTelegramHandles(
                    internalId = entity.internalId,
                    fileId = msg.fileId,
                    remoteFileId = msg.remoteFileId,
                    thumbFileId = msg.thumbnailFileId,
                    thumbRemoteFileId = msg.thumbnailRemoteFileId,
                    fileSize = msg.fileSize
                )
                resolvedFileId = msg.fileId ?: msg.remoteFileId?.let {
                    if (forceRefresh) {
                        tdLibGateway.refreshRemoteFileId(it).getOrNull()
                    } else {
                        tdLibGateway.resolveRemoteFileId(it).getOrNull()
                    }
                }
            }
        }
        val liveId = resolvedFileId ?: return null
        val status = tdLibGateway.getFileStatus(liveId).getOrNull()
        val resolvedSize = maxOf(entity.fileSize, status?.size ?: 0L, status?.expectedSize ?: 0L)
        if (resolvedSize > 0L && (entity.fileSize <= 0L || (forceRefresh && entity.telegramFileId != liveId))) {
            cloudFileDao.updateTelegramHandles(
                internalId = entity.internalId,
                fileId = liveId,
                remoteFileId = entity.telegramRemoteFileId,
                thumbFileId = entity.thumbnailFileId,
                thumbRemoteFileId = entity.thumbnailRemoteFileId,
                fileSize = resolvedSize
            )
        }
        return liveId to resolvedSize
    }

    /**
     * Forces a fresh TDLib file handle lookup (via `refreshRemoteFileId` + `getMessageFresh`)
     * for stale/expired stream references during playback recovery.
     */
    suspend fun refreshLiveTdLibFileId(internalId: String): Pair<Int, Long>? = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId) ?: return@withContext null
        resolveLiveTdLibFile(entity, forceRefresh = true)
    }

    /**
     * Warms only the initial header bytes of the next queued cloud track at low TDLib priority
     * (`priority = 1`) so track transitions feel instant without starving the active stream.
     */
    suspend fun prebufferStreamHead(
        internalId: String,
        bytes: Long = 512L * 1024L
    ) = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId) ?: return@withContext
        if (entity.isClientEncrypted || entity.isOfflinePinned) return@withContext
        val (liveFileId, resolvedSize) = resolveLiveTdLibFile(entity, forceRefresh = false) ?: return@withContext
        if (transferCoordinator.hasActiveFullDownload(liveFileId)) return@withContext
        val status = tdLibGateway.getFileStatus(liveFileId).getOrNull()
        if (status != null && (status.isDownloadingCompleted || status.downloadedPrefixSize >= bytes)) {
            return@withContext
        }
        val limit = if (resolvedSize > 0L) minOf(bytes, resolvedSize) else bytes
        runCatching {
            transferCoordinator.requestStreamRange(
                tdLibGateway = tdLibGateway,
                fileId = liveFileId,
                priority = 1,
                offset = 0L,
                limit = limit.coerceAtLeast(1L)
            )
        }
    }

    private fun resolveViewerImageCacheFile(entity: CloudFileEntity): File? {
        val candidate = File(viewerImageCacheDir, MediaIdentityUtils.buildViewerImageCacheFilename(entity))
        val isValid = candidate.exists() &&
            candidate.isFile &&
            candidate.length() > 0L &&
            (entity.fileSize <= 0L || candidate.length() == entity.fileSize) &&
            !MediaIdentityUtils.isLikelyCorruptTextErrorPayload(candidate)
        if (isValid) {
            runCatching { candidate.setLastModified(System.currentTimeMillis()) }
            return candidate
        }
        if (candidate.exists()) {
            runCatching { candidate.delete() }
        }
        return null
    }

    private suspend fun storeInViewerImageCache(entity: CloudFileEntity, source: File): File {
        val target = File(viewerImageCacheDir, MediaIdentityUtils.buildViewerImageCacheFilename(entity))
        if (source.absolutePath == target.absolutePath && target.exists() && target.length() > 0L) {
            runCatching { target.setLastModified(System.currentTimeMillis()) }
            return target
        }
        val tempPart = File(viewerImageCacheDir, "${target.name}.${UUID.randomUUID().toString().take(8)}.part")
        source.copyTo(tempPart, overwrite = true)
        if (target.exists()) target.delete()
        if (!tempPart.renameTo(target)) {
            tempPart.copyTo(target, overwrite = true)
            tempPart.delete()
        }
        runCatching { target.setLastModified(System.currentTimeMillis()) }
        evictViewerImageCacheToLimit()
        return target
    }

    private suspend fun evictViewerImageCacheToLimit() {
        val maxBytes = settingsRepository.getSnapshot().maxCacheSizeMb.coerceIn(128, 2048) * 1024L * 1024L
        val viewerBudget = minOf(160L * 1024L * 1024L, (maxBytes * 2L) / 3L)
        val files = viewerImageCacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        var total = files.sumOf { it.length() }
        if (total <= viewerBudget) return
        val sortedOldestFirst = files.sortedBy { it.lastModified() }
        for (f in sortedOldestFirst) {
            if (total <= viewerBudget) break
            val len = f.length()
            if (runCatching { f.delete() }.getOrDefault(false)) {
                total -= len
            }
        }
    }

    suspend fun invalidateViewerImageCache(internalId: String) = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId) ?: return@withContext
        val viewerTarget = File(viewerImageCacheDir, MediaIdentityUtils.buildViewerImageCacheFilename(entity))
        if (viewerTarget.exists()) {
            runCatching { viewerTarget.delete() }
        }
        if (!entity.isOfflinePinned && !entity.localCachedPath.isNullOrBlank()) {
            runCatching { File(entity.localCachedPath).delete() }
            cloudFileDao.updateLocalCachePath(internalId, null, null)
        }
        entity.telegramFileId?.let { tdId ->
            runCatching { tdLibGateway.deleteTdLibFile(tdId) }
        }
    }

    /**
     * Opens any file directly from Telegram Cloud without saving permanent copies to Downloads,
     * Gallery, DCIM, or user storage:
     * - Videos stream via [CloudViewTarget.CloudVideoStream] (`TdLibVideoDataSource`)
     * - PDFs stream via [CloudViewTarget.CloudPdfStream] (`TdLibPdfProxyOpener`)
     * - Unencrypted images cache by Telegram's unique file ID in `viewer_image_cache` and share
     *   in-flight downloads across duplicate/repeated requests.
     */
    suspend fun openFileFromTelegramCloud(internalId: String): Result<CloudViewTarget> = withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        val cloudKey = internalId.hashCode().toUInt().toString(16)
        val entity = cloudFileDao.getFileById(internalId)
        val dbReadMs = SystemClock.elapsedRealtime() - t0
        if (entity == null) {
            Log.w("TV_VIEWER_PERF", "repoOpen cloudKey=$cloudKey outcome=NOT_FOUND dbReadMs=$dbReadMs")
            return@withContext Result.failure(IllegalArgumentException("File not found"))
        }
        val tViewed0 = SystemClock.elapsedRealtime()
        val nowMs = System.currentTimeMillis()
        val didUpdateViewed = entity.lastViewedAt <= 0L || (nowMs - entity.lastViewedAt) > 60_000L
        if (didUpdateViewed) {
            cloudFileDao.updateLastViewedAt(internalId, nowMs)
        }
        val updateViewedMs = SystemClock.elapsedRealtime() - tViewed0
        Log.i(
            "TV_VIEWER_PERF",
            "repoOpenStart cloudKey=$cloudKey dbReadMs=$dbReadMs didUpdateViewed=$didUpdateViewed updateViewedMs=$updateViewedMs pinned=${entity.isOfflinePinned} enc=${entity.isClientEncrypted}"
        )

        val existingPath = entity.localCachedPath
        if (entity.isOfflinePinned && !existingPath.isNullOrBlank()) {
            val cached = File(existingPath)
            val isValidPinned = MediaIdentityUtils.doesCachePathMatchEntityVersion(existingPath, entity) &&
                !MediaIdentityUtils.isLikelyCorruptTextErrorPayload(cached) &&
                MediaIdentityUtils.validateCachedMediaFile(
                    file = cached,
                    expectedSize = entity.fileSize,
                    expectedSha256 = entity.sha256Hash,
                    verifySha256 = false
                )
            if (isValidPinned) {
                if (!entity.isClientEncrypted) {
                    Log.i("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=PINNED_HIT ms=${SystemClock.elapsedRealtime() - t0}")
                    return@withContext Result.success(
                        CloudViewTarget.LocalFileTarget(
                            internalId = internalId,
                            tdLibFileId = entity.telegramFileId,
                            isOfflinePinned = true,
                            file = cached,
                            isEphemeralTemp = false
                        )
                    )
                } else {
                    val decrypted = decryptIntoEphemeralTemp(entity, cached).getOrElse { err ->
                        Log.e("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=PINNED_DECRYPT_FAIL err=${err.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - t0}")
                        Log.e(TAG, "Vault decryption failed for pinned $internalId: ${err.message}", err)
                        return@withContext Result.failure(err)
                    }
                    Log.i("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=PINNED_DECRYPT_HIT ms=${SystemClock.elapsedRealtime() - t0}")
                    return@withContext Result.success(
                        CloudViewTarget.LocalFileTarget(
                            internalId = internalId,
                            tdLibFileId = entity.telegramFileId,
                            isOfflinePinned = true,
                            file = decrypted,
                            isEphemeralTemp = true
                        )
                    )
                }
            }
        }

        val viewerKind = DocumentParsers.detectViewerKind(entity.mimeType, entity.originalFilename)
        if (viewerKind == DocumentViewerKind.IMAGE && !entity.isClientEncrypted) {
            resolveViewerImageCacheFile(entity)?.let { cachedViewerFile ->
                Log.i("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=VIEWER_CACHE_HIT ms=${SystemClock.elapsedRealtime() - t0}")
                return@withContext Result.success(
                    CloudViewTarget.LocalFileTarget(
                        internalId = internalId,
                        tdLibFileId = entity.telegramFileId,
                        isOfflinePinned = entity.isOfflinePinned,
                        file = cachedViewerFile,
                        isEphemeralTemp = false
                    )
                )
            }

            val uniqueCacheKey = MediaIdentityUtils.buildViewerImageCacheKey(entity)
            val newDeferred = CompletableDeferred<Result<File>>()
            val existingUnique = inFlightViewerUniqueDownloads.putIfAbsent(uniqueCacheKey, newDeferred)
            if (existingUnique != null) {
                Log.i("TV_VIEWER_PERF", "repoOpenAwaitShared cloudKey=$cloudKey")
                val sharedResult: Result<File> = try {
                    existingUnique.await()
                } catch (ce: CancellationException) {
                    Log.w("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=SHARED_CANCEL ms=${SystemClock.elapsedRealtime() - t0}")
                    throw ce
                } catch (t: Throwable) {
                    Result.failure(t)
                }
                Log.i(
                    "TV_VIEWER_PERF",
                    "repoOpenDone cloudKey=$cloudKey outcome=SHARED_${if (sharedResult.isSuccess) "OK" else "FAIL"} err=${sharedResult.exceptionOrNull()?.javaClass?.simpleName} ms=${SystemClock.elapsedRealtime() - t0}"
                )
                return@withContext sharedResult.map { sharedFile ->
                    CloudViewTarget.LocalFileTarget(
                        internalId = internalId,
                        tdLibFileId = entity.telegramFileId,
                        isOfflinePinned = entity.isOfflinePinned,
                        file = sharedFile,
                        isEphemeralTemp = false
                    )
                }
            }

            try {
                val dlT0 = SystemClock.elapsedRealtime()
                val fetchedFile = downloadFile(internalId, pinOffline = false, priority = 32)
                    .getOrElse { err ->
                        if (err is CancellationException) throw err
                        Log.e("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=DOWNLOAD_FAIL err=${err.javaClass.simpleName} dlMs=${SystemClock.elapsedRealtime() - dlT0} totalMs=${SystemClock.elapsedRealtime() - t0}")
                        Log.e(TAG, "Image download failed for $internalId ($uniqueCacheKey): ${err.message}", err)
                        newDeferred.complete(Result.failure(err))
                        return@withContext Result.failure(err)
                    }
                val dlMs = SystemClock.elapsedRealtime() - dlT0
                val latestEntity = cloudFileDao.getFileById(internalId) ?: entity
                val resolvedFileId = latestEntity.telegramFileId
                val cachedViewerFile = storeInViewerImageCache(latestEntity, fetchedFile)
                if (!latestEntity.isOfflinePinned &&
                    resolvedFileId != null &&
                    fetchedFile.absolutePath != cachedViewerFile.absolutePath
                ) {
                    runCatching { tdLibGateway.deleteTdLibFile(resolvedFileId) }
                }
                newDeferred.complete(Result.success(cachedViewerFile))
                Log.i("TV_VIEWER_PERF", "repoOpenDone cloudKey=$cloudKey outcome=DOWNLOAD_OK dlMs=$dlMs totalMs=${SystemClock.elapsedRealtime() - t0}")
                return@withContext Result.success(
                    CloudViewTarget.LocalFileTarget(
                        internalId = internalId,
                        tdLibFileId = resolvedFileId,
                        isOfflinePinned = latestEntity.isOfflinePinned,
                        file = cachedViewerFile,
                        isEphemeralTemp = false
                    )
                )
            } catch (ce: CancellationException) {
                Log.w(
                    "TV_VIEWER_PERF",
                    "repoOpenDone cloudKey=$cloudKey outcome=OWNER_CANCEL ms=${SystemClock.elapsedRealtime() - t0}"
                )
                // Cancel viewer-only (untracked, non-pinned) TDLib downloads immediately so fast
                // pager flings don't keep downloading intermediate high-res images and starve the
                // settled page. Waiters are cancelled rather than failed so retries stay clean.
                if (!entity.isOfflinePinned && !trackedDownloadIds.contains(internalId)) {
                    cancelViewerOnlyDownload(internalId, ce)
                }
                newDeferred.cancel(ce)
                throw ce
            } catch (t: Throwable) {
                Log.e(
                    "TV_VIEWER_PERF",
                    "repoOpenDone cloudKey=$cloudKey outcome=UNEXPECTED_FAIL err=${t.javaClass.simpleName} ms=${SystemClock.elapsedRealtime() - t0}"
                )
                Log.e(TAG, "Unexpected viewer image load failure for $internalId: ${t.message}", t)
                newDeferred.complete(Result.failure(t))
                return@withContext Result.failure(t)
            } finally {
                inFlightViewerUniqueDownloads.remove(uniqueCacheKey, newDeferred)
            }
        }

        val liveHandle = resolveLiveTdLibFile(entity)

        if (!entity.isClientEncrypted && liveHandle != null) {
            val (liveFileId, resolvedSize) = liveHandle
            if (viewerKind == DocumentViewerKind.VIDEO) {
                return@withContext Result.success(
                    CloudViewTarget.CloudVideoStream(
                        internalId = internalId,
                        tdLibFileId = liveFileId,
                        isOfflinePinned = false,
                        fileSize = resolvedSize,
                        mimeType = entity.mimeType,
                        fileName = entity.originalFilename
                    )
                )
            }
            if (viewerKind == DocumentViewerKind.PDF && resolvedSize > 0L) {
                return@withContext Result.success(
                    CloudViewTarget.CloudPdfStream(
                        internalId = internalId,
                        tdLibFileId = liveFileId,
                        isOfflinePinned = false,
                        fileSize = resolvedSize,
                        fileName = entity.originalFilename
                    )
                )
            }
        }

        val fetchedFile = downloadFile(internalId, pinOffline = false, priority = 32)
            .getOrElse { err ->
                Log.e(TAG, "Cloud file open failed for $internalId: ${err.message}", err)
                return@withContext Result.failure(err)
            }
        val latestEntity = cloudFileDao.getFileById(internalId) ?: entity
        val resolvedFileId = latestEntity.telegramFileId ?: liveHandle?.first

        if (latestEntity.isClientEncrypted) {
            val decrypted = decryptIntoEphemeralTemp(latestEntity, fetchedFile).getOrElse { err ->
                Log.e(TAG, "Vault decryption failed for $internalId: ${err.message}", err)
                return@withContext Result.failure(err)
            }
            if (!latestEntity.isOfflinePinned && resolvedFileId != null) {
                runCatching { tdLibGateway.deleteTdLibFile(resolvedFileId) }
            }
            return@withContext Result.success(
                CloudViewTarget.LocalFileTarget(
                    internalId = internalId,
                    tdLibFileId = resolvedFileId,
                    isOfflinePinned = latestEntity.isOfflinePinned,
                    file = decrypted,
                    isEphemeralTemp = true
                )
            )
        }

        Result.success(
            CloudViewTarget.LocalFileTarget(
                internalId = internalId,
                tdLibFileId = resolvedFileId,
                isOfflinePinned = latestEntity.isOfflinePinned,
                file = fetchedFile,
                isEphemeralTemp = !latestEntity.isOfflinePinned
            )
        )
    }

    /**
     * Resolves a cloud video playback target: uses existing valid offline-pinned copy if present,
     * decrypts encrypted Private Vault videos into ephemeral cache, or returns a [VideoPlayTarget.CloudStream]
     * backed by TDLib progressive range streaming so unpinned cloud videos play immediately without saving
     * permanent files to device storage.
     */
    suspend fun prepareVideoStreamTarget(internalId: String): Result<VideoPlayTarget> = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("Video not found"))
        cloudFileDao.updateLastViewedAt(internalId, System.currentTimeMillis())

        val existingPath = entity.localCachedPath
        if (entity.isOfflinePinned && !existingPath.isNullOrBlank()) {
            val cached = File(existingPath)
            val isValidCached = MediaIdentityUtils.doesCachePathMatchEntityVersion(existingPath, entity) &&
                MediaIdentityUtils.validateCachedMediaFile(
                    file = cached,
                    expectedSize = entity.fileSize,
                    expectedSha256 = entity.sha256Hash,
                    verifySha256 = false
                )
            if (isValidCached && !entity.isClientEncrypted) {
                return@withContext Result.success(
                    VideoPlayTarget.LocalFile(cached, isTemporaryUnpinned = false)
                )
            }
        }

        if (entity.isClientEncrypted) {
            return@withContext prepareFileForViewing(internalId).map {
                VideoPlayTarget.LocalFile(it, isTemporaryUnpinned = true)
            }
        }

        val liveHandle = resolveLiveTdLibFile(entity)
            ?: resolveLiveTdLibFile(entity, forceRefresh = true)
        if (liveHandle != null) {
            val (liveFileId, resolvedSize) = liveHandle
            return@withContext Result.success(
                VideoPlayTarget.CloudStream(
                    fileId = liveFileId,
                    fileSize = resolvedSize,
                    mimeType = entity.mimeType,
                    fileName = entity.originalFilename
                )
            )
        }

        prepareFileForViewing(internalId).map {
            VideoPlayTarget.LocalFile(it, isTemporaryUnpinned = !entity.isOfflinePinned)
        }
    }

    /**
     * Resolves a cloud audio streaming target so music/voice files stream directly via Media3 + TDLib
     * without downloading full files into device storage before playback starts.
     */
    suspend fun prepareAudioStreamTarget(internalId: String): Result<VideoPlayTarget> =
        prepareVideoStreamTarget(internalId)

    /**
     * Releases any unpinned temporary viewing cache and TDLib buffer after closing the viewer
     * or moving away, respecting active background audio playback.
     */
    suspend fun releaseTemporaryViewCache(
        internalId: String,
        explicitTdLibFileId: Int? = null,
        skipIfActiveAudio: Boolean = true
    ) = withContext(Dispatchers.IO) {
        if (skipIfActiveAudio && internalId == activeAudioStreamInternalId) {
            return@withContext
        }
        val entity = cloudFileDao.getFileById(internalId)
        if (entity != null) {
            val decrypted = File(vaultDecryptedTempDir, MediaIdentityUtils.buildVaultDecryptedFilename(entity))
            if (decrypted.exists()) {
                runCatching { decrypted.delete() }
            }
            if (entity.isOfflinePinned) return@withContext

            val cachedPath = entity.localCachedPath
            if (!cachedPath.isNullOrBlank()) {
                val file = File(cachedPath)
                val isTempCache = file.absolutePath.startsWith(viewTempDir.absolutePath) ||
                    file.absolutePath.startsWith(legacyCacheDir.absolutePath) ||
                    file.absolutePath.startsWith(vaultDecryptedTempDir.absolutePath)
                if (isTempCache) {
                    runCatching { file.delete() }
                }
                cloudFileDao.updateLocalCachePath(internalId, null, null)
            }
        }

        val activeDlId = activeDownloadFileIds[internalId]
        val tdFileId = explicitTdLibFileId ?: activeDlId ?: entity?.telegramFileId
        val isTrackedOrActiveDownload = trackedDownloadIds.contains(internalId) ||
            activeDownloadJobs.containsKey(internalId) ||
            (tdFileId != null && transferCoordinator.hasActiveFullDownload(tdFileId))
        if (!isTrackedOrActiveDownload) {
            activeDownloadFileIds.remove(internalId)
            if (activeDownloadJobs.containsKey(internalId)) {
                cancelActiveDownload(internalId)
            }
            if (tdFileId != null && (entity == null || !entity.isOfflinePinned)) {
                transferCoordinator.cancelFullDownloadIfNoStream(
                    tdLibGateway = tdLibGateway,
                    fileId = tdFileId,
                    deleteIncompleteFile = true
                )
            }
        }
    }

    /**
     * Cleans any leftover temporary viewing caches and unpinned TDLib cached files on app startup
     * so device storage remains clear across app restarts.
     */
    suspend fun cleanupTemporaryViewingCachesOnStartup() = withContext(Dispatchers.IO) {
        viewTempDir.listFiles()?.forEach { runCatching { it.delete() } }
        vaultDecryptedTempDir.listFiles()?.forEach { runCatching { it.delete() } }
        if (legacyCacheDir.exists()) {
            legacyCacheDir.listFiles()?.forEach { runCatching { it.delete() } }
        }
        evictViewerImageCacheToLimit()
        val evictable = cloudFileDao.getEvictableCachedFiles()
        for (entity in evictable) {
            val path = entity.localCachedPath
            if (!path.isNullOrBlank()) {
                val f = File(path)
                if (f.exists() && !f.absolutePath.startsWith(offlineDir.absolutePath)) {
                    runCatching { f.delete() }
                }
            }
            cloudFileDao.updateLocalCachePath(entity.internalId, null, null)
            entity.telegramFileId?.let { tdId ->
                runCatching { tdLibGateway.deleteTdLibFile(tdId) }
            }
        }
    }

    private suspend fun decryptIntoEphemeralTemp(entity: CloudFileEntity, source: File): Result<File> {
        val decryptedTarget = File(vaultDecryptedTempDir, MediaIdentityUtils.buildVaultDecryptedFilename(entity))
        return runCatching {
            val isTve1 = source.length() >= 4 && source.inputStream().use {
                val magic = ByteArray(4)
                it.read(magic) == 4 && magic[0] == 'T'.code.toByte() && magic[1] == 'V'.code.toByte() &&
                    magic[2] == 'E'.code.toByte() && magic[3] == '1'.code.toByte()
            }
            val tempOut = File(vaultDecryptedTempDir, "${decryptedTarget.name}.${UUID.randomUUID().toString().take(8)}.part")
            if (isTve1 && vaultCryptoManager != null) {
                FileOutputStream(tempOut).use { out ->
                    vaultCryptoManager.decryptVaultPartFilesToStream(
                        partFiles = listOf(source),
                        output = out,
                        expectedPlaintextSha256 = entity.plaintextSha256
                    )
                }
            } else {
                source.inputStream().use { input ->
                    FileOutputStream(tempOut).use { out ->
                        cryptoManager.decryptVaultStream(input, out)
                    }
                }
            }
            if (decryptedTarget.exists()) decryptedTarget.delete()
            if (!tempOut.renameTo(decryptedTarget)) {
                tempOut.copyTo(decryptedTarget, overwrite = true)
                tempOut.delete()
            }
            check(decryptedTarget.exists() && decryptedTarget.length() > 0L) {
                "Decrypted file is empty"
            }
            decryptedTarget
        }
    }

    /**
     * Fetches a file ephemerally (without pinning offline) and decrypts it to
     * ephemeral cache if [CloudFileEntity.isClientEncrypted] is true.
     */
    suspend fun prepareFileForViewing(internalId: String): Result<File> = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        cloudFileDao.updateLastViewedAt(internalId, System.currentTimeMillis())

        if (entity.isClientEncrypted && !entity.vaultLocalEncryptedPath.isNullOrBlank()) {
            val localEnc = File(entity.vaultLocalEncryptedPath)
            if (localEnc.exists() && localEnc.length() > 0L) {
                return@withContext decryptIntoEphemeralTemp(entity, localEnc)
            }
        }

        val rawDownloaded = downloadFile(internalId, pinOffline = false, priority = 32)
            .getOrElse { return@withContext Result.failure(it) }

        if (!MediaIdentityUtils.validateCachedMediaFile(
                file = rawDownloaded,
                expectedSize = entity.fileSize,
                expectedSha256 = entity.sha256Hash,
                verifySha256 = false
            )
        ) {
            return@withContext Result.failure(IllegalStateException("Cached file failed verification"))
        }

        if (!entity.isClientEncrypted) {
            return@withContext Result.success(rawDownloaded)
        }

        decryptIntoEphemeralTemp(entity, rawDownloaded)
    }

    fun wipeDecryptedVaultCache() {
        vaultDecryptedTempDir.listFiles()?.forEach { it.delete() }
    }

    suspend fun ensureThumbnail(entity: CloudFileEntity): String? = withContext(Dispatchers.IO) {
        val freshEntity = cloudFileDao.getFileById(entity.internalId) ?: entity
        val current = freshEntity.thumbnailLocalPath ?: thumbnailEventBus.peekReadyPath(freshEntity.internalId)
        if (!current.isNullOrBlank()) {
            val f = File(current)
            if (f.exists() && f.length() > 0L && MediaIdentityUtils.doesCachePathMatchEntityVersion(current, freshEntity)) {
                com.example.core.util.VerifiedMediaPathCache.markValidity(current, true)
                thumbnailEventBus.emitReady(freshEntity.internalId, current)
                return@withContext current
            }
        }
        val targetDir = if (freshEntity.isAudio) audioThumbsDir else thumbDir
        val diskTarget = File(targetDir, MediaIdentityUtils.buildThumbnailFilename(freshEntity))
        if (diskTarget.exists() && diskTarget.length() > 0L) {
            val diskPath = diskTarget.absolutePath
            com.example.core.util.VerifiedMediaPathCache.markValidity(diskPath, true)
            thumbnailEventBus.emitReady(freshEntity.internalId, diskPath)
            cloudFileDao.updateThumbnailPath(freshEntity.internalId, diskPath)
            return@withContext diskPath
        }

        val negKey = negativeThumbKeyFor(freshEntity)
        val hasDirectThumbHandle = freshEntity.thumbnailFileId != null || !freshEntity.thumbnailRemoteFileId.isNullOrBlank()
        if (!hasDirectThumbHandle && persistentNegativeThumbStore.isSuppressed(negKey)) {
            return@withContext null
        }

        val newDeferred = CompletableDeferred<String?>()
        val inFlight = inFlightThumbs.putIfAbsent(freshEntity.internalId, newDeferred)
        if (inFlight != null) {
            return@withContext runCatching { inFlight.await() }.getOrNull()
        }

        try {
            val latest = cloudFileDao.getFileById(freshEntity.internalId) ?: freshEntity
            val latestNegKey = negativeThumbKeyFor(latest)

            var thumbId = latest.thumbnailFileId
                ?: resolvedFileIdCache.get(latest.thumbnailRemoteFileId)
                ?: latest.thumbnailRemoteFileId?.let { remote ->
                    apiMetadataSemaphore.withPermit {
                        tdLibGateway.resolveRemoteFileId(remote).getOrNull()?.also { resolved ->
                            resolvedFileIdCache.put(remote, resolved)
                        }
                    }
                }

            var messageLookedUpAndEmpty = false
            if (thumbId == null && latest.telegramMessageId > 0L) {
                val msg = apiMetadataSemaphore.withPermit {
                    tdLibGateway.getMessage(latest.telegramChannelId, latest.telegramMessageId).getOrNull()
                }
                if (msg != null) {
                    val miniBytes = msg.minithumbnailBytes
                    if (miniBytes != null && miniBytes.isNotEmpty()) {
                        val miniKey = ThumbnailCacheKeyBuilder.buildMicroThumbKey(
                            channelId = latest.telegramChannelId,
                            messageId = latest.telegramMessageId,
                            thumbnailRemoteFileId = msg.thumbnailRemoteFileId,
                            telegramRemoteFileId = msg.remoteFileId
                        )
                        microThumbnailStore.put(miniKey, miniBytes)
                        MicroThumbnailStore.shared.put(miniKey, miniBytes)
                    }
                    cloudFileDao.updateTelegramHandles(
                        internalId = latest.internalId,
                        fileId = msg.fileId,
                        remoteFileId = msg.remoteFileId,
                        thumbFileId = msg.thumbnailFileId,
                        thumbRemoteFileId = msg.thumbnailRemoteFileId,
                        fileSize = msg.fileSize
                    )
                    thumbId = msg.thumbnailFileId ?: resolvedFileIdCache.get(msg.thumbnailRemoteFileId)
                        ?: msg.thumbnailRemoteFileId?.let { remote ->
                            apiMetadataSemaphore.withPermit {
                                tdLibGateway.resolveRemoteFileId(remote).getOrNull()?.also { resolved ->
                                    resolvedFileIdCache.put(remote, resolved)
                                }
                            }
                        }
                    if (thumbId == null && msg.thumbnailRemoteFileId.isNullOrBlank()) {
                        messageLookedUpAndEmpty = true
                    }
                }
            }

            val targetDir = if (latest.isAudio) audioThumbsDir else thumbDir
            val target = File(targetDir, MediaIdentityUtils.buildThumbnailFilename(latest))
            var resultPath: String? = null

            // For audio files already cached locally, extract original embedded artwork FIRST so
            // Telegram's compressed low-res thumbnail never replaces full-quality album art.
            if (latest.isAudio && !latest.isClientEncrypted && !latest.localCachedPath.isNullOrBlank()) {
                val cachedOriginal = File(latest.localCachedPath)
                if (MediaIdentityUtils.validateCachedMediaFile(
                        file = cachedOriginal,
                        expectedSize = latest.fileSize,
                        expectedSha256 = latest.sha256Hash,
                        verifySha256 = false
                    )
                ) {
                    val thumbPrefix = MediaIdentityUtils.buildThumbnailFilename(latest).substringBeforeLast("_thumb.")
                    val extracted = extractMediaInfo(cachedOriginal, latest.mimeType, thumbPrefix)
                    if (!extracted.thumbnailPath.isNullOrBlank()) {
                        thumbnailEventBus.emitReady(latest.internalId, extracted.thumbnailPath)
                        cloudFileDao.updateThumbnailPath(latest.internalId, extracted.thumbnailPath)
                        resultPath = extracted.thumbnailPath
                    }
                }
            }

            // Strictly download only the separate Telegram thumbnail file_id (never video bytes over network).
            if (resultPath == null && thumbId != null) {
                val activeId = thumbId
                activeThumbFileIds[latest.internalId] = activeId
                val path = try {
                    thumbDownloadSemaphore.withPermit {
                        var downloaded = tdLibGateway.downloadFile(activeId, priority = 8).getOrNull()
                        if (downloaded == null && !latest.thumbnailRemoteFileId.isNullOrBlank()) {
                            resolvedFileIdCache.invalidate(latest.thumbnailRemoteFileId)
                            val resolved = apiMetadataSemaphore.withPermit {
                                tdLibGateway.resolveRemoteFileId(latest.thumbnailRemoteFileId).getOrNull()
                            }
                            if (resolved != null && resolved != activeId) {
                                resolvedFileIdCache.put(latest.thumbnailRemoteFileId, resolved)
                                activeThumbFileIds[latest.internalId] = resolved
                                downloaded = tdLibGateway.downloadFile(resolved, priority = 8).getOrNull()
                            }
                        }
                        downloaded
                    }
                } finally {
                    activeThumbFileIds.remove(latest.internalId)
                }
                if (path != null) {
                    val srcFile = File(path)
                    if (srcFile.exists() && srcFile.length() > 0L) {
                        resultPath = runCatching {
                            val currentOwner = cloudFileDao.getFileById(latest.internalId)
                            if (currentOwner != null && currentOwner.internalId != latest.internalId) {
                                return@runCatching null
                            }
                            if (currentOwner != null &&
                                currentOwner.telegramMessageId != latest.telegramMessageId &&
                                currentOwner.versionNumber != latest.versionNumber
                            ) {
                                return@runCatching null
                            }
                            val tempPart = File(targetDir, "${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
                            srcFile.copyTo(tempPart, overwrite = true)
                            if (tempPart.length() <= 0L) {
                                tempPart.delete()
                                return@runCatching null
                            }
                            if (target.exists()) target.delete()
                            if (!tempPart.renameTo(target)) {
                                tempPart.copyTo(target, overwrite = true)
                                tempPart.delete()
                            }
                            if (target.exists() && target.length() > 0L) {
                                val finalPath = target.absolutePath
                                // Emit immediately so the tile renders independently without waiting for Room merge!
                                thumbnailEventBus.emitReady(latest.internalId, finalPath)
                                cloudFileDao.updateThumbnailPath(latest.internalId, finalPath)
                                finalPath
                            } else {
                                null
                            }
                        }.getOrNull()
                    }
                }
            }

            // Local-only fallback: extract from an already-verified file on disk (never downloads video bytes).
            if (resultPath == null && !latest.isClientEncrypted && !latest.localCachedPath.isNullOrBlank()) {
                val cachedOriginal = File(latest.localCachedPath)
                if (MediaIdentityUtils.validateCachedMediaFile(
                        file = cachedOriginal,
                        expectedSize = latest.fileSize,
                        expectedSha256 = latest.sha256Hash,
                        verifySha256 = false
                    )
                ) {
                    val thumbPrefix = MediaIdentityUtils.buildThumbnailFilename(latest).substringBeforeLast("_thumb.")
                    val extracted = extractMediaInfo(cachedOriginal, latest.mimeType, thumbPrefix)
                    if (!extracted.thumbnailPath.isNullOrBlank()) {
                        thumbnailEventBus.emitReady(latest.internalId, extracted.thumbnailPath)
                        cloudFileDao.updateThumbnailPath(latest.internalId, extracted.thumbnailPath)
                        resultPath = extracted.thumbnailPath
                    }
                }
            }

            if (resultPath != null) {
                persistentNegativeThumbStore.clearKey(latestNegKey)
                if (latest.isImage && (latest.mediaWidth <= 0 || latest.mediaHeight <= 0)) {
                    val (w, h) = decodeOrientedImageDimensions(File(resultPath))
                    if (w > 0 && h > 0) {
                        cloudFileDao.updateMediaDimensions(latest.internalId, w, h)
                    }
                }
            } else if (messageLookedUpAndEmpty) {
                // Permanently mark legacy videos/docs that have no thumbnail file_id on Telegram.
                persistentNegativeThumbStore.markPermanentMissing(latestNegKey, reason = "no_thumb_file_id")
            }

            newDeferred.complete(resultPath)
            resultPath
        } catch (t: Throwable) {
            newDeferred.complete(null)
            if (t is CancellationException) throw t
            null
        } finally {
            activeThumbFileIds.remove(freshEntity.internalId)
            inFlightThumbs.remove(freshEntity.internalId, newDeferred)
        }
    }

    suspend fun toggleOfflinePin(internalId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        if (!entity.isCloudBackedUp) {
            return@withContext Result.failure(
                IllegalStateException("File must be backed up to Telegram before pinning offline")
            )
        }
        if (entity.isOfflinePinned) {
            cloudFileDao.setOfflinePinned(internalId, false)
            Result.success(false)
        } else {
            // Route every Keep Offline action through the centralized transfer queue so a
            // persistent transfer record is registered immediately and survives restarts.
            val enqueued = enqueueDownloads(
                internalIds = listOf(internalId),
                exportToGallery = false,
                pinOffline = true
            )
            if (enqueued.queuedCount > 0 || enqueued.alreadyActiveCount > 0) {
                Result.success(true)
            } else {
                Result.failure(IllegalStateException("Unable to queue offline download"))
            }
        }
    }

    suspend fun renameFile(internalId: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleaned = HashUtils.sanitizeFilename(newName)
        val entity = cloudFileDao.getFileById(internalId)
            ?: return@withContext Result.failure(IllegalArgumentException("File not found"))
        val updatedRelPath = entity.relativePath?.let { rel ->
            val parent = rel.substringBeforeLast('/', "")
            if (parent.isBlank()) cleaned else "$parent/$cleaned"
        }
        val updated = entity.copy(originalFilename = cleaned, relativePath = updatedRelPath)
        cloudFileDao.upsert(updated)
        syncFileCaptionToTelegram(updated)
    }

    suspend fun moveFilesToFolder(
        ids: List<String>,
        folderId: String?,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onProgressDetail: (BulkFolderProgress) -> Unit = {}
    ): Result<AddToFolderResult> = withContext(Dispatchers.IO) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        val folder = if (folderId != null) {
            virtualFolderDao.getAllFolders().find { it.folderId == folderId }
                ?: return@withContext Result.failure(IllegalArgumentException("Folder not found"))
        } else {
            VirtualFolderEntity(
                folderId = "",
                name = "Root Cloud Drive",
                parentFolderId = null,
                createdAt = 0L
            )
        }
        if (distinctIds.isEmpty()) {
            return@withContext Result.success(
                AddToFolderResult(folder = folder, addedCount = 0, skippedAlreadyInFolderCount = 0)
            )
        }

        val entityById = HashMap<String, CloudFileEntity>(distinctIds.size)
        for (chunk in distinctIds.chunked(400)) {
            for (entity in cloudFileDao.getFilesByIds(chunk)) {
                entityById[entity.internalId] = entity
            }
        }
        val items = distinctIds.mapNotNull { entityById[it] }
        val foldersMap = virtualFolderDao.getAllFolders().associateBy { it.folderId }
        val albumsMap = photoAlbumDao.getAllAlbums().associateBy { it.albumId }

        val report = BulkFolderExecutor.execute(
            items = items,
            targetFolderId = folderId,
            commitFolderBatch = { batchIds, targetId ->
                cloudFileDao.bulkAssignFolder(batchIds, targetId)
            },
            syncRemoteItem = { updated ->
                if (!networkMonitor.isOnline(wifiOnly = false)) {
                    Result.failure(NetworkOfflineException("No internet connection. Connect and try again."))
                } else {
                    syncFileCaptionToTelegramCached(updated, foldersMap, albumsMap)
                }
            },
            onProgress = onProgress,
            onProgressDetail = onProgressDetail
        )

        if (report.addedIds.isEmpty() && report.skippedAlreadyInFolderIds.isEmpty() && report.failedIds.isNotEmpty()) {
            Result.failure(
                IllegalStateException(report.firstError ?: "Couldn't move items to ${folder.name}")
            )
        } else {
            Result.success(
                AddToFolderResult(
                    folder = folder,
                    addedCount = report.addedIds.size,
                    skippedAlreadyInFolderCount = report.skippedAlreadyInFolderIds.size,
                    failedIds = report.failedIds,
                    firstError = report.firstError,
                    cancelled = report.cancelled
                )
            )
        }
    }

    /**
     * Adds existing cloud-backed (or local-only) files to [folderId] without re-uploading,
     * duplicating, or deleting originals. Supports unlimited bulk counts by:
     * - Committing local-only items immediately via SQLite-safe chunked `@Transaction` updates.
     * - Syncing remote Telegram captions with bounded concurrency, per-item timeouts,
     *   FloodWait backoff, cached folder/album lookups, and full fault isolation so one failing
     *   item never stalls or aborts the rest of the batch.
     * - Preserving the original `folderId` for any item whose Telegram sync fails.
     */
    suspend fun addCloudItemsToFolder(
        ids: List<String>,
        folderId: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
        onProgressDetail: (BulkFolderProgress) -> Unit = {}
    ): Result<AddToFolderResult> = withContext(Dispatchers.IO) {
        val distinctIds = ids.filter(String::isNotBlank).distinct()
        val allFolders = virtualFolderDao.getAllFolders()
        val folder = allFolders.find { it.folderId == folderId }
            ?: return@withContext Result.failure(IllegalArgumentException("Folder not found"))
        if (distinctIds.isEmpty()) {
            return@withContext Result.success(
                AddToFolderResult(folder = folder, addedCount = 0, skippedAlreadyInFolderCount = 0)
            )
        }

        val entityById = HashMap<String, CloudFileEntity>(distinctIds.size)
        for (chunk in distinctIds.chunked(400)) {
            for (entity in cloudFileDao.getFilesByIds(chunk)) {
                entityById[entity.internalId] = entity
            }
        }
        val items = distinctIds.mapNotNull { entityById[it] }
        val toMove = items.filter { it.folderId != folderId }

        if (toMove.isEmpty()) {
            return@withContext Result.success(
                AddToFolderResult(
                    folder = folder,
                    addedCount = 0,
                    skippedAlreadyInFolderCount = items.size
                )
            )
        }

        val needsTelegramSync = toMove.any { it.telegramChannelId != 0L && it.telegramMessageId > 0L }
        if (needsTelegramSync && !networkMonitor.isOnline(wifiOnly = false)) {
            return@withContext Result.failure(
                NetworkOfflineException("No internet connection. Connect and try again.")
            )
        }

        val foldersMap = allFolders.associateBy { it.folderId }
        val albumsMap = photoAlbumDao.getAllAlbums().associateBy { it.albumId }

        val report = BulkFolderExecutor.execute(
            items = items,
            targetFolderId = folderId,
            commitFolderBatch = { batchIds, targetId ->
                cloudFileDao.bulkAssignFolder(batchIds, targetId)
            },
            syncRemoteItem = { updated ->
                syncFileCaptionToTelegramCached(updated, foldersMap, albumsMap)
            },
            onProgress = onProgress,
            onProgressDetail = onProgressDetail
        )

        val totalAttempted = report.addedIds.size + report.failedIds.size
        if (report.failedIds.isNotEmpty() && report.addedIds.isEmpty() && !report.cancelled) {
            return@withContext Result.failure(
                IllegalStateException(
                    report.firstError ?: "Couldn't add items to ${folder.name}"
                )
            )
        }
        if (report.failedIds.isNotEmpty() && totalAttempted > 0) {
            return@withContext Result.success(
                AddToFolderResult(
                    folder = folder,
                    addedCount = report.addedIds.size,
                    skippedAlreadyInFolderCount = report.skippedAlreadyInFolderIds.size,
                    failedIds = report.failedIds,
                    firstError = report.firstError,
                    cancelled = report.cancelled
                )
            )
        }

        Result.success(
            AddToFolderResult(
                folder = folder,
                addedCount = report.addedIds.size,
                skippedAlreadyInFolderCount = report.skippedAlreadyInFolderIds.size,
                failedIds = report.failedIds,
                firstError = report.firstError,
                cancelled = report.cancelled
            )
        )
    }

    suspend fun assignFilesToAlbum(ids: List<String>, albumId: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            val distinctIds = ids.filter(String::isNotBlank).distinct()
            if (distinctIds.isEmpty()) return@withContext Result.success(Unit)
            val entityById = HashMap<String, CloudFileEntity>(distinctIds.size)
            for (chunk in distinctIds.chunked(400)) {
                for (entity in cloudFileDao.getFilesByIds(chunk)) {
                    entityById[entity.internalId] = entity
                }
            }
            val foldersMap = virtualFolderDao.getAllFolders().associateBy { it.folderId }
            val albumsMap = photoAlbumDao.getAllAlbums().associateBy { it.albumId }
            val updatedList = distinctIds.mapNotNull { id ->
                entityById[id]?.copy(albumId = albumId)
            }
            for (chunk in updatedList.chunked(400)) {
                cloudFileDao.upsertAll(chunk)
            }
            for (updated in updatedList) {
                if (updated.telegramChannelId != 0L && updated.telegramMessageId > 0L) {
                    runCatching { syncFileCaptionToTelegramCached(updated, foldersMap, albumsMap) }
                }
            }
            if (albumId != null && distinctIds.isNotEmpty()) {
                val album = albumsMap[albumId]
                if (album != null && album.coverFileId == null) {
                    photoAlbumDao.upsert(album.copy(coverFileId = distinctIds.first()))
                    publishCloudIndexToTelegram()
                }
            }
            Result.success(Unit)
        }

    /**
     * Downloads a cloud file into a caller-owned temporary directory for one-time hashing/fingerprinting.
     * Always copies cached files into `destDir` so deleting the returned file never touches offline pinned copies.
     */
    suspend fun downloadCloudFileToTempDir(
        internalId: String,
        destDir: File
    ): Result<File> = withContext(Dispatchers.IO) {
        destDir.mkdirs()
        val res = downloadFile(
            internalId = internalId,
            pinOffline = false,
            priority = 12,
            trackInTransfers = false,
            exportToGallery = false
        )
        val source = res.getOrElse { return@withContext Result.failure(it) }
        val tempCopy = File(destDir, "hash_${internalId}_${System.nanoTime()}.tmp")
        return@withContext runCatching {
            source.inputStream().use { input ->
                FileOutputStream(tempCopy).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                }
            }
            tempCopy
        }.onFailure {
            runCatching { tempCopy.delete() }
        }
    }

    /**
     * Fetches ONLY Telegram's lightweight thumbnail bytes into memory for perceptual hashing.
     * NEVER downloads full-resolution original media and NEVER persists scan images to disk/gallery.
     * Returns null when no thumbnail handle is available or payload exceeds [maxBytes].
     */
    suspend fun downloadThumbnailBytesForScan(
        entity: CloudFileEntity,
        maxBytes: Int = 512 * 1024
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (entity.isClientEncrypted || entity.telegramChannelId == 0L || entity.telegramMessageId <= 0L) {
            return@withContext null
        }
        var thumbId = entity.thumbnailFileId ?: entity.thumbnailRemoteFileId?.let { remote ->
            tdLibGateway.resolveRemoteFileId(remote).getOrNull()
        }
        if (thumbId == null && entity.telegramMessageId > 0L) {
            val msg = tdLibGateway.getMessage(entity.telegramChannelId, entity.telegramMessageId).getOrNull()
            if (msg != null) {
                cloudFileDao.updateTelegramHandles(
                    internalId = entity.internalId,
                    fileId = msg.fileId,
                    remoteFileId = msg.remoteFileId,
                    thumbFileId = msg.thumbnailFileId,
                    thumbRemoteFileId = msg.thumbnailRemoteFileId,
                    fileSize = msg.fileSize
                )
                thumbId = msg.thumbnailFileId ?: msg.thumbnailRemoteFileId?.let {
                    tdLibGateway.resolveRemoteFileId(it).getOrNull()
                }
            }
        }
        val resolvedThumbId = thumbId ?: return@withContext null
        val path = tdLibGateway.downloadFile(resolvedThumbId, priority = 6).getOrNull() ?: return@withContext null
        val file = File(path)
        if (!file.exists() || file.length() <= 0L || file.length() > maxBytes.toLong()) {
            return@withContext null
        }
        return@withContext try {
            file.readBytes()
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Exposes channel permission and shared-member metadata for safe duplicate deletion UI warnings.
     */
    suspend fun inspectDuplicateChannelSafety(channelId: Long): Result<com.example.telegram.TelegramChannelInfo> =
        withContext(Dispatchers.IO) {
            tdLibGateway.verifyChannelPermissions(channelId)
        }

    /**
     * Permanently deletes selected cloud duplicates ONLY after Telegram confirms message deletion.
     * Guarantees:
     * - Serialized via [duplicateDeletionMutex] to prevent concurrent/duplicate deletion races.
     * - Checks channel delete permission when available before dispatching delete requests.
     * - Never deletes a Telegram message that a kept active row still references.
     * - Verifies message cloud state via getMessageFresh before issuing destructive requests
     *   (handles already-removed messages from other devices cleanly).
     * - Never blindly retries ambiguous deletes; reports per-item failures cleanly.
     * - Writes tombstones, removes Room rows/fingerprints, and records audit logs ONLY on confirmed results.
     */
    suspend fun deleteCloudDuplicatesConfirmed(
        channelId: Long,
        plan: com.example.backup.SafeCloudDeletionPlan
    ): com.example.backup.CloudDuplicateDeleteSummary = withContext(Dispatchers.IO) {
        if (plan.deletableEntities.isEmpty()) {
            return@withContext com.example.backup.CloudDuplicateDeleteSummary(
                skippedSharedMessageIds = plan.skippedSharedMessageIds,
                protectedLastCopyIds = plan.protectedLastCopyIds,
                channelId = channelId
            )
        }
        if (!duplicateDeletionMutex.tryLock()) {
            return@withContext com.example.backup.CloudDuplicateDeleteSummary(
                failedItems = plan.deletableEntities.associate { it.internalId to "Another deletion is already in progress" },
                skippedSharedMessageIds = plan.skippedSharedMessageIds,
                protectedLastCopyIds = plan.protectedLastCopyIds,
                channelId = channelId
            )
        }

        try {
            // Optional pre-flight permission & shared-channel check (gracefully skipped only if gateway does not implement it)
            var sharedChannelWarning: String? = null
            val permRes = tdLibGateway.verifyChannelPermissions(channelId)
            if (permRes.isSuccess) {
                val info = permRes.getOrThrow()
                if (!info.permissions.canDeleteMessages) {
                    val reason = "Missing Telegram permission to delete messages in ${info.title}"
                    recordDeleteLogs(
                        channelId = channelId,
                        entities = plan.deletableEntities,
                        status = "PERMISSION_DENIED",
                        reason = reason
                    )
                    return@withContext com.example.backup.CloudDuplicateDeleteSummary(
                        failedItems = plan.deletableEntities.associate { it.internalId to reason },
                        skippedSharedMessageIds = plan.skippedSharedMessageIds,
                        protectedLastCopyIds = plan.protectedLastCopyIds,
                        permissionDeniedError = reason,
                        channelId = channelId
                    )
                }
                if (info.memberCount > 1 || !info.isPrivate) {
                    sharedChannelWarning = "Shared channel (${info.memberCount} members): deleted messages are removed for everyone."
                }
            }

            val skippedSharedSet = plan.skippedSharedMessageIds.toSet()
            val confirmedDeletedIds = ArrayList<String>()
            val alreadyDeletedOnCloudIds = ArrayList<String>()
            var freedBytes = 0L
            val failedItems = LinkedHashMap<String, String>()
            val auditLogs = ArrayList<com.example.database.CloudDuplicateDeleteLogEntity>()
            val now = System.currentTimeMillis()

            // Log protected last copies and shared-message skips
            plan.protectedLastCopyIds.forEach { id ->
                auditLogs.add(
                    com.example.database.CloudDuplicateDeleteLogEntity(
                        channelId = channelId,
                        internalId = id,
                        telegramMessageId = 0L,
                        filename = "",
                        fileSize = 0L,
                        status = "PROTECTED_LAST_COPY",
                        reason = "Last remaining copy in group",
                        timestamp = now
                    )
                )
            }
            plan.deletableEntities.filter { it.internalId in skippedSharedSet }.forEach { entity ->
                auditLogs.add(
                    com.example.database.CloudDuplicateDeleteLogEntity(
                        channelId = channelId,
                        internalId = entity.internalId,
                        telegramMessageId = entity.telegramMessageId,
                        filename = entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = "SKIPPED_SHARED",
                        reason = "Telegram message #${entity.telegramMessageId} is shared with a kept file",
                        timestamp = now
                    )
                )
            }

            val candidates = plan.deletableEntities.filter { it.internalId !in skippedSharedSet }
            val entitiesByMsgId = candidates.filter { it.telegramMessageId > 0L }.groupBy { it.telegramMessageId }
            val unsharedMessageIds = plan.unsharedMessageIdsToDelete

            suspend fun removeConfirmedEntity(
                entity: CloudFileEntity,
                logStatus: String,
                reason: String? = null
            ) {
                val pair = if (entity.telegramChannelId != 0L && entity.telegramMessageId > 0L) {
                    listOf(entity.telegramChannelId to entity.telegramMessageId)
                } else emptyList()
                tombstoneStore.markCloudDeleted(
                    internalIds = listOf(entity.internalId),
                    channelMessagePairs = pair
                )
                entity.localCachedPath?.let { runCatching { File(it).delete() } }
                entity.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
                cancelActiveDownload(entity.internalId)
                cloudFileDao.deleteByIds(listOf(entity.internalId))
                backupTrackedFileDao.clearCloudLinksForDeleted(listOf(entity.internalId))
                attachedFingerprintDao?.deleteByIds(listOf(entity.internalId))
                confirmedDeletedIds.add(entity.internalId)
                freedBytes += entity.fileSize.coerceAtLeast(0L)
                auditLogs.add(
                    com.example.database.CloudDuplicateDeleteLogEntity(
                        channelId = channelId,
                        internalId = entity.internalId,
                        telegramMessageId = entity.telegramMessageId,
                        filename = entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = logStatus,
                        reason = reason,
                        timestamp = System.currentTimeMillis()
                    )
                )
            }

            // Re-verify DB shared-message safety right before hitting Telegram (guards concurrent uploads/links)
            val liveSharedMsgIds = if (unsharedMessageIds.isNotEmpty()) {
                val deletingIdSet = candidates.map { it.internalId }.toSet()
                unsharedMessageIds.chunked(500)
                    .flatMap { cloudFileDao.getActiveFilesByMessageIds(channelId, it) }
                    .filter { it.internalId !in deletingIdSet }
                    .map { it.telegramMessageId }
                    .toSet()
            } else emptySet()

            val verifiedToDeleteMsgIds = ArrayList<Long>(unsharedMessageIds.size)
            val runtimeSkippedShared = ArrayList<String>()
            for (msgId in unsharedMessageIds) {
                if (msgId in liveSharedMsgIds) {
                    entitiesByMsgId[msgId].orEmpty().forEach { e ->
                        runtimeSkippedShared.add(e.internalId)
                        auditLogs.add(
                            com.example.database.CloudDuplicateDeleteLogEntity(
                                channelId = channelId,
                                internalId = e.internalId,
                                telegramMessageId = msgId,
                                filename = e.originalFilename,
                                fileSize = e.fileSize,
                                status = "SKIPPED_SHARED",
                                reason = "Message became shared with another active file before delete",
                                timestamp = System.currentTimeMillis()
                            )
                        )
                    }
                    continue
                }
                // Check live cloud message existence where supported; detect already-deleted messages cleanly
                val freshCheck = tdLibGateway.getMessageFresh(channelId, msgId)
                val freshErrMsg = freshCheck.exceptionOrNull()?.message.orEmpty()
                val looksNotFound = freshErrMsg.contains("not found", ignoreCase = true) ||
                    freshErrMsg.contains("MESSAGE_ID_INVALID", ignoreCase = true) ||
                    freshErrMsg.contains("404", ignoreCase = true)
                if (freshCheck.isFailure && looksNotFound) {
                    entitiesByMsgId[msgId].orEmpty().forEach { entity ->
                        alreadyDeletedOnCloudIds.add(entity.internalId)
                        removeConfirmedEntity(
                            entity = entity,
                            logStatus = "ALREADY_DELETED_CLOUD",
                            reason = "Message was already deleted on Telegram"
                        )
                    }
                    continue
                }
                verifiedToDeleteMsgIds.add(msgId)
            }

            // Delete unshared Telegram messages in batches; only retry on explicit 429 rate limits
            suspend fun deleteBatchRespectingRateLimit(msgIds: List<Long>): Result<Unit> {
                var lastErr: Throwable? = null
                for (attempt in 1..3) {
                    val res = tdLibGateway.deleteMessages(channelId, msgIds)
                    if (res.isSuccess) return res
                    val err = res.exceptionOrNull() ?: IllegalStateException("Telegram deletion failed")
                    lastErr = err
                    val waitSec = com.example.telegram.TdLibRateLimitParser.parseRetryAfterSeconds(429, err.message)
                    // Avoid ambiguous retries for non-rate-limit errors; caller isolates per-message
                    if (waitSec != null && attempt < 3) {
                        delay(waitSec.coerceIn(1L, 30L) * 1000L)
                    } else {
                        break
                    }
                }
                return Result.failure(lastErr ?: IllegalStateException("Telegram deletion failed"))
            }

            verifiedToDeleteMsgIds.chunked(10).forEach { batchMsgIds ->
                val batchRes = deleteBatchRespectingRateLimit(batchMsgIds)
                if (batchRes.isSuccess) {
                    for (msgId in batchMsgIds) {
                        entitiesByMsgId[msgId].orEmpty().forEach {
                            removeConfirmedEntity(it, logStatus = "DELETED", reason = "Confirmed by Telegram")
                        }
                    }
                } else {
                    // Isolate individual failures so partial successes are recorded accurately
                    for (msgId in batchMsgIds) {
                        val singleRes = deleteBatchRespectingRateLimit(listOf(msgId))
                        if (singleRes.isSuccess) {
                            entitiesByMsgId[msgId].orEmpty().forEach {
                                removeConfirmedEntity(it, logStatus = "DELETED", reason = "Confirmed by Telegram")
                            }
                        } else {
                            val reason = singleRes.exceptionOrNull()?.message ?: "Telegram did not confirm deletion"
                            entitiesByMsgId[msgId].orEmpty().forEach { entity ->
                                failedItems[entity.internalId] = reason
                                auditLogs.add(
                                    com.example.database.CloudDuplicateDeleteLogEntity(
                                        channelId = channelId,
                                        internalId = entity.internalId,
                                        telegramMessageId = entity.telegramMessageId,
                                        filename = entity.originalFilename,
                                        fileSize = entity.fileSize,
                                        status = "FAILED",
                                        reason = reason,
                                        timestamp = System.currentTimeMillis()
                                    )
                                )
                            }
                        }
                    }
                }
            }

            if (auditLogs.isNotEmpty()) {
                runCatching { attachedDeleteLogDao?.insertAll(auditLogs) }
            }

            com.example.backup.CloudDuplicateDeleteSummary(
                deletedIds = confirmedDeletedIds,
                freedBytes = freedBytes,
                failedItems = failedItems,
                skippedSharedMessageIds = (plan.skippedSharedMessageIds + runtimeSkippedShared).distinct(),
                protectedLastCopyIds = plan.protectedLastCopyIds,
                alreadyDeletedOnCloudIds = alreadyDeletedOnCloudIds,
                sharedChannelWarning = sharedChannelWarning,
                channelId = channelId,
                verifiedAfterDelete = true
            )
        } finally {
            duplicateDeletionMutex.unlock()
        }
    }

    private suspend fun recordDeleteLogs(
        channelId: Long,
        entities: List<CloudFileEntity>,
        status: String,
        reason: String
    ) {
        val dao = attachedDeleteLogDao ?: return
        val now = System.currentTimeMillis()
        runCatching {
            dao.insertAll(
                entities.map { entity ->
                    com.example.database.CloudDuplicateDeleteLogEntity(
                        channelId = channelId,
                        internalId = entity.internalId,
                        telegramMessageId = entity.telegramMessageId,
                        filename = entity.originalFilename,
                        fileSize = entity.fileSize,
                        status = status,
                        reason = reason,
                        timestamp = now
                    )
                }
            )
        }
    }

    suspend fun deleteFiles(ids: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext Result.success(Unit)
        val entities = ids.chunked(500).flatMap { cloudFileDao.getFilesByIds(it) }
        val deletingIdSet = entities.map { it.internalId }.toSet()
        val channelId = settingsRepository.getSnapshot().selectedChannelId
        val candidateMessageIds = entities.map { it.telegramMessageId }.filter { it > 0L }.distinct()

        // Guard: never delete a Telegram message that another non-deleted kept row still references
        val sharedMessageIds = if (channelId != null && candidateMessageIds.isNotEmpty()) {
            candidateMessageIds.chunked(500)
                .flatMap { cloudFileDao.getActiveFilesByMessageIds(channelId, it) }
                .filter { it.internalId !in deletingIdSet }
                .map { it.telegramMessageId }
                .toSet()
        } else emptySet()

        val messageIdsToDelete = candidateMessageIds.filter { it !in sharedMessageIds }
        if (channelId != null && messageIdsToDelete.isNotEmpty()) {
            tdLibGateway.deleteMessages(channelId, messageIdsToDelete).onFailure {
                val rollbackPairs = entities.mapNotNull { e ->
                    if (e.telegramChannelId != 0L && e.telegramMessageId > 0L) e.telegramChannelId to e.telegramMessageId else null
                }
                tombstoneStore.unmarkCloudDeleted(internalIds = ids, channelMessagePairs = rollbackPairs)
                return@withContext Result.failure(it)
            }
        }

        // Write durable tombstones and remove local/DB records ONLY after Telegram confirms deletion
        val unsharedPairs = entities.mapNotNull { e ->
            if (e.telegramChannelId != 0L && e.telegramMessageId > 0L && e.telegramMessageId !in sharedMessageIds) {
                e.telegramChannelId to e.telegramMessageId
            } else null
        }
        tombstoneStore.markCloudDeleted(internalIds = ids, channelMessagePairs = unsharedPairs)

        entities.forEach { entity ->
            com.example.core.util.VerifiedMediaPathCache.invalidate(entity.localCachedPath)
            com.example.core.util.VerifiedMediaPathCache.invalidate(entity.thumbnailLocalPath)
            com.example.gallery.DeviceMediaThumbnailFetcher.invalidateCloudThumbnailsFor(
                context = context,
                internalId = entity.internalId,
                candidatePaths = listOf(entity.thumbnailLocalPath, entity.localCachedPath)
            )
            entity.localCachedPath?.let { runCatching { File(it).delete() } }
            entity.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
            cancelActiveDownload(entity.internalId)
        }
        ids.chunked(500).forEach { chunk ->
            cloudFileDao.deleteByIds(chunk)
            backupTrackedFileDao.clearCloudLinksForDeleted(chunk)
            attachedFingerprintDao?.deleteByIds(chunk)
        }
        Result.success(Unit)
    }

    suspend fun createFolder(
        name: String,
        parentFolderId: String? = null,
        colorHex: String = "#C9CCD6",
        publishToCloud: Boolean = true
    ): Result<VirtualFolderEntity> = withContext(Dispatchers.IO) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Folder name required"))
        val existing = virtualFolderDao.findByNameAndParent(trimmed, parentFolderId)
        if (existing != null) {
            return@withContext Result.success(existing)
        }
        val folder = VirtualFolderEntity(
            folderId = UUID.randomUUID().toString(),
            name = trimmed,
            parentFolderId = parentFolderId,
            createdAt = System.currentTimeMillis(),
            colorHex = colorHex
        )
        virtualFolderDao.upsert(folder)
        if (publishToCloud) {
            publishCloudIndexToTelegram()
        }
        Result.success(folder)
    }

    /**
     * Strict folder creation used by Gallery "Add to folder": blocks empty and
     * case-insensitive duplicate names, checks connectivity before publishing to Telegram,
     * and rolls back local insertion if the Telegram index message cannot be updated.
     */
    suspend fun createFolderStrict(
        name: String,
        parentFolderId: String? = null,
        colorHex: String = "#C9CCD6",
        publishToCloud: Boolean = true
    ): Result<VirtualFolderEntity> = withContext(Dispatchers.IO) {
        val existingFolders = virtualFolderDao.getAllFolders()
        val validationError = AddToFolderHelper.validateNewFolderName(
            rawName = name,
            existingFolders = existingFolders,
            parentFolderId = parentFolderId
        )
        if (validationError != null) {
            return@withContext Result.failure(IllegalArgumentException(validationError))
        }
        if (publishToCloud) {
            val channelId = settingsRepository.getSnapshot().selectedChannelId
            if (channelId != null && !networkMonitor.isOnline(wifiOnly = false)) {
                return@withContext Result.failure(
                    NetworkOfflineException("No internet connection. Connect and try again.")
                )
            }
        }
        val trimmed = name.trim()
        val folder = VirtualFolderEntity(
            folderId = UUID.randomUUID().toString(),
            name = trimmed,
            parentFolderId = parentFolderId,
            createdAt = System.currentTimeMillis(),
            colorHex = colorHex
        )
        virtualFolderDao.upsert(folder)
        if (publishToCloud && settingsRepository.getSnapshot().selectedChannelId != null) {
            val publishRes = publishCloudIndexToTelegramResult()
            if (publishRes.isFailure) {
                virtualFolderDao.deleteFolder(folder.folderId)
                return@withContext Result.failure(
                    publishRes.exceptionOrNull()
                        ?: IllegalStateException("Couldn't sync folder to Telegram")
                )
            }
        }
        Result.success(folder)
    }

    suspend fun renameFolder(
        folderId: String,
        newName: String
    ): Result<VirtualFolderEntity> = withContext(Dispatchers.IO) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Folder name required"))
        }
        val folder = virtualFolderDao.getAllFolders().find { it.folderId == folderId }
            ?: return@withContext Result.failure(IllegalArgumentException("Folder not found"))
        val duplicate = virtualFolderDao.findByNameAndParent(trimmed, folder.parentFolderId)
        if (duplicate != null && duplicate.folderId != folderId) {
            return@withContext Result.failure(IllegalArgumentException("A folder named \"$trimmed\" already exists"))
        }
        val updated = folder.copy(name = trimmed)
        virtualFolderDao.upsert(updated)
        publishCloudIndexToTelegram()
        Result.success(updated)
    }

    suspend fun updateFolderColor(
        folderId: String,
        colorId: String?
    ): Result<VirtualFolderEntity> = withContext(Dispatchers.IO) {
        val folder = virtualFolderDao.getAllFolders().find { it.folderId == folderId }
            ?: return@withContext Result.failure(IllegalArgumentException("Folder not found"))
        val normalizedColorId = FolderColorPalette.normalizeId(colorId)
        val updated = folder.copy(colorId = normalizedColorId)
        virtualFolderDao.upsert(updated)
        settingsRepository.setPendingCloudIndexPublish(true)
        publishCloudIndexToTelegramResult()
        Result.success(updated)
    }

    suspend fun ensureFolderHierarchy(
        pathSegments: List<String>,
        publishToCloud: Boolean = true,
        baseParentFolderId: String? = null
    ): VirtualFolderEntity? = withContext(Dispatchers.IO) {
        var parentId: String? = baseParentFolderId
        var currentFolder: VirtualFolderEntity? = null
        var createdAny = false
        for (rawSegment in pathSegments) {
            val segment = rawSegment.trim()
            if (segment.isEmpty()) continue
            val existing = virtualFolderDao.findByNameAndParent(segment, parentId)
            if (existing != null) {
                currentFolder = existing
                parentId = existing.folderId
            } else {
                val created = VirtualFolderEntity(
                    folderId = UUID.randomUUID().toString(),
                    name = segment,
                    parentFolderId = parentId,
                    createdAt = System.currentTimeMillis(),
                    colorHex = "#C9CCD6"
                )
                virtualFolderDao.upsert(created)
                currentFolder = created
                parentId = created.folderId
                createdAny = true
            }
        }
        if (createdAny && publishToCloud) {
            publishCloudIndexToTelegram()
        }
        currentFolder
    }

    suspend fun moveFoldersToFolder(folderIds: List<String>, targetParentFolderId: String?): Result<Unit> =
        withContext(Dispatchers.IO) {
            val distinctIds = folderIds.distinct()
            if (distinctIds.isEmpty()) return@withContext Result.success(Unit)
            val allFolders = virtualFolderDao.getAllFolders().associateBy { it.folderId }
            val movingSet = distinctIds.toSet()

            // Guard against moving a folder into itself or any of its descendants
            var cursor = targetParentFolderId
            val visited = mutableSetOf<String>()
            while (cursor != null && visited.add(cursor)) {
                if (cursor in movingSet) {
                    return@withContext Result.failure(
                        IllegalArgumentException("Cannot move a folder into itself or a subfolder.")
                    )
                }
                cursor = allFolders[cursor]?.parentFolderId
            }

            var movedAny = false
            for (folderId in distinctIds) {
                val folder = allFolders[folderId] ?: continue
                if (folder.parentFolderId != targetParentFolderId) {
                    virtualFolderDao.upsert(folder.copy(parentFolderId = targetParentFolderId))
                    movedAny = true
                }
            }
            if (movedAny) {
                publishCloudIndexToTelegram()
            }
            Result.success(Unit)
        }

    suspend fun deleteFoldersBulk(folderIds: List<String>): Result<Unit> = withContext(Dispatchers.IO) {
        if (folderIds.isEmpty()) return@withContext Result.success(Unit)
        val allFolders = virtualFolderDao.getAllFolders()
        val toDelete = linkedSetOf<String>()
        val queue = ArrayDeque<String>()
        folderIds.forEach { id ->
            if (toDelete.add(id)) queue.add(id)
        }
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            allFolders.filter { it.parentFolderId == current }.forEach { child ->
                if (toDelete.add(child.folderId)) {
                    queue.add(child.folderId)
                }
            }
        }

        val channelId = settingsRepository.getSnapshot().selectedChannelId
        if (channelId != null) {
            val affectedFiles = cloudFileDao.getAllFilesForChannel(channelId)
                .filter { it.folderId in toDelete && !it.isDeleted }
            if (affectedFiles.isNotEmpty()) {
                val now = System.currentTimeMillis()
                val trashed = affectedFiles.map {
                    it.copy(
                        folderId = null,
                        isDeleted = true,
                        deletedAt = now
                    )
                }
                cloudFileDao.upsertAll(trashed)
                val pairs = affectedFiles.mapNotNull { file ->
                    if (file.telegramChannelId != 0L && file.telegramMessageId > 0L) {
                        file.telegramChannelId to file.telegramMessageId
                    } else null
                }
                tombstoneStore.markCloudDeleted(
                    internalIds = affectedFiles.map { it.internalId },
                    channelMessagePairs = pairs
                )
                trashed.forEach { updated ->
                    runCatching { syncFileCaptionToTelegram(updated) }
                }
            }
        }

        toDelete.forEach { virtualFolderDao.deleteFolder(it) }
        publishCloudIndexToTelegram()
        Result.success(Unit)
    }

    suspend fun deleteFolder(folderId: String): Result<Unit> = deleteFoldersBulk(listOf(folderId))

    suspend fun createAlbum(name: String, initialFileIds: List<String> = emptyList()): Result<PhotoAlbumEntity> =
        withContext(Dispatchers.IO) {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Album name required"))
            val album = PhotoAlbumEntity(
                albumId = UUID.randomUUID().toString(),
                name = trimmed,
                coverFileId = initialFileIds.firstOrNull(),
                createdAt = System.currentTimeMillis()
            )
            photoAlbumDao.upsert(album)
            if (initialFileIds.isNotEmpty()) {
                assignFilesToAlbum(initialFileIds, album.albumId)
            }
            publishCloudIndexToTelegram()
            Result.success(album)
        }

    suspend fun deleteAlbum(albumId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
        if (channelId != null) {
            val filesInAlbum = cloudFileDao.getAllFilesForChannel(channelId).filter { it.albumId == albumId }
            assignFilesToAlbum(filesInAlbum.map { it.internalId }, null)
        }
        photoAlbumDao.deleteAlbum(albumId)
        publishCloudIndexToTelegram()
        Result.success(Unit)
    }

    suspend fun retryFailedUpload(uploadId: String): Result<Int> {
        pausedUploadIds.remove(uploadId)
        val pending = pendingUploadDao.findById(uploadId)
            ?: pendingUploadDao.getActionableUploads().find { it.uploadId == uploadId }
        if (pending == null) {
            val rec = transferRecordDao.findById("up_$uploadId")
            val cloudLocal = cloudFileDao.getFileById(uploadId)?.takeIf { !it.isCloudBackedUp }
            val recoveredPath = cloudLocal?.localCachedPath?.takeIf { File(it).let { f -> f.exists() && f.length() > 0L } }
                ?: rec?.localOutputPath?.takeIf { File(it).let { f -> f.exists() && f.length() > 0L } }
            val recoveredUri = recoveredPath?.let { Uri.fromFile(File(it)).toString() }
                ?: rec?.sourceUri?.takeIf { it.isNotBlank() }
                ?: return Result.failure(
                    IllegalArgumentException(rec?.errorMessage ?: "Upload source no longer accessible on device")
                )
            val fileName = cloudLocal?.originalFilename ?: rec?.fileName ?: "Upload"
            val mimeType = cloudLocal?.mimeType ?: rec?.mimeType ?: "application/octet-stream"
            val sizeBytes = recoveredPath?.let { File(it).length() }
                ?: cloudLocal?.fileSize
                ?: rec?.totalBytes
                ?: 0L
            pendingUploadDao.upsert(
                PendingUploadEntity(
                    uploadId = uploadId,
                    sourceUri = recoveredUri,
                    stagedFilePath = recoveredPath.orEmpty(),
                    thumbnailPath = cloudLocal?.thumbnailLocalPath,
                    originalFilename = fileName,
                    mimeType = mimeType,
                    fileSize = sizeBytes,
                    sha256Hash = cloudLocal?.sha256Hash.orEmpty(),
                    folderId = cloudLocal?.folderId,
                    relativePath = cloudLocal?.relativePath,
                    albumId = cloudLocal?.albumId,
                    mediaWidth = cloudLocal?.mediaWidth ?: 0,
                    mediaHeight = cloudLocal?.mediaHeight ?: 0,
                    durationSeconds = cloudLocal?.durationSeconds ?: 0,
                    status = SyncStatus.PENDING.name
                )
            )
            if (rec != null) {
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            return processPendingUploads()
        }
        pendingUploadDao.upsert(pending.copy(status = SyncStatus.PENDING.name, lastError = null))
        transferRecordDao.findById("up_$uploadId")?.let { rec ->
            transferRecordDao.upsert(
                rec.copy(
                    status = TransferStatus.PENDING.name,
                    errorMessage = null,
                    speedBytesPerSec = 0L,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        backupTrackedFileDao.findByPendingUploadId(uploadId)?.let { tracked ->
            backupTrackedFileDao.upsert(
                tracked.copy(
                    status = BackupFileStatus.QUEUED.name,
                    lastError = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }
        return processPendingUploads()
    }

    suspend fun retryAllFailedUploads(): Result<Int> = withContext(Dispatchers.IO) {
        val actionable = pendingUploadDao.getActionableUploads()
            .filter { it.status == SyncStatus.FAILED.name }
        for (pending in actionable) {
            pendingUploadDao.upsert(pending.copy(status = SyncStatus.PENDING.name, lastError = null))
            transferRecordDao.findById("up_${pending.uploadId}")?.let { rec ->
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        errorMessage = null,
                        speedBytesPerSec = 0L,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
            backupTrackedFileDao.findByPendingUploadId(pending.uploadId)?.let { tracked ->
                backupTrackedFileDao.upsert(
                    tracked.copy(
                        status = BackupFileStatus.QUEUED.name,
                        lastError = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
        processPendingUploads()
    }

    suspend fun cancelPendingUpload(uploadId: String) = withContext(Dispatchers.IO) {
        pausedUploadIds.remove(uploadId)
        activeUploadIds.remove(uploadId)
        val activeMeta = activeUploadCancelMeta.remove(uploadId)
        if (activeMeta != null) {
            runCatching {
                tdLibGateway.cancelUploadFile(activeMeta.chatId, activeMeta.tempMessageId, activeMeta.fileId)
            }
        }
        activeUploadJobs.remove(uploadId)?.cancel()

        val pending = pendingUploadDao.findById(uploadId)
            ?: pendingUploadDao.getActionableUploads().find { it.uploadId == uploadId }
        val existingRecord = transferRecordDao.findById("up_$uploadId")
        val now = System.currentTimeMillis()
        if (pending != null || existingRecord != null) {
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = "up_$uploadId",
                    fileInternalId = pending?.uploadId ?: existingRecord?.fileInternalId,
                    fileName = pending?.originalFilename ?: existingRecord?.fileName ?: "Upload",
                    mimeType = pending?.mimeType ?: existingRecord?.mimeType ?: "application/octet-stream",
                    direction = TransferDirection.UPLOAD.name,
                    totalBytes = pending?.fileSize ?: existingRecord?.totalBytes ?: 0L,
                    transferredBytes = pending?.bytesUploaded ?: existingRecord?.transferredBytes ?: 0L,
                    speedBytesPerSec = 0L,
                    status = TransferStatus.CANCELLED.name,
                    errorMessage = null,
                    createdAt = pending?.createdAt ?: existingRecord?.createdAt ?: now,
                    updatedAt = now
                )
            )
        }
        speedTracker.remove("up_$uploadId")
        clearActiveUploadProgress(uploadId, pending?.telegramFileId)
        if (pending != null) cleanupPendingTempArtifacts(pending)
        pendingUploadDao.deleteById(uploadId)
        backupTrackedFileDao.findByPendingUploadId(uploadId)?.let { tracked ->
            backupTrackedFileDao.upsert(
                tracked.copy(
                    pendingUploadId = null,
                    status = BackupFileStatus.DETECTED.name,
                    updatedAt = now
                )
            )
        }
    }

    suspend fun cancelTransfer(transferId: String) = withContext(Dispatchers.IO) {
        if (transferId.startsWith("up_")) {
            cancelPendingUpload(transferId.removePrefix("up_"))
        } else if (transferId.startsWith("dl_")) {
            val rec = transferRecordDao.findById(transferId)
            val internalId = rec?.fileInternalId ?: transferId.removePrefix("dl_")
            cancelActiveDownload(internalId)
            if (rec != null && rec.transferId != "dl_$internalId") {
                transferRecordDao.upsert(
                    rec.copy(
                        speedBytesPerSec = 0L,
                        status = TransferStatus.CANCELLED.name,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    /**
     * Permanently deletes selected transfer entries from the queue and database,
     * cancelling active jobs and cleaning up staged artifacts so deleted items never reappear.
     */
    suspend fun deleteTransfers(transferIds: List<String>): Int = withContext(Dispatchers.IO) {
        val uniqueIds = transferIds.filter { it.isNotBlank() }.distinct()
        var deletedCount = 0
        for (transferId in uniqueIds) {
            if (transferId.startsWith("up_")) {
                val uploadId = transferId.removePrefix("up_")
                pausedUploadIds.remove(uploadId)
                activeUploadIds.remove(uploadId)
                speedTracker.remove(transferId)
                val pending = pendingUploadDao.findById(uploadId)
                if (pending != null) {
                    cleanupPendingTempArtifacts(pending)
                    pendingUploadDao.deleteById(uploadId)
                }
                clearActiveUploadProgress(uploadId, pending?.telegramFileId)
                transferRecordDao.deleteById(transferId)
                deletedCount++
            } else {
                val rec = transferRecordDao.findById(transferId)
                val internalId = rec?.fileInternalId ?: transferId.removePrefix("dl_")
                cancelActiveDownload(internalId)
                speedTracker.remove(transferId)
                trackedDownloadIds.remove(internalId)
                transferRecordDao.deleteById(transferId)
                if (transferId != "dl_$internalId") {
                    transferRecordDao.deleteById("dl_$internalId")
                }
                deletedCount++
            }
        }
        deletedCount
    }

    /**
     * Re-enqueues selected download transfers into the central Transfer Manager,
     * deduplicating already active jobs and preserving original filename & intent.
     */
    suspend fun redownloadTransfers(transferIds: List<String>): EnqueueDownloadResult = withContext(Dispatchers.IO) {
        val internalIds = mutableListOf<String>()
        for (transferId in transferIds.distinct()) {
            if (transferId.startsWith("up_")) continue
            val rec = transferRecordDao.findById(transferId)
            val internalId = rec?.fileInternalId?.takeIf { it.isNotBlank() }
                ?: transferId.removePrefix("dl_").takeIf { it.isNotBlank() }
                ?: continue
            internalIds.add(internalId)
        }
        enqueueDownloads(
            internalIds = internalIds.distinct(),
            exportToGallery = false,
            pinOffline = true
        )
    }

    suspend fun retryTransfer(transferId: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (transferId.startsWith("up_")) {
            val uploadId = transferId.removePrefix("up_")
            pausedUploadIds.remove(uploadId)
            retryFailedUpload(uploadId).map { }
        } else {
            val rec = transferRecordDao.findById(transferId)
            val internalId = rec?.fileInternalId ?: transferId.removePrefix("dl_")
            val intent = getDownloadIntent(internalId)
            val pinOffline = intent != INTENT_GALLERY
            val exportGallery = intent == INTENT_GALLERY || intent == INTENT_BOTH
            enqueueDownloads(
                internalIds = listOf(internalId),
                exportToGallery = exportGallery,
                pinOffline = pinOffline
            )
            Result.success(Unit)
        }
    }

    suspend fun pauseTransfer(transferId: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (transferId.startsWith("up_")) {
            val uploadId = transferId.removePrefix("up_")
            pausedUploadIds.add(uploadId)
            speedTracker.remove(transferId)
            val pending = pendingUploadDao.findById(uploadId)
            val existingRec = transferRecordDao.findById(transferId)
            val keptBytes = maxOf(pending?.bytesUploaded ?: 0L, existingRec?.transferredBytes ?: 0L)
            if (pending != null) {
                pendingUploadDao.upsert(
                    pending.copy(
                        bytesUploaded = keptBytes.coerceAtMost(pending.fileSize.coerceAtLeast(keptBytes)),
                        status = SyncStatus.PENDING.name,
                        lastError = null
                    )
                )
            }
            if (pending != null || existingRec != null) {
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = transferId,
                        fileInternalId = pending?.uploadId ?: existingRec?.fileInternalId,
                        fileName = pending?.originalFilename ?: existingRec?.fileName ?: "Upload",
                        mimeType = pending?.mimeType ?: existingRec?.mimeType ?: "application/octet-stream",
                        direction = TransferDirection.UPLOAD.name,
                        totalBytes = pending?.fileSize ?: existingRec?.totalBytes ?: 0L,
                        transferredBytes = keptBytes,
                        speedBytesPerSec = 0L,
                        status = TransferStatus.PAUSED.name,
                        errorMessage = null,
                        createdAt = pending?.createdAt ?: existingRec?.createdAt ?: now,
                        updatedAt = now
                    )
                )
            }
            clearActiveUploadProgress(uploadId, pending?.telegramFileId)
            val cancelMeta = activeUploadCancelMeta.remove(uploadId)
            if (cancelMeta != null) {
                runCatching {
                    tdLibGateway.cancelUploadFile(cancelMeta.chatId, cancelMeta.tempMessageId, cancelMeta.fileId)
                }
            }
            activeUploadJobs.remove(uploadId)?.cancel()
        } else if (transferId.startsWith("dl_")) {
            val rec = transferRecordDao.findById(transferId)
            val internalId = rec?.fileInternalId ?: transferId.removePrefix("dl_")
            if (rec != null) {
                transferRecordDao.upsert(
                    rec.copy(
                        speedBytesPerSec = 0L,
                        status = TransferStatus.PAUSED.name,
                        errorMessage = null,
                        updatedAt = now
                    )
                )
            }
            speedTracker.remove(transferId)
            downloadDbThrottleMs.remove(transferId)
            trackedDownloadIds.remove(internalId)
            val fileId = activeDownloadFileIds.remove(internalId)
            if (fileId != null) {
                downloadFileIdToInternalId.remove(fileId)
                transferCoordinator.cancelFullDownloadIfNoStream(
                    tdLibGateway = tdLibGateway,
                    fileId = fileId,
                    deleteIncompleteFile = false
                )
                val current = _activeDownloadProgress.value.toMutableMap()
                current.remove(fileId)
                _activeDownloadProgress.value = current
            }
            activeDownloadJobs.remove(internalId)?.cancel()
            inFlightDownloads.remove(internalId)?.complete(
                Result.failure(CancellationException("Download paused"))
            )
        }
    }

    suspend fun resumeTransfer(transferId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (transferId.startsWith("up_")) {
            val uploadId = transferId.removePrefix("up_")
            pausedUploadIds.remove(uploadId)
            val pending = pendingUploadDao.findById(uploadId)
            if (pending != null) {
                pendingUploadDao.upsert(pending.copy(status = SyncStatus.PENDING.name, lastError = null))
            }
            transferRecordDao.findById(transferId)?.let { rec ->
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        speedBytesPerSec = 0L,
                        errorMessage = null,
                        updatedAt = now
                    )
                )
            }
            processPendingUploads().map { }
        } else if (transferId.startsWith("dl_")) {
            val rec = transferRecordDao.findById(transferId)
            val internalId = rec?.fileInternalId ?: transferId.removePrefix("dl_")
            val intent = getDownloadIntent(internalId)
            val pinOffline = intent != INTENT_GALLERY
            val exportGallery = intent == INTENT_GALLERY || intent == INTENT_BOTH
            enqueueDownloads(
                internalIds = listOf(internalId),
                exportToGallery = exportGallery,
                pinOffline = pinOffline
            )
            Result.success(Unit)
        } else {
            Result.success(Unit)
        }
    }

    suspend fun pauseAllTransfers() = withContext(Dispatchers.IO) {
        val pendingActive = pendingUploadDao.getActionableUploads()
            .filter { it.status == SyncStatus.UPLOADING.name }
        for (item in pendingActive) {
            pauseTransfer("up_${item.uploadId}")
        }
        val records = transferRecordDao.getAllTransfers()
            .filter {
                it.status == TransferStatus.ACTIVE.name ||
                    it.status == TransferStatus.INITIALIZING.name
            }
        for (rec in records) {
            pauseTransfer(rec.transferId)
        }
    }

    suspend fun resumeAllTransfers(): Result<Unit> = withContext(Dispatchers.IO) {
        val paused = transferRecordDao.getAllTransfers()
            .filter { it.status == TransferStatus.PAUSED.name }
        var hasPausedUpload = false
        val downloadIdsToResume = mutableListOf<String>()
        for (rec in paused) {
            if (rec.direction == TransferDirection.UPLOAD.name && rec.transferId.startsWith("up_")) {
                val uploadId = rec.transferId.removePrefix("up_")
                pausedUploadIds.remove(uploadId)
                pendingUploadDao.findById(uploadId)?.let { p ->
                    pendingUploadDao.upsert(p.copy(status = SyncStatus.PENDING.name, lastError = null))
                }
                transferRecordDao.upsert(
                    rec.copy(
                        status = TransferStatus.PENDING.name,
                        speedBytesPerSec = 0L,
                        errorMessage = null,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                hasPausedUpload = true
            } else if (rec.direction == TransferDirection.DOWNLOAD.name && rec.transferId.startsWith("dl_")) {
                val internalId = rec.fileInternalId ?: rec.transferId.removePrefix("dl_")
                downloadIdsToResume.add(internalId)
            }
        }
        if (downloadIdsToResume.isNotEmpty()) {
            for (internalId in downloadIdsToResume) {
                resumeTransfer("dl_$internalId")
            }
        }
        if (hasPausedUpload) {
            processPendingUploads().map { }
        } else {
            Result.success(Unit)
        }
    }

    private fun coilCacheDir(): File = File(context.cacheDir, "coil_image_cache")

    private fun computeDirectorySizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        return runCatching {
            dir.walkTopDown()
                .filter { it.isFile && it.name != ".nomedia" }
                .sumOf { it.length() }
        }.getOrDefault(0L)
    }

    private fun isProtectedFromCacheEviction(entity: CloudFileEntity): Boolean {
        if (entity.isOfflinePinned) return true
        if (entity.internalId == activeAudioStreamInternalId) return true
        if (entity.internalId == activeVideoStreamInternalId) return true
        if (activeDownloadJobs.containsKey(entity.internalId)) return true
        return false
    }

    private suspend fun getCacheSizeBytesInternal(): Long {
        val cacheDirs = listOf(
            viewTempDir,
            viewerImageCacheDir,
            vaultDecryptedTempDir,
            legacyCacheDir,
            coilCacheDir(),
            thumbDir
        )
        var total = 0L
        val countedRoots = mutableListOf<String>()
        for (dir in cacheDirs) {
            total += computeDirectorySizeBytes(dir)
            runCatching { dir.canonicalPath }.getOrNull()?.let { countedRoots.add(it) }
        }
        val offlineRoot = runCatching { offlineDir.canonicalPath }.getOrNull() ?: offlineDir.absolutePath
        val evictable = cloudFileDao.getEvictableCachedFiles()
        for (entity in evictable) {
            if (entity.isOfflinePinned) continue
            val path = entity.localCachedPath ?: continue
            val file = File(path)
            if (!file.exists() || !file.isFile) continue
            val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
            if (canonical.startsWith(offlineRoot)) continue
            if (countedRoots.none { canonical.startsWith(it) }) {
                total += file.length()
            }
        }
        return total.coerceAtLeast(0L)
    }

    suspend fun getCacheSizeBytes(): Long = withContext(Dispatchers.IO) {
        getCacheSizeBytesInternal()
    }

    suspend fun clearNonPinnedCache(): Long = withContext(Dispatchers.IO) {
        cacheMaintenanceMutex.withLock {
            var freed = 0L
            val offlineRoot = runCatching { offlineDir.canonicalPath }.getOrNull() ?: offlineDir.absolutePath
            val evictable = cloudFileDao.getEvictableCachedFiles()
            for (entity in evictable) {
                if (isProtectedFromCacheEviction(entity)) continue
                val path = entity.localCachedPath
                if (!path.isNullOrBlank()) {
                    val file = File(path)
                    val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
                    if (file.exists() && !canonical.startsWith(offlineRoot)) {
                        val len = file.length()
                        if (runCatching { file.delete() }.getOrDefault(false)) {
                            freed += len
                        }
                    }
                    cloudFileDao.updateLocalCachePath(entity.internalId, null, null)
                }
                val tdId = entity.telegramFileId
                if (tdId != null && tdId != activeVideoStreamTdLibFileId) {
                    runCatching { tdLibGateway.deleteTdLibFile(tdId) }
                }
            }

            fun deleteDirectoryFiles(dir: File, keepJournal: Boolean = false) {
                if (!dir.exists()) return
                dir.listFiles()?.forEach { child ->
                    if (child.isDirectory) {
                        deleteDirectoryFiles(child, keepJournal = keepJournal)
                        if (child.listFiles().isNullOrEmpty()) {
                            runCatching { child.delete() }
                        }
                    } else if (child.isFile && child.name != ".nomedia" && !(keepJournal && child.name == "journal")) {
                        val len = child.length()
                        if (runCatching { child.delete() }.getOrDefault(false)) {
                            freed += len
                        }
                    }
                }
            }

            deleteDirectoryFiles(viewTempDir)
            deleteDirectoryFiles(viewerImageCacheDir)
            deleteDirectoryFiles(vaultDecryptedTempDir)
            if (legacyCacheDir.exists()) {
                deleteDirectoryFiles(legacyCacheDir)
            }
            deleteDirectoryFiles(thumbDir)
            CloudHiddenFilter.ensureNoMediaFile(thumbDir)
            deleteDirectoryFiles(coilCacheDir(), keepJournal = true)
            cleanupOrphanedUploadTempFiles()
            freed.coerceAtLeast(0L)
        }
    }

    /**
     * Trims only the cloud thumbnail cache directory (`vault_thumbs`) when it exceeds [maxBytes],
     * removing oldest thumbnails first without touching offline-pinned media or user files.
     */
    suspend fun evictThumbnailsIfExceedsCap(maxBytes: Long = 384L * 1024L * 1024L): Long = withContext(Dispatchers.IO) {
        if (maxBytes <= 0L || !thumbDir.exists()) return@withContext 0L
        cacheMaintenanceMutex.withLock {
            val files = runCatching {
                thumbDir.listFiles()?.filter { it.isFile && it.name != ".nomedia" }.orEmpty()
            }.getOrDefault(emptyList())
            var total = files.sumOf { it.length().coerceAtLeast(0L) }
            if (total <= maxBytes) return@withLock 0L
            var freed = 0L
            for (file in files.sortedBy { it.lastModified() }) {
                if (total <= maxBytes) break
                val len = file.length().coerceAtLeast(0L)
                if (runCatching { file.delete() }.getOrDefault(false)) {
                    total -= len
                    freed += len
                }
            }
            freed.coerceAtLeast(0L)
        }
    }

    suspend fun evictCacheIfExceedsLimit(maxSizeMbOverride: Int? = null): Long = withContext(Dispatchers.IO) {
        cacheMaintenanceMutex.withLock {
            val targetMb = (maxSizeMbOverride ?: settingsRepository.getSnapshot().maxCacheSizeMb)
                .coerceIn(128, 2048)
            val maxBytes = targetMb.toLong() * 1024L * 1024L
            var currentSize = getCacheSizeBytesInternal()
            if (currentSize <= maxBytes) return@withLock 0L

            var freed = 0L
            val offlineRoot = runCatching { offlineDir.canonicalPath }.getOrNull() ?: offlineDir.absolutePath

            // Stage 1: Evict oldest viewed non-pinned DB cached media files
            val evictable = cloudFileDao.getEvictableCachedFiles()
            for (entity in evictable) {
                if (currentSize <= maxBytes) break
                if (isProtectedFromCacheEviction(entity)) continue
                val path = entity.localCachedPath ?: continue
                val f = File(path)
                val canonical = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                if (f.exists() && !canonical.startsWith(offlineRoot)) {
                    val len = f.length()
                    if (runCatching { f.delete() }.getOrDefault(false)) {
                        currentSize -= len
                        freed += len
                    }
                }
                cloudFileDao.updateLocalCachePath(entity.internalId, null, null)
                val tdId = entity.telegramFileId
                if (tdId != null && tdId != activeVideoStreamTdLibFileId) {
                    runCatching { tdLibGateway.deleteTdLibFile(tdId) }
                }
            }

            // Stage 2: Evict oldest files in disposable temp/viewer/legacy/coil/thumb directories
            fun collectEvictableFiles(dir: File, keepJournal: Boolean): List<File> {
                if (!dir.exists()) return emptyList()
                return runCatching {
                    dir.walkTopDown()
                        .filter { it.isFile && it.name != ".nomedia" && !(keepJournal && it.name == "journal") }
                        .toList()
                }.getOrDefault(emptyList())
            }

            val stageDirs = listOf(
                collectEvictableFiles(viewerImageCacheDir, keepJournal = false),
                collectEvictableFiles(viewTempDir, keepJournal = false),
                collectEvictableFiles(vaultDecryptedTempDir, keepJournal = false),
                collectEvictableFiles(legacyCacheDir, keepJournal = false),
                collectEvictableFiles(coilCacheDir(), keepJournal = true),
                collectEvictableFiles(thumbDir, keepJournal = false)
            )
            for (stageFiles in stageDirs) {
                if (currentSize <= maxBytes) break
                val sortedOldest = stageFiles.sortedBy { it.lastModified() }
                for (file in sortedOldest) {
                    if (currentSize <= maxBytes) break
                    val len = file.length()
                    if (runCatching { file.delete() }.getOrDefault(false)) {
                        currentSize -= len
                        freed += len
                    }
                }
            }
            freed.coerceAtLeast(0L)
        }
    }

    suspend fun syncFileCaptionToTelegram(entity: CloudFileEntity): Result<Unit> {
        val foldersMap = virtualFolderDao.getAllFolders().associateBy { it.folderId }
        val albumsMap = photoAlbumDao.getAllAlbums().associateBy { it.albumId }
        return syncFileCaptionToTelegramCached(entity, foldersMap, albumsMap)
    }

    suspend fun syncFileCaptionToTelegramCached(
        entity: CloudFileEntity,
        foldersMap: Map<String, VirtualFolderEntity>,
        albumsMap: Map<String, PhotoAlbumEntity>
    ): Result<Unit> {
        val payload = FileMetadataPayload(
            internalId = entity.internalId,
            originalFilename = entity.originalFilename,
            mimeType = entity.mimeType,
            fileSize = entity.fileSize,
            sha256Hash = entity.sha256Hash,
            uploadTimestamp = entity.uploadTimestamp,
            folderId = entity.folderId,
            folderName = entity.folderId?.let { foldersMap[it]?.name },
            relativePath = entity.relativePath,
            albumId = entity.albumId,
            albumName = entity.albumId?.let { albumsMap[it]?.name },
            mediaWidth = entity.mediaWidth,
            mediaHeight = entity.mediaHeight,
            durationSeconds = entity.durationSeconds,
            isFavorite = entity.isFavorite,
            isDeleted = entity.isDeleted,
            deletedAt = entity.deletedAt,
            isVaultLocked = entity.isVaultLocked,
            isClientEncrypted = entity.isClientEncrypted,
            versionNumber = entity.versionNumber,
            aiLabels = entity.aiLabels,
            capturedTimestamp = MediaViewerMetadataHelper.extractCapturedTimestampMs(entity.exifSummary)
        )
        return tdLibGateway.editMessageCaption(
            chatId = entity.telegramChannelId,
            messageId = entity.telegramMessageId,
            newCaption = CloudMetadataCodec.encodeFileCaption(payload)
        )
    }

    suspend fun publishCloudIndexToTelegram() {
        publishCloudIndexToTelegramResult()
    }

    suspend fun flushPendingCloudIndexIfNeeded(): Result<Unit> {
        if (!settingsRepository.getSnapshot().pendingCloudIndexPublish) {
            return Result.success(Unit)
        }
        return publishCloudIndexToTelegramResult()
    }

    private suspend fun publishCloudIndexToTelegramResult(): Result<Unit> = indexPublishMutex.withLock {
        val channelId = settingsRepository.getSnapshot().selectedChannelId
            ?: return@withLock Result.success(Unit)
        if (!networkMonitor.isOnline(wifiOnly = false)) {
            settingsRepository.setPendingCloudIndexPublish(true)
            return@withLock Result.failure(NetworkOfflineException("Offline — index changes queued to sync"))
        }
        val folders = virtualFolderDao.getAllFolders()
        val albums = photoAlbumDao.getAllAlbums()
        val indexText = CloudMetadataCodec.encodeIndexMessage(folders, albums)

        val existingIndexMsgId = folders.firstOrNull { it.telegramIndexMessageId != null }?.telegramIndexMessageId
            ?: albums.firstOrNull { it.telegramIndexMessageId != null }?.telegramIndexMessageId

        if (existingIndexMsgId != null) {
            val editRes = tdLibGateway.editTextMessage(channelId, existingIndexMsgId, indexText)
            if (editRes.isSuccess) {
                settingsRepository.setPendingCloudIndexPublish(false)
                return@withLock Result.success(Unit)
            }
        }

        val sentRes = tdLibGateway.uploadTextMessage(channelId, indexText)
        val sent = sentRes.getOrElse { err ->
            settingsRepository.setPendingCloudIndexPublish(true)
            return@withLock Result.failure(err)
        }
        if (folders.isNotEmpty()) {
            virtualFolderDao.upsertAll(folders.map { it.copy(telegramIndexMessageId = sent.messageId) })
        }
        if (albums.isNotEmpty()) {
            photoAlbumDao.upsertAll(albums.map { it.copy(telegramIndexMessageId = sent.messageId) })
        }
        settingsRepository.setPendingCloudIndexPublish(false)
        Result.success(Unit)
    }

    suspend fun ingestRemoteChannelMessage(record: TelegramMessageRecord) {
        val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(record.caption)
        if (indexSnapshot != null) {
            val hasPendingLocal = settingsRepository.getSnapshot().pendingCloudIndexPublish
            val existingById = if (hasPendingLocal) {
                virtualFolderDao.getAllFolders().associateBy { it.folderId }
            } else emptyMap()
            val folders = indexSnapshot.folders
                .filterNot { CloudHiddenFilter.isHiddenDotEntry(it.name) }
                .map {
                    val localExisting = existingById[it.folderId]
                    if (hasPendingLocal && localExisting != null) {
                        localExisting.copy(telegramIndexMessageId = record.messageId)
                    } else {
                        VirtualFolderEntity(
                            folderId = it.folderId,
                            name = it.name,
                            parentFolderId = it.parentFolderId,
                            createdAt = it.createdAt,
                            colorHex = it.colorHex,
                            telegramIndexMessageId = record.messageId,
                            colorId = FolderColorPalette.normalizeId(it.colorId)
                        )
                    }
                }
            val albums = indexSnapshot.albums.map {
                PhotoAlbumEntity(
                    albumId = it.albumId,
                    name = it.name,
                    coverFileId = it.coverFileId,
                    createdAt = it.createdAt,
                    telegramIndexMessageId = record.messageId
                )
            }
            if (folders.isNotEmpty()) virtualFolderDao.upsertAll(folders)
            if (albums.isNotEmpty()) photoAlbumDao.upsertAll(albums)
            return
        }

        if (record.fileId == null && record.remoteFileId == null) return

        val meta = CloudMetadataCodec.decodeFileCaption(record.caption)
        val existingByMsg = cloudFileDao.findByMessageId(record.chatId, record.messageId)
        val preferredId = meta?.internalId ?: existingByMsg?.internalId
        if (tombstoneStore.isCloudDeleted(preferredId, record.chatId, record.messageId)) {
            return
        }
        val existingOwnerById = preferredId?.let { cloudFileDao.getFileById(it) }
        val internalId = MediaIdentityUtils.resolveUniqueInternalId(
            preferredId = preferredId,
            channelId = record.chatId,
            messageId = record.messageId,
            existingOwner = existingOwnerById
        )

        if (tombstoneStore.isCloudDeleted(internalId, record.chatId, record.messageId)) {
            return
        }

        if (existingByMsg != null && existingByMsg.internalId != internalId) {
            cloudFileDao.deleteByIds(listOf(existingByMsg.internalId))
        }
        val existing = existingByMsg ?: cloudFileDao.getFileById(internalId)?.takeIf {
            it.telegramChannelId == record.chatId && it.telegramMessageId == record.messageId
        }

        val resolvedFilename = meta?.originalFilename ?: record.fileName ?: "file_${record.messageId}"
        val rawMime = meta?.mimeType ?: record.mimeType ?: "application/octet-stream"
        val resolvedMime = CloudHiddenFilter.inferMimeType(mimeType = rawMime, fileName = resolvedFilename)
        val resolvedSize = (meta?.fileSize?.takeIf { it > 0L })
            ?: record.fileSize.takeIf { it > 0L }
            ?: existing?.fileSize
            ?: 0L
        val resolvedSha = meta?.sha256Hash?.takeIf { it.isNotBlank() } ?: existing?.sha256Hash.orEmpty()
        val resolvedVersion = meta?.versionNumber ?: existing?.versionNumber ?: 1
        val resolvedRelPath = meta?.relativePath ?: existing?.relativePath

        if (CloudHiddenFilter.isHiddenDotEntry(resolvedFilename, resolvedRelPath)) {
            return
        }

        val contentChanged = existing != null && MediaIdentityUtils.hasContentIdentityChanged(
            old = existing,
            newSize = resolvedSize,
            newSha256 = resolvedSha,
            newVersion = resolvedVersion,
            newMessageId = record.messageId
        )
        if (contentChanged) {
            existing?.localCachedPath?.let { runCatching { File(it).delete() } }
            existing?.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
        }
        val retainedCachePath = if (contentChanged) null else existing?.localCachedPath
        val retainedThumbPath = if (contentChanged) null else existing?.thumbnailLocalPath

        val entity = CloudFileEntity(
            internalId = internalId,
            telegramChannelId = record.chatId,
            telegramMessageId = record.messageId,
            telegramFileId = record.fileId ?: existing?.telegramFileId,
            telegramRemoteFileId = record.remoteFileId ?: existing?.telegramRemoteFileId,
            originalFilename = resolvedFilename,
            mimeType = resolvedMime,
            fileSize = resolvedSize,
            sha256Hash = resolvedSha,
            uploadTimestamp = meta?.uploadTimestamp ?: existing?.uploadTimestamp ?: (record.dateEpochSeconds * 1000L),
            folderId = meta?.folderId ?: existing?.folderId,
            relativePath = resolvedRelPath,
            albumId = meta?.albumId ?: existing?.albumId,
            thumbnailLocalPath = retainedThumbPath,
            thumbnailFileId = record.thumbnailFileId ?: existing?.thumbnailFileId,
            thumbnailRemoteFileId = record.thumbnailRemoteFileId ?: existing?.thumbnailRemoteFileId,
            localCachedPath = retainedCachePath,
            isOfflinePinned = existing?.isOfflinePinned ?: false,
            lastViewedAt = existing?.lastViewedAt ?: 0L,
            mediaWidth = meta?.mediaWidth?.takeIf { it > 0 } ?: record.width.takeIf { it > 0 } ?: existing?.mediaWidth ?: 0,
            mediaHeight = meta?.mediaHeight?.takeIf { it > 0 } ?: record.height.takeIf { it > 0 } ?: existing?.mediaHeight ?: 0,
            durationSeconds = meta?.durationSeconds?.takeIf { it > 0 } ?: record.durationSeconds.takeIf { it > 0 } ?: existing?.durationSeconds ?: 0,
            syncStatus = SyncStatus.SYNCED.name,
            isFavorite = meta?.isFavorite ?: existing?.isFavorite ?: false,
            isDeleted = meta?.isDeleted ?: existing?.isDeleted ?: false,
            deletedAt = meta?.deletedAt ?: existing?.deletedAt,
            isVaultLocked = meta?.isVaultLocked ?: existing?.isVaultLocked ?: false,
            isClientEncrypted = meta?.isClientEncrypted ?: existing?.isClientEncrypted ?: false,
            ocrText = existing?.ocrText,
            exifSummary = MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(
                existing?.exifSummary,
                meta?.capturedTimestamp ?: 0L
            ),
            aiLabels = meta?.aiLabels ?: existing?.aiLabels,
            conflictNote = existing?.conflictNote,
            versionNumber = resolvedVersion
        )
        cloudFileDao.upsert(entity)
        if (entity.isAudio && (!record.audioTitle.isNullOrBlank() || !record.audioPerformer.isNullOrBlank())) {
            attachedAudioMetadataReader?.cacheTelegramExplicitMetadata(
                file = entity,
                telegramTitle = record.audioTitle,
                telegramPerformer = record.audioPerformer
            )
        }
    }

    suspend fun clearAllLocalUserData() = withContext(Dispatchers.IO) {
        activeDownloadJobs.values.forEach { it.cancel() }
        activeDownloadJobs.clear()
        activeDownloadFileIds.clear()
        downloadFileIdToInternalId.clear()
        activeUploadJobs.values.forEach { it.cancel() }
        activeUploadJobs.clear()
        activeUploadCancelMeta.clear()
        activeUploadIds.clear()
        transferCoordinator.clear()
        speedTracker.clear()
        downloadDbThrottleMs.clear()
        trackedDownloadIds.clear()
        inFlightDownloads.clear()
        inFlightViewerUniqueDownloads.clear()
        inFlightThumbs.clear()
        tombstoneStore.clearAll()
        galleryExportPrefs.edit().clear().apply()

        cloudFileDao.clearAll()
        virtualFolderDao.clearAll()
        photoAlbumDao.clearAll()
        pendingUploadDao.clearAll()
        fileVersionDao.clearAll()
        transferRecordDao.clearAll()
        backupTrackedFileDao.clearAll()
        backupHistoryDao.clearAll()
        attachedFingerprintDao?.clearAll()
        attachedCheckpointDao?.clearAll()
        attachedDeleteLogDao?.clearAll()

        runCatching {
            com.example.core.util.VerifiedMediaPathCache.clear()
            com.example.gallery.DeviceMediaThumbnailFetcher.clearInMemoryCaches()
            context.imageLoader.memoryCache?.clear()
        }

        listOf(
            offlineDir,
            viewTempDir,
            viewerImageCacheDir,
            legacyCacheDir,
            thumbDir,
            vaultDecryptedTempDir,
            uploadTempDir,
            File(context.cacheDir, "duplicate_scan_tmp"),
            File(context.cacheDir, "audio_meta"),
            File(context.cacheDir, "coil_image_cache")
        ).forEach { dir ->
            runCatching {
                if (dir.exists()) {
                    dir.listFiles()?.forEach { child -> child.deleteRecursively() }
                }
            }
        }
    }

    /**
     * Clears the previous channel's cached cloud index, folders, albums, thumbnails, and Coil cache
     * when switching storage channels/accounts so stale files never bleed across accounts.
     */
    suspend fun clearChannelCloudCaches() = withContext(Dispatchers.IO) {
        inFlightThumbs.clear()
        cloudFileDao.clearAll()
        virtualFolderDao.clearAll()
        photoAlbumDao.clearAll()
        pendingUploadDao.clearAll()
        fileVersionDao.clearAll()
        transferRecordDao.clearAll()
        backupTrackedFileDao.clearAll()
        backupHistoryDao.clearAll()
        attachedFingerprintDao?.clearAll()
        attachedCheckpointDao?.clearAll()
        attachedDeleteLogDao?.clearAll()

        runCatching {
            com.example.core.util.VerifiedMediaPathCache.clear()
            com.example.gallery.DeviceMediaThumbnailFetcher.clearInMemoryCaches()
            context.imageLoader.memoryCache?.clear()
        }

        listOf(
            viewTempDir,
            viewerImageCacheDir,
            thumbDir,
            vaultDecryptedTempDir,
            File(context.cacheDir, "duplicate_scan_tmp"),
            File(context.cacheDir, "coil_image_cache")
        ).forEach { dir ->
            runCatching {
                if (dir.exists()) {
                    dir.listFiles()?.forEach { child -> child.deleteRecursively() }
                }
            }
        }
    }

    /**
     * Clears only in-memory caches when switching between channels so each channel's
     * Room index (`cloud_files`) and first-scan progress (`channel_scan_states`) remain
     * intact and re-opening a previously scanned channel loads instantly.
     */
    suspend fun clearInMemoryChannelCaches() = withContext(Dispatchers.IO) {
        inFlightThumbs.clear()
        runCatching {
            com.example.core.util.VerifiedMediaPathCache.clear()
            com.example.gallery.DeviceMediaThumbnailFetcher.clearInMemoryCaches()
            context.imageLoader.memoryCache?.clear()
        }
    }

    private data class ExtractedMediaInfo(
        val width: Int,
        val height: Int,
        val durationSeconds: Int,
        val thumbnailPath: String?
    )

    private fun extractMediaInfo(file: File, mimeType: String, uploadId: String): ExtractedMediaInfo {
        var width = 0
        var height = 0
        var duration = 0
        var thumbPath: String? = null

        runCatching {
            if (CloudHiddenFilter.isImageMimeOrExtension(mimeType, file.name)) {
                val (orientedW, orientedH) = decodeOrientedImageDimensions(file)
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val rawW = bounds.outWidth.coerceAtLeast(0)
                val rawH = bounds.outHeight.coerceAtLeast(0)
                width = orientedW.takeIf { it > 0 } ?: rawW
                height = orientedH.takeIf { it > 0 } ?: rawH

                val sample = calculateInSampleSize(rawW, rawH, 320, 320)
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                if (bmp != null) {
                    val out = File(thumbDir, "${uploadId}_thumb.jpg")
                    FileOutputStream(out).use { fos ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 80, fos)
                    }
                    bmp.recycle()
                    thumbPath = out.absolutePath
                }
            } else if (CloudHiddenFilter.isVideoMimeOrExtension(mimeType, file.name)) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(file.absolutePath)
                    var w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    var h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) {
                        val tmp = w
                        w = h
                        h = tmp
                    }
                    width = w
                    height = h
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    duration = (durMs / 1000L).toInt()
                    val rawFrame = retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                        ?: retriever.frameAtTime
                    if (rawFrame != null) {
                        val frame = if (rot != 0) {
                            val matrix = android.graphics.Matrix().apply { postRotate(rot.toFloat()) }
                            val rotated = Bitmap.createBitmap(rawFrame, 0, 0, rawFrame.width, rawFrame.height, matrix, true)
                            if (rotated !== rawFrame) rawFrame.recycle()
                            rotated
                        } else {
                            rawFrame
                        }
                        val out = File(thumbDir, "${uploadId}_thumb.jpg")
                        val scaled = scaleBitmapMax(frame, 320)
                        FileOutputStream(out).use { fos ->
                            scaled.compress(Bitmap.CompressFormat.JPEG, 80, fos)
                        }
                        if (scaled !== frame) scaled.recycle()
                        frame.recycle()
                        thumbPath = out.absolutePath
                    }
                } finally {
                    retriever.release()
                }
            } else if (CloudHiddenFilter.isAudioMimeOrExtension(mimeType, file.name)) {
                val retriever = MediaMetadataRetriever()
                var retrieverArt: ByteArray? = null
                try {
                    retriever.setDataSource(file.absolutePath)
                    val durMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    duration = (durMs / 1000L).toInt()
                    retrieverArt = retriever.embeddedPicture?.takeIf {
                        com.example.audio.AudioMetadataNormalizer.isValidImageBytes(it)
                    }
                } finally {
                    retriever.release()
                }
                val parsed = com.example.audio.AudioTagParser.parseFromFile(file)
                if (duration <= 0 && parsed.durationMs > 0L) {
                    duration = (parsed.durationMs / 1000L).toInt()
                }
                val artBytes = parsed.artworkBytes?.takeIf {
                    com.example.audio.AudioMetadataNormalizer.isValidImageBytes(it)
                } ?: retrieverArt
                if (artBytes != null && artBytes.isNotEmpty()) {
                    val ext = com.example.audio.AudioMetadataNormalizer.extensionForImage(parsed.artworkMimeType, artBytes)
                    val out = File(thumbDir, "${uploadId}_thumb.$ext")
                    val tempOut = File(thumbDir, "${uploadId}_thumb.$ext.tmp")
                    if (artBytes.size <= 12 * 1024 * 1024 && ext in setOf("jpg", "png", "webp", "gif")) {
                        FileOutputStream(tempOut).use { fos -> fos.write(artBytes) }
                        if (tempOut.exists() && tempOut.length() > 0L) {
                            if (out.exists()) out.delete()
                            if (!tempOut.renameTo(out)) {
                                tempOut.copyTo(out, overwrite = true)
                                tempOut.delete()
                            }
                            thumbPath = out.absolutePath
                        }
                    } else {
                        val decodeOpts = BitmapFactory.Options().apply {
                            inPreferredConfig = Bitmap.Config.ARGB_8888
                            inScaled = false
                        }
                        val artBmp = BitmapFactory.decodeByteArray(artBytes, 0, artBytes.size, decodeOpts)
                        if (artBmp != null) {
                            val usePng = ext == "png" || ext == "bmp" || artBmp.hasAlpha()
                            val outExt = if (usePng) "png" else "jpg"
                            val finalOut = File(thumbDir, "${uploadId}_thumb.$outExt")
                            val finalTmp = File(thumbDir, "${uploadId}_thumb.$outExt.tmp")
                            val scaled = scaleBitmapMax(artBmp, 4096)
                            FileOutputStream(finalTmp).use { fos ->
                                if (usePng) {
                                    scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                } else {
                                    scaled.compress(Bitmap.CompressFormat.JPEG, 96, fos)
                                }
                            }
                            if (scaled !== artBmp) scaled.recycle()
                            artBmp.recycle()
                            if (finalTmp.exists() && finalTmp.length() > 0L) {
                                if (finalOut.exists()) finalOut.delete()
                                if (!finalTmp.renameTo(finalOut)) {
                                    finalTmp.copyTo(finalOut, overwrite = true)
                                    finalTmp.delete()
                                }
                                thumbPath = finalOut.absolutePath
                            }
                        }
                    }
                }
            }
        }.onFailure {
            Log.w("StorageRepository", "Media extraction warning: ${it.message}")
        }

        return ExtractedMediaInfo(width, height, duration, thumbPath)
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    private fun scaleBitmapMax(bmp: Bitmap, maxDim: Int): Bitmap {
        val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
        if (ratio >= 1f) return bmp
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * ratio).toInt().coerceAtLeast(1),
            (bmp.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun decodeOrientedImageDimensions(file: File): Pair<Int, Int> {
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val rawW = bounds.outWidth.coerceAtLeast(0)
            val rawH = bounds.outHeight.coerceAtLeast(0)
            if (rawW <= 0 || rawH <= 0) return 0 to 0
            val orientation = ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL
            )
            when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90,
                ExifInterface.ORIENTATION_ROTATE_270,
                ExifInterface.ORIENTATION_TRANSPOSE,
                ExifInterface.ORIENTATION_TRANSVERSE -> rawH to rawW
                else -> rawW to rawH
            }
        }.getOrDefault(0 to 0)
    }

    private fun resolveExifSummaryWithCaptureDate(uri: Uri, baseSummary: String?): String? {
        if (MediaViewerMetadataHelper.extractCapturedTimestampMs(baseSummary) != null) {
            return baseSummary
        }
        val uriTimestampMs = queryOriginalTimestampForUri(uri)
        return if (uriTimestampMs > 0L) {
            MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(baseSummary, uriTimestampMs)
        } else {
            baseSummary
        }
    }

    private fun queryOriginalTimestampForUri(uri: Uri): Long {
        val nowUpper = System.currentTimeMillis() + 86_400_000L
        runCatching {
            val projection = arrayOf(
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED
            )
            context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val takenIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_TAKEN)
                    if (takenIdx >= 0 && !cursor.isNull(takenIdx)) {
                        val raw = cursor.getLong(takenIdx)
                        val ms = if (raw in 1L until 100_000_000_000L) raw * 1000L else raw
                        if (ms in 1L..nowUpper) return ms
                    }
                    val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                    if (modIdx >= 0 && !cursor.isNull(modIdx)) {
                        val raw = cursor.getLong(modIdx)
                        val ms = if (raw in 1L until 100_000_000_000L) raw * 1000L else raw
                        if (ms in 1L..nowUpper) return ms
                    }
                    val docModIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                    if (docModIdx >= 0 && !cursor.isNull(docModIdx)) {
                        val ms = cursor.getLong(docModIdx)
                        if (ms in 1L..nowUpper) return ms
                    }
                }
            }
        }
        return runCatching {
            DocumentFile.fromSingleUri(context, uri)?.lastModified()?.takeIf { it in 1L..nowUpper } ?: 0L
        }.getOrDefault(0L)
    }

    companion object {
        private const val TAG = "StorageRepository"
        private const val MAX_IN_MEMORY_IMAGE_BYTES = 20L * 1024L * 1024L
        const val MAX_TELEGRAM_UPLOAD_BYTES = 2_000L * 1024L * 1024L
        private const val MAX_CONCURRENT_ACTIVE_DOWNLOADS = 2
        private const val MAX_CONCURRENT_ACTIVE_UPLOADS = 2
        private const val DEFAULT_STALL_TIMEOUT_MS = 18_000L
        private const val DEFAULT_STALL_CHECK_INTERVAL_MS = 2_000L
        private const val DEFAULT_RETRY_BACKOFF_BASE_MS = 1_500L
        private const val STALL_MIN_BYTES_PER_SEC = 5L * 1024L
        private const val MAX_STALL_RETRY_ATTEMPTS = 4
        private const val TDLIB_WAKE_WAIT_MS = 1_200L
        private const val INTENT_GALLERY = "GALLERY"
        private const val INTENT_OFFLINE = "OFFLINE"
        private const val INTENT_BOTH = "BOTH"
    }
}
