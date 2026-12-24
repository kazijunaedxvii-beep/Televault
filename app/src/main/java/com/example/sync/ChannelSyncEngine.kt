package com.example.sync

import androidx.compose.runtime.Immutable
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.MediaIdentityUtils
import com.example.database.BackupTrackedFileDao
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
import com.example.telegram.TdLibGateway
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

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
)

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
                conflictingIds[file.internalId] = "Multi-device conflict: newer edit kept alongside original (#${file.telegramMessageId})"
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

/**
 * Reconstructs & continuously synchronizes the cloud index (files, nested folders, albums,
 * favorites, recycle bin, vault state, and multi-device conflict preservation) from Telegram
 * private channel history.
 */
@Singleton
class ChannelSyncEngine @Inject constructor(
    private val tdLibGateway: TdLibGateway,
    private val cloudFileDao: CloudFileDao,
    private val virtualFolderDao: VirtualFolderDao,
    private val photoAlbumDao: PhotoAlbumDao,
    private val backupTrackedFileDao: BackupTrackedFileDao,
    private val settingsRepository: AppSettingsRepository,
    private val tombstoneStore: DeletedMediaTombstoneStore
) {
    private val syncMutex = Mutex()
    private val _syncState = MutableStateFlow(SyncProgressState())
    val syncState: StateFlow<SyncProgressState> = _syncState.asStateFlow()

    suspend fun reconstructFromChannelHistory(channelIdOverride: Long? = null): Result<SyncProgressState> =
        syncMutex.withLock {
            withContext(Dispatchers.IO) {
                val channelId = channelIdOverride ?: settingsRepository.getSnapshot().selectedChannelId
                    ?: return@withContext Result.failure(IllegalStateException("No Telegram storage channel selected."))

                _syncState.value = SyncProgressState(isSyncing = true)

                val existingFiles = cloudFileDao.getAllFilesForChannel(channelId)
                // Coalesce any pre-existing duplicate rows sharing the same telegramMessageId cleanly
                val duplicateOldIds = mutableListOf<String>()
                val existingByMessageId = mutableMapOf<Long, CloudFileEntity>()
                for (entry in existingFiles) {
                    val current = existingByMessageId[entry.telegramMessageId]
                    if (current == null) {
                        existingByMessageId[entry.telegramMessageId] = entry
                    } else {
                        // Prefer entry with cached path or richer metadata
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
                val existingByInternalId = existingByMessageId.values.associateBy { it.internalId }

                val recoveredFiles = mutableListOf<CloudFileEntity>()
                val batchIdOwners = mutableMapOf<String, Pair<Long, Long>>()
                var latestIndexSnapshotMsgId = 0L
                var latestFolders = emptyList<VirtualFolderEntity>()
                var latestAlbums = emptyList<PhotoAlbumEntity>()

                var fromMessageId = 0L
                var totalScanned = 0
                val seenMessageIds = mutableSetOf<Long>()

                tdLibGateway.openChat(channelId)
                try {
                    while (true) {
                        val pageResult = tdLibGateway.getChatHistoryPage(
                            chatId = channelId,
                            fromMessageId = fromMessageId,
                            limit = 100
                        )
                        val page = pageResult.getOrElse { err ->
                            val failed = _syncState.value.copy(isSyncing = false, errorMessage = err.message)
                            _syncState.value = failed
                            return@withContext Result.failure(err)
                        }

                        if (page.rawCount == 0) break

                        for (msg in page.records) {
                            if (!seenMessageIds.add(msg.messageId)) continue
                            totalScanned++

                            val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(msg.caption)
                            if (indexSnapshot != null) {
                                if (msg.messageId >= latestIndexSnapshotMsgId) {
                                    latestIndexSnapshotMsgId = msg.messageId
                                    latestFolders = indexSnapshot.folders.map {
                                        VirtualFolderEntity(
                                            folderId = it.folderId,
                                            name = it.name,
                                            parentFolderId = it.parentFolderId,
                                            createdAt = it.createdAt,
                                            colorHex = it.colorHex,
                                            telegramIndexMessageId = msg.messageId
                                        )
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
                                }
                                continue
                            }

                            if (msg.isSending || (msg.fileId == null && msg.remoteFileId.isNullOrBlank())) continue

                            val meta = CloudMetadataCodec.decodeFileCaption(msg.caption)
                            val existing = existingByMessageId[msg.messageId]
                                ?: meta?.internalId?.let { candidateId ->
                                    existingByInternalId[candidateId]?.takeIf {
                                        it.telegramChannelId == channelId && it.telegramMessageId == msg.messageId
                                    }
                                }

                            val internalId = MediaIdentityUtils.resolveUniqueInternalId(
                                preferredId = meta?.internalId ?: existing?.internalId,
                                channelId = channelId,
                                messageId = msg.messageId,
                                existingOwner = (meta?.internalId ?: existing?.internalId)?.let { existingByInternalId[it] },
                                inBatchIds = batchIdOwners
                            )
                            val isTombstoned = tombstoneStore.isCloudDeleted(internalId, channelId, msg.messageId)
                            if (isTombstoned && existing?.isDeleted != true) {
                                continue
                            }
                            batchIdOwners[internalId] = channelId to msg.messageId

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

                            recoveredFiles.add(
                                CloudFileEntity(
                                    internalId = internalId,
                                    telegramChannelId = channelId,
                                    telegramMessageId = msg.messageId,
                                    telegramFileId = msg.fileId ?: existing?.telegramFileId,
                                    telegramRemoteFileId = msg.remoteFileId ?: existing?.telegramRemoteFileId,
                                    originalFilename = resolvedName,
                                    mimeType = resolvedMime,
                                    fileSize = resolvedSize,
                                    sha256Hash = resolvedSha,
                                    uploadTimestamp = meta?.uploadTimestamp ?: (msg.dateEpochSeconds * 1000L),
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
                            )
                        }

                        // Always paginate using oldestRawMessageId so service/non-media messages never stop scanning early
                        val oldestId = page.oldestRawMessageId ?: break
                        if (oldestId == fromMessageId) break
                        fromMessageId = oldestId

                        _syncState.value = SyncProgressState(
                            isSyncing = true,
                            scannedMessages = totalScanned,
                            recoveredFiles = recoveredFiles.size,
                            recoveredFolders = latestFolders.size,
                            recoveredAlbums = latestAlbums.size
                        )
                    }
                } finally {
                    tdLibGateway.closeChat(channelId)
                }

                // Reconcile folders & albums
                if (latestIndexSnapshotMsgId > 0L) {
                    virtualFolderDao.clearAll()
                    photoAlbumDao.clearAll()
                    virtualFolderDao.upsertAll(latestFolders)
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

                // Resolve multi-device conflicts cleanly without losing any version
                val resolvedFiles = SyncConflictResolver.resolvePathConflicts(recoveredFiles)
                val conflictsCount = resolvedFiles.count { !it.conflictNote.isNullOrBlank() }

                val recoveredIds = resolvedFiles.map { it.internalId }.toSet()
                val deletedRemotelyIds = existingByMessageId.values
                    .filter { it.internalId !in recoveredIds }
                    .map { it.internalId }
                if (deletedRemotelyIds.isNotEmpty()) {
                    cloudFileDao.deleteByIds(deletedRemotelyIds)
                    backupTrackedFileDao.clearCloudLinksForDeleted(deletedRemotelyIds)
                }
                if (resolvedFiles.isNotEmpty()) {
                    cloudFileDao.upsertAll(resolvedFiles)
                }

                settingsRepository.setLastSyncTimestamp(System.currentTimeMillis())

                val finalState = SyncProgressState(
                    isSyncing = false,
                    scannedMessages = totalScanned,
                    recoveredFiles = resolvedFiles.size,
                    recoveredFolders = latestFolders.size,
                    recoveredAlbums = latestAlbums.size,
                    conflictsDetected = conflictsCount,
                    errorMessage = null
                )
                _syncState.value = finalState
                Result.success(finalState)
            }
        }

    fun resetSyncState() {
        _syncState.value = SyncProgressState()
    }

    private fun isLikelyOfflineError(err: Throwable): Boolean {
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

    /**
     * Foreground incremental sync paginating recent channel messages until catching up with local DB
     * so newly uploaded items from any device always appear without duplicates.
     */
    suspend fun syncIncremental(): Result<SyncProgressState> = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            val channelId = settingsRepository.getSnapshot().selectedChannelId
                ?: return@withContext Result.success(_syncState.value)

            _syncState.value = _syncState.value.copy(
                isSyncing = true,
                phase = GallerySyncPhase.CHECKING,
                errorMessage = null,
                isOffline = false
            )

            val existing = cloudFileDao.getAllFilesForChannel(channelId)
            val existingByMsg = existing.associateBy { it.telegramMessageId }
            val existingById = existing.associateBy { it.internalId }
            val existingFoldersById = virtualFolderDao.getAllFolders().associateByTo(mutableMapOf()) { it.folderId }
            val existingAlbumsById = photoAlbumDao.getAllAlbums().associateByTo(mutableMapOf()) { it.albumId }
            val merged = mutableListOf<CloudFileEntity>()
            val newCloudKeys = LinkedHashSet<String>()
            val batchIdOwners = mutableMapOf<String, Pair<Long, Long>>()
            val seenIds = mutableSetOf<Long>()
            var fromMessageId = 0L

            for (pageIdx in 0 until 5) {
                val page = tdLibGateway.getChatHistoryPage(chatId = channelId, fromMessageId = fromMessageId, limit = 50)
                    .getOrElse { err ->
                        val offline = isLikelyOfflineError(err)
                        _syncState.value = _syncState.value.copy(
                            isSyncing = false,
                            phase = GallerySyncPhase.ERROR,
                            errorMessage = if (offline) "Offline • Showing saved gallery" else (err.message ?: "Sync failed"),
                            isOffline = offline
                        )
                        return@withContext Result.failure(err)
                    }
                if (page.rawCount == 0) break

                var newRecordsInPage = 0
                for (msg in page.records) {
                    if (!seenIds.add(msg.messageId)) continue
                    val indexSnapshot = CloudMetadataCodec.decodeIndexMessage(msg.caption)
                    if (indexSnapshot != null) {
                        val changedFolders = indexSnapshot.folders.map {
                            VirtualFolderEntity(it.folderId, it.name, it.parentFolderId, it.createdAt, it.colorHex, msg.messageId)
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
                    val meta = CloudMetadataCodec.decodeFileCaption(msg.caption)
                    val prev = existingByMsg[msg.messageId]
                    if (prev == null) newRecordsInPage++

                    val candidateId = meta?.internalId ?: prev?.internalId
                    val internalId = MediaIdentityUtils.resolveUniqueInternalId(
                        preferredId = candidateId,
                        channelId = channelId,
                        messageId = msg.messageId,
                        existingOwner = candidateId?.let { existingById[it] },
                        inBatchIds = batchIdOwners
                    )
                    val isTombstoned = tombstoneStore.isCloudDeleted(internalId, channelId, msg.messageId)
                    if (isTombstoned && prev?.isDeleted != true) {
                        continue
                    }
                    if (prev == null) {
                        newCloudKeys.add("cloud_$internalId")
                    }
                    batchIdOwners[internalId] = channelId to msg.messageId

                    val resolvedName = meta?.originalFilename
                        ?: msg.fileName?.takeIf { it.isNotBlank() }
                        ?: prev?.originalFilename
                        ?: "file_${msg.messageId}"
                    val resolvedMime = com.example.core.util.CloudHiddenFilter.inferMimeType(
                        mimeType = meta?.mimeType ?: msg.mimeType ?: prev?.mimeType,
                        fileName = resolvedName
                    )
                    val resolvedSize = listOfNotNull(
                        meta?.fileSize?.takeIf { it > 0L },
                        msg.fileSize.takeIf { it > 0L },
                        prev?.fileSize?.takeIf { it > 0L }
                    ).firstOrNull() ?: 0L
                    val resolvedSha = meta?.sha256Hash ?: prev?.sha256Hash.orEmpty()
                    val resolvedVersion = meta?.versionNumber ?: prev?.versionNumber ?: 1
                    val contentChanged = prev != null && MediaIdentityUtils.hasContentIdentityChanged(
                        old = prev,
                        newSize = resolvedSize,
                        newSha256 = resolvedSha,
                        newVersion = resolvedVersion,
                        newMessageId = msg.messageId
                    )
                    if (contentChanged) {
                        prev?.localCachedPath?.let { runCatching { File(it).delete() } }
                        prev?.thumbnailLocalPath?.let { runCatching { File(it).delete() } }
                    }
                    val retainedCachePath = if (contentChanged) null else prev?.localCachedPath
                    val retainedThumbPath = if (contentChanged) null else prev?.thumbnailLocalPath

                    merged.add(
                        CloudFileEntity(
                            internalId = internalId,
                            telegramChannelId = channelId,
                            telegramMessageId = msg.messageId,
                            telegramFileId = msg.fileId ?: prev?.telegramFileId,
                            telegramRemoteFileId = msg.remoteFileId ?: prev?.telegramRemoteFileId,
                            originalFilename = resolvedName,
                            mimeType = resolvedMime,
                            fileSize = resolvedSize,
                            sha256Hash = resolvedSha,
                            uploadTimestamp = meta?.uploadTimestamp ?: prev?.uploadTimestamp ?: (msg.dateEpochSeconds * 1000L),
                            folderId = meta?.folderId ?: prev?.folderId,
                            relativePath = meta?.relativePath ?: prev?.relativePath,
                            albumId = meta?.albumId ?: prev?.albumId,
                            thumbnailLocalPath = retainedThumbPath,
                            thumbnailFileId = msg.thumbnailFileId ?: prev?.thumbnailFileId,
                            thumbnailRemoteFileId = msg.thumbnailRemoteFileId ?: prev?.thumbnailRemoteFileId,
                            localCachedPath = retainedCachePath,
                            isOfflinePinned = prev?.isOfflinePinned ?: false,
                            mediaWidth = meta?.mediaWidth ?: msg.width.takeIf { it > 0 } ?: prev?.mediaWidth ?: 0,
                            mediaHeight = meta?.mediaHeight ?: msg.height.takeIf { it > 0 } ?: prev?.mediaHeight ?: 0,
                            durationSeconds = meta?.durationSeconds ?: msg.durationSeconds.takeIf { it > 0 } ?: prev?.durationSeconds ?: 0,
                            syncStatus = SyncStatus.SYNCED.name,
                            isFavorite = meta?.isFavorite ?: prev?.isFavorite ?: false,
                            lastViewedAt = prev?.lastViewedAt ?: 0L,
                            isDeleted = (meta?.isDeleted == true) || (prev?.isDeleted == true) || isTombstoned,
                            deletedAt = prev?.deletedAt ?: meta?.deletedAt
                                ?: if (isTombstoned) System.currentTimeMillis() else null,
                            isVaultLocked = meta?.isVaultLocked ?: prev?.isVaultLocked ?: false,
                            isClientEncrypted = meta?.isClientEncrypted ?: prev?.isClientEncrypted ?: false,
                            ocrText = prev?.ocrText,
                            aiLabels = meta?.aiLabels ?: prev?.aiLabels,
                            exifSummary = MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(
                                prev?.exifSummary,
                                meta?.capturedTimestamp ?: 0L
                            ),
                            versionNumber = resolvedVersion,
                            conflictNote = prev?.conflictNote
                        )
                    )
                }

                // Stop paging incrementally once we've overlapped with existing records on an earlier page
                if (pageIdx > 0 && newRecordsInPage == 0) break
                val oldestId = page.oldestRawMessageId ?: break
                if (oldestId == fromMessageId) break
                fromMessageId = oldestId
            }

            val changedEntities = SyncConflictResolver.computeChangedEntities(
                existing = existing,
                merged = merged
            )
            val nowMs = System.currentTimeMillis()
            if (changedEntities.isNotEmpty()) {
                cloudFileDao.upsertAll(changedEntities)
                settingsRepository.setLastSyncTimestamp(nowMs)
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
                newItemsCount = newCloudKeys.size,
                newItemKeys = updatedNewKeys,
                lastUpdatedMs = nowMs
            )
            _syncState.value = completedState

            Result.success(completedState)
        }
    }
}
