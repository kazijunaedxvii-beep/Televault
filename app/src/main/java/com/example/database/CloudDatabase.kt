package com.example.database

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        CloudFileEntity::class,
        VirtualFolderEntity::class,
        PhotoAlbumEntity::class,
        PendingUploadEntity::class,
        FileVersionEntity::class,
        TransferRecordEntity::class,
        BackupFolderConfigEntity::class,
        BackupTrackedFileEntity::class,
        BackupHistoryEntity::class,
        MediaItemEntity::class,
        AudioMetadataEntity::class,
        CloudFileFingerprintEntity::class,
        CloudDuplicateScanCheckpointEntity::class,
        CloudDuplicateDeleteLogEntity::class,
        com.example.takeout.TakeoutImportJobEntity::class,
        com.example.takeout.TakeoutImportEntryEntity::class,
        MediaAlbumLinkEntity::class,
        ChannelScanStateEntity::class
    ],
    version = 20,
    exportSchema = false
)
abstract class CloudDatabase : RoomDatabase() {
    abstract fun cloudFileDao(): CloudFileDao
    abstract fun virtualFolderDao(): VirtualFolderDao
    abstract fun photoAlbumDao(): PhotoAlbumDao
    abstract fun mediaAlbumLinkDao(): MediaAlbumLinkDao
    abstract fun pendingUploadDao(): PendingUploadDao
    abstract fun fileVersionDao(): FileVersionDao
    abstract fun transferRecordDao(): TransferRecordDao
    abstract fun backupFolderDao(): BackupFolderDao
    abstract fun backupTrackedFileDao(): BackupTrackedFileDao
    abstract fun backupHistoryDao(): BackupHistoryDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun audioMetadataDao(): AudioMetadataDao
    abstract fun cloudFileFingerprintDao(): CloudFileFingerprintDao
    abstract fun cloudDuplicateCheckpointDao(): CloudDuplicateCheckpointDao
    abstract fun cloudDuplicateDeleteLogDao(): CloudDuplicateDeleteLogDao
    abstract fun takeoutImportDao(): com.example.takeout.TakeoutImportDao
    abstract fun channelScanStateDao(): ChannelScanStateDao

    companion object {
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_items` (
                        `id` TEXT NOT NULL,
                        `cloudInternalId` TEXT,
                        `deviceUniqueKey` TEXT,
                        `telegramFileId` INTEGER,
                        `telegramMessageId` INTEGER,
                        `telegramChannelId` INTEGER,
                        `localUri` TEXT,
                        `displayName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `size` INTEGER NOT NULL,
                        `width` INTEGER NOT NULL,
                        `height` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `dateTaken` INTEGER NOT NULL,
                        `bucketName` TEXT NOT NULL,
                        `favorite` INTEGER NOT NULL,
                        `backupState` TEXT NOT NULL,
                        `uploadProgress` INTEGER NOT NULL,
                        `hash` TEXT NOT NULL,
                        `albumId` TEXT,
                        `isVaultLocked` INTEGER NOT NULL,
                        `trashedAt` INTEGER,
                        `trashedScope` TEXT,
                        `playbackPositionMs` INTEGER NOT NULL,
                        `subtitleUri` TEXT,
                        `lastError` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_hash` ON `media_items` (`hash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_telegramFileId` ON `media_items` (`telegramFileId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_localUri` ON `media_items` (`localUri`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_trashedAt` ON `media_items` (`trashedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_favorite` ON `media_items` (`favorite`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_media_items_dateTaken` ON `media_items` (`dateTaken`)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `relativePath` TEXT")
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `volumeName` TEXT")
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `dateModifiedSec` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `mediaStoreId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `uriStatus` TEXT NOT NULL DEFAULT 'UNKNOWN'")
                db.execSQL("DROP INDEX IF EXISTS `index_media_items_deviceUniqueKey`")
                db.execSQL("DROP INDEX IF EXISTS `index_media_items_uriStatus`")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `audio_metadata_cache` (
                        `fileId` TEXT NOT NULL,
                        `stableFileKey` TEXT NOT NULL,
                        `uriOrRef` TEXT NOT NULL,
                        `fileName` TEXT NOT NULL,
                        `fileSize` INTEGER NOT NULL,
                        `lastModifiedMs` INTEGER NOT NULL,
                        `format` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `artist` TEXT,
                        `album` TEXT,
                        `albumArtist` TEXT,
                        `trackNumber` INTEGER,
                        `discNumber` INTEGER,
                        `year` INTEGER,
                        `genre` TEXT,
                        `durationMs` INTEGER NOT NULL,
                        `artworkPath` TEXT,
                        `sampleRateHz` INTEGER NOT NULL,
                        `bitDepth` INTEGER NOT NULL,
                        `channels` INTEGER NOT NULL,
                        `bitrateKbps` INTEGER NOT NULL,
                        `extractionStatus` TEXT NOT NULL,
                        `lastVerifiedMs` INTEGER NOT NULL,
                        `schemaVersion` INTEGER NOT NULL,
                        PRIMARY KEY(`fileId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_metadata_cache_stableFileKey` ON `audio_metadata_cache` (`stableFileKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_metadata_cache_extractionStatus` ON `audio_metadata_cache` (`extractionStatus`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_metadata_cache_title` ON `audio_metadata_cache` (`title`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_audio_metadata_cache_artist` ON `audio_metadata_cache` (`artist`)")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `media_items` ADD COLUMN `thumbnailLocalPath` TEXT")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloud_file_fingerprints` (
                        `internalId` TEXT NOT NULL,
                        `telegramChannelId` INTEGER NOT NULL,
                        `fileSize` INTEGER NOT NULL,
                        `versionNumber` INTEGER NOT NULL DEFAULT 1,
                        `sha256Hash` TEXT NOT NULL DEFAULT '',
                        `photoPHash` INTEGER,
                        `photoDHash` INTEGER,
                        `photoNormHash` INTEGER,
                        `photoAspectRatio` REAL NOT NULL DEFAULT 0.0,
                        `photoWidth` INTEGER NOT NULL DEFAULT 0,
                        `photoHeight` INTEGER NOT NULL DEFAULT 0,
                        `videoDurationSec` INTEGER NOT NULL DEFAULT 0,
                        `videoFrameHashes` TEXT,
                        `audioChromaprint` TEXT,
                        `audioDurationSec` INTEGER NOT NULL DEFAULT 0,
                        `docSimHash` INTEGER,
                        `docTokenSignature` TEXT,
                        `docCharCount` INTEGER NOT NULL DEFAULT 0,
                        `fingerprintVersion` INTEGER NOT NULL DEFAULT 1,
                        `status` TEXT NOT NULL DEFAULT 'PENDING',
                        `errorMessage` TEXT,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`internalId`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId` ON `cloud_file_fingerprints` (`telegramChannelId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_sha256Hash` ON `cloud_file_fingerprints` (`sha256Hash`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_fileSize` ON `cloud_file_fingerprints` (`fileSize`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_status` ON `cloud_file_fingerprints` (`status`)")
            }
        }

        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cloud_files_telegramChannelId_isDeleted_isVaultLocked_uploadTimestamp_telegramMessageId` " +
                        "ON `cloud_files` (`telegramChannelId`, `isDeleted`, `isVaultLocked`, `uploadTimestamp`, `telegramMessageId`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_items_trashedAt_isVaultLocked_dateTaken_id` " +
                        "ON `media_items` (`trashedAt`, `isVaultLocked`, `dateTaken`, `id`)"
                )
            }
        }

        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `telegramMessageId` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `mimeType` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `uploadTimestamp` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `indexStatus` TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `sha256Verified` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `lastVerifiedAt` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `pHashBand0` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `pHashBand1` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `pHashBand2` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `pHashBand3` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `dHashBand0` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `dHashBand1` INTEGER")
                db.execSQL("ALTER TABLE `cloud_file_fingerprints` ADD COLUMN `aspectBucket` INTEGER NOT NULL DEFAULT 0")

                // Backfill LSH bands for existing fingerprinted photos
                db.execSQL(
                    "UPDATE `cloud_file_fingerprints` SET " +
                        "`pHashBand0` = (`photoPHash` & 65535), " +
                        "`pHashBand1` = ((`photoPHash` >> 16) & 65535), " +
                        "`pHashBand2` = ((`photoPHash` >> 32) & 65535), " +
                        "`pHashBand3` = ((`photoPHash` >> 48) & 65535) " +
                        "WHERE `photoPHash` IS NOT NULL"
                )
                db.execSQL(
                    "UPDATE `cloud_file_fingerprints` SET " +
                        "`dHashBand0` = (`photoDHash` & 65535), " +
                        "`dHashBand1` = ((`photoDHash` >> 16) & 65535) " +
                        "WHERE `photoDHash` IS NOT NULL"
                )
                db.execSQL(
                    "UPDATE `cloud_file_fingerprints` SET `indexStatus` = CASE " +
                        "WHEN `sha256Hash` != '' AND LENGTH(`sha256Hash`) = 64 THEN 'VERIFIED_EXACT' " +
                        "WHEN `photoPHash` IS NOT NULL THEN 'INDEXED_THUMBNAIL' " +
                        "WHEN `status` = 'FAILED' THEN 'FAILED' " +
                        "ELSE 'PENDING' END, " +
                        "`sha256Verified` = CASE WHEN `sha256Hash` != '' AND LENGTH(`sha256Hash`) = 64 THEN 1 ELSE 0 END"
                )

                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_telegramMessageId` ON `cloud_file_fingerprints` (`telegramChannelId`, `telegramMessageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_indexStatus` ON `cloud_file_fingerprints` (`telegramChannelId`, `indexStatus`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_pHashBand0` ON `cloud_file_fingerprints` (`telegramChannelId`, `pHashBand0`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_pHashBand1` ON `cloud_file_fingerprints` (`telegramChannelId`, `pHashBand1`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_pHashBand2` ON `cloud_file_fingerprints` (`telegramChannelId`, `pHashBand2`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_file_fingerprints_telegramChannelId_pHashBand3` ON `cloud_file_fingerprints` (`telegramChannelId`, `pHashBand3`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloud_duplicate_scan_checkpoints` (
                        `channelId` INTEGER NOT NULL,
                        `phase` TEXT NOT NULL,
                        `lastCursorTimestamp` INTEGER NOT NULL,
                        `lastCursorMessageId` INTEGER NOT NULL,
                        `lastCursorInternalId` TEXT NOT NULL,
                        `totalCloudFiles` INTEGER NOT NULL,
                        `totalCloudPhotos` INTEGER NOT NULL,
                        `totalIndexed` INTEGER NOT NULL,
                        `scannedCount` INTEGER NOT NULL,
                        `downloadedBytes` INTEGER NOT NULL,
                        `lastScanDurationMs` INTEGER NOT NULL,
                        `lastScanStartedAt` INTEGER NOT NULL,
                        `lastScanCompletedAt` INTEGER NOT NULL,
                        `errorSummary` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`channelId`)
                    )
                    """.trimIndent()
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cloud_duplicate_delete_logs` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `channelId` INTEGER NOT NULL,
                        `internalId` TEXT NOT NULL,
                        `telegramMessageId` INTEGER NOT NULL,
                        `filename` TEXT NOT NULL,
                        `fileSize` INTEGER NOT NULL,
                        `status` TEXT NOT NULL,
                        `reason` TEXT,
                        `timestamp` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_duplicate_delete_logs_channelId_timestamp` ON `cloud_duplicate_delete_logs` (`channelId`, `timestamp`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_cloud_duplicate_delete_logs_internalId` ON `cloud_duplicate_delete_logs` (`internalId`)")
            }
        }

        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `source` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `destination` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `category` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `isKeepOffline` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `retryCount` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `localOutputPath` TEXT")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `sourceUri` TEXT")
                db.execSQL("ALTER TABLE `transfer_records` ADD COLUMN `idempotencyKey` TEXT")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_records_status` ON `transfer_records` (`status`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_records_idempotencyKey` ON `transfer_records` (`idempotencyKey`)")
            }
        }

        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `people` (
                        `id` TEXT NOT NULL,
                        `name` TEXT,
                        `coverFaceId` TEXT,
                        `coverThumbPath` TEXT,
                        `centroidBlob` BLOB,
                        `faceCount` INTEGER NOT NULL,
                        `isHidden` INTEGER NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_isHidden` ON `people` (`isHidden`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_people_faceCount` ON `people` (`faceCount`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `face_instances` (
                        `id` TEXT NOT NULL,
                        `photoKey` TEXT NOT NULL,
                        `personId` TEXT,
                        `embeddingBlob` BLOB NOT NULL,
                        `cropPath` TEXT,
                        `boxLeft` REAL NOT NULL,
                        `boxTop` REAL NOT NULL,
                        `boxRight` REAL NOT NULL,
                        `boxBottom` REAL NOT NULL,
                        `rejectedPersonIds` TEXT NOT NULL,
                        `isManuallyAssigned` INTEGER NOT NULL,
                        `photoTimestampMs` INTEGER NOT NULL,
                        `sourceSignature` TEXT NOT NULL,
                        `createdAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_face_instances_photoKey` ON `face_instances` (`photoKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_face_instances_personId` ON `face_instances` (`personId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_face_instances_personId_photoTimestampMs` ON `face_instances` (`personId`, `photoTimestampMs`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `face_scan_state` (
                        `photoKey` TEXT NOT NULL,
                        `sourceSignature` TEXT NOT NULL,
                        `contentHash` TEXT NOT NULL,
                        `faceCount` INTEGER NOT NULL,
                        `scanStatus` TEXT NOT NULL,
                        `lastScannedAt` INTEGER NOT NULL,
                        `errorMessage` TEXT,
                        PRIMARY KEY(`photoKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_face_scan_state_scanStatus` ON `face_scan_state` (`scanStatus`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `face_scan_meta` (
                        `id` INTEGER NOT NULL,
                        `totalPhotos` INTEGER NOT NULL,
                        `scannedPhotos` INTEGER NOT NULL,
                        `isScanning` INTEGER NOT NULL,
                        `lastCompletedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "audio_metadata_cache", "parserVersion")) {
                    db.execSQL("ALTER TABLE `audio_metadata_cache` ADD COLUMN `parserVersion` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `search_index_entries` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `sourceKey` TEXT NOT NULL,
                        `cloudInternalId` TEXT,
                        `localUniqueKey` TEXT,
                        `displayName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `sourceKind` TEXT NOT NULL,
                        `pageNumber` INTEGER NOT NULL,
                        `languageTags` TEXT NOT NULL,
                        `extractedText` TEXT NOT NULL,
                        `indexedAt` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_index_entries_sourceKey` ON `search_index_entries` (`sourceKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_index_entries_cloudInternalId` ON `search_index_entries` (`cloudInternalId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_index_entries_sourceKind_pageNumber` ON `search_index_entries` (`sourceKind`, `pageNumber`)")

                db.execSQL(
                    """
                    CREATE VIRTUAL TABLE IF NOT EXISTS `search_index_fts` USING FTS4(
                        `displayName` TEXT NOT NULL,
                        `extractedText` TEXT NOT NULL,
                        `sourceKind` TEXT NOT NULL,
                        tokenize=unicode61,
                        content=`search_index_entries`
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_search_index_fts_BEFORE_UPDATE` " +
                        "BEFORE UPDATE ON `search_index_entries` BEGIN " +
                        "DELETE FROM `search_index_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_search_index_fts_BEFORE_DELETE` " +
                        "BEFORE DELETE ON `search_index_entries` BEGIN " +
                        "DELETE FROM `search_index_fts` WHERE `docid`=OLD.`rowid`; END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_search_index_fts_AFTER_UPDATE` " +
                        "AFTER UPDATE ON `search_index_entries` BEGIN " +
                        "INSERT INTO `search_index_fts`(`docid`, `displayName`, `extractedText`, `sourceKind`) " +
                        "VALUES (NEW.`rowid`, NEW.`displayName`, NEW.`extractedText`, NEW.`sourceKind`); END"
                )
                db.execSQL(
                    "CREATE TRIGGER IF NOT EXISTS `room_fts_content_sync_search_index_fts_AFTER_INSERT` " +
                        "AFTER INSERT ON `search_index_entries` BEGIN " +
                        "INSERT INTO `search_index_fts`(`docid`, `displayName`, `extractedText`, `sourceKind`) " +
                        "VALUES (NEW.`rowid`, NEW.`displayName`, NEW.`extractedText`, NEW.`sourceKind`); END"
                )

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `search_index_state` (
                        `sourceKey` TEXT NOT NULL,
                        `sourceSignature` TEXT NOT NULL,
                        `contentHash` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `pageCount` INTEGER NOT NULL,
                        `lastPageDone` INTEGER NOT NULL,
                        `hasBangla` INTEGER NOT NULL,
                        `hasLatin` INTEGER NOT NULL,
                        `errorMessage` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sourceKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_index_state_status` ON `search_index_state` (`status`)")

                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `search_index_meta` (
                        `id` INTEGER NOT NULL,
                        `totalCandidates` INTEGER NOT NULL,
                        `indexedCount` INTEGER NOT NULL,
                        `skippedCloudOnly` INTEGER NOT NULL,
                        `failedCount` INTEGER NOT NULL,
                        `isIndexing` INTEGER NOT NULL,
                        `currentFileName` TEXT,
                        `lastError` TEXT,
                        `lastCompletedAt` INTEGER NOT NULL,
                        `lastUpdatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `takeout_import_jobs` (
                        `jobId` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `phase` TEXT NOT NULL,
                        `sourcesJson` TEXT NOT NULL,
                        `totalEntriesDiscovered` INTEGER NOT NULL,
                        `sidecarsMatched` INTEGER NOT NULL,
                        `importedCount` INTEGER NOT NULL,
                        `duplicatesSkipped` INTEGER NOT NULL,
                        `failedCount` INTEGER NOT NULL,
                        `bytesImported` INTEGER NOT NULL,
                        `currentItemName` TEXT,
                        `lastError` TEXT,
                        `startedAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        `completedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`jobId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `takeout_import_entries` (
                        `entryKey` TEXT NOT NULL,
                        `jobId` TEXT NOT NULL,
                        `sourceUri` TEXT NOT NULL,
                        `entryPath` TEXT NOT NULL,
                        `displayName` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `sha256Hash` TEXT NOT NULL,
                        `albumName` TEXT,
                        `sidecarMatched` INTEGER NOT NULL,
                        `errorMessage` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`entryKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_takeout_import_entries_jobId_status` " +
                        "ON `takeout_import_entries` (`jobId`, `status`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_takeout_import_entries_sha256Hash` " +
                        "ON `takeout_import_entries` (`sha256Hash`)"
                )
            }
        }

        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Drop obsolete OCR / object-search FTS triggers and tables safely
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_search_index_fts_BEFORE_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_search_index_fts_BEFORE_DELETE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_search_index_fts_AFTER_UPDATE`")
                db.execSQL("DROP TRIGGER IF EXISTS `room_fts_content_sync_search_index_fts_AFTER_INSERT`")
                db.execSQL("DROP TABLE IF EXISTS `search_index_fts`")
                db.execSQL("DROP INDEX IF EXISTS `index_search_index_entries_sourceKey`")
                db.execSQL("DROP INDEX IF EXISTS `index_search_index_entries_cloudInternalId`")
                db.execSQL("DROP INDEX IF EXISTS `index_search_index_entries_sourceKind_pageNumber`")
                db.execSQL("DROP TABLE IF EXISTS `search_index_entries`")
                db.execSQL("DROP INDEX IF EXISTS `index_search_index_state_status`")
                db.execSQL("DROP TABLE IF EXISTS `search_index_state`")
                db.execSQL("DROP TABLE IF EXISTS `search_index_meta`")

                // Drop obsolete People / Face recognition tables and indexes safely
                db.execSQL("DROP INDEX IF EXISTS `index_face_instances_photoKey`")
                db.execSQL("DROP INDEX IF EXISTS `index_face_instances_personId`")
                db.execSQL("DROP INDEX IF EXISTS `index_face_instances_personId_photoTimestampMs`")
                db.execSQL("DROP TABLE IF EXISTS `face_instances`")
                db.execSQL("DROP INDEX IF EXISTS `index_face_scan_state_scanStatus`")
                db.execSQL("DROP TABLE IF EXISTS `face_scan_state`")
                db.execSQL("DROP TABLE IF EXISTS `face_scan_meta`")
                db.execSQL("DROP INDEX IF EXISTS `index_people_isHidden`")
                db.execSQL("DROP INDEX IF EXISTS `index_people_faceCount`")
                db.execSQL("DROP TABLE IF EXISTS `people`")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "cloud_files", "vaultPartManifestJson")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `vaultPartManifestJson` TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "cloud_files", "vaultLocalEncryptedPath")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `vaultLocalEncryptedPath` TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "cloud_files", "plaintextSha256")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `plaintextSha256` TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "cloud_files", "plaintextSize")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `plaintextSize` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "cloud_files", "vaultSourceUri")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `vaultSourceUri` TEXT DEFAULT NULL")
                }
                if (!hasColumn(db, "cloud_files", "vaultBackupVerified")) {
                    db.execSQL("ALTER TABLE `cloud_files` ADD COLUMN `vaultBackupVerified` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                if (!hasColumn(db, "virtual_folders", "colorId")) {
                    db.execSQL("ALTER TABLE `virtual_folders` ADD COLUMN `colorId` TEXT DEFAULT NULL")
                }
            }
        }

        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_album_links` (
                        `albumId` TEXT NOT NULL,
                        `cloudFileInternalId` TEXT NOT NULL,
                        `albumName` TEXT NOT NULL,
                        `addedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`albumId`, `cloudFileInternalId`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_media_album_links_cloudFileInternalId` " +
                        "ON `media_album_links` (`cloudFileInternalId`)"
                )
                if (!hasColumn(db, "takeout_import_jobs", "queueForCloudBackup")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `queueForCloudBackup` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "takeout_import_jobs", "photosImported")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `photosImported` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "takeout_import_jobs", "videosImported")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `videosImported` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "takeout_import_jobs", "albumsCreated")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `albumsCreated` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "takeout_import_jobs", "totalArchives")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `totalArchives` INTEGER NOT NULL DEFAULT 0")
                }
                if (!hasColumn(db, "takeout_import_jobs", "currentArchiveIndex")) {
                    db.execSQL("ALTER TABLE `takeout_import_jobs` ADD COLUMN `currentArchiveIndex` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `channel_scan_states` (
                        `channelId` INTEGER NOT NULL,
                        `isCompleted` INTEGER NOT NULL DEFAULT 0,
                        `resumeFromMessageId` INTEGER NOT NULL DEFAULT 0,
                        `maxSeenMessageId` INTEGER NOT NULL DEFAULT 0,
                        `photosCount` INTEGER NOT NULL DEFAULT 0,
                        `videosCount` INTEGER NOT NULL DEFAULT 0,
                        `musicCount` INTEGER NOT NULL DEFAULT 0,
                        `documentsCount` INTEGER NOT NULL DEFAULT 0,
                        `otherCount` INTEGER NOT NULL DEFAULT 0,
                        `totalFilesFound` INTEGER NOT NULL DEFAULT 0,
                        `lastError` TEXT,
                        `updatedAt` INTEGER NOT NULL DEFAULT 0,
                        `completedAt` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`channelId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private fun hasColumn(db: SupportSQLiteDatabase, table: String, column: String): Boolean {
            return runCatching {
                db.query("PRAGMA table_info(`$table`)").use { cursor ->
                    val nameIdx = cursor.getColumnIndex("name")
                    if (nameIdx >= 0) {
                        while (cursor.moveToNext()) {
                            if (cursor.getString(nameIdx).equals(column, ignoreCase = true)) {
                                return true
                            }
                        }
                    }
                }
                false
            }.getOrDefault(false)
        }
    }
}
