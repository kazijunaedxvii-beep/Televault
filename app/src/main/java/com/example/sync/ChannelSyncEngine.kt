package com.example.sync

import androidx.compose.runtime.Immutable
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudFileCategory
import com.example.core.util.CloudFileClassifier
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.MediaIdentityUtils
import com.example.database.BackupTrackedFileDao
import com.example.database.ChannelScanStateDao
import com.example.database.ChannelScanStateEntity
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.PhotoAlbumDao
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderDao
import com.example.database.VirtualFolderEntity
import com.example.gallery.MediaViewerMetadataHelper
import com.example.storage.CloudMetadataCodec
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.GalleryScrollGate
import com.example.storage.MicroThumbnailStore
import com.example.storage.ThumbnailCacheKeyBuilder
import com.example.storage.VaultCloudManifestPayload
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.TdLibException
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibRateLimitParser
import com.example.telegram.TelegramMessageRecord
import com.example.ui.theme.FolderColorPalette
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

enum class GallerySyncPhase {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    ERROR
}

@Immutable
data class SyncProgressState(
    val isSyncing: Boolean = false,
    val scannedMessages: Int = 0,
    val processedCount: Int = 0,
    val totalCount: Int = 0,
    val recoveredFiles: Int = 0,
    val recoveredFolders: Int = 0,
    val recoveredAlbums: Int = 0,
    val conflictsDetected: Int = 0,
    val errorMessage: String? = null,
    val phase: GallerySyncPhase = GallerySyncPhase.IDLE,
    val newItemsCount: Int = 0,
    val newItemKeys: Set<String> = emptySet(),
    val lastUpdatedMs: Long = 0L,
    val isOffline: Boolean = false
) {
    val isIndeterminate: Boolean
        get() = isSyncing && totalCount <= 0

    val progressFraction: Float
        get() = if (totalCount > 0) {
            (processedCount.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
}

sealed interface CloudVaultDiscoveryState {
    data object Unknown : CloudVaultDiscoveryState
    data object Checking : CloudVaultDiscoveryState
    data class Found(
        val manifest: VaultCloudManifestPayload,
        val manifestMessageId: Long,
        val revision: Int,
        val entryCount: Int,
        val updatedAt: Long,
        val isFileBacked: Boolean = false
    ) : CloudVaultDiscoveryState
    data object ConfirmedEmpty : CloudVaultDiscoveryState
    data class Error(val message: String) : CloudVaultDiscoveryState
}

/**
 * Pure helper utilities for incremental delta cutoffs, indeterminate-to-determinate
 * progress transitions, and consistent status label formatting.
 */
object SyncProgressHelper {

    fun computeDeltaCutoffMessageId(
        dbMaxMessageId: Long?,
        persistedChannelId: Long?,
        persistedMessageId: Long,
        targetChannelId: Long
    ): Long {
        val dbMax = (dbMaxMessageId ?: 0L).coerceAtLeast(0L)
        val cursorMax = if (persistedChannelId == targetChannelId) {
            persistedMessageId.coerceAtLeast(0L)
        } else {
            0L
        }
        return maxOf(dbMax, cursorMax)
    }

    fun hasReachedIncrementalOverlap(
        records: List<TelegramMessageRecord>,
        oldestRawMessageId: Long?,
        deltaCutoffMessageId: Long,
        newRecordsInPage: Int,
        pageIndex: Int
    ): Boolean {
        if (deltaCutoffMessageId > 0L) {
            if (oldestRawMessageId != null && oldestRawMessageId <= deltaCutoffMessageId) {
                return true
            }
            if (records.any { it.messageId in 1L..deltaCutoffMessageId }) {
                return true
            }
        }
        return pageIndex > 0 && newRecordsInPage == 0
    }

    /**
     * Computes `(processed, total)` for UI progress bars:
     * - Returns `total = 0` when total count is unknown (renders indeterminate progress bar).
     * - Switches deterministically to `processed / total` as soon as total is known.
     */
    fun computeProgressCounts(
        processed: Int,
        reportedTotal: Int?,
        existingCount: Int,
        isIncremental: Boolean,
        overlapReached: Boolean
    ): Pair<Int, Int> {
        val safeProcessed = processed.coerceAtLeast(0)
        if (overlapReached) {
            return if (safeProcessed > 0) safeProcessed to safeProcessed else 0 to 0
        }
        val known = reportedTotal?.takeIf { it > 0 } ?: return safeProcessed to 0
        return if (!isIncremental || existingCount <= 0) {
            val total = maxOf(known, safeProcessed)
            safeProcessed.coerceIn(0, total) to total
        } else if (known > existingCount) {
            val deltaTarget = maxOf(known - existingCount, safeProcessed)
            safeProcessed.coerceIn(0, deltaTarget) to deltaTarget
        } else {
            // Incremental delta when reported total includes existing channel items:
            // stay indeterminate until overlap confirms exact delta count.
            safeProcessed to 0
        }
    }

    fun formatSyncLabel(state: SyncProgressState): String {
        return if (state.totalCount > 0) {
            val clamped = state.processedCount.coerceIn(0, state.totalCount)
            "Syncing $clamped / ${state.totalCount}..."
        } else {
            "Checking for new files"
        }
    }
}

/**
 * Pure multi-device conflict detector ensuring that simultaneous edits or conflicting files at the
 * same cloud path across devices NEVER silently overwrite or delete either version.
 */
object SyncConflictResolver {
    fun resolvePathConflicts(files: List<CloudFileEntity>): List<CloudFileEntity> {
        val active = files.filter { !it.isDeleted }
        val seenKeys = mutableMapOf<String, CloudFileEntity>()
        val conflictingIds = mutableMapOf<String, String>()

        for (file in active.sortedBy { it.uploadTimestamp }) {
            val normalizedKey = if (!file.relativePath.isNullOrBlank()) {
                "path:${file.relativePath.lowercase()}"
            } else {
                "folder:${file.folderId ?: "root"}/${file.originalFilename.lowercase()}"
            }
            val first = seenKeys[normalizedKey]
            if (first == null) {
                seenKeys[normalizedKey] = file
            } else if (first.telegramMessageId != file.telegramMessageId &&
                first.sha256Hash.isNotBlank() &&
                file.sha256Hash.isNotBlank() &&
                !first.sha256Hash.equals(file.sha256Hash, ignoreCase = true)
            ) {
                conflictingIds[first.internalId] = "Multi-device conflict: original retained (#${first.telegramMessageId})"
                conflictingIds[file.internalId] = "Multi-device conflict: newer edit kept alongside original (#${first.telegramMessageId})"
            }
        }

        return files.map { file ->
            val note = conflictingIds[file.internalId]
            if (note != null && file.conflictNote != note) {
                file.copy(conflictNote = note)
            } else {
                file
            }
        }
    }

    /**
     * Returns only the entities from [merged] (and any conflict-updated peers) that actually
     * differ from [existing]. Returns an empty list on no-op sync passes so Room does not emit
     * redundant table invalidations to active Compose collectors.
     */
    fun computeChangedEntities(
        existing: List<CloudFileEntity>,
        merged: List<CloudFileEntity>
    ): List<CloudFileEntity> {
        if (merged.isEmpty()) return emptyList()
        val existingById = existing.associateBy { it.internalId }
        val mergedMsgIds = merged.map { it.telegramMessageId }.toSet()
        val mergedInternalIds = merged.map { it.internalId }.toSet()
        val retained = existing.filter { e ->
            e.internalId !in mergedInternalIds && e.telegramMessageId !in mergedMsgIds
        }
        if (retained.size + merged.size == existing.size &&
            merged.all { existingById[it.internalId] == it }
        ) {
            return emptyList()
        }
        val resolved = resolvePathConflicts(retained + merged)
        return resolved.filter { existingById[it.internalId] != it }
    }
}

enum class FirstScanBucket {
    PHOTOS,
    VIDEOS,
    MUSIC,
    DOCUMENTS,
    OTHER
}

@Immutable
data class FirstScanCounts(
    val photos: Int = 0,
    val videos: Int = 0,
    val music: Int = 0,
    val documents: Int = 0,
    val other: Int = 0
) {
    val total: Int
        get() = photos + videos + music + documents + other
}

object FirstScanCountHelper {
    fun classifyCategoryBucket(mimeType: String?, fileName: String?): FirstScanBucket =
        when (CloudFileClassifier.classifyMeta(mimeType, fileName)) {
            CloudFileCategory.PHOTO -> FirstScanBucket.PHOTOS
            CloudFileCategory.VIDEO -> FirstScanBucket.VIDEOS
            CloudFileCategory.MUSIC -> FirstScanBucket.MUSIC
            CloudFileCategory.DOCUMENT -> FirstScanBucket.DOCUMENTS
            CloudFileCategory.ARCHIVE,
            CloudFileCategory.OTHER -> FirstScanBucket.OTHER
        }

    fun computeCounts(bucketsByMessageId: Map<Long, FirstScanBucket>): FirstScanCounts {
        var photos = 0
        var videos = 0
        var music = 0
        var documents = 0
        var other = 0
        for (bucket in bucketsByMessageId.values) {
            when (bucket) {
                FirstScanBucket.PHOTOS -> photos++
                FirstScanBucket.VIDEOS -> videos++
                FirstScanBucket.MUSIC -> music++
                FirstScanBucket.DOCUMENTS -> documents++
                FirstScanBucket.OTHER -> other++
            }
        }
        return FirstScanCounts(
            photos = photos,
            videos = videos,
            music = music,
            documents = documents,
            other = other
        )
    }

    fun isLikelyOfflineError(err: Throwable?): Boolean {
        val msg = err?.message?.lowercase().orEmpty()
        return msg.contains("network") ||
            msg.contains("offline") ||
            msg.contains("connection") ||
            msg.contains("unreachable") ||
            msg.contains("timeout") ||
            msg.contains("socket") ||
            msg.contains("dns") ||
            msg.contains("unable to resolve") ||
            msg.contains("failed to connect") ||
            msg.contains("reset by peer")
    }
}

@Immutable
data class FirstScanUiState(
    val channelId: Long = 0L,
    val isScanning: Boolean = false,
    val isCompleted: Boolean = false,
    val totalFilesFound: Int = 0,
    val photosCount: Int = 0,
    val videosCount: Int = 0,
    val musicCount: Int = 0,
    val documentsCount: Int = 0,
    val otherCount: Int = 0,
    val rateLimitWaitSeconds: Long? = null,
    val isOffline: Boolean = false,
    val errorMessage: String? = null
) {
    companion object {
        fun fromEntity(
            entity: ChannelScanStateEntity,
            isScanning: Boolean,
            rateLimitWaitSeconds: Long? = null,
            isOffline: Boolean = false,
            errorMessage: String? = entity.lastError
        ): FirstScanUiState {
            val total = entity.photosCount + entity.videosCount +
                entity.musicCount + entity.documentsCount + entity.otherCount
            return FirstScanUiState(
                channelId = entity.channelId,
                isScanning = isScanning,
                isCompleted = entity.isCompleted,
                totalFilesFound = total,
                photosCount = entity.photosCount,
                videosCount = entity.videosCount,
                musicCount = entity.musicCount,
                documentsCount = entity.documentsCount,
                otherCount = entity.otherCount,
                rateLimitWaitSeconds = rateLimitWaitSeconds,
                isOffline = isOffline,
                errorMessage = errorMessage
            )
        }
    }
}

/**
 * Reconstructs & continuously synchronizes the cloud index (files, nested folders, albums,
 * favorites, recycle bin, vault state, and multi-device conflict preservation) from Telegram
 * private channel history.
 *
 * Sync invariants:
 * - Room cache renders immediately on startup/reopen; remote sync runs in background on [Dispatchers.IO].
 * - Pipelines page fetches concurrently while parsing and emitting partial batches into Room so files
 *   appear progressively instead of waiting for full history traversal.
 * - Uses persisted message ID cursors to short-circuit incremental delta syncs cleanly.
 */
@Singleton
class ChannelSyncEngine @Inject constructor(
    private val tdLibGateway: TdLibGateway,
    private val cloudFileDao: CloudFileDao,
    private val virtualFolderDao: VirtualFolderDao,
    private val photoAlbumDao: PhotoAlbumDao,
    private val backupTrackedFileDao: BackupTrackedFileDao,
    private val settingsRepository: AppSettingsRepository,
    private val tombstoneStore: DeletedMediaTombstoneStore,
    private val channelScanStateDao: ChannelScanStateDao
) {
    private val syncMutex = Mutex()
    private val syncRequestVersion = java.util.concurrent.atomic.AtomicLong(0L)
    private val _syncState = MutableStateFlow(SyncProgressState())
    val syncState: StateFlow<SyncProgressState> = _syncState.asStateFlow()

    private val _firstScanState = MutableStateFlow<FirstScanUiState?>(null)
    val firstScanState: StateFlow<FirstScanUiState?> = _firstScanState.asStateFlow()

    private val _cloudVaultDiscovery = MutableStateFlow<CloudVaultDiscoveryState>(CloudVaultDiscoveryState.Unknown)
    val cloudVaultDiscovery: StateFlow<CloudVaultDiscoveryState> = _cloudVaultDiscovery.asStateFlow()

    fun observeChannelScanState(channelId: Long): Flow<ChannelScanStateEntity?> =
        channelScanStateDao.observeState(channelId)

    suspend fun isChannelScanCompleted(channelId: Long): Boolean = withContext(Dispatchers.IO) {
        channelScanStateDao.getState(channelId)?.isCompleted == true
    }

    suspend fun clearAllScanStates() = withContext(Dispatchers.IO) {
        channelScanStateDao.clearAll()
        _firstScanState.value = null
    }

    /**
     * Scans the entire Telegram channel history page by page on first setup,
     * persisting progress & exact deduplicated counts after every page so network
     * drops, rate limits, and app restarts resume seamlessly from the last page.
     *
     * Marks [ChannelScanStateEntity.isCompleted] = true ONLY after the final page.
     */
    suspend fun runInitialChannelScan(
        channelId: Long,
        delayFn: suspend (Long) -> Unit = { delay(it) },
        onCompleted: (Long) -> Unit = {}
    ): Result<ChannelScanStateEntity> = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val savedState = channelScanStateDao.getState(channelId)
            if (savedState?.isCompleted == true) {
                _firstScanState.value = FirstScanUiState.fromEntity(
                    entity = savedState,
                    isScanning = false,
                    errorMessage = null
                )
                onCompleted(channelId)
                return@withContext Result.success(savedState)
            }

            val existingEntities = cloudFileDao.getAllFilesForChannel(channelId)
            val persistedById = existingEntities.associateByTo(HashMap(existingEntities.size * 2)) { it.internalId }
            val existingByMsgId = existingEntities
                .filter { it.telegramMessageId > 0L }
                .associateByTo(HashMap(existingEntities.size * 2)) { it.telegramMessageId }
            val existingFolders = virtualFolderDao.getAllFolders().associateBy { it.folderId }
            val existingAlbums = photoAlbumDao.getAllAlbums().associateBy { it.albumId }
            val countedBuckets = HashMap<Long, FirstScanBucket>(existingEntities.size * 2)

            // Seed deduplicated message-ID -> bucket counts from already-persisted Room rows so resume
            // after process death/offline retry never double-counts or loses prior progress.
            val seedRows = cloudFileDao.getMessageIdAndMimeForChannel(channelId)
            for (row in seedRows) {
                if (row.telegramMessageId > 0L && !CloudHiddenFilter.isHiddenDotEntry(row.originalFilename)) {
                    countedBuckets[row.telegramMessageId] =
                        FirstScanCountHelper.classifyCategoryBucket(row.mimeType, row.originalFilename)
                }
            }

            var fromMessageId = savedState?.resumeFromMessageId?.coerceAtLeast(0L) ?: 0L
            var maxSeenMessageId = maxOf(
                savedState?.maxSeenMessageId ?: 0L,
                cloudFileDao.getMaxMessageIdForChannel(channelId) ?: 0L
            )
            val initialCounts = FirstScanCountHelper.computeCounts(countedBuckets)
            val initialEntity = ChannelScanStateEntity(
                channelId = channelId,
                isCompleted = false,
                resumeFromMessageId = fromMessageId,
                maxSeenMessageId = maxSeenMessageId,
                photosCount = initialCounts.photos,
                videosCount = initialCounts.videos,
                musicCount = initialCounts.music,
                documentsCount = initialCounts.documents,
                otherCount = initialCounts.other,
                totalFilesFound = initialCounts.total,
                lastError = null,
                updatedAt = System.currentTimeMillis(),
                completedAt = 0L
            )
            _firstScanState.value = FirstScanUiState.fromEntity(
                entity = initialEntity,
                isScanning = true,
                rateLimitWaitSeconds = null,
                isOffline = false,
                errorMessage = null
            )

            while (true) {
                coroutineContext.ensureActive()
                val pageResult = tdLibGateway.getChatHistoryPage(
                    chatId = channelId,
                    fromMessageId = fromMessageId,
                    limit = FULL_SYNC_PAGE_SIZE
                )
                if (pageResult.isFailure) {
                    val err = pageResult.exceptionOrNull()
                    if (err is CancellationException) throw err
                    val tdErr = err as? TdLibException
                    val waitSec = TdLibRateLimitParser.parseRetryAfterSeconds(
                        code = tdErr?.code ?: -1,
                        message = err?.message
                    )
                    if (waitSec != null) {
                        val curCounts = FirstScanCountHelper.computeCounts(countedBuckets)
                        _firstScanState.value = FirstScanUiState(
                            channelId = channelId,
                            isScanning = true,
                            isCompleted = false,
                            totalFilesFound = curCounts.total,
                            photosCount = curCounts.photos,
                            videosCount = curCounts.videos,
                            musicCount = curCounts.music,
                            documentsCount = curCounts.documents,
                            otherCount = curCounts.other,
                            rateLimitWaitSeconds = waitSec,
                            isOffline = false,
                            errorMessage = null
                        )
                        delayFn(waitSec * 1000L)
                        coroutineContext.ensureActive()
                        _firstScanState.value = _firstScanState.value?.copy(rateLimitWaitSeconds = null)
                        continue
                    }

                    val offline = FirstScanCountHelper.isLikelyOfflineError(err)
                    val curCounts = FirstScanCountHelper.computeCounts(countedBuckets)
                    val pausedEntity = ChannelScanStateEntity(
                        channelId = channelId,
                        isCompleted = false,
                        resumeFromMessageId = fromMessageId,
                        maxSeenMessageId = maxSeenMessageId,
                        photosCount = curCounts.photos,
                        videosCount = curCounts.videos,
                        musicCount = curCounts.music,
                        documentsCount = curCounts.documents,
                        otherCount = curCounts.other,
                        totalFilesFound = curCounts.total,
                        lastError = err?.message ?: if (offline) "You're offline" else "Scan failed",
                        updatedAt = System.currentTimeMillis(),
                        completedAt = 0L
                    )
                    channelScanStateDao.upsert(pausedEntity)
                    _firstScanState.value = FirstScanUiState.fromEntity(
                        entity = pausedEntity,
                        isScanning = false,
                        rateLimitWaitSeconds = null,
                        isOffline = offline,
                        errorMessage = pausedEntity.lastError
                    )
                    return@withContext Result.failure(err ?: IllegalStateException("Scan failed"))
                }

                val page = pageResult.getOrThrow()
                val batchFolders = LinkedHashMap<String, VirtualFolderEntity>()
                val batchAlbums = LinkedHashMap<String, PhotoAlbumEntity>()
                val batchFiles = ArrayList<CloudFileEntity>(page.records.size)
                val batchIdOwners = HashMap<String, Pair<Long, Long>>(page.records.size)

                for (rec in page.records) {
                    if (rec.messageId <= 0L) continue
                    if (rec.messageId > maxSeenMessageId) {
                        maxSeenMessageId = rec.messageId
                    }
                    val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(rec.caption)
                    if (indexSnapshot != null) {
                        indexSnapshot.folders.forEach { f ->
                            if (!com.example.core.util.CloudHiddenFilter.isHiddenDotEntry(f.name)) {
                                val prev = batchFolders[f.folderId] ?: existingFolders[f.folderId]
                                val prevIndexMsgId = prev?.telegramIndexMessageId
                                if (prevIndexMsgId == null || rec.messageId >= prevIndexMsgId) {
                                    batchFolders[f.folderId] = VirtualFolderEntity(
                                        folderId = f.folderId,
                                        name = f.name,
                                        parentFolderId = f.parentFolderId,
                                        createdAt = f.createdAt,
                                        colorHex = f.colorHex,
                                        telegramIndexMessageId = rec.messageId,
                                        colorId = FolderColorPalette.normalizeId(f.colorId)
                                    )
                                }
                            }
                        }
                        indexSnapshot.albums.forEach { a ->
                            val prev = batchAlbums[a.albumId] ?: existingAlbums[a.albumId]
                            val prevIndexMsgId = prev?.telegramIndexMessageId
                            if (prevIndexMsgId == null || rec.messageId >= prevIndexMsgId) {
                                batchAlbums[a.albumId] = PhotoAlbumEntity(
                                    albumId = a.albumId,
                                    name = a.name,
                                    coverFileId = a.coverFileId,
                                    createdAt = a.createdAt,
                                    telegramIndexMessageId = rec.messageId
                                )
                            }
                        }
                        continue
                    }
                    if (CloudMetadataCodec.decodeVaultManifestText(rec.caption) != null ||
                        CloudMetadataCodec.decodeVaultManifestFileCaption(rec.caption) != null
                    ) {
                        continue
                    }
                    if (rec.isSending || (rec.fileId == null && rec.remoteFileId == null)) {
                        continue
                    }
                    val entity = mapMessageToEntity(
                        msg = rec,
                        channelId = channelId,
                        existing = existingByMsgId[rec.messageId],
                        existingByInternalId = persistedById,
                        batchIdOwners = batchIdOwners
                    ) ?: continue
                    if (CloudHiddenFilter.isHiddenDotEntry(entity.originalFilename, entity.relativePath)) {
                        continue
                    }
                    batchIdOwners[entity.internalId] = channelId to rec.messageId
                    batchFiles.add(entity)
                    if (entity.isDeleted) {
                        countedBuckets.remove(entity.telegramMessageId)
                    } else {
                        countedBuckets[entity.telegramMessageId] =
                            FirstScanCountHelper.classifyCategoryBucket(entity.mimeType, entity.originalFilename)
                    }
                }

                if (batchFolders.isNotEmpty()) {
                    virtualFolderDao.upsertAll(batchFolders.values.toList())
                }
                if (batchAlbums.isNotEmpty()) {
                    photoAlbumDao.upsertAll(batchAlbums.values.toList())
                }
                if (batchFiles.isNotEmpty()) {
                    val existingForBatch = batchFiles.mapNotNull { persistedById[it.internalId] }
                    val changed = SyncConflictResolver.computeChangedEntities(
                        existing = existingForBatch,
                        merged = batchFiles
                    )
                    if (changed.isNotEmpty()) {
                        cloudFileDao.upsertAll(changed)
                        changed.forEach { saved ->
                            persistedById[saved.internalId] = saved
                            if (saved.telegramMessageId > 0L) {
                                existingByMsgId[saved.telegramMessageId] = saved
                            }
                        }
                    } else {
                        batchFiles.forEach { saved ->
                            persistedById[saved.internalId] = saved
                            if (saved.telegramMessageId > 0L) {
                                existingByMsgId[saved.telegramMessageId] = saved
                            }
                        }
                    }
                }

                val oldestId = page.oldestRawMessageId
                val isLastPage = page.rawCount == 0 || oldestId == null || oldestId == fromMessageId
                val nextCursor = if (isLastPage) fromMessageId else oldestId
                val pageCounts = FirstScanCountHelper.computeCounts(countedBuckets)
                val nowMs = System.currentTimeMillis()

                // Persist checkpoint BEFORE advancing to the next page; never mark complete early.
                val progressEntity = ChannelScanStateEntity(
                    channelId = channelId,
                    isCompleted = false,
                    resumeFromMessageId = nextCursor,
                    maxSeenMessageId = maxSeenMessageId,
                    photosCount = pageCounts.photos,
                    videosCount = pageCounts.videos,
                    musicCount = pageCounts.music,
                    documentsCount = pageCounts.documents,
                    otherCount = pageCounts.other,
                    totalFilesFound = pageCounts.total,
                    lastError = null,
                    updatedAt = nowMs,
                    completedAt = 0L
                )
                channelScanStateDao.upsert(progressEntity)
                _firstScanState.value = FirstScanUiState.fromEntity(
                    entity = progressEntity,
                    isScanning = !isLastPage,
                    rateLimitWaitSeconds = null,
                    isOffline = false,
                    errorMessage = null
                )

                if (isLastPage) {
                    break
                }
                fromMessageId = nextCursor
            }

            val completedCounts = FirstScanCountHelper.computeCounts(countedBuckets)
            val completedNowMs = System.currentTimeMillis()
            val completedEntity = ChannelScanStateEntity(
                channelId = channelId,
                isCompleted = true,
                resumeFromMessageId = 0L,
                maxSeenMessageId = maxSeenMessageId,
                photosCount = completedCounts.photos,
                videosCount = completedCounts.videos,
                musicCount = completedCounts.music,
                documentsCount = completedCounts.documents,
                otherCount = completedCounts.other,
                totalFilesFound = completedCounts.total,
                lastError = null,
                updatedAt = completedNowMs,
                completedAt = completedNowMs
            )
            channelScanStateDao.upsert(completedEntity)
            settingsRepository.setLastSyncCursor(
                channelId = channelId,
                latestMessageId = maxSeenMessageId,
                timestamp = completedNowMs,
                forceLatest = true
            )
            onCompleted(channelId)
            _firstScanState.value = FirstScanUiState.fromEntity(
                entity = completedEntity,
                isScanning = false,
                rateLimitWaitSeconds = null,
                isOffline = false,
                errorMessage = null
            )
            Result.success(completedEntity)
        }
    }

    suspend fun discoverCloudVault(channelId: Long, forceRefresh: Boolean = false): CloudVaultDiscoveryState = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            val current = _cloudVaultDiscovery.value
            if (current is CloudVaultDiscoveryState.Found) return@withContext current
        }
        _cloudVaultDiscovery.value = CloudVaultDiscoveryState.Checking

        val historyResult = tdLibGateway.getChatHistory(channelId, fromMessageId = 0L, limit = 100)
        val records = historyResult.getOrElse { err ->
            val errorState = CloudVaultDiscoveryState.Error(err.message ?: "Failed to check Telegram channel")
            _cloudVaultDiscovery.value = errorState
            return@withContext errorState
        }

        for (rec in records) {
            val manifestPayload = CloudMetadataCodec.decodeVaultManifestText(rec.caption)
            if (manifestPayload != null) {
                val found = CloudVaultDiscoveryState.Found(
                    manifest = manifestPayload,
                    manifestMessageId = rec.messageId,
                    revision = manifestPayload.revision,
                    entryCount = manifestPayload.entryCount,
                    updatedAt = manifestPayload.updatedAt,
                    isFileBacked = false
                )
                _cloudVaultDiscovery.value = found
                return@withContext found
            }
            val docHeader = CloudMetadataCodec.decodeVaultManifestFileCaption(rec.caption)
            if (docHeader != null && rec.fileId != null) {
                val dlRes = tdLibGateway.downloadFile(rec.fileId)
                if (dlRes.isSuccess) {
                    val fileContent = File(dlRes.getOrThrow()).readText(Charsets.UTF_8)
                    val filePayload = CloudMetadataCodec.decodeVaultManifestJson(fileContent)
                    if (filePayload != null) {
                        val found = CloudVaultDiscoveryState.Found(
                            manifest = filePayload,
                            manifestMessageId = rec.messageId,
                            revision = filePayload.revision,
                            entryCount = filePayload.entryCount,
                            updatedAt = filePayload.updatedAt,
                            isFileBacked = true
                        )
                        _cloudVaultDiscovery.value = found
                        return@withContext found
                    }
                }
            }
        }

        val emptyState = CloudVaultDiscoveryState.ConfirmedEmpty
        _cloudVaultDiscovery.value = emptyState
        emptyState
    }

    fun canSafelyPublishVaultManifest(channelId: Long): Boolean {
        return when (_cloudVaultDiscovery.value) {
            is CloudVaultDiscoveryState.Found,
            CloudVaultDiscoveryState.ConfirmedEmpty -> true
            else -> false
        }
    }

    fun markCloudVaultAdopted(manifest: VaultCloudManifestPayload, messageId: Long, isFileBacked: Boolean) {
        _cloudVaultDiscovery.value = CloudVaultDiscoveryState.Found(
            manifest = manifest,
            manifestMessageId = messageId,
            revision = manifest.revision,
            entryCount = manifest.entryCount,
            updatedAt = manifest.updatedAt,
            isFileBacked = isFileBacked
        )
    }

    @Volatile
    var attachedAudioMetadataReader: com.example.audio.AudioMetadataReader? = null

    @Volatile
    private var activeScrollGate: GalleryScrollGate = GalleryScrollGate.shared

    @Volatile
    private var gallerySelectionActive: Boolean = false

    fun attachScrollGate(gate: GalleryScrollGate) {
        activeScrollGate = gate
    }

    fun setGalleryScrolling(isScrolling: Boolean) {
        activeScrollGate.setScrolling(isScrolling)
    }

    fun isGalleryScrolling(): Boolean = activeScrollGate.isScrolling.value

    fun setGallerySelectionActive(active: Boolean) {
        gallerySelectionActive = active
    }

    fun isGallerySelectionActive(): Boolean = gallerySelectionActive

    suspend fun reconstructFromChannelHistory(channelIdOverride: Long? = null): Result<SyncProgressState> =
        syncMutex.withLock {
            withContext(Dispatchers.IO) {
                val syncVersion = syncRequestVersion.incrementAndGet()
                val channelId = channelIdOverride ?: settingsRepository.getSnapshot().selectedChannelId
                    ?: return@withContext Result.failure(IllegalStateException("No Telegram storage channel selected."))

                _syncState.value = SyncProgressState(
                    isSyncing = true,
                    phase = GallerySyncPhase.CHECKING,
                    processedCount = 0,
                    totalCount = 0
                )

                val existingFiles = cloudFileDao.getAllFilesForChannel(channelId)
                // Coalesce any pre-existing duplicate rows sharing the same telegramMessageId cleanly
                val duplicateOldIds = mutableListOf<String>()
                val existingByMessageId = mutableMapOf<Long, CloudFileEntity>()
                for (entry in existingFiles) {
                    val current = existingByMessageId[entry.telegramMessageId]
                    if (current == null) {
                        existingByMessageId[entry.telegramMessageId] = entry
                    } else {
                        val keepNew = current.localCachedPath == null && entry.localCachedPath != null
                        if (keepNew) {
                            duplicateOldIds.add(current.internalId)
                            existingByMessageId[entry.telegramMessageId] = entry
                        } else {
                            duplicateOldIds.add(entry.internalId)
                        }
                    }
                }
                if (duplicateOldIds.isNotEmpty()) {
                    cloudFileDao.deleteByIds(duplicateOldIds)
                }
                val persistedByInternalId = existingByMessageId.values.associateByTo(mutableMapOf()) { it.internalId }
                val latestScannedByInternalId = existingByMessageId.values.associateByTo(mutableMapOf()) { it.internalId }
                val existingFoldersById = virtualFolderDao.getAllFolders().associateByTo(mutableMapOf()) { it.folderId }
                val existingAlbumsById = photoAlbumDao.getAllAlbums().associateByTo(mutableMapOf()) { it.albumId }

                val recoveredFiles = mutableListOf<CloudFileEntity>()
                val batchIdOwners = mutableMapOf<String, Pair<Long, Long>>()
                var latestIndexSnapshotMsgId = 0L
                var latestFolders = emptyList<VirtualFolderEntity>()
                var latestAlbums = emptyList<PhotoAlbumEntity>()

                var fromMessageId = 0L
                var totalScanned = 0
                var maxSeenMessageId = 0L
                var knownTotalMessages: Int? = null
                var reachedHistoryEnd = false
                val seenMessageIds = mutableSetOf<Long>()

                tdLibGateway.openChat(channelId)
                try {
                    coroutineScope {
                        var currentDeferred: Deferred<Result<ChannelHistoryPage>> = async(Dispatchers.IO) {
                            tdLibGateway.getChatHistoryPage(
                                chatId = channelId,
                                fromMessageId = fromMessageId,
                                limit = FULL_SYNC_PAGE_SIZE
                            )
                        }

                        while (true) {
                            val page = currentDeferred.await().getOrElse { err ->
                                val offline = isLikelyOfflineError(err)
                                val failed = _syncState.value.copy(
                                    isSyncing = false,
                                    phase = GallerySyncPhase.ERROR,
                                    errorMessage = if (offline) "Offline • Showing saved gallery" else err.message,
                                    isOffline = offline
                                )
                                _syncState.value = failed
                                return@coroutineScope Result.failure<Unit>(err)
                            }

                            if (page.totalCount != null && page.totalCount > 0) {
                                knownTotalMessages = maxOf(knownTotalMessages ?: 0, page.totalCount)
                            }
                            if (page.rawCount == 0) {
                                reachedHistoryEnd = true
                                break
                            }

                            val oldestId = page.oldestRawMessageId
                            val canFetchNext = oldestId != null && oldestId != fromMessageId
                            val nextDeferred: Deferred<Result<ChannelHistoryPage>>? = if (canFetchNext) {
                                fromMessageId = oldestId
                                async(Dispatchers.IO) {
                                    tdLibGateway.getChatHistoryPage(
                                        chatId = channelId,
                                        fromMessageId = oldestId,
                                        limit = FULL_SYNC_PAGE_SIZE
                                    )
                                }
                            } else {
                                reachedHistoryEnd = true
                                null
                            }

                            val pageBatchEntities = ArrayList<CloudFileEntity>(page.records.size)
                            for (msg in page.records) {
                                if (!seenMessageIds.add(msg.messageId)) continue
                                totalScanned++
                                if (msg.messageId > maxSeenMessageId) {
                                    maxSeenMessageId = msg.messageId
                                }

                                val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(msg.caption)
                                if (indexSnapshot != null) {
                                    if (msg.messageId >= latestIndexSnapshotMsgId) {
                                        val hasPendingLocal = settingsRepository.getSnapshot().pendingCloudIndexPublish
                                        latestIndexSnapshotMsgId = msg.messageId
                                        latestFolders = indexSnapshot.folders.map {
                                            val localExisting = if (hasPendingLocal) existingFoldersById[it.folderId] else null
                                            if (localExisting != null) {
                                                localExisting.copy(telegramIndexMessageId = msg.messageId)
                                            } else {
                                                VirtualFolderEntity(
                                                    folderId = it.folderId,
                                                    name = it.name,
                                                    parentFolderId = it.parentFolderId,
                                                    createdAt = it.createdAt,
                                                    colorHex = it.colorHex,
                                                    telegramIndexMessageId = msg.messageId,
                                                    colorId = FolderColorPalette.normalizeId(it.colorId)
                                                )
                                            }
                                        }
                                        latestAlbums = indexSnapshot.albums.map {
                                            PhotoAlbumEntity(
                                                albumId = it.albumId,
                                                name = it.name,
                                                coverFileId = it.coverFileId,
                                                createdAt = it.createdAt,
                                                telegramIndexMessageId = msg.messageId,
                                                isHidden = it.isHidden
                                            )
                                        }
                                        // Emit new folders/albums progressively as soon as snapshot arrives
                                        val changedFolders = latestFolders.filter { existingFoldersById[it.folderId] != it }
                                        if (changedFolders.isNotEmpty()) {
                                            virtualFolderDao.upsertAll(changedFolders)
                                            changedFolders.forEach { existingFoldersById[it.folderId] = it }
                                        }
                                        val changedAlbums = latestAlbums.filter { existingAlbumsById[it.albumId] != it }
                                        if (changedAlbums.isNotEmpty()) {
                                            photoAlbumDao.upsertAll(changedAlbums)
                                            changedAlbums.forEach { existingAlbumsById[it.albumId] = it }
                                        }
                                    }
                                    continue
                                }

                                if (msg.isSending || (msg.fileId == null && msg.remoteFileId.isNullOrBlank())) continue

                                val entity = mapMessageToEntity(
                                    msg = msg,
                                    channelId = channelId,
                                    existing = existingByMessageId[msg.messageId]
                                        ?: CloudMetadataCodec.decodeFileCaption(msg.caption)?.internalId?.let { candidateId ->
                                            latestScannedByInternalId[candidateId]?.takeIf {
                                                it.telegramChannelId == channelId && it.telegramMessageId == msg.messageId
                                            }
                                        },
                                    existingByInternalId = latestScannedByInternalId,
                                    batchIdOwners = batchIdOwners
                                ) ?: continue

                                batchIdOwners[entity.internalId] = channelId to msg.messageId
                                recoveredFiles.add(entity)
                                pageBatchEntities.add(entity)
                                latestScannedByInternalId[entity.internalId] = entity
                                if (entity.isAudio && (!msg.audioTitle.isNullOrBlank() || !msg.audioPerformer.isNullOrBlank())) {
                                    attachedAudioMetadataReader?.cacheTelegramExplicitMetadata(
                                        file = entity,
                                        telegramTitle = msg.audioTitle,
                                        telegramPerformer = msg.audioPerformer
                                    )
                                }
                                msg.minithumbnailBytes?.let { mini ->
                                    val miniKey = ThumbnailCacheKeyBuilder.buildMicroThumbKey(
                                        channelId = channelId,
                                        messageId = msg.messageId,
                                        thumbnailRemoteFileId = msg.thumbnailRemoteFileId,
                                        telegramRemoteFileId = msg.remoteFileId
                                    )
                                    MicroThumbnailStore.shared.put(miniKey, mini)
                                }
                            }

                            // Defer Room bulk writes while user is actively scrolling the gallery grid.
                            activeScrollGate.awaitIdle(SCROLL_YIELD_MAX_WAIT_MS)
                            // Progressive batch emit: write changed items from this batch immediately so UI shows files right away
                            val changedBatch = pageBatchEntities.filter { persistedByInternalId[it.internalId] != it }
                            if (changedBatch.isNotEmpty()) {
                                cloudFileDao.upsertAll(changedBatch)
                                changedBatch.forEach { persistedByInternalId[it.internalId] = it }
                            }

                            val (processed, total) = SyncProgressHelper.computeProgressCounts(
                                processed = totalScanned,
                                reportedTotal = knownTotalMessages,
                                existingCount = 0,
                                isIncremental = false,
                                overlapReached = nextDeferred == null
                            )
                            _syncState.value = SyncProgressState(
                                isSyncing = true,
                                phase = GallerySyncPhase.CHECKING,
                                scannedMessages = totalScanned,
                                processedCount = processed,
                                totalCount = total,
                                recoveredFiles = recoveredFiles.size,
                                recoveredFolders = latestFolders.size,
                                recoveredAlbums = latestAlbums.size
                            )

                            if (nextDeferred == null) break
                            currentDeferred = nextDeferred
                        }
                        Result.success(Unit)
                    }.getOrElse { err ->
                        return@withContext Result.failure(err)
                    }
                } finally {
                    tdLibGateway.closeChat(channelId)
                }

                // Reconcile folders & albums cleanly at end of full reconstruction
                if (latestIndexSnapshotMsgId > 0L) {
                    val hasPendingLocal = settingsRepository.getSnapshot().pendingCloudIndexPublish
                    if (!hasPendingLocal) {
                        virtualFolderDao.clearAll()
                        virtualFolderDao.upsertAll(latestFolders)
                    } else {
                        val mergedById = LinkedHashMap<String, VirtualFolderEntity>()
                        latestFolders.forEach { mergedById[it.folderId] = it }
                        existingFoldersById.values.forEach { mergedById[it.folderId] = it }
                        if (mergedById.isNotEmpty()) {
                            virtualFolderDao.upsertAll(mergedById.values.toList())
                        }
                    }
                    photoAlbumDao.clearAll()
                    photoAlbumDao.upsertAll(latestAlbums)
                } else {
                    val inferredById = mutableMapOf<String, VirtualFolderEntity>()
                    val nameParentToFolder = mutableMapOf<Pair<String, String?>, VirtualFolderEntity>()
                    val patchedFiles = recoveredFiles.map { file ->
                        val rel = file.relativePath
                        if (!rel.isNullOrBlank()) {
                            val segments = rel.split('/').filter { it.isNotBlank() }.dropLast(1)
                            var parentId: String? = null
                            var lastFolder: VirtualFolderEntity? = null
                            for ((idx, seg) in segments.withIndex()) {
                                val key = seg to parentId
                                val existing = nameParentToFolder[key]
                                val node = existing ?: VirtualFolderEntity(
                                    folderId = if (idx == segments.lastIndex && file.folderId != null) file.folderId else UUID.randomUUID().toString(),
                                    name = seg,
                                    parentFolderId = parentId,
                                    createdAt = System.currentTimeMillis()
                                ).also {
                                    nameParentToFolder[key] = it
                                    inferredById[it.folderId] = it
                                }
                                lastFolder = node
                                parentId = node.folderId
                            }
                            if (lastFolder != null && file.folderId == null) {
                                file.copy(folderId = lastFolder.folderId)
                            } else {
                                file
                            }
                        } else {
                            val fid = file.folderId
                            if (fid != null && !inferredById.containsKey(fid)) {
                                inferredById[fid] = VirtualFolderEntity(
                                    folderId = fid,
                                    name = "Recovered Folder ${fid.take(6)}",
                                    createdAt = System.currentTimeMillis()
                                )
                            }
                            file
                        }
                    }
                    recoveredFiles.clear()
                    recoveredFiles.addAll(patchedFiles)
                    if (inferredById.isNotEmpty()) virtualFolderDao.upsertAll(inferredById.values.toList())
                    latestFolders = inferredById.values.toList()
                }

                if (syncVersion != syncRequestVersion.get()) {
                    return@withContext Result.failure(CancellationException("Full sync superseded by newer sync request"))
                }

                // Resolve multi-device conflicts cleanly without losing any version
                val resolvedFiles = SyncConflictResolver.resolvePathConflicts(recoveredFiles)
                val conflictsCount = resolvedFiles.count { !it.conflictNote.isNullOrBlank() }

                val recoveredIds = resolvedFiles.map { it.internalId }.toSet()
                // Never delete cached files simply because a partial API response does not contain them.
                // Only remove files when deletion is explicitly confirmed by remote source.
                val unrecoveredCandidates = existingByMessageId.values.filter { it.internalId !in recoveredIds }
                val explicitlyDeletedIds = mutableListOf<String>()
                if (unrecoveredCandidates.isNotEmpty() && reachedHistoryEnd) {
                    for (candidate in unrecoveredCandidates) {
                        if (isRemoteDeletionExplicitlyConfirmed(channelId, candidate)) {
                            explicitlyDeletedIds.add(candidate.internalId)
                        }
                    }
                }
                if (explicitlyDeletedIds.isNotEmpty()) {
                    cloudFileDao.deleteByIds(explicitlyDeletedIds)
                    backupTrackedFileDao.clearCloudLinksForDeleted(explicitlyDeletedIds)
                }
                val finalDiffs = resolvedFiles.filter { persistedByInternalId[it.internalId] != it }
                if (finalDiffs.isNotEmpty()) {
                    cloudFileDao.upsertAll(finalDiffs)
                    finalDiffs.forEach { persistedByInternalId[it.internalId] = it }
                }

                val nowMs = System.currentTimeMillis()
                settingsRepository.setLastSyncCursor(
                    channelId = channelId,
                    latestMessageId = maxSeenMessageId,
                    timestamp = nowMs,
                    forceLatest = true
                )

                val finalState = SyncProgressState(
                    isSyncing = false,
                    phase = GallerySyncPhase.UP_TO_DATE,
                    scannedMessages = totalScanned,
                    processedCount = totalScanned,
                    totalCount = totalScanned,
                    recoveredFiles = resolvedFiles.size,
                    recoveredFolders = latestFolders.size,
                    recoveredAlbums = latestAlbums.size,
                    conflictsDetected = conflictsCount,
                    errorMessage = null,
                    lastUpdatedMs = nowMs
                )
                _syncState.value = finalState
                Result.success(finalState)
            }
        }

    fun resetSyncState() {
        _syncState.value = SyncProgressState()
    }

    fun isLikelyOfflineError(err: Throwable?): Boolean {
        if (err == null) return false
        val msg = err.message?.lowercase().orEmpty()
        return msg.contains("network") ||
            msg.contains("offline") ||
            msg.contains("timeout") ||
            msg.contains("timed out") ||
            msg.contains("unable to resolve") ||
            msg.contains("unreachable") ||
            msg.contains("connection") ||
            msg.contains("no internet")
    }

    private suspend fun isRemoteDeletionExplicitlyConfirmed(channelId: Long, file: CloudFileEntity): Boolean {
        if (tombstoneStore.isCloudDeleted(file.internalId, channelId, file.telegramMessageId)) {
            return true
        }
        if (file.telegramMessageId <= 0L) {
            return false
        }
        val check = tdLibGateway.getMessageFresh(channelId, file.telegramMessageId)
        val err = check.exceptionOrNull()
        if (err != null) {
            val errStr = err.message.orEmpty().lowercase()
            return errStr.contains("not found") || errStr.contains("deleted") || errStr.contains("404")
        }
        return check.getOrNull() == null
    }

    /**
     * Checks persistent Room + cursor state on [Dispatchers.IO] so cold starts with cached files
     * never misclassify a warm cache as empty before Compose subscribes to UI flows.
     */
    suspend fun hasCachedSyncState(channelId: Long): Boolean = withContext(Dispatchers.IO) {
        val snap = settingsRepository.getSnapshot()
        if (snap.lastSyncTimestamp > 0L) return@withContext true
        if (snap.lastSyncedChannelId == channelId && snap.lastSyncedMessageId > 0L) return@withContext true
        (cloudFileDao.getMaxMessageIdForChannel(channelId) ?: 0L) > 0L
    }

    /**
     * Foreground incremental delta sync:
     * - Starts with Room cache already visible, then fetches only newer messages above the stored
     *   [SyncProgressHelper.computeDeltaCutoffMessageId] cursor on [Dispatchers.IO].
     * - Emits changed batches directly to Room after each page so files appear progressively.
     * - Updates deterministic `(processedCount / totalCount)` progress once total is known and hides
     *   the indicator on completion.
     */
    suspend fun syncIncremental(): Result<SyncProgressState> = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            val syncVersion = syncRequestVersion.incrementAndGet()
            val snap = settingsRepository.getSnapshot()
            val channelId = snap.selectedChannelId
                ?: return@withContext Result.success(_syncState.value)

            _syncState.value = _syncState.value.copy(
                isSyncing = true,
                phase = GallerySyncPhase.CHECKING,
                processedCount = 0,
                totalCount = 0,
                scannedMessages = 0,
                errorMessage = null,
                isOffline = false
            )

            val existing = cloudFileDao.getAllFilesForChannel(channelId)
            val existingByMsg = existing.associateBy { it.telegramMessageId }
            val persistedById = existing.associateByTo(mutableMapOf()) { it.internalId }
            val latestScannedById = existing.associateByTo(mutableMapOf()) { it.internalId }
            val deltaCutoffMsgId = SyncProgressHelper.computeDeltaCutoffMessageId(
                dbMaxMessageId = cloudFileDao.getMaxMessageIdForChannel(channelId)
                    ?: existing.maxOfOrNull { it.telegramMessageId },
                persistedChannelId = snap.lastSyncedChannelId,
                persistedMessageId = snap.lastSyncedMessageId,
                targetChannelId = channelId
            )
            val existingFoldersById = virtualFolderDao.getAllFolders().associateByTo(mutableMapOf()) { it.folderId }
            val existingAlbumsById = photoAlbumDao.getAllAlbums().associateByTo(mutableMapOf()) { it.albumId }
            val merged = mutableListOf<CloudFileEntity>()
            val newCloudKeys = LinkedHashSet<String>()
            val batchIdOwners = mutableMapOf<String, Pair<Long, Long>>()
            val seenIds = mutableSetOf<Long>()
            var fromMessageId = 0L
            var maxSeenMessageId = deltaCutoffMsgId
            var knownReportedTotal: Int? = null
            var anyBatchWritten = false
            var lastPageReachedOverlap = false

            for (pageIdx in 0 until INCREMENTAL_MAX_PAGES) {
                activeScrollGate.awaitIdle(SCROLL_YIELD_MAX_WAIT_MS)
                if (gallerySelectionActive) {
                    _syncState.value = _syncState.value.copy(
                        isSyncing = false,
                        phase = GallerySyncPhase.IDLE,
                        errorMessage = null
                    )
                    return@withContext Result.success(_syncState.value)
                }
                val page = tdLibGateway.getChatHistoryPage(
                    chatId = channelId,
                    fromMessageId = fromMessageId,
                    limit = INCREMENTAL_PAGE_SIZE
                ).getOrElse { err ->
                    val offline = isLikelyOfflineError(err)
                    _syncState.value = _syncState.value.copy(
                        isSyncing = false,
                        phase = GallerySyncPhase.ERROR,
                        errorMessage = if (offline) "Offline • Showing saved gallery" else (err.message ?: "Sync failed"),
                        isOffline = offline
                    )
                    return@withContext Result.failure(err)
                }

                if (page.totalCount != null && page.totalCount > 0) {
                    knownReportedTotal = maxOf(knownReportedTotal ?: 0, page.totalCount)
                }
                if (page.rawCount == 0) break

                var newRecordsInPage = 0
                val pageEntities = ArrayList<CloudFileEntity>(page.records.size)
                for (msg in page.records) {
                    if (!seenIds.add(msg.messageId)) continue
                    if (msg.messageId > maxSeenMessageId) {
                        maxSeenMessageId = msg.messageId
                    }

                    val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(msg.caption)
                    if (indexSnapshot != null) {
                        val hasPendingLocal = settingsRepository.getSnapshot().pendingCloudIndexPublish
                        val changedFolders = indexSnapshot.folders.map {
                            val localExisting = if (hasPendingLocal) existingFoldersById[it.folderId] else null
                            if (localExisting != null) {
                                localExisting.copy(telegramIndexMessageId = msg.messageId)
                            } else {
                                VirtualFolderEntity(
                                    folderId = it.folderId,
                                    name = it.name,
                                    parentFolderId = it.parentFolderId,
                                    createdAt = it.createdAt,
                                    colorHex = it.colorHex,
                                    telegramIndexMessageId = msg.messageId,
                                    colorId = FolderColorPalette.normalizeId(it.colorId)
                                )
                            }
                        }.filter { existingFoldersById[it.folderId] != it }
                        val changedAlbums = indexSnapshot.albums.map {
                            PhotoAlbumEntity(it.albumId, it.name, it.coverFileId, it.createdAt, msg.messageId, it.isHidden)
                        }.filter { existingAlbumsById[it.albumId] != it }
                        if (changedFolders.isNotEmpty()) {
                            virtualFolderDao.upsertAll(changedFolders)
                            changedFolders.forEach { existingFoldersById[it.folderId] = it }
                        }
                        if (changedAlbums.isNotEmpty()) {
                            photoAlbumDao.upsertAll(changedAlbums)
                            changedAlbums.forEach { existingAlbumsById[it.albumId] = it }
                        }
                        continue
                    }

                    if (msg.isSending || (msg.fileId == null && msg.remoteFileId.isNullOrBlank())) continue
                    val prev = existingByMsg[msg.messageId]
                    if (prev == null) newRecordsInPage++

                    val entity = mapMessageToEntity(
                        msg = msg,
                        channelId = channelId,
                        existing = prev,
                        existingByInternalId = latestScannedById,
                        batchIdOwners = batchIdOwners
                    ) ?: continue

                    if (prev == null) {
                        newCloudKeys.add("cloud_${entity.internalId}")
                    }
                    batchIdOwners[entity.internalId] = channelId to msg.messageId
                    merged.add(entity)
                    pageEntities.add(entity)
                    latestScannedById[entity.internalId] = entity
                    if (entity.isAudio && (!msg.audioTitle.isNullOrBlank() || !msg.audioPerformer.isNullOrBlank())) {
                        attachedAudioMetadataReader?.cacheTelegramExplicitMetadata(
                            file = entity,
                            telegramTitle = msg.audioTitle,
                            telegramPerformer = msg.audioPerformer
                        )
                    }
                    msg.minithumbnailBytes?.let { mini ->
                        val miniKey = ThumbnailCacheKeyBuilder.buildMicroThumbKey(
                            channelId = channelId,
                            messageId = msg.messageId,
                            thumbnailRemoteFileId = msg.thumbnailRemoteFileId,
                            telegramRemoteFileId = msg.remoteFileId
                        )
                        MicroThumbnailStore.shared.put(miniKey, mini)
                    }
                }

                // Defer Room bulk writes while user is actively scrolling the gallery grid.
                activeScrollGate.awaitIdle(SCROLL_YIELD_MAX_WAIT_MS)
                // Progressive UI emission: emit changed items from this page immediately
                val batchChanged = pageEntities.filter { persistedById[it.internalId] != it }
                if (batchChanged.isNotEmpty()) {
                    cloudFileDao.upsertAll(batchChanged)
                    batchChanged.forEach { persistedById[it.internalId] = it }
                    anyBatchWritten = true
                }

                val overlapReached = SyncProgressHelper.hasReachedIncrementalOverlap(
                    records = page.records,
                    oldestRawMessageId = page.oldestRawMessageId,
                    deltaCutoffMessageId = deltaCutoffMsgId,
                    newRecordsInPage = newRecordsInPage,
                    pageIndex = pageIdx
                )

                val (processed, total) = SyncProgressHelper.computeProgressCounts(
                    processed = seenIds.size,
                    reportedTotal = knownReportedTotal,
                    existingCount = existing.size,
                    isIncremental = true,
                    overlapReached = overlapReached
                )

                _syncState.value = _syncState.value.copy(
                    isSyncing = true,
                    phase = GallerySyncPhase.CHECKING,
                    scannedMessages = seenIds.size,
                    processedCount = processed,
                    totalCount = total,
                    newItemsCount = newCloudKeys.size
                )

                if (overlapReached) {
                    lastPageReachedOverlap = true
                    break
                }
                val oldestId = page.oldestRawMessageId ?: break
                if (oldestId == fromMessageId) break
                fromMessageId = oldestId
            }

            if (deltaCutoffMsgId > 0L && !lastPageReachedOverlap && fromMessageId != 0L) {
                // Gap detected: incremental window could not bridge to the stored cursor.
                // Fall back to full history reconciliation safely.
                return@withContext reconstructFromChannelHistory(channelId)
            }

            if (syncVersion != syncRequestVersion.get()) {
                return@withContext Result.failure(CancellationException("Incremental sync superseded by newer sync request"))
            }

            // Final conflict reconciliation pass across all accumulated entities if anything changed
            val finalChanges = if (merged.isNotEmpty()) {
                SyncConflictResolver.computeChangedEntities(
                    existing = persistedById.values.toList(),
                    merged = merged
                )
            } else {
                emptyList()
            }
            val nowMs = System.currentTimeMillis()
            if (finalChanges.isNotEmpty()) {
                cloudFileDao.upsertAll(finalChanges)
                finalChanges.forEach { persistedById[it.internalId] = it }
                anyBatchWritten = true
            }
            if (anyBatchWritten || maxSeenMessageId > deltaCutoffMsgId || snap.lastSyncTimestamp == 0L) {
                settingsRepository.setLastSyncCursor(
                    channelId = channelId,
                    latestMessageId = maxSeenMessageId,
                    timestamp = nowMs
                )
            }
            val updatedNewKeys = if (newCloudKeys.isNotEmpty()) {
                _syncState.value.newItemKeys + newCloudKeys
            } else {
                _syncState.value.newItemKeys
            }
            val completedState = _syncState.value.copy(
                isSyncing = false,
                phase = GallerySyncPhase.UP_TO_DATE,
                errorMessage = null,
                isOffline = false,
                scannedMessages = seenIds.size,
                processedCount = seenIds.size,
                totalCount = seenIds.size,
                newItemsCount = newCloudKeys.size,
                newItemKeys = updatedNewKeys,
                lastUpdatedMs = nowMs
            )
            _syncState.value = completedState

            Result.success(completedState)
        }
    }

    private fun mapMessageToEntity(
        msg: TelegramMessageRecord,
        channelId: Long,
        existing: CloudFileEntity?,
        existingByInternalId: Map<String, CloudFileEntity>,
        batchIdOwners: Map<String, Pair<Long, Long>>
    ): CloudFileEntity? {
        val meta = CloudMetadataCodec.decodeFileCaption(msg.caption)
        val candidateId = meta?.internalId ?: existing?.internalId
        val existingOwner = candidateId?.let { existingByInternalId[it] } ?: existing
        if (existingOwner != null) {
            val incomingVersion = meta?.versionNumber ?: 1
            // Prevent older synchronization responses from overwriting newer data:
            if (existingOwner.telegramMessageId > msg.messageId || existingOwner.versionNumber > incomingVersion) {
                return null
            }
        }
        val internalId = MediaIdentityUtils.resolveUniqueInternalId(
            preferredId = candidateId,
            channelId = channelId,
            messageId = msg.messageId,
            existingOwner = candidateId?.let { existingByInternalId[it] },
            inBatchIds = batchIdOwners
        )
        val isTombstoned = tombstoneStore.isCloudDeleted(internalId, channelId, msg.messageId)
        if (isTombstoned && existing?.isDeleted != true) {
            return null
        }

        val resolvedName = meta?.originalFilename
            ?: msg.fileName?.takeIf { it.isNotBlank() }
            ?: existing?.originalFilename
            ?: "file_${msg.messageId}"
        val resolvedMime = com.example.core.util.CloudHiddenFilter.inferMimeType(
            mimeType = meta?.mimeType ?: msg.mimeType ?: existing?.mimeType,
            fileName = resolvedName
        )
        val resolvedSize = listOfNotNull(
            meta?.fileSize?.takeIf { it > 0L },
            msg.fileSize.takeIf { it > 0L },
            existing?.fileSize?.takeIf { it > 0L }
        ).firstOrNull() ?: 0L
        val resolvedSha = meta?.sha256Hash ?: existing?.sha256Hash.orEmpty()
        val resolvedVersion = meta?.versionNumber ?: existing?.versionNumber ?: 1
        val contentChanged = existing != null && MediaIdentityUtils.hasContentIdentityChanged(
            old = existing,
            newSize = resolvedSize,
            newSha256 = resolvedSha,
            newVersion = resolvedVersion,
            newMessageId = msg.messageId
        )
        if (contentChanged) {
            existing?.localCachedPath?.let { runCatching { File(it).delete() } }
            existing?.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
        }
        val retainedCachePath = if (contentChanged) null else existing?.localCachedPath
        val retainedThumbPath = if (contentChanged) null else existing?.thumbnailLocalPath

        return CloudFileEntity(
            internalId = internalId,
            telegramChannelId = channelId,
            telegramMessageId = msg.messageId,
            telegramFileId = msg.fileId ?: existing?.telegramFileId,
            telegramRemoteFileId = msg.remoteFileId ?: existing?.telegramRemoteFileId,
            originalFilename = resolvedName,
            mimeType = resolvedMime,
            fileSize = resolvedSize,
            sha256Hash = resolvedSha,
            uploadTimestamp = meta?.uploadTimestamp ?: existing?.uploadTimestamp ?: (msg.dateEpochSeconds * 1000L),
            folderId = meta?.folderId ?: existing?.folderId,
            relativePath = meta?.relativePath ?: existing?.relativePath,
            albumId = meta?.albumId ?: existing?.albumId,
            thumbnailLocalPath = retainedThumbPath,
            thumbnailFileId = msg.thumbnailFileId ?: existing?.thumbnailFileId,
            thumbnailRemoteFileId = msg.thumbnailRemoteFileId ?: existing?.thumbnailRemoteFileId,
            localCachedPath = retainedCachePath,
            isOfflinePinned = existing?.isOfflinePinned ?: false,
            mediaWidth = meta?.mediaWidth ?: msg.width.takeIf { it > 0 } ?: existing?.mediaWidth ?: 0,
            mediaHeight = meta?.mediaHeight ?: msg.height.takeIf { it > 0 } ?: existing?.mediaHeight ?: 0,
            durationSeconds = meta?.durationSeconds ?: msg.durationSeconds.takeIf { it > 0 } ?: existing?.durationSeconds ?: 0,
            syncStatus = SyncStatus.SYNCED.name,
            isFavorite = meta?.isFavorite ?: existing?.isFavorite ?: false,
            lastViewedAt = existing?.lastViewedAt ?: 0L,
            isDeleted = (meta?.isDeleted == true) || (existing?.isDeleted == true) || isTombstoned,
            deletedAt = existing?.deletedAt ?: meta?.deletedAt
                ?: if (isTombstoned) System.currentTimeMillis() else null,
            isVaultLocked = meta?.isVaultLocked ?: existing?.isVaultLocked ?: false,
            isClientEncrypted = meta?.isClientEncrypted ?: existing?.isClientEncrypted ?: false,
            ocrText = existing?.ocrText,
            aiLabels = meta?.aiLabels ?: existing?.aiLabels,
            exifSummary = MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(
                existing?.exifSummary,
                meta?.capturedTimestamp ?: 0L
            ),
            versionNumber = resolvedVersion,
            conflictNote = existing?.conflictNote
        )
    }

    companion object {
        private const val FULL_SYNC_PAGE_SIZE = 100
        private const val INCREMENTAL_PAGE_SIZE = 100
        private const val INCREMENTAL_MAX_PAGES = 20
        private const val SCROLL_YIELD_MAX_WAIT_MS = 10_000L
    }
}
