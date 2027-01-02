package com.example.database

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface CloudFileDao {
    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeFilesByChannel(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE (telegramChannelId = :channelId OR telegramChannelId = 0) AND isDeleted = 0 AND isVaultLocked = 0 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeFilesForChannelOrLocal(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = 0 AND isDeleted = 0 AND isVaultLocked = 0 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeLocalOnlyFiles(): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND (mimeType NOT LIKE 'audio/%' AND mimeType NOT LIKE 'video/%') AND LOWER(originalFilename) NOT LIKE '%.mp3' AND LOWER(originalFilename) NOT LIKE '%.flac' AND LOWER(originalFilename) NOT LIKE '%.wav' AND LOWER(originalFilename) NOT LIKE '%.aac' AND LOWER(originalFilename) NOT LIKE '%.m4a' AND LOWER(originalFilename) NOT LIKE '%.ogg' AND LOWER(originalFilename) NOT LIKE '%.opus' AND LOWER(originalFilename) NOT LIKE '%.wma' AND (mimeType LIKE 'image/%' OR LOWER(originalFilename) LIKE '%.jpg' OR LOWER(originalFilename) LIKE '%.jpeg' OR LOWER(originalFilename) LIKE '%.png' OR LOWER(originalFilename) LIKE '%.webp' OR LOWER(originalFilename) LIKE '%.heic' OR LOWER(originalFilename) LIKE '%.heif' OR LOWER(originalFilename) LIKE '%.gif' OR LOWER(originalFilename) LIKE '%.bmp' OR LOWER(originalFilename) LIKE '%.avif' OR LOWER(originalFilename) LIKE '%.dng') AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%' AND LOWER(relativePath) NOT LIKE '%albumthumbs%' AND LOWER(relativePath) NOT LIKE '%audio_meta%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeImagesByChannel(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND (mimeType LIKE 'video/%' OR LOWER(originalFilename) LIKE '%.mp4' OR LOWER(originalFilename) LIKE '%.mov' OR LOWER(originalFilename) LIKE '%.mkv' OR LOWER(originalFilename) LIKE '%.webm' OR LOWER(originalFilename) LIKE '%.m4v' OR LOWER(originalFilename) LIKE '%.3gp' OR LOWER(originalFilename) LIKE '%.avi') AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeVideosByChannel(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun pagingSourceByChannel(channelId: Long): PagingSource<Int, CloudFileEntity>

    @Query("SELECT COUNT(*) FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND (mimeType LIKE 'image/%' OR mimeType LIKE 'video/%') AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%'))")
    suspend fun countMediaByChannel(channelId: Long): Int

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND (mimeType LIKE 'image/%' OR mimeType LIKE 'video/%') AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC LIMIT :limit")
    suspend fun loadMediaFirstPage(channelId: Long, limit: Int): List<CloudFileEntity>

    @Query(
        """
        SELECT * FROM cloud_files
        WHERE telegramChannelId = :channelId
          AND isDeleted = 0
          AND isVaultLocked = 0
          AND (mimeType LIKE 'image/%' OR mimeType LIKE 'video/%')
          AND originalFilename NOT LIKE '.%'
          AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%'))
          AND (
              uploadTimestamp < :cursorTimestamp
              OR (uploadTimestamp = :cursorTimestamp AND telegramMessageId < :cursorMessageId)
              OR (uploadTimestamp = :cursorTimestamp AND telegramMessageId = :cursorMessageId AND internalId > :cursorInternalId)
          )
        ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC
        LIMIT :limit
        """
    )
    suspend fun loadMediaAfterCursor(
        channelId: Long,
        cursorTimestamp: Long,
        cursorMessageId: Long,
        cursorInternalId: String,
        limit: Int
    ): List<CloudFileEntity>

    @Query(
        """
        SELECT DISTINCT c.* FROM cloud_files c
        LEFT JOIN media_album_links l
          ON c.internalId = l.cloudFileInternalId AND l.albumId = :albumId
        WHERE (c.telegramChannelId = :channelId OR c.telegramChannelId = 0)
          AND c.isDeleted = 0
          AND c.isVaultLocked = 0
          AND (c.albumId = :albumId OR l.albumId = :albumId)
          AND c.originalFilename NOT LIKE '.%'
          AND (c.relativePath IS NULL OR (c.relativePath NOT LIKE '.%' AND c.relativePath NOT LIKE '%/.%'))
        ORDER BY c.uploadTimestamp DESC, c.telegramMessageId DESC, c.internalId ASC
        """
    )
    fun observeFilesByAlbum(channelId: Long, albumId: String): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE (telegramChannelId = :channelId OR telegramChannelId = 0) AND isDeleted = 0 AND isVaultLocked = 0 AND isFavorite = 1 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeFavoriteFiles(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 0 AND lastViewedAt > 0 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY lastViewedAt DESC, telegramMessageId DESC LIMIT 25")
    fun observeRecentlyViewed(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 1 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY deletedAt DESC, telegramMessageId DESC")
    fun observeDeletedFiles(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND isVaultLocked = 1 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeVaultFiles(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE (telegramChannelId = :channelId OR telegramChannelId = 0) AND isDeleted = 0 AND isVaultLocked = 1 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeVaultFilesForChannelOrLocal(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE (telegramChannelId = :channelId OR telegramChannelId = 0) AND isDeleted = 0 AND isVaultLocked = 1 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    suspend fun getVaultFilesForChannelOrLocal(channelId: Long): List<CloudFileEntity>

    @Query("SELECT * FROM cloud_files WHERE isDeleted = 0 AND isVaultLocked = 1 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    suspend fun getAllActiveVaultFiles(): List<CloudFileEntity>

    @Query("SELECT * FROM cloud_files WHERE isDeleted = 0 AND isVaultLocked = 1 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeAllActiveVaultFiles(): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND syncStatus = 'SYNCED' AND isDeleted = 0 AND isOfflinePinned = 1 AND originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    fun observeOfflinePinnedFiles(channelId: Long): Flow<List<CloudFileEntity>>

    @Query("SELECT * FROM cloud_files WHERE internalId = :internalId")
    fun observeFileById(internalId: String): Flow<CloudFileEntity?>

    @Query("SELECT * FROM cloud_files WHERE internalId = :internalId")
    suspend fun getFileById(internalId: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE internalId IN (:ids)")
    suspend fun getFilesByIds(ids: List<String>): List<CloudFileEntity>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId")
    suspend fun getAllFilesForChannel(channelId: Long): List<CloudFileEntity>

    @Query("SELECT MAX(telegramMessageId) FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0")
    suspend fun getMaxMessageIdForChannel(channelId: Long): Long?

    @Query("SELECT telegramMessageId, mimeType, originalFilename FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND telegramMessageId > 0")
    suspend fun getMessageIdAndMimeForChannel(channelId: Long): List<ChannelFileCountRow>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 LIMIT 1")
    suspend fun findBySha256(channelId: Long, sha256: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND syncStatus = 'SYNCED' AND isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 LIMIT 1")
    suspend fun findBackedUpBySha256(channelId: Long, sha256: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 LIMIT 1")
    suspend fun findBySha256AnyChannel(sha256: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId != 0 AND telegramMessageId > 0 AND syncStatus = 'SYNCED' AND isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 LIMIT 1")
    suspend fun findBackedUpBySha256AnyChannel(sha256: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 AND relativePath = :relativePath LIMIT 1")
    suspend fun findBySha256AndRelativePath(channelId: Long, sha256: String, relativePath: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND syncStatus = 'SYNCED' AND isDeleted = 0 AND sha256Hash != '' AND sha256Hash = :sha256 AND relativePath = :relativePath LIMIT 1")
    suspend fun findBackedUpBySha256AndRelativePath(channelId: Long, sha256: String, relativePath: String): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId = :messageId LIMIT 1")
    suspend fun findByMessageId(channelId: Long, messageId: Long): CloudFileEntity?

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND isDeleted = 0 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC")
    suspend fun getBackedUpFilesForChannel(channelId: Long): List<CloudFileEntity>

    @Query("SELECT COUNT(*) FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND isDeleted = 0")
    suspend fun countBackedUpFilesForChannel(channelId: Long): Int

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId > 0 AND isDeleted = 0 ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC LIMIT :limit")
    suspend fun loadBackedUpFilesFirstPage(channelId: Long, limit: Int): List<CloudFileEntity>

    @Query(
        """
        SELECT * FROM cloud_files
        WHERE telegramChannelId = :channelId
          AND telegramMessageId > 0
          AND isDeleted = 0
          AND (
              uploadTimestamp < :cursorTimestamp
              OR (uploadTimestamp = :cursorTimestamp AND telegramMessageId < :cursorMessageId)
              OR (uploadTimestamp = :cursorTimestamp AND telegramMessageId = :cursorMessageId AND internalId > :cursorInternalId)
          )
        ORDER BY uploadTimestamp DESC, telegramMessageId DESC, internalId ASC
        LIMIT :limit
        """
    )
    suspend fun loadBackedUpFilesAfterCursor(
        channelId: Long,
        cursorTimestamp: Long,
        cursorMessageId: Long,
        cursorInternalId: String,
        limit: Int
    ): List<CloudFileEntity>

    @Query(
        """
        SELECT fileSize FROM cloud_files
        WHERE telegramChannelId = :channelId
          AND telegramMessageId > 0
          AND isDeleted = 0
          AND fileSize > 0
        GROUP BY fileSize
        HAVING COUNT(*) >= 2
        """
    )
    suspend fun getDuplicateCandidateFileSizes(channelId: Long): List<Long>

    @Query("SELECT * FROM cloud_files WHERE telegramChannelId = :channelId AND isDeleted = 0 AND telegramMessageId IN (:messageIds)")
    suspend fun getActiveFilesByMessageIds(channelId: Long, messageIds: List<Long>): List<CloudFileEntity>

    @Query("SELECT * FROM cloud_files WHERE localCachedPath IS NOT NULL AND isOfflinePinned = 0 ORDER BY lastViewedAt ASC, uploadTimestamp ASC")
    suspend fun getEvictableCachedFiles(): List<CloudFileEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: CloudFileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(files: List<CloudFileEntity>)

    @Query("UPDATE cloud_files SET localCachedPath = :localPath, telegramFileId = COALESCE(:fileId, telegramFileId), fileSize = CASE WHEN (fileSize <= 0 OR sha256Hash = '') AND :resolvedSize > 0 THEN :resolvedSize ELSE fileSize END WHERE internalId = :internalId")
    suspend fun updateLocalCachePath(internalId: String, localPath: String?, fileId: Int? = null, resolvedSize: Long = 0L)

    @Query("UPDATE cloud_files SET telegramFileId = COALESCE(:fileId, telegramFileId), telegramRemoteFileId = COALESCE(:remoteFileId, telegramRemoteFileId), thumbnailFileId = COALESCE(:thumbFileId, thumbnailFileId), thumbnailRemoteFileId = COALESCE(:thumbRemoteFileId, thumbnailRemoteFileId), fileSize = CASE WHEN fileSize <= 0 AND :fileSize > 0 THEN :fileSize ELSE fileSize END WHERE internalId = :internalId")
    suspend fun updateTelegramHandles(
        internalId: String,
        fileId: Int?,
        remoteFileId: String?,
        thumbFileId: Int?,
        thumbRemoteFileId: String?,
        fileSize: Long
    )

    @Query("UPDATE cloud_files SET thumbnailLocalPath = :thumbPath WHERE internalId = :internalId")
    suspend fun updateThumbnailPath(internalId: String, thumbPath: String)

    @Query("UPDATE cloud_files SET mediaWidth = :width, mediaHeight = :height WHERE internalId = :internalId AND (mediaWidth <= 0 OR mediaHeight <= 0)")
    suspend fun updateMediaDimensions(internalId: String, width: Int, height: Int)

    @Query("UPDATE cloud_files SET isOfflinePinned = :pinned WHERE internalId = :internalId")
    suspend fun setOfflinePinned(internalId: String, pinned: Boolean)

    @Query("UPDATE cloud_files SET isFavorite = :favorite WHERE internalId = :internalId")
    suspend fun setFavorite(internalId: String, favorite: Boolean)

    @Query("UPDATE cloud_files SET lastViewedAt = :viewedAt WHERE internalId = :internalId")
    suspend fun updateLastViewedAt(internalId: String, viewedAt: Long)

    @Query("UPDATE cloud_files SET ocrText = :ocrText, aiLabels = :aiLabels, exifSummary = COALESCE(:exifSummary, exifSummary) WHERE internalId = :internalId")
    suspend fun updateSearchEnrichment(internalId: String, ocrText: String?, aiLabels: String?, exifSummary: String? = null)

    @Query("UPDATE cloud_files SET folderId = :folderId WHERE internalId IN (:ids)")
    suspend fun updateFolderIdForIds(ids: List<String>, folderId: String?)

    @Transaction
    suspend fun bulkAssignFolder(ids: List<String>, folderId: String?, chunkSize: Int = 400) {
        val safeChunk = chunkSize.coerceIn(1, 500)
        ids.filter(String::isNotBlank)
            .distinct()
            .chunked(safeChunk)
            .forEach { chunk ->
                updateFolderIdForIds(chunk, folderId)
            }
    }

    @Query("DELETE FROM cloud_files WHERE internalId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM cloud_files WHERE telegramChannelId = :channelId AND telegramMessageId IN (:messageIds)")
    suspend fun deleteByMessageIds(channelId: Long, messageIds: List<Long>)

    @Query("DELETE FROM cloud_files WHERE telegramChannelId = :channelId")
    suspend fun clearChannel(channelId: Long)

    @Query("DELETE FROM cloud_files")
    suspend fun clearAll()
}

@Dao
interface VirtualFolderDao {
    @Query("SELECT * FROM virtual_folders WHERE name NOT LIKE '.%' ORDER BY name ASC")
    fun observeAllFolders(): Flow<List<VirtualFolderEntity>>

    @Query("SELECT * FROM virtual_folders WHERE name NOT LIKE '.%' ORDER BY name ASC")
    suspend fun getAllFolders(): List<VirtualFolderEntity>

    @Query("SELECT * FROM virtual_folders WHERE name = :name AND ((:parentId IS NULL AND parentFolderId IS NULL) OR parentFolderId = :parentId) LIMIT 1")
    suspend fun findByNameAndParent(name: String, parentId: String?): VirtualFolderEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: VirtualFolderEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(folders: List<VirtualFolderEntity>)

    @Query("DELETE FROM virtual_folders WHERE folderId = :folderId")
    suspend fun deleteFolder(folderId: String)

    @Query("DELETE FROM virtual_folders")
    suspend fun clearAll()
}

@Dao
interface PhotoAlbumDao {
    @Query("SELECT * FROM photo_albums ORDER BY createdAt DESC")
    fun observeAllAlbums(): Flow<List<PhotoAlbumEntity>>

    @Query("SELECT * FROM photo_albums ORDER BY createdAt DESC")
    suspend fun getAllAlbums(): List<PhotoAlbumEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(album: PhotoAlbumEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(albums: List<PhotoAlbumEntity>)

    @Query("DELETE FROM photo_albums WHERE albumId = :albumId")
    suspend fun deleteAlbum(albumId: String)

    @Query("DELETE FROM photo_albums")
    suspend fun clearAll()
}

@Dao
interface MediaAlbumLinkDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(link: MediaAlbumLinkEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(links: List<MediaAlbumLinkEntity>)

    @Query("SELECT * FROM media_album_links WHERE cloudFileInternalId = :fileId ORDER BY albumName ASC")
    suspend fun getLinksForFile(fileId: String): List<MediaAlbumLinkEntity>

    @Query("SELECT * FROM media_album_links WHERE cloudFileInternalId = :fileId ORDER BY albumName ASC")
    fun observeLinksForFile(fileId: String): Flow<List<MediaAlbumLinkEntity>>

    @Query("SELECT cloudFileInternalId FROM media_album_links WHERE albumId = :albumId")
    suspend fun getFileIdsForAlbum(albumId: String): List<String>

    @Query("DELETE FROM media_album_links WHERE albumId = :albumId")
    suspend fun deleteForAlbum(albumId: String)

    @Query("DELETE FROM media_album_links WHERE cloudFileInternalId IN (:fileIds)")
    suspend fun deleteForFiles(fileIds: List<String>)

    @Query("DELETE FROM media_album_links")
    suspend fun clearAll()
}

@Dao
interface PendingUploadDao {
    @Query("SELECT * FROM pending_uploads WHERE originalFilename NOT LIKE '.%' AND (relativePath IS NULL OR (relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%')) AND NOT (mimeType LIKE 'image/%' AND fileSize <= 0) ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<PendingUploadEntity>>

    @Query("SELECT * FROM pending_uploads WHERE status IN ('PENDING', 'FAILED', 'UPLOADING', 'SYNCED') ORDER BY createdAt ASC")
    suspend fun getActionableUploads(): List<PendingUploadEntity>

    @Query("SELECT * FROM pending_uploads WHERE uploadId = :uploadId LIMIT 1")
    suspend fun findById(uploadId: String): PendingUploadEntity?

    @Query("SELECT * FROM pending_uploads WHERE sha256Hash != '' AND sha256Hash = :sha256 LIMIT 1")
    suspend fun findBySha256(sha256: String): PendingUploadEntity?

    @Query("SELECT * FROM pending_uploads WHERE sourceUri = :sourceUri LIMIT 1")
    suspend fun findBySourceUri(sourceUri: String): PendingUploadEntity?

    @Query("SELECT * FROM pending_uploads WHERE tempMessageId = :messageId LIMIT 1")
    suspend fun findByTempMessageId(messageId: Long): PendingUploadEntity?

    @Query("SELECT * FROM pending_uploads WHERE telegramFileId = :fileId LIMIT 1")
    suspend fun findByTelegramFileId(fileId: Int): PendingUploadEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(upload: PendingUploadEntity)

    @Query("UPDATE pending_uploads SET status = :status, bytesUploaded = :bytesUploaded, lastError = :lastError WHERE uploadId = :uploadId")
    suspend fun updateProgress(uploadId: String, status: String, bytesUploaded: Long, lastError: String? = null)

    @Query("DELETE FROM pending_uploads WHERE uploadId = :uploadId")
    suspend fun deleteById(uploadId: String)

    @Query("DELETE FROM pending_uploads")
    suspend fun clearAll()
}

@Dao
interface FileVersionDao {
    @Query("SELECT * FROM file_versions WHERE fileInternalId = :fileInternalId ORDER BY versionNumber DESC")
    fun observeVersions(fileInternalId: String): Flow<List<FileVersionEntity>>

    @Query("SELECT * FROM file_versions WHERE fileInternalId = :fileInternalId ORDER BY versionNumber DESC")
    suspend fun getVersions(fileInternalId: String): List<FileVersionEntity>

    @Query("SELECT * FROM file_versions WHERE versionId = :versionId LIMIT 1")
    suspend fun findById(versionId: String): FileVersionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(version: FileVersionEntity)

    @Query("DELETE FROM file_versions WHERE fileInternalId = :fileInternalId")
    suspend fun deleteForFile(fileInternalId: String)

    @Query("DELETE FROM file_versions WHERE fileInternalId IN (:fileInternalIds)")
    suspend fun deleteForFiles(fileInternalIds: List<String>)

    @Query("DELETE FROM file_versions")
    suspend fun clearAll()
}

@Dao
interface TransferRecordDao {
    @Query("SELECT * FROM transfer_records WHERE fileName NOT LIKE '.%' ORDER BY updatedAt DESC LIMIT 1000")
    fun observeAll(): Flow<List<TransferRecordEntity>>

    @Query("SELECT * FROM transfer_records WHERE fileName NOT LIKE '.%' ORDER BY updatedAt DESC LIMIT 1000")
    suspend fun getAllTransfers(): List<TransferRecordEntity>

    @Query("SELECT * FROM transfer_records WHERE transferId = :transferId LIMIT 1")
    suspend fun findById(transferId: String): TransferRecordEntity?

    @Query("SELECT * FROM transfer_records WHERE idempotencyKey IS NOT NULL AND idempotencyKey = :key LIMIT 1")
    suspend fun findByIdempotencyKey(key: String): TransferRecordEntity?

    @Query("SELECT * FROM transfer_records WHERE status IN ('PENDING', 'INITIALIZING', 'ACTIVE', 'WAITING_FOR_NETWORK', 'RETRYING') ORDER BY createdAt ASC")
    suspend fun getActionableTransfers(): List<TransferRecordEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: TransferRecordEntity)

    @Query("DELETE FROM transfer_records WHERE status IN ('COMPLETED', 'CANCELLED')")
    suspend fun clearCompleted()

    @Query("DELETE FROM transfer_records WHERE transferId = :transferId")
    suspend fun deleteById(transferId: String)

    @Query("DELETE FROM transfer_records")
    suspend fun clearAll()
}

@Dao
interface BackupFolderDao {
    @Query("SELECT * FROM backup_folders ORDER BY addedAt DESC")
    fun observeAllFolders(): Flow<List<BackupFolderConfigEntity>>

    @Query("SELECT * FROM backup_folders ORDER BY addedAt DESC")
    suspend fun getAllFolders(): List<BackupFolderConfigEntity>

    @Query("SELECT * FROM backup_folders WHERE treeUri = :treeUri LIMIT 1")
    suspend fun getByTreeUri(treeUri: String): BackupFolderConfigEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(folder: BackupFolderConfigEntity)

    @Query("UPDATE backup_folders SET isEnabled = :enabled WHERE treeUri = :treeUri")
    suspend fun setEnabled(treeUri: String, enabled: Boolean)

    @Query("DELETE FROM backup_folders WHERE treeUri = :treeUri")
    suspend fun deleteByTreeUri(treeUri: String)

    @Query("DELETE FROM backup_folders")
    suspend fun clearAll()
}

@Dao
interface BackupTrackedFileDao {
    @Query("SELECT * FROM backup_tracked_files WHERE fileName NOT LIKE '.%' AND relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%' AND NOT (mimeType LIKE 'image/%' AND fileSize <= 0) ORDER BY updatedAt DESC")
    fun observeAllTrackedFiles(): Flow<List<BackupTrackedFileEntity>>

    @Query("SELECT * FROM backup_tracked_files WHERE treeUri = :treeUri ORDER BY relativePath ASC")
    suspend fun getByTreeUri(treeUri: String): List<BackupTrackedFileEntity>

    @Query("SELECT * FROM backup_tracked_files")
    suspend fun getAllTrackedFiles(): List<BackupTrackedFileEntity>

    @Query("SELECT * FROM backup_tracked_files WHERE sourceUri = :sourceUri LIMIT 1")
    suspend fun findBySourceUri(sourceUri: String): BackupTrackedFileEntity?

    @Query("SELECT * FROM backup_tracked_files WHERE pendingUploadId = :uploadId LIMIT 1")
    suspend fun findByPendingUploadId(uploadId: String): BackupTrackedFileEntity?

    @Query("SELECT * FROM backup_tracked_files WHERE cloudFileInternalId = :internalId LIMIT 1")
    suspend fun findByCloudFileId(internalId: String): BackupTrackedFileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(file: BackupTrackedFileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(files: List<BackupTrackedFileEntity>)

    @Query("DELETE FROM backup_tracked_files WHERE treeUri = :treeUri")
    suspend fun deleteByTreeUri(treeUri: String)

    @Query("DELETE FROM backup_tracked_files WHERE sourceUri = :sourceUri")
    suspend fun deleteBySourceUri(sourceUri: String)

    @Query("UPDATE backup_tracked_files SET cloudFileInternalId = NULL, telegramMessageId = NULL, telegramFileId = NULL, status = 'DETECTED', updatedAt = :now WHERE cloudFileInternalId IN (:cloudIds)")
    suspend fun clearCloudLinksForDeleted(cloudIds: List<String>, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM backup_tracked_files")
    suspend fun clearAll()
}

@Dao
interface BackupHistoryDao {
    @Query("SELECT * FROM backup_history WHERE fileName NOT LIKE '.%' AND relativePath NOT LIKE '.%' AND relativePath NOT LIKE '%/.%' ORDER BY timestamp DESC LIMIT 200")
    fun observeRecentHistory(): Flow<List<BackupHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: BackupHistoryEntity)

    @Query("DELETE FROM backup_history WHERE timestamp < :olderThan")
    suspend fun pruneOlderThan(olderThan: Long)

    @Query("DELETE FROM backup_history")
    suspend fun clearAll()
}

@Dao
interface MediaItemDao {
    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 ORDER BY dateTaken DESC, id ASC")
    fun observeActiveMedia(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 ORDER BY dateTaken DESC, id ASC")
    fun pagingSourceActiveMedia(): PagingSource<Int, MediaItemEntity>

    @Query("SELECT COUNT(*) FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0")
    suspend fun countActiveMedia(): Int

    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 ORDER BY dateTaken DESC, id ASC LIMIT :limit")
    suspend fun loadActiveMediaFirstPage(limit: Int): List<MediaItemEntity>

    @Query(
        """
        SELECT * FROM media_items
        WHERE trashedAt IS NULL
          AND isVaultLocked = 0
          AND (dateTaken < :cursorDateTaken OR (dateTaken = :cursorDateTaken AND id > :cursorId))
        ORDER BY dateTaken DESC, id ASC
        LIMIT :limit
        """
    )
    suspend fun loadActiveMediaAfterCursor(
        cursorDateTaken: Long,
        cursorId: String,
        limit: Int
    ): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 AND deviceUniqueKey IS NOT NULL ORDER BY dateTaken DESC, id ASC LIMIT :limit")
    suspend fun loadActiveDeviceCachedFirstPage(limit: Int): List<MediaItemEntity>

    @Query(
        """
        SELECT * FROM media_items
        WHERE trashedAt IS NULL
          AND isVaultLocked = 0
          AND deviceUniqueKey IS NOT NULL
          AND (dateTaken < :cursorDateTaken OR (dateTaken = :cursorDateTaken AND id > :cursorId))
        ORDER BY dateTaken DESC, id ASC
        LIMIT :limit
        """
    )
    suspend fun loadActiveDeviceCachedAfterCursor(
        cursorDateTaken: Long,
        cursorId: String,
        limit: Int
    ): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    fun observeById(id: String): Flow<MediaItemEntity?>

    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 AND favorite = 1 ORDER BY dateTaken DESC")
    fun observeFavorites(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items WHERE trashedAt IS NOT NULL ORDER BY trashedAt DESC")
    fun observeTrashed(): Flow<List<MediaItemEntity>>

    @Query("SELECT * FROM media_items")
    suspend fun getAllSnapshot(): List<MediaItemEntity>

    @Query("SELECT * FROM media_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE localUri = :localUri LIMIT 1")
    suspend fun getByLocalUri(localUri: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE deviceUniqueKey = :deviceUniqueKey LIMIT 1")
    suspend fun getByDeviceUniqueKey(deviceUniqueKey: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE hash != '' AND hash = :hash LIMIT 1")
    suspend fun getByHash(hash: String): MediaItemEntity?

    @Query("SELECT * FROM media_items WHERE telegramFileId = :fileId LIMIT 1")
    suspend fun getByTelegramFileId(fileId: Int): MediaItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: MediaItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<MediaItemEntity>)

    @Query("UPDATE media_items SET favorite = :favorite, updatedAt = :now WHERE id = :id")
    suspend fun updateFavorite(id: String, favorite: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET backupState = :state, uploadProgress = :progress, telegramFileId = COALESCE(:telegramFileId, telegramFileId), telegramMessageId = COALESCE(:telegramMessageId, telegramMessageId), lastError = :lastError, updatedAt = :now WHERE id = :id")
    suspend fun updateBackupState(
        id: String,
        state: String,
        progress: Int,
        telegramFileId: Int? = null,
        telegramMessageId: Long? = null,
        lastError: String? = null,
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE media_items SET localUri = :localUri, updatedAt = :now WHERE id = :id")
    suspend fun updateLocalUri(id: String, localUri: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET uriStatus = :uriStatus, lastError = :lastError, updatedAt = :now WHERE id = :id")
    suspend fun updateUriStatus(
        id: String,
        uriStatus: String,
        lastError: String? = null,
        now: Long = System.currentTimeMillis()
    )

    @Query(
        """
        UPDATE media_items SET
            localUri = :localUri,
            deviceUniqueKey = :deviceUniqueKey,
            mediaStoreId = :mediaStoreId,
            volumeName = :volumeName,
            relativePath = :relativePath,
            dateModifiedSec = :dateModifiedSec,
            displayName = CASE WHEN :displayName != '' THEN :displayName ELSE displayName END,
            bucketName = CASE WHEN :bucketName != '' THEN :bucketName ELSE bucketName END,
            size = CASE WHEN :size > 0 THEN :size ELSE size END,
            width = CASE WHEN :width > 0 THEN :width ELSE width END,
            height = CASE WHEN :height > 0 THEN :height ELSE height END,
            uriStatus = :uriStatus,
            lastError = NULL,
            updatedAt = :now
        WHERE id = :id
        """
    )
    suspend fun updateRecoveredMediaReference(
        id: String,
        localUri: String,
        deviceUniqueKey: String?,
        mediaStoreId: Long,
        volumeName: String?,
        relativePath: String?,
        dateModifiedSec: Long,
        displayName: String,
        bucketName: String,
        size: Long,
        width: Int,
        height: Int,
        uriStatus: String = "VALID",
        now: Long = System.currentTimeMillis()
    )

    @Query("UPDATE media_items SET displayName = :displayName, updatedAt = :now WHERE id = :id")
    suspend fun updateDisplayName(id: String, displayName: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET albumId = :albumId, updatedAt = :now WHERE id = :id")
    suspend fun updateAlbumId(id: String, albumId: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET isVaultLocked = :locked, updatedAt = :now WHERE id = :id")
    suspend fun updateVaultLocked(id: String, locked: Boolean, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET playbackPositionMs = :positionMs, updatedAt = :now WHERE id = :id")
    suspend fun updatePlaybackPosition(id: String, positionMs: Long, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET subtitleUri = :subtitleUri, updatedAt = :now WHERE id = :id")
    suspend fun updateSubtitleUri(id: String, subtitleUri: String?, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET trashedAt = :trashedAt, trashedScope = :scope, updatedAt = :trashedAt WHERE id = :id")
    suspend fun moveToTrash(id: String, trashedAt: Long, scope: String)

    @Query("UPDATE media_items SET trashedAt = NULL, trashedScope = NULL, updatedAt = :now WHERE id = :id")
    suspend fun restoreFromTrash(id: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET trashedAt = :trashedAt, trashedScope = :scope, updatedAt = :trashedAt WHERE deviceUniqueKey IN (:deviceKeys) AND (cloudInternalId IS NULL OR cloudInternalId = '')")
    suspend fun trashByDeviceKeys(deviceKeys: List<String>, trashedAt: Long, scope: String)

    @Query("UPDATE media_items SET trashedAt = NULL, trashedScope = NULL, updatedAt = :now WHERE deviceUniqueKey IN (:deviceKeys)")
    suspend fun restoreByDeviceKeys(deviceKeys: List<String>, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET localUri = NULL, deviceUniqueKey = NULL, updatedAt = :now WHERE id = :id")
    suspend fun detachDeviceCopyById(id: String, now: Long = System.currentTimeMillis())

    @Query("UPDATE media_items SET trashedAt = :trashedAt, trashedScope = :scope, updatedAt = :trashedAt WHERE cloudInternalId IN (:cloudIds)")
    suspend fun trashByCloudIds(cloudIds: List<String>, trashedAt: Long, scope: String)

    @Query("UPDATE media_items SET trashedAt = NULL, trashedScope = NULL, updatedAt = :now WHERE cloudInternalId IN (:cloudIds)")
    suspend fun restoreByCloudIds(cloudIds: List<String>, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM media_items WHERE deviceUniqueKey IN (:deviceKeys) AND (cloudInternalId IS NULL OR cloudInternalId = '')")
    suspend fun deleteLocalOnlyByDeviceKeys(deviceKeys: List<String>)

    @Query("UPDATE media_items SET localUri = NULL, deviceUniqueKey = NULL, updatedAt = :now WHERE deviceUniqueKey IN (:deviceKeys) AND cloudInternalId IS NOT NULL AND cloudInternalId != ''")
    suspend fun detachDeviceCopyByDeviceKeys(deviceKeys: List<String>, now: Long = System.currentTimeMillis())

    @Query("SELECT deviceUniqueKey FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 AND deviceUniqueKey IS NOT NULL")
    suspend fun getActiveDeviceKeys(): List<String>

    @Query("DELETE FROM media_items WHERE trashedAt IS NOT NULL AND trashedAt < :cutoffMs")
    suspend fun purgeExpiredTrash(cutoffMs: Long): Int

    @Query("DELETE FROM media_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM media_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Transaction
    suspend fun reconcileUpsertAndPruneDuplicates(
        itemsToUpsert: List<MediaItemEntity>,
        supersededDuplicateIds: List<String>
    ) {
        if (itemsToUpsert.isNotEmpty()) {
            upsertAll(itemsToUpsert)
        }
        if (supersededDuplicateIds.isNotEmpty()) {
            supersededDuplicateIds.chunked(200).forEach { chunk ->
                deleteByIds(chunk)
            }
        }
    }

    @Query("SELECT * FROM media_items WHERE trashedAt IS NULL AND isVaultLocked = 0 AND deviceUniqueKey IS NOT NULL ORDER BY dateTaken DESC, id ASC")
    suspend fun getActiveDeviceCached(): List<MediaItemEntity>

    suspend fun loadAllActiveDeviceCachedBatched(pageSize: Int = 1_000): List<MediaItemEntity> {
        val safeLimit = pageSize.coerceIn(100, 2_000)
        val first = loadActiveDeviceCachedFirstPage(safeLimit)
        if (first.size < safeLimit) return first
        val combined = ArrayList<MediaItemEntity>(first.size * 2)
        combined.addAll(first)
        var last = first.last()
        while (true) {
            val page = loadActiveDeviceCachedAfterCursor(
                cursorDateTaken = last.dateTaken,
                cursorId = last.id,
                limit = safeLimit
            )
            if (page.isEmpty()) break
            combined.addAll(page)
            if (page.size < safeLimit) break
            last = page.last()
        }
        return combined
    }

    @Query("UPDATE media_items SET thumbnailLocalPath = :thumbnailLocalPath, updatedAt = :now WHERE id = :id")
    suspend fun updateThumbnailLocalPath(id: String, thumbnailLocalPath: String?, now: Long = System.currentTimeMillis())

    @Query("DELETE FROM media_items WHERE deviceUniqueKey IS NULL")
    suspend fun deleteCloudOnlyItems()

    @Query("DELETE FROM media_items")
    suspend fun clearAll()
}

@Dao
interface AudioMetadataDao {
    @Query("SELECT * FROM audio_metadata_cache")
    fun observeAll(): Flow<List<AudioMetadataEntity>>

    @Query("SELECT * FROM audio_metadata_cache")
    suspend fun getAll(): List<AudioMetadataEntity>

    @Query("SELECT * FROM audio_metadata_cache WHERE fileId = :fileId LIMIT 1")
    suspend fun getByFileId(fileId: String): AudioMetadataEntity?

    @Query("SELECT * FROM audio_metadata_cache WHERE stableFileKey = :stableFileKey LIMIT 1")
    suspend fun getByStableKey(stableFileKey: String): AudioMetadataEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: AudioMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<AudioMetadataEntity>)

    @Query("DELETE FROM audio_metadata_cache WHERE fileId = :fileId")
    suspend fun deleteByFileId(fileId: String)

    @Query("DELETE FROM audio_metadata_cache")
    suspend fun clearAll()
}

@Dao
interface CloudFileFingerprintDao {
    @Query("SELECT * FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId")
    fun observeForChannel(channelId: Long): Flow<List<CloudFileFingerprintEntity>>

    @Query("SELECT * FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId")
    suspend fun getAllForChannel(channelId: Long): List<CloudFileFingerprintEntity>

    @Query("SELECT COUNT(*) FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId")
    suspend fun countForChannel(channelId: Long): Int

    @Query("SELECT COUNT(*) FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId AND indexStatus IN ('INDEXED_THUMBNAIL', 'VERIFIED_EXACT')")
    suspend fun countIndexedForChannel(channelId: Long): Int

    @Query("SELECT * FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId ORDER BY internalId ASC LIMIT :limit")
    suspend fun loadPageFirst(channelId: Long, limit: Int): List<CloudFileFingerprintEntity>

    @Query("SELECT * FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId AND internalId > :cursorInternalId ORDER BY internalId ASC LIMIT :limit")
    suspend fun loadPageAfter(channelId: Long, cursorInternalId: String, limit: Int): List<CloudFileFingerprintEntity>

    @Query(
        """
        SELECT f.* FROM cloud_file_fingerprints f
        LEFT JOIN cloud_files c ON f.internalId = c.internalId AND c.isDeleted = 0 AND c.telegramMessageId > 0
        WHERE f.telegramChannelId = :channelId AND c.internalId IS NULL
        LIMIT :limit
        """
    )
    suspend fun findOrphanIds(channelId: Long, limit: Int = 500): List<CloudFileFingerprintEntity>

    @Query(
        """
        DELETE FROM cloud_file_fingerprints
        WHERE telegramChannelId = :channelId
          AND internalId NOT IN (
              SELECT internalId FROM cloud_files
              WHERE telegramChannelId = :channelId AND isDeleted = 0 AND telegramMessageId > 0
          )
        """
    )
    suspend fun deleteOrphansForChannel(channelId: Long): Int

    @Query("SELECT * FROM cloud_file_fingerprints WHERE internalId = :internalId LIMIT 1")
    suspend fun getById(internalId: String): CloudFileFingerprintEntity?

    @Query("SELECT * FROM cloud_file_fingerprints WHERE internalId IN (:ids)")
    suspend fun getByIds(ids: List<String>): List<CloudFileFingerprintEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CloudFileFingerprintEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entities: List<CloudFileFingerprintEntity>)

    @Query("DELETE FROM cloud_file_fingerprints WHERE internalId IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM cloud_file_fingerprints WHERE telegramChannelId = :channelId")
    suspend fun deleteForChannel(channelId: Long)

    @Query("DELETE FROM cloud_file_fingerprints")
    suspend fun clearAll()
}

@Dao
interface CloudDuplicateCheckpointDao {
    @Query("SELECT * FROM cloud_duplicate_scan_checkpoints WHERE channelId = :channelId LIMIT 1")
    suspend fun getForChannel(channelId: Long): CloudDuplicateScanCheckpointEntity?

    @Query("SELECT * FROM cloud_duplicate_scan_checkpoints WHERE channelId = :channelId LIMIT 1")
    fun observeForChannel(channelId: Long): Flow<CloudDuplicateScanCheckpointEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(checkpoint: CloudDuplicateScanCheckpointEntity)

    @Query("DELETE FROM cloud_duplicate_scan_checkpoints WHERE channelId = :channelId")
    suspend fun deleteForChannel(channelId: Long)

    @Query("DELETE FROM cloud_duplicate_scan_checkpoints")
    suspend fun clearAll()
}

@Dao
interface CloudDuplicateDeleteLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<CloudDuplicateDeleteLogEntity>)

    @Query("SELECT * FROM cloud_duplicate_delete_logs WHERE channelId = :channelId ORDER BY timestamp DESC LIMIT :limit")
    suspend fun getRecentForChannel(channelId: Long, limit: Int = 200): List<CloudDuplicateDeleteLogEntity>

    @Query("SELECT * FROM cloud_duplicate_delete_logs WHERE channelId = :channelId ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecentForChannel(channelId: Long, limit: Int = 100): Flow<List<CloudDuplicateDeleteLogEntity>>

    @Query("DELETE FROM cloud_duplicate_delete_logs WHERE channelId = :channelId")
    suspend fun deleteForChannel(channelId: Long)

    @Query("DELETE FROM cloud_duplicate_delete_logs")
    suspend fun clearAll()
}

@Dao
interface ChannelScanStateDao {
    @Query("SELECT * FROM channel_scan_states WHERE channelId = :channelId LIMIT 1")
    fun observeState(channelId: Long): Flow<ChannelScanStateEntity?>

    @Query("SELECT * FROM channel_scan_states WHERE channelId = :channelId LIMIT 1")
    suspend fun getState(channelId: Long): ChannelScanStateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ChannelScanStateEntity)

    @Query("DELETE FROM channel_scan_states WHERE channelId = :channelId")
    suspend fun deleteForChannel(channelId: Long)

    @Query("DELETE FROM channel_scan_states")
    suspend fun clearAll()
}
