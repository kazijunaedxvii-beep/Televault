package com.example.storage

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudHiddenFilter
import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemDao
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.MediaRecoveryMatcher
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.MediaUnavailableReason
import com.example.gallery.UriRecoveryResult
import com.example.gallery.DeviceMediaItem
import com.example.gallery.GalleryTileBackupOverlay
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class DeleteMediaScope {
    DEVICE_ONLY,
    CLOUD_ONLY,
    BOTH
}

data class TrashRestoreSnapshot(
    val mediaId: String,
    val previousCloudDeleted: Boolean,
    val scope: DeleteMediaScope
)

@Singleton
class MediaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val mediaItemDao: MediaItemDao,
    private val cloudFileDao: CloudFileDao,
    private val storageRepository: StorageRepository,
    private val cloudOperationsRepository: CloudOperationsRepository,
    private val settingsRepository: AppSettingsRepository,
    private val uriResolver: MediaStoreUriResolver,
    private val deviceMediaRepository: DeviceMediaRepository
) {
    private val syncMutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        const val THIRTY_DAYS_MS: Long = 30L * 24L * 60L * 60L * 1000L
    }

    fun observeActiveMedia(): Flow<List<MediaItemEntity>> = mediaItemDao.observeActiveMedia()

    fun observeMediaItem(id: String): Flow<MediaItemEntity?> = mediaItemDao.observeById(id)

    fun observeFavorites(): Flow<List<MediaItemEntity>> = mediaItemDao.observeFavorites()

    fun observeTrashed(): Flow<List<MediaItemEntity>> = mediaItemDao.observeTrashed()

    suspend fun getMediaItem(id: String): MediaItemEntity? = withContext(Dispatchers.IO) {
        mediaItemDao.getById(id)
    }

    suspend fun clearCloudOnlyCache() = withContext(Dispatchers.IO) {
        mediaItemDao.deleteCloudOnlyItems()
    }

    suspend fun clearAllMediaCache() = withContext(Dispatchers.IO) {
        mediaItemDao.clearAll()
    }

    /**
     * Verifies whether [item]'s `localUri` points to an existing readable original file.
     * If the MediaStore ID or URI is stale (e.g. moved, renamed, restored, or cross-volume),
     * searches MediaStore across external & internal volumes by metadata/SHA-256, updates Room
     * and [DeviceMediaRepository] when found, or clears stale `localUri` (preserving backup state & metadata).
     */
    suspend fun verifyOrRecoverLocalUri(
        item: MediaItemEntity,
        forceRetry: Boolean = false
    ): UriRecoveryResult = withContext(Dispatchers.IO) {
        val result = uriResolver.resolveOrRecover(item, forceRetry = forceRetry)
        when (result) {
            is UriRecoveryResult.Valid -> {
                if (result.uriString != item.localUri || item.uriStatus != "VALID") {
                    mediaItemDao.updateRecoveredMediaReference(
                        id = item.id,
                        localUri = result.uriString,
                        deviceUniqueKey = item.deviceUniqueKey,
                        mediaStoreId = item.mediaStoreId.takeIf { it > 0L }
                            ?: MediaRecoveryMatcher.extractMediaStoreId(result.uriString),
                        volumeName = item.volumeName
                            ?: MediaRecoveryMatcher.extractVolumeName(result.uriString),
                        relativePath = item.relativePath,
                        dateModifiedSec = item.dateModifiedSec,
                        displayName = item.displayName,
                        bucketName = item.bucketName,
                        size = item.size,
                        width = item.width,
                        height = item.height,
                        uriStatus = "VALID"
                    )
                }
            }
            is UriRecoveryResult.Recovered -> {
                val matched = result.matchedItem
                // Invalidate stale thumbnail cache before updating DB & gallery state
                item.deviceUniqueKey?.let { staleKey ->
                    DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, staleKey, item.localUri)
                }
                mediaItemDao.updateRecoveredMediaReference(
                    id = item.id,
                    localUri = result.uriString,
                    deviceUniqueKey = matched.uniqueKey,
                    mediaStoreId = matched.mediaStoreId,
                    volumeName = matched.volumeName,
                    relativePath = matched.relativePath,
                    dateModifiedSec = matched.dateModifiedSec,
                    displayName = matched.displayName,
                    bucketName = matched.bucketName,
                    size = matched.sizeBytes,
                    width = matched.width,
                    height = matched.height,
                    uriStatus = "VALID"
                )
                deviceMediaRepository.applyRecoveredItem(
                    staleUniqueKey = item.deviceUniqueKey.orEmpty(),
                    staleUriString = item.localUri.orEmpty(),
                    recovered = matched
                )
            }
            is UriRecoveryResult.Unavailable -> {
                // Keep last-known metadata (localUri, mediaStoreId, relativePath, volumeName, dateModifiedSec)
                // so future recovery still has full identity signals; record exact failure classification.
                mediaItemDao.updateUriStatus(
                    id = item.id,
                    uriStatus = result.kind.statusCode,
                    lastError = result.reason
                )
                if (!item.localUri.isNullOrBlank() &&
                    (result.kind == MediaUnavailableReason.DELETED || result.kind == MediaUnavailableReason.MISSING_ENTRY)
                ) {
                    deviceMediaRepository.reportBrokenUri(item.localUri)
                }
            }
        }
        result
    }

    /**
     * Synchronizes unified gallery items + upload progress overlays into the Room `media_items`
     * table while preserving user-managed Room columns (`favorite`, `trashedAt`,
     * `playbackPositionMs`, `subtitleUri`, `albumId`, `isVaultLocked`) and clearing stale
     * unavailable `localUri` references without deleting cached thumbnails or backup records.
     */
    suspend fun syncFromGallerySnapshot(
        unifiedItems: List<UnifiedGalleryItem>,
        overlays: Map<String, GalleryTileBackupOverlay>,
        uploadProgress: Map<String, Float>,
        localHashes: Map<String, String>
    ) = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            val allExisting = mediaItemDao.getAllSnapshot()
            val existingById = allExisting.associateBy { it.id }
            val existingByUri = allExisting
                .mapNotNull { e -> e.localUri?.takeIf { it.isNotBlank() }?.let { it to e } }
                .toMap()
            val existingByCloudId = allExisting
                .mapNotNull { e -> e.cloudInternalId?.takeIf { it.isNotBlank() }?.let { it to e } }
                .toMap()
            val staleByHash = allExisting
                .filter { it.hash.isNotBlank() }
                .associateBy { it.hash.lowercase() }

            val toUpsert = ArrayList<MediaItemEntity>(unifiedItems.size)
            val supersededDuplicateIds = ArrayList<String>()
            val syncedIds = HashSet<String>(unifiedItems.size * 2)
            val now = System.currentTimeMillis()

            for (item in unifiedItems) {
                currentCoroutineContext().ensureActive()
                val id = item.stableKey
                syncedIds.add(id)
                val dev = item.deviceItem
                val cloud = item.cloudFile
                val devHash = dev?.uniqueKey?.let { localHashes[it] }?.takeIf { it.isNotBlank() }
                val existing = existingById[id]
                    ?: dev?.contentUriString?.let { existingByUri[it] }
                    ?: cloud?.internalId?.let { existingByCloudId[it] }
                    ?: devHash?.let { staleByHash[it.lowercase()] }

                // If the same logical photo migrated to a new stable ID (e.g. MediaStore ID changed),
                // remove the superseded duplicate row transactionally while preserving all user metadata.
                if (existing != null && existing.id != id && existing.id !in syncedIds) {
                    supersededDuplicateIds.add(existing.id)
                    syncedIds.add(existing.id)
                }

                val overlay = overlays[id]
                val resolvedBackupState: MediaBackupState
                val resolvedProgress: Int
                val resolvedError: String?

                when {
                    item.isBackedUp -> {
                        resolvedBackupState = MediaBackupState.BACKED_UP
                        resolvedProgress = 100
                        resolvedError = null
                    }
                    overlay != null && overlay.state.name == "UPLOADING" -> {
                        resolvedBackupState = MediaBackupState.UPLOADING
                        val pctFloat = overlay.uploadId?.let { uploadProgress[it] } ?: overlay.initialProgress
                        resolvedProgress = (pctFloat * 100f).toInt().coerceIn(0, 99)
                        resolvedError = null
                    }
                    overlay != null && overlay.state.name == "FAILED" -> {
                        resolvedBackupState = MediaBackupState.FAILED
                        resolvedProgress = 0
                        resolvedError = existing?.lastError ?: "Backup failed"
                    }
                    existing?.parsedBackupState == MediaBackupState.UPLOADING &&
                        (now - existing.updatedAt) < 120_000L -> {
                        resolvedBackupState = MediaBackupState.UPLOADING
                        resolvedProgress = existing.uploadProgress
                        resolvedError = null
                    }
                    else -> {
                        resolvedBackupState = MediaBackupState.NOT_BACKED_UP
                        resolvedProgress = 0
                        resolvedError = null
                    }
                }

                val hash = cloud?.sha256Hash?.takeIf { it.isNotBlank() }
                    ?: devHash.orEmpty()
                    ?: existing?.hash.orEmpty()

                val resolvedFav = cloud?.isFavorite ?: existing?.favorite ?: false
                val resolvedVault = cloud?.isVaultLocked ?: existing?.isVaultLocked ?: false
                val resolvedAlbum = cloud?.albumId ?: existing?.albumId
                val resolvedTrashed = if (cloud?.isDeleted == true) {
                    cloud.deletedAt ?: existing?.trashedAt
                } else {
                    existing?.trashedAt
                }
                val resolvedLocalUri = dev?.contentUriString
                    ?: cloud?.localCachedPath?.takeIf { it.isNotBlank() && File(it).exists() }?.let { Uri.fromFile(File(it)).toString() }
                    ?: existing?.localUri
                val resolvedMediaStoreId = dev?.mediaStoreId?.takeIf { it > 0L }
                    ?: existing?.mediaStoreId?.takeIf { it > 0L }
                    ?: MediaRecoveryMatcher.extractMediaStoreId(resolvedLocalUri)
                val resolvedVolumeName = dev?.volumeName?.takeIf { it.isNotBlank() }
                    ?: existing?.volumeName?.takeIf { it.isNotBlank() }
                    ?: MediaRecoveryMatcher.extractVolumeName(resolvedLocalUri)
                val resolvedRelativePath = dev?.relativePath ?: existing?.relativePath
                val resolvedDateModifiedSec = dev?.dateModifiedSec?.takeIf { it > 0L }
                    ?: existing?.dateModifiedSec ?: 0L
                val resolvedUriStatus = if (dev != null || (cloud?.localCachedPath?.let { File(it).exists() } == true)) {
                    "VALID"
                } else {
                    existing?.uriStatus ?: "UNKNOWN"
                }

                val candidate = MediaItemEntity(
                    id = id,
                    cloudInternalId = cloud?.internalId ?: existing?.cloudInternalId,
                    deviceUniqueKey = dev?.uniqueKey ?: existing?.deviceUniqueKey,
                    telegramFileId = cloud?.telegramFileId ?: existing?.telegramFileId,
                    telegramMessageId = cloud?.telegramMessageId ?: existing?.telegramMessageId,
                    telegramChannelId = cloud?.telegramChannelId ?: existing?.telegramChannelId,
                    localUri = resolvedLocalUri,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    type = if (item.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
                    size = item.sizeBytes,
                    width = dev?.width?.takeIf { it > 0 } ?: cloud?.mediaWidth ?: existing?.width ?: 0,
                    height = dev?.height?.takeIf { it > 0 } ?: cloud?.mediaHeight ?: existing?.height ?: 0,
                    durationMs = item.durationMs,
                    dateTaken = item.sortTimestampMs,
                    bucketName = item.bucketName,
                    favorite = resolvedFav,
                    backupState = resolvedBackupState.name,
                    uploadProgress = resolvedProgress,
                    hash = hash,
                    albumId = resolvedAlbum,
                    isVaultLocked = resolvedVault,
                    trashedAt = resolvedTrashed,
                    trashedScope = existing?.trashedScope,
                    playbackPositionMs = existing?.playbackPositionMs ?: 0L,
                    subtitleUri = existing?.subtitleUri,
                    lastError = resolvedError,
                    relativePath = resolvedRelativePath,
                    volumeName = resolvedVolumeName,
                    dateModifiedSec = resolvedDateModifiedSec,
                    mediaStoreId = resolvedMediaStoreId,
                    uriStatus = resolvedUriStatus,
                    thumbnailLocalPath = cloud?.thumbnailLocalPath ?: existing?.thumbnailLocalPath,
                    updatedAt = existing?.updatedAt ?: now
                )

                // Only write rows that are new or meaningfully changed (avoids DB churn & viewer cache thrashing)
                val unchanged = existing != null && existing.id == candidate.id && existing == candidate
                if (!unchanged) {
                    toUpsert.add(candidate.copy(updatedAt = now))
                }
            }

            if (toUpsert.isNotEmpty() || supersededDuplicateIds.isNotEmpty()) {
                mediaItemDao.reconcileUpsertAndPruneDuplicates(toUpsert, supersededDuplicateIds)
            }

            // Bounded incremental reconciliation for leftover Room entries whose stored localUri
            // is no longer in the live gallery snapshot (max 25 items per pass to avoid stalls).
            var reconciledCount = 0
            for (leftover in allExisting) {
                if (reconciledCount >= 25) break
                currentCoroutineContext().ensureActive()
                if (leftover.id in syncedIds) continue
                val storedUri = leftover.localUri?.takeIf { it.isNotBlank() } ?: continue
                if (leftover.uriStatus == MediaUnavailableReason.DELETED.statusCode) continue
                if (!isUriReadable(storedUri)) {
                    reconciledCount++
                    val recovered = uriResolver.resolveOrRecover(leftover, forceRetry = false)
                    when (recovered) {
                        is UriRecoveryResult.Valid -> {
                            mediaItemDao.updateUriStatus(leftover.id, "VALID", null, now)
                        }
                        is UriRecoveryResult.Recovered -> {
                            val m = recovered.matchedItem
                            leftover.deviceUniqueKey?.let {
                                DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, it, storedUri)
                            }
                            mediaItemDao.updateRecoveredMediaReference(
                                id = leftover.id,
                                localUri = recovered.uriString,
                                deviceUniqueKey = m.uniqueKey,
                                mediaStoreId = m.mediaStoreId,
                                volumeName = m.volumeName,
                                relativePath = m.relativePath,
                                dateModifiedSec = m.dateModifiedSec,
                                displayName = m.displayName,
                                bucketName = m.bucketName,
                                size = m.sizeBytes,
                                width = m.width,
                                height = m.height,
                                uriStatus = "VALID",
                                now = now
                            )
                        }
                        is UriRecoveryResult.Unavailable -> {
                            mediaItemDao.updateUriStatus(
                                id = leftover.id,
                                uriStatus = recovered.kind.statusCode,
                                lastError = recovered.reason,
                                now = now
                            )
                        }
                    }
                }
            }
        }
    }

    suspend fun ensureEntityForDeviceItem(
        item: DeviceMediaItem,
        isBackedUp: Boolean = false,
        cloudFile: CloudFileEntity? = null
    ): MediaItemEntity = withContext(Dispatchers.IO) {
        val stableId = "local_${item.uniqueKey}"
        val existing = mediaItemDao.getById(stableId)
            ?: mediaItemDao.getByLocalUri(item.contentUriString)
        val resolved = MediaItemEntity(
            id = existing?.id ?: stableId,
            cloudInternalId = cloudFile?.internalId ?: existing?.cloudInternalId,
            deviceUniqueKey = item.uniqueKey,
            telegramFileId = cloudFile?.telegramFileId ?: existing?.telegramFileId,
            telegramMessageId = cloudFile?.telegramMessageId ?: existing?.telegramMessageId,
            telegramChannelId = cloudFile?.telegramChannelId ?: existing?.telegramChannelId,
            localUri = item.contentUriString,
            displayName = item.displayName,
            mimeType = item.mimeType,
            type = if (item.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
            size = item.sizeBytes,
            width = item.width,
            height = item.height,
            durationMs = item.durationMs,
            dateTaken = item.sortTimestampMs,
            bucketName = item.bucketName,
            favorite = cloudFile?.isFavorite ?: existing?.favorite ?: false,
            backupState = when {
                isBackedUp || cloudFile != null -> MediaBackupState.BACKED_UP.name
                else -> existing?.backupState ?: MediaBackupState.NOT_BACKED_UP.name
            },
            uploadProgress = if (isBackedUp || cloudFile != null) 100 else (existing?.uploadProgress ?: 0),
            hash = cloudFile?.sha256Hash?.takeIf { it.isNotBlank() } ?: existing?.hash.orEmpty(),
            albumId = cloudFile?.albumId ?: existing?.albumId,
            isVaultLocked = cloudFile?.isVaultLocked ?: existing?.isVaultLocked ?: false,
            trashedAt = existing?.trashedAt,
            trashedScope = existing?.trashedScope,
            playbackPositionMs = existing?.playbackPositionMs ?: 0L,
            subtitleUri = existing?.subtitleUri,
            lastError = existing?.lastError,
            relativePath = item.relativePath ?: existing?.relativePath,
            volumeName = item.volumeName ?: MediaRecoveryMatcher.extractVolumeName(item.contentUriString) ?: existing?.volumeName,
            dateModifiedSec = item.dateModifiedSec.takeIf { it > 0L } ?: existing?.dateModifiedSec ?: 0L,
            mediaStoreId = item.mediaStoreId.takeIf { it > 0L } ?: existing?.mediaStoreId ?: 0L,
            uriStatus = "VALID"
        )
        mediaItemDao.upsert(resolved)
        resolved
    }

    suspend fun ensureEntityForCloudFile(cloudFile: CloudFileEntity): MediaItemEntity = withContext(Dispatchers.IO) {
        val stableId = "cloud_${cloudFile.internalId}"
        val existing = mediaItemDao.getById(stableId)
            ?: mediaItemDao.getAllSnapshot().firstOrNull { it.cloudInternalId == cloudFile.internalId }
        val localUri = cloudFile.localCachedPath
            ?.takeIf { it.isNotBlank() && File(it).exists() }
            ?.let { Uri.fromFile(File(it)).toString() }
            ?: existing?.localUri?.takeIf { isUriReadable(it) }
        val resolved = MediaItemEntity(
            id = existing?.id ?: stableId,
            cloudInternalId = cloudFile.internalId,
            deviceUniqueKey = existing?.deviceUniqueKey,
            telegramFileId = cloudFile.telegramFileId,
            telegramMessageId = cloudFile.telegramMessageId,
            telegramChannelId = cloudFile.telegramChannelId,
            localUri = localUri,
            displayName = cloudFile.originalFilename,
            mimeType = cloudFile.mimeType,
            type = if (cloudFile.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
            size = cloudFile.fileSize,
            width = cloudFile.mediaWidth,
            height = cloudFile.mediaHeight,
            durationMs = cloudFile.durationSeconds.coerceAtLeast(0) * 1000L,
            dateTaken = UnifiedGalleryMerger.resolveCloudMediaTimestampMs(cloudFile),
            bucketName = existing?.bucketName ?: "TeleVault Cloud",
            favorite = cloudFile.isFavorite,
            backupState = if (UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile)) {
                MediaBackupState.BACKED_UP.name
            } else {
                existing?.backupState ?: MediaBackupState.NOT_BACKED_UP.name
            },
            uploadProgress = if (UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile)) 100 else 0,
            hash = cloudFile.sha256Hash,
            albumId = cloudFile.albumId,
            isVaultLocked = cloudFile.isVaultLocked,
            trashedAt = if (cloudFile.isDeleted) (cloudFile.deletedAt ?: System.currentTimeMillis()) else existing?.trashedAt,
            trashedScope = existing?.trashedScope,
            playbackPositionMs = existing?.playbackPositionMs ?: 0L,
            subtitleUri = existing?.subtitleUri,
            lastError = null,
            thumbnailLocalPath = cloudFile.thumbnailLocalPath ?: existing?.thumbnailLocalPath
        )
        mediaItemDao.upsert(resolved)
        resolved
    }

    suspend fun toggleFavorite(mediaId: String): Result<Boolean> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        val nextFavorite = !current.favorite
        mediaItemDao.updateFavorite(mediaId, nextFavorite)
        current.cloudInternalId?.let { cloudId ->
            val cloud = cloudFileDao.getFileById(cloudId)
            if (cloud != null && cloud.isFavorite != nextFavorite) {
                cloudOperationsRepository.toggleFavorite(cloudId)
            }
        }
        Result.success(nextFavorite)
    }

    suspend fun updatePlaybackPosition(mediaId: String, positionMs: Long) = withContext(Dispatchers.IO) {
        mediaItemDao.updatePlaybackPosition(mediaId, positionMs.coerceAtLeast(0L))
    }

    suspend fun updateSubtitleUri(mediaId: String, subtitleUri: String?) = withContext(Dispatchers.IO) {
        mediaItemDao.updateSubtitleUri(mediaId, subtitleUri)
    }

    suspend fun renameMedia(mediaId: String, newName: String): Result<Unit> = withContext(Dispatchers.IO) {
        val cleaned = newName.trim()
        if (cleaned.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Filename cannot be blank"))
        }
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        mediaItemDao.updateDisplayName(mediaId, cleaned)
        current.cloudInternalId?.let { cloudId ->
            storageRepository.renameFile(cloudId, cleaned)
        }
        Result.success(Unit)
    }

    suspend fun assignToAlbum(mediaId: String, albumId: String?): Result<Unit> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        mediaItemDao.updateAlbumId(mediaId, albumId)
        current.cloudInternalId?.let { cloudId ->
            storageRepository.assignFilesToAlbum(listOf(cloudId), albumId)
        }
        Result.success(Unit)
    }

    suspend fun setVaultLocked(mediaId: String, locked: Boolean): Result<Unit> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        mediaItemDao.updateVaultLocked(mediaId, locked)
        current.cloudInternalId?.let { cloudId ->
            cloudOperationsRepository.setVaultLocked(listOf(cloudId), locked)
        }
        Result.success(Unit)
    }

    /**
     * Moves item to TeleVault 30-day Trash for the requested scope (`DEVICE_ONLY`, `CLOUD_ONLY`, `BOTH`).
     * Cloud items are soft-deleted into Recycle Bin (`isDeleted = true`); device URI cleanup
     * is handled by platform MediaStore delete flow (API 30+ createDeleteRequest) or direct removal.
     */
    suspend fun moveToTrash(
        mediaId: String,
        scope: DeleteMediaScope
    ): Result<TrashRestoreSnapshot> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        val now = System.currentTimeMillis()
        val prevCloudDeleted = current.cloudInternalId?.let { cloudFileDao.getFileById(it)?.isDeleted } ?: false

        if (scope == DeleteMediaScope.CLOUD_ONLY || scope == DeleteMediaScope.BOTH) {
            current.cloudInternalId?.let { cloudId ->
                cloudOperationsRepository.moveToRecycleBin(listOf(cloudId))
            }
        }

        if (scope == DeleteMediaScope.DEVICE_ONLY && current.cloudInternalId != null) {
            val cloudFile = cloudFileDao.getFileById(current.cloudInternalId)
            if (cloudFile == null || !cloudFile.isCloudBackedUp) {
                return@withContext Result.failure(
                    IllegalStateException("File is not backed up to Telegram yet — keeping local copy")
                )
            }
            // Kept in cloud, only device copy is being removed -> clear localUri and deviceUniqueKey so it stays active as cloud-only
            mediaItemDao.detachDeviceCopyById(mediaId, now)
            cloudOperationsRepository.removeLocalCopyOnly(current.cloudInternalId)
        } else {
            mediaItemDao.moveToTrash(mediaId, now, scope.name)
        }

        current.deviceUniqueKey?.takeIf { it.isNotBlank() }?.let { devKey ->
            com.example.gallery.DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(
                context = context,
                uniqueKey = devKey,
                oldUriString = current.localUri
            )
        }
        if (scope != DeleteMediaScope.DEVICE_ONLY) {
            current.cloudInternalId?.takeIf { it.isNotBlank() }?.let { cloudId ->
                com.example.gallery.DeviceMediaThumbnailFetcher.invalidateCloudThumbnailsFor(
                    context = context,
                    internalId = cloudId
                )
            }
        }

        Result.success(
            TrashRestoreSnapshot(
                mediaId = mediaId,
                previousCloudDeleted = prevCloudDeleted,
                scope = scope
            )
        )
    }

    suspend fun restoreFromTrash(snapshot: TrashRestoreSnapshot): Result<Unit> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(snapshot.mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        mediaItemDao.restoreFromTrash(snapshot.mediaId)
        if (!snapshot.previousCloudDeleted && current.cloudInternalId != null) {
            cloudOperationsRepository.restoreFromRecycleBin(listOf(current.cloudInternalId))
        }
        Result.success(Unit)
    }

    suspend fun restoreFromTrashById(mediaId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val current = mediaItemDao.getById(mediaId)
            ?: return@withContext Result.failure(IllegalArgumentException("Media item not found"))
        mediaItemDao.restoreFromTrash(mediaId)
        current.cloudInternalId?.let { cloudId ->
            cloudOperationsRepository.restoreFromRecycleBin(listOf(cloudId))
        }
        Result.success(Unit)
    }

    /**
     * Purges any trashed items older than 30 days from Room and Telegram Cloud Recycle Bin.
     */
    suspend fun purgeExpiredTrash(nowMs: Long = System.currentTimeMillis()): Int = withContext(Dispatchers.IO) {
        val cutoff = nowMs - THIRTY_DAYS_MS
        val trashed = mediaItemDao.observeTrashed().first()
        val expired = trashed.filter { (it.trashedAt ?: Long.MAX_VALUE) < cutoff }
        val cloudIdsToPurge = expired.mapNotNull { it.cloudInternalId }
        if (cloudIdsToPurge.isNotEmpty()) {
            cloudOperationsRepository.permanentlyDeleteFromRecycleBin(cloudIdsToPurge)
        }
        mediaItemDao.purgeExpiredTrash(cutoff)
    }

    data class MediaIndexRepairReport(
        val removedInvalidPhotoRows: Int,
        val removedDuplicateRows: Int
    )

    /**
     * Safely and idempotently repairs the Room `media_items` photo index and internal
     * `.nomedia` markers without deleting any original media files on device or cloud backups:
     * 1. Removes `PHOTO` index entries that are actually audio, video, hidden, or music artwork.
     * 2. Deduplicates duplicate rows pointing to the exact same `localUri`, preserving the
     *    richest row (backed-up status, favorite flag, cloud reference, newest `updatedAt`).
     * 3. Clears stale thumbnail cache entries only for repaired/removed index rows.
     */
    suspend fun repairMediaIndexAndCaches(): MediaIndexRepairReport = withContext(Dispatchers.IO) {
        syncMutex.withLock {
            CloudHiddenFilter.ensureNoMediaFile(File(context.cacheDir, "audio_meta"))
            CloudHiddenFilter.ensureNoMediaFile(File(context.filesDir, "vault_thumbs"))

            val allRows = mediaItemDao.getAllSnapshot()
            val invalidIds = ArrayList<String>()
            val validRows = ArrayList<MediaItemEntity>(allRows.size)

            for (row in allRows) {
                val isPhotoRow = row.type.equals(MediaItemType.PHOTO.name, ignoreCase = true)
                val isInvalidPhoto = isPhotoRow && !CloudHiddenFilter.isGenuinePhotoCandidate(
                    mimeType = row.mimeType,
                    fileName = row.displayName,
                    relativePath = row.relativePath,
                    bucketName = row.bucketName
                )
                if (isInvalidPhoto) {
                    invalidIds.add(row.id)
                    row.deviceUniqueKey?.takeIf { it.isNotBlank() }?.let { key ->
                        runCatching {
                            DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, key, row.localUri)
                        }
                    }
                } else {
                    validRows.add(row)
                }
            }

            // Deduplicate active rows sharing the exact same non-blank localUri
            val dupIds = ArrayList<String>()
            val groupedByUri = validRows
                .filter { !it.localUri.isNullOrBlank() && it.trashedAt == null }
                .groupBy { it.localUri.orEmpty().trim() }
                .filterKeys { it.isNotEmpty() }
            for ((_, group) in groupedByUri) {
                if (group.size <= 1) continue
                val keeper = group.maxWithOrNull(
                    compareBy<MediaItemEntity> { it.backupState == MediaBackupState.BACKED_UP.name }
                        .thenBy { !it.cloudInternalId.isNullOrBlank() }
                        .thenBy { it.favorite }
                        .thenBy { it.hash.isNotBlank() }
                        .thenBy { it.updatedAt }
                ) ?: continue
                for (candidate in group) {
                    if (candidate.id != keeper.id) {
                        dupIds.add(candidate.id)
                    }
                }
            }

            val allToDelete = (invalidIds + dupIds).distinct()
            if (allToDelete.isNotEmpty()) {
                allToDelete.chunked(200).forEach { chunk ->
                    mediaItemDao.deleteByIds(chunk)
                }
            }

            MediaIndexRepairReport(
                removedInvalidPhotoRows = invalidIds.size,
                removedDuplicateRows = dupIds.size
            )
        }
    }

    fun triggerStartupTrashPurge() {
        scope.launch {
            runCatching { repairMediaIndexAndCaches() }
            runCatching { purgeExpiredTrash() }
        }
    }

    private fun isUriReadable(uriStr: String): Boolean =
        uriResolver.verifyUriExistsSync(uriStr)
}
