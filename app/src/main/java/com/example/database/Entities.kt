package com.example.database

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class SyncStatus {
    SYNCED,
    UPLOADING,
    PENDING,
    FAILED
}

enum class BackupFileStatus {
    DETECTED,
    QUEUED,
    UPLOADING,
    BACKED_UP,
    FAILED,
    MODIFIED,
    RENAMED,
    LOCAL_DELETED
}

enum class BackupEventType {
    SCAN_COMPLETED,
    UPLOADED,
    MODIFIED,
    RENAMED,
    LOCAL_DELETED,
    VERIFIED,
    RESTORED,
    FAILED,
    PAUSED,
    RESUMED
}

enum class TransferDirection {
    UPLOAD,
    DOWNLOAD
}

enum class TransferStatus {
    PENDING,
    INITIALIZING,
    ACTIVE,
    PAUSED,
    WAITING_FOR_NETWORK,
    RETRYING,
    COMPLETED,
    FAILED,
    CANCELLED
}

@Immutable
@Entity(
    tableName = "cloud_files",
    indices = [
        Index(value = ["sha256Hash"]),
        Index(value = ["folderId"]),
        Index(value = ["albumId"]),
        Index(value = ["telegramChannelId", "telegramMessageId"]),
        Index(value = ["isDeleted"]),
        Index(value = ["isVaultLocked"]),
        Index(value = ["telegramChannelId", "isDeleted", "isVaultLocked", "uploadTimestamp", "telegramMessageId"])
    ]
)
data class CloudFileEntity(
    @PrimaryKey val internalId: String,
    val telegramChannelId: Long,
    val telegramMessageId: Long,
    val telegramFileId: Int? = null,
    val telegramRemoteFileId: String? = null,
    val originalFilename: String,
    val mimeType: String,
    val fileSize: Long,
    val sha256Hash: String,
    val uploadTimestamp: Long,
    val folderId: String? = null,
    val relativePath: String? = null,
    val albumId: String? = null,
    val thumbnailLocalPath: String? = null,
    val thumbnailFileId: Int? = null,
    val thumbnailRemoteFileId: String? = null,
    val localCachedPath: String? = null,
    val isOfflinePinned: Boolean = false,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val durationSeconds: Int = 0,
    val syncStatus: String = SyncStatus.SYNCED.name,
    val isFavorite: Boolean = false,
    val lastViewedAt: Long = 0L,
    val isDeleted: Boolean = false,
    val deletedAt: Long? = null,
    val isVaultLocked: Boolean = false,
    val isClientEncrypted: Boolean = false,
    val ocrText: String? = null,
    val aiLabels: String? = null,
    val exifSummary: String? = null,
    val versionNumber: Int = 1,
    val conflictNote: String? = null,
    val vaultPartManifestJson: String? = null,
    val vaultLocalEncryptedPath: String? = null,
    val plaintextSha256: String? = null,
    val plaintextSize: Long = 0L,
    val vaultSourceUri: String? = null,
    val vaultBackupVerified: Boolean = false
) {
    val isVaultBackedUp: Boolean
        get() = isVaultLocked && (vaultBackupVerified || (telegramMessageId > 0L && telegramChannelId != 0L))

    val effectivePlaintextSize: Long
        get() = if (plaintextSize > 0L) plaintextSize else fileSize
    val isImage: Boolean
        get() = com.example.core.util.CloudHiddenFilter.isImageMimeOrExtension(mimeType, originalFilename)

    val isVideo: Boolean
        get() = com.example.core.util.CloudHiddenFilter.isVideoMimeOrExtension(mimeType, originalFilename)

    val isAudio: Boolean
        get() = com.example.core.util.CloudHiddenFilter.isAudioMimeOrExtension(mimeType, originalFilename)

    val isDedicatedDocument: Boolean
        get() = com.example.core.util.CloudHiddenFilter.isDocumentMimeOrExtension(mimeType, originalFilename)

    val isDocument: Boolean
        get() = !isImage && !isVideo && !isAudio

    val isScreenshot: Boolean
        get() = isImage && (
            originalFilename.contains("screenshot", ignoreCase = true) ||
                relativePath?.contains("screenshot", ignoreCase = true) == true
            )

    val isCloudBackedUp: Boolean
        get() = !isDeleted &&
            telegramChannelId != 0L &&
            telegramMessageId > 0L &&
            syncStatus == SyncStatus.SYNCED.name
}

@Immutable
@Entity(tableName = "virtual_folders")
data class VirtualFolderEntity(
    @PrimaryKey val folderId: String,
    val name: String,
    val parentFolderId: String? = null,
    val createdAt: Long,
    val colorHex: String = "#C9CCD6",
    val telegramIndexMessageId: Long? = null,
    val colorId: String? = null
)

@Immutable
@Entity(tableName = "photo_albums")
data class PhotoAlbumEntity(
    @PrimaryKey val albumId: String,
    val name: String,
    val coverFileId: String? = null,
    val createdAt: Long,
    val telegramIndexMessageId: Long? = null,
    val isHidden: Boolean = false
)

/**
 * Join table linking a single deduplicated media record (`cloud_files.internalId`)
 * to multiple albums without duplicating bytes on disk.
 */
@Immutable
@Entity(
    tableName = "media_album_links",
    primaryKeys = ["albumId", "cloudFileInternalId"],
    indices = [
        Index(value = ["cloudFileInternalId"])
    ]
)
data class MediaAlbumLinkEntity(
    val albumId: String,
    val cloudFileInternalId: String,
    val albumName: String,
    val addedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "pending_uploads")
data class PendingUploadEntity(
    @PrimaryKey val uploadId: String,
    val sourceUri: String,
    val stagedFilePath: String,
    val thumbnailPath: String? = null,
    val originalFilename: String,
    val mimeType: String,
    val fileSize: Long,
    val sha256Hash: String,
    val folderId: String? = null,
    val relativePath: String? = null,
    val albumId: String? = null,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val durationSeconds: Int = 0,
    val telegramFileId: Int? = null,
    val tempMessageId: Long? = null,
    val status: String = SyncStatus.PENDING.name,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val bytesUploaded: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val isVaultLocked: Boolean = false,
    val isClientEncrypted: Boolean = false,
    val replaceExistingFileId: String? = null,
    val ocrText: String? = null,
    val exifSummary: String? = null
)

@Immutable
@Entity(
    tableName = "file_versions",
    indices = [
        Index(value = ["fileInternalId"]),
        Index(value = ["createdAt"])
    ]
)
data class FileVersionEntity(
    @PrimaryKey val versionId: String,
    val fileInternalId: String,
    val versionNumber: Int,
    val telegramChannelId: Long,
    val telegramMessageId: Long,
    val telegramFileId: Int? = null,
    val telegramRemoteFileId: String? = null,
    val originalFilename: String,
    val mimeType: String,
    val fileSize: Long,
    val sha256Hash: String,
    val createdAt: Long,
    val isClientEncrypted: Boolean = false,
    val note: String? = null
)

@Immutable
@Entity(
    tableName = "transfer_records",
    indices = [
        Index(value = ["updatedAt"]),
        Index(value = ["direction"]),
        Index(value = ["status"]),
        Index(value = ["idempotencyKey"])
    ]
)
data class TransferRecordEntity(
    @PrimaryKey val transferId: String,
    val fileInternalId: String? = null,
    val fileName: String,
    val mimeType: String,
    val direction: String,
    val totalBytes: Long,
    val transferredBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val status: String = TransferStatus.PENDING.name,
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val source: String = "",
    val destination: String = "",
    val category: String = "",
    val isKeepOffline: Boolean = false,
    val retryCount: Int = 0,
    val localOutputPath: String? = null,
    val sourceUri: String? = null,
    val idempotencyKey: String? = null
)

@Immutable
@Entity(tableName = "backup_folders")
data class BackupFolderConfigEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val rootFolderId: String,
    val addedAt: Long = System.currentTimeMillis(),
    val lastScanAt: Long = 0L,
    val totalFilesDetected: Int = 0,
    val backedUpFilesCount: Int = 0,
    val totalBackedUpBytes: Long = 0L,
    val isEnabled: Boolean = true,
    val excludePatterns: String = ""
)

@Immutable
@Entity(
    tableName = "backup_tracked_files",
    indices = [
        Index(value = ["treeUri"]),
        Index(value = ["relativePath"]),
        Index(value = ["sha256Hash"]),
        Index(value = ["pendingUploadId"]),
        Index(value = ["cloudFileInternalId"])
    ]
)
data class BackupTrackedFileEntity(
    @PrimaryKey val sourceUri: String,
    val treeUri: String,
    val relativePath: String,
    val fileName: String,
    val mimeType: String,
    val fileSize: Long,
    val lastModified: Long,
    val sha256Hash: String,
    val folderId: String? = null,
    val cloudFileInternalId: String? = null,
    val telegramMessageId: Long? = null,
    val telegramFileId: Int? = null,
    val pendingUploadId: String? = null,
    val status: String = BackupFileStatus.DETECTED.name,
    val lastError: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(
    tableName = "backup_history",
    indices = [Index(value = ["timestamp"])]
)
data class BackupHistoryEntity(
    @PrimaryKey val historyId: String,
    val timestamp: Long = System.currentTimeMillis(),
    val eventType: String,
    val fileName: String,
    val relativePath: String,
    val fileSize: Long = 0L,
    val status: String,
    val detail: String,
    val telegramMessageId: Long? = null
)

enum class MediaItemType {
    PHOTO,
    VIDEO
}

enum class MediaBackupState {
    NOT_BACKED_UP,
    UPLOADING,
    BACKED_UP,
    FAILED
}

@Immutable
@Entity(
    tableName = "media_items",
    indices = [
        Index(value = ["hash"]),
        Index(value = ["telegramFileId"]),
        Index(value = ["localUri"]),
        Index(value = ["trashedAt"]),
        Index(value = ["favorite"]),
        Index(value = ["dateTaken"]),
        Index(value = ["trashedAt", "isVaultLocked", "dateTaken", "id"])
    ]
)
data class MediaItemEntity(
    @PrimaryKey val id: String,
    val cloudInternalId: String? = null,
    val deviceUniqueKey: String? = null,
    val telegramFileId: Int? = null,
    val telegramMessageId: Long? = null,
    val telegramChannelId: Long? = null,
    val localUri: String? = null,
    val displayName: String,
    val mimeType: String,
    val type: String = MediaItemType.PHOTO.name,
    val size: Long = 0L,
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val dateTaken: Long = 0L,
    val bucketName: String = "TeleVault",
    val favorite: Boolean = false,
    val backupState: String = MediaBackupState.NOT_BACKED_UP.name,
    val uploadProgress: Int = 0,
    val hash: String = "",
    val albumId: String? = null,
    val isVaultLocked: Boolean = false,
    val trashedAt: Long? = null,
    val trashedScope: String? = null,
    val playbackPositionMs: Long = 0L,
    val subtitleUri: String? = null,
    val lastError: String? = null,
    val relativePath: String? = null,
    val volumeName: String? = null,
    val dateModifiedSec: Long = 0L,
    val mediaStoreId: Long = 0L,
    val uriStatus: String = "UNKNOWN",
    val thumbnailLocalPath: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
) {
    val isVideo: Boolean
        get() = type == MediaItemType.VIDEO.name || mimeType.startsWith("video/", ignoreCase = true)

    val parsedBackupState: MediaBackupState
        get() = runCatching { MediaBackupState.valueOf(backupState) }.getOrDefault(MediaBackupState.NOT_BACKED_UP)
}

enum class AudioMetadataExtractionStatus {
    VERIFIED_EMBEDDED,
    VERIFIED_MEDIASTORE,
    VERIFIED_CACHED,
    FALLBACK_FILENAME,
    MISSING_SOURCE,
    ERROR
}

@Immutable
@Entity(
    tableName = "audio_metadata_cache",
    indices = [
        Index(value = ["stableFileKey"]),
        Index(value = ["extractionStatus"]),
        Index(value = ["title"]),
        Index(value = ["artist"])
    ]
)
data class AudioMetadataEntity(
    @PrimaryKey val fileId: String,
    val stableFileKey: String,
    val uriOrRef: String = "",
    val fileName: String = "",
    val fileSize: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val format: String = "",
    val title: String = "",
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0L,
    val artworkPath: String? = null,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val bitrateKbps: Int = 0,
    val extractionStatus: String = AudioMetadataExtractionStatus.FALLBACK_FILENAME.name,
    val lastVerifiedMs: Long = 0L,
    val schemaVersion: Int = 0,
    val parserVersion: Int = 0
)

enum class FingerprintStatus {
    PENDING,
    OK,
    FAILED,
    SKIPPED
}

enum class DuplicateIndexStatus {
    PENDING,
    INDEXED_METADATA,
    INDEXED_THUMBNAIL,
    VERIFIED_EXACT,
    FAILED,
    STALE,
    DELETED
}

@Immutable
@Entity(
    tableName = "cloud_file_fingerprints",
    indices = [
        Index(value = ["telegramChannelId"]),
        Index(value = ["sha256Hash"]),
        Index(value = ["fileSize"]),
        Index(value = ["status"]),
        Index(value = ["telegramChannelId", "telegramMessageId"]),
        Index(value = ["telegramChannelId", "indexStatus"]),
        Index(value = ["telegramChannelId", "pHashBand0"]),
        Index(value = ["telegramChannelId", "pHashBand1"]),
        Index(value = ["telegramChannelId", "pHashBand2"]),
        Index(value = ["telegramChannelId", "pHashBand3"])
    ]
)
data class CloudFileFingerprintEntity(
    @PrimaryKey val internalId: String,
    val telegramChannelId: Long,
    val fileSize: Long,
    val versionNumber: Int = 1,
    val sha256Hash: String = "",
    val photoPHash: Long? = null,
    val photoDHash: Long? = null,
    val photoNormHash: Long? = null,
    val photoAspectRatio: Float = 0f,
    val photoWidth: Int = 0,
    val photoHeight: Int = 0,
    val videoDurationSec: Int = 0,
    val videoFrameHashes: String? = null,
    val audioChromaprint: String? = null,
    val audioDurationSec: Int = 0,
    val docSimHash: Long? = null,
    val docTokenSignature: String? = null,
    val docCharCount: Int = 0,
    val fingerprintVersion: Int = 1,
    val status: String = FingerprintStatus.PENDING.name,
    val errorMessage: String? = null,
    val updatedAt: Long = System.currentTimeMillis(),
    // v10 enterprise cloud duplicate index fields (defaults preserve v8/v9 rows)
    val telegramMessageId: Long = 0L,
    val mimeType: String = "",
    val uploadTimestamp: Long = 0L,
    val indexStatus: String = DuplicateIndexStatus.PENDING.name,
    val sha256Verified: Boolean = false,
    val lastVerifiedAt: Long = 0L,
    val pHashBand0: Int? = null,
    val pHashBand1: Int? = null,
    val pHashBand2: Int? = null,
    val pHashBand3: Int? = null,
    val dHashBand0: Int? = null,
    val dHashBand1: Int? = null,
    val aspectBucket: Int = 0
)

@Immutable
@Entity(tableName = "cloud_duplicate_scan_checkpoints")
data class CloudDuplicateScanCheckpointEntity(
    @PrimaryKey val channelId: Long,
    val phase: String = "IDLE",
    val lastCursorTimestamp: Long = Long.MAX_VALUE,
    val lastCursorMessageId: Long = Long.MAX_VALUE,
    val lastCursorInternalId: String = "",
    val totalCloudFiles: Int = 0,
    val totalCloudPhotos: Int = 0,
    val totalIndexed: Int = 0,
    val scannedCount: Int = 0,
    val downloadedBytes: Long = 0L,
    val lastScanDurationMs: Long = 0L,
    val lastScanStartedAt: Long = 0L,
    val lastScanCompletedAt: Long = 0L,
    val errorSummary: String? = null,
    val updatedAt: Long = System.currentTimeMillis()
)

@Immutable
@Entity(
    tableName = "cloud_duplicate_delete_logs",
    indices = [
        Index(value = ["channelId", "timestamp"]),
        Index(value = ["internalId"])
    ]
)
data class CloudDuplicateDeleteLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val channelId: Long,
    val internalId: String,
    val telegramMessageId: Long,
    val filename: String,
    val fileSize: Long,
    val status: String,
    val reason: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Immutable
@Entity(tableName = "channel_scan_states")
data class ChannelScanStateEntity(
    @PrimaryKey val channelId: Long,
    val isCompleted: Boolean = false,
    val resumeFromMessageId: Long = 0L,
    val maxSeenMessageId: Long = 0L,
    val photosCount: Int = 0,
    val videosCount: Int = 0,
    val musicCount: Int = 0,
    val documentsCount: Int = 0,
    val otherCount: Int = 0,
    val totalFilesFound: Int = 0,
    val lastError: String? = null,
    val updatedAt: Long = 0L,
    val completedAt: Long = 0L
)

data class ChannelFileCountRow(
    val telegramMessageId: Long,
    val mimeType: String,
    val originalFilename: String
)
