package com.example.di

import android.content.Context
import androidx.room.Room
import com.example.database.AudioMetadataDao
import com.example.database.BackupFolderDao
import com.example.database.BackupHistoryDao
import com.example.database.BackupTrackedFileDao
import com.example.database.ChannelScanStateDao
import com.example.database.CloudDatabase
import com.example.database.CloudDuplicateCheckpointDao
import com.example.database.CloudDuplicateDeleteLogDao
import com.example.database.CloudFileDao
import com.example.database.CloudFileFingerprintDao
import com.example.database.FileVersionDao
import com.example.database.MediaItemDao
import com.example.database.PendingUploadDao
import com.example.database.PhotoAlbumDao
import com.example.database.TransferRecordDao
import com.example.database.VirtualFolderDao
import com.example.telegram.RealTdLibClient
import com.example.telegram.TdLibGateway
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideCloudDatabase(@ApplicationContext context: Context): CloudDatabase {
        return Room.databaseBuilder(
            context,
            CloudDatabase::class.java,
            "televault_cloud.db"
        )
            .addMigrations(
                CloudDatabase.MIGRATION_3_4,
                CloudDatabase.MIGRATION_4_5,
                CloudDatabase.MIGRATION_5_6,
                CloudDatabase.MIGRATION_6_7,
                CloudDatabase.MIGRATION_7_8,
                CloudDatabase.MIGRATION_8_9,
                CloudDatabase.MIGRATION_9_10,
                CloudDatabase.MIGRATION_10_11,
                CloudDatabase.MIGRATION_11_12,
                CloudDatabase.MIGRATION_12_13,
                CloudDatabase.MIGRATION_13_14,
                CloudDatabase.MIGRATION_14_15,
                CloudDatabase.MIGRATION_15_16,
                CloudDatabase.MIGRATION_16_17,
                CloudDatabase.MIGRATION_17_18,
                CloudDatabase.MIGRATION_18_19,
                CloudDatabase.MIGRATION_19_20
            )
            .fallbackToDestructiveMigration()
            .build()
    }

    @Provides
    fun provideCloudFileDao(db: CloudDatabase): CloudFileDao = db.cloudFileDao()

    @Provides
    fun provideVirtualFolderDao(db: CloudDatabase): VirtualFolderDao = db.virtualFolderDao()

    @Provides
    fun providePhotoAlbumDao(db: CloudDatabase): PhotoAlbumDao = db.photoAlbumDao()

    @Provides
    fun provideMediaAlbumLinkDao(db: CloudDatabase): com.example.database.MediaAlbumLinkDao = db.mediaAlbumLinkDao()

    @Provides
    fun providePendingUploadDao(db: CloudDatabase): PendingUploadDao = db.pendingUploadDao()

    @Provides
    fun provideFileVersionDao(db: CloudDatabase): FileVersionDao = db.fileVersionDao()

    @Provides
    fun provideTransferRecordDao(db: CloudDatabase): TransferRecordDao = db.transferRecordDao()

    @Provides
    fun provideBackupFolderDao(db: CloudDatabase): BackupFolderDao = db.backupFolderDao()

    @Provides
    fun provideBackupTrackedFileDao(db: CloudDatabase): BackupTrackedFileDao = db.backupTrackedFileDao()

    @Provides
    fun provideBackupHistoryDao(db: CloudDatabase): BackupHistoryDao = db.backupHistoryDao()

    @Provides
    fun provideMediaItemDao(db: CloudDatabase): MediaItemDao = db.mediaItemDao()

    @Provides
    fun provideAudioMetadataDao(db: CloudDatabase): AudioMetadataDao = db.audioMetadataDao()

    @Provides
    fun provideCloudFileFingerprintDao(db: CloudDatabase): CloudFileFingerprintDao = db.cloudFileFingerprintDao()

    @Provides
    fun provideCloudDuplicateCheckpointDao(db: CloudDatabase): CloudDuplicateCheckpointDao = db.cloudDuplicateCheckpointDao()

    @Provides
    fun provideCloudDuplicateDeleteLogDao(db: CloudDatabase): CloudDuplicateDeleteLogDao = db.cloudDuplicateDeleteLogDao()

    @Provides
    fun provideTakeoutImportDao(db: CloudDatabase): com.example.takeout.TakeoutImportDao = db.takeoutImportDao()

    @Provides
    fun provideChannelScanStateDao(db: CloudDatabase): ChannelScanStateDao = db.channelScanStateDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class TelegramBindingModule {

    @Binds
    @Singleton
    abstract fun bindTdLibGateway(impl: RealTdLibClient): TdLibGateway

    @Binds
    @Singleton
    abstract fun bindNetworkConnectivityMonitor(
        impl: com.example.core.network.AndroidNetworkConnectivityMonitor
    ): com.example.core.network.NetworkConnectivityMonitor
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideTdLibFileTransferCoordinator(): com.example.telegram.TdLibFileTransferCoordinator =
        com.example.telegram.TdLibFileTransferCoordinator.shared

    @Provides
    @Singleton
    fun provideOkHttpClient(): okhttp3.OkHttpClient {
        return okhttp3.OkHttpClient.Builder()
            .connectionPool(okhttp3.ConnectionPool(10, 5, java.util.concurrent.TimeUnit.MINUTES))
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}
