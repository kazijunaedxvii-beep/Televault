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
        CloudFileFingerprintEntity::class
    ],
    version = 9,
    exportSchema = false
)
abstract class CloudDatabase : RoomDatabase() {
    abstract fun cloudFileDao(): CloudFileDao
    abstract fun virtualFolderDao(): VirtualFolderDao
    abstract fun photoAlbumDao(): PhotoAlbumDao
    abstract fun pendingUploadDao(): PendingUploadDao
    abstract fun fileVersionDao(): FileVersionDao
    abstract fun transferRecordDao(): TransferRecordDao
    abstract fun backupFolderDao(): BackupFolderDao
    abstract fun backupTrackedFileDao(): BackupTrackedFileDao
    abstract fun backupHistoryDao(): BackupHistoryDao
    abstract fun mediaItemDao(): MediaItemDao
    abstract fun audioMetadataDao(): AudioMetadataDao
    abstract fun cloudFileFingerprintDao(): CloudFileFingerprintDao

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
    }
}
