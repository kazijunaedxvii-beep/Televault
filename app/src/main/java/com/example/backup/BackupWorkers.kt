package com.example.backup

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.R
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.NotificationTextFormatter
import com.example.core.util.withTransferWakeLocks
import com.example.storage.StorageRepository
import com.example.sync.ChannelSyncEngine
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@HiltWorker
class BackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val settingsRepository: AppSettingsRepository,
    private val backupEngine: BackupEngine,
    private val backupScheduler: BackupScheduler,
    private val storageRepository: StorageRepository,
    private val channelSyncEngine: ChannelSyncEngine
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = settingsRepository.getSnapshot()
        if (settings.selectedChannelId == null || settings.backupPaused) {
            return Result.success()
        }

        val forceScan = inputData.getBoolean(KEY_FORCE_SCAN, false)
        authManager.startIfCredentialsAvailable()
        val ready = withTimeoutOrNull(35_000L) {
            authManager.authState.first { it is TelegramAuthState.Ready }
        }
        if (ready == null) {
            return if (runAttemptCount < 6) Result.retry() else Result.failure()
        }

        val anyAutoEnabled = settings.autoBackupEnabled || settings.autoVideoBackupEnabled
        try {
            setForeground(createForegroundInfo("Synchronizing photos & videos to Telegram cloud..."))
        } catch (_: SecurityException) {
            // Continue in standard WorkManager background quota if foreground permission is restricted
        } catch (_: IllegalStateException) {
            // Android 12/14/15 ForegroundServiceStartNotAllowedException when started from restricted bg state
        }

        val uploadRes = withTransferWakeLocks(applicationContext, "TeleVault:BackupWorker") {
            val hasPresets = settings.enabledPresetBackupFolders.isNotEmpty()
            val hasAnySources = settings.backupFolderUris.isNotEmpty() ||
                settings.selectedMediaBucketIds.isNotEmpty() ||
                hasPresets
            if ((anyAutoEnabled || forceScan) && hasAnySources) {
                backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = forceScan)
            }

            val res = storageRepository.processPendingUploads()
            if (settings.lastSyncTimestamp == 0L) {
                channelSyncEngine.reconstructFromChannelHistory()
            }

            if (anyAutoEnabled && !settings.backupPaused && hasAnySources) {
                val hasAudioPreset = PresetBackupFolderId.MUSIC.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.RECORDINGS.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.DOCUMENTS.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.DOWNLOAD.key in settings.enabledPresetBackupFolders
                backupScheduler.scheduleTreeContentTriggers(
                    folderUris = settings.backupFolderUris,
                    wifiOnly = settings.wifiOnlyBackup,
                    includeMediaStore = settings.selectedMediaBucketIds.isNotEmpty() || hasPresets,
                    includeAudioMediaStore = hasAudioPreset,
                    hasPresetSources = hasPresets
                )
            }
            res
        }

        val stillPending = storageRepository.hasActionableUploads()
        return when {
            uploadRes.isFailure || (stillPending && !settingsRepository.getSnapshot().backupPaused) -> {
                if (runAttemptCount < 8) Result.retry() else Result.failure()
            }
            else -> Result.success()
        }
    }

    private fun createForegroundInfo(text: String): ForegroundInfo {
        ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_televault_notification)
            .setContentTitle(
                com.example.core.util.NotificationTextFormatter.bold(
                    applicationContext.getString(R.string.app_name)
                )
            )
            .setContentText(com.example.core.util.NotificationTextFormatter.bold(text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        const val KEY_FORCE_SCAN = "force_scan"
        const val CHANNEL_ID = "televault_backup_channel"
        const val NOTIFICATION_ID = 4102

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java)
                if (manager.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        context.getString(R.string.backup_channel_name),
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = context.getString(R.string.backup_channel_description)
                    }
                    manager.createNotificationChannel(channel)
                }
            }
        }
    }
}

@HiltWorker
class UploadNowWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val settingsRepository: AppSettingsRepository,
    private val storageRepository: StorageRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (settingsRepository.getSnapshot().backupPaused) {
            return Result.success()
        }
        authManager.startIfCredentialsAvailable()
        val ready = withTimeoutOrNull(35_000L) {
            authManager.authState.first { it is TelegramAuthState.Ready }
        }
        if (ready == null) {
            return if (runAttemptCount < 6) Result.retry() else Result.failure()
        }

        try {
            setForeground(createForegroundInfo("Uploading files to Telegram cloud..."))
        } catch (_: SecurityException) {
            // Continue in background quota when foreground permission is restricted.
        } catch (_: IllegalStateException) {
            // Avoid ForegroundServiceStartNotAllowedException from restricted background starts.
        }

        val res = withTransferWakeLocks(applicationContext, "TeleVault:UploadNowWorker") {
            storageRepository.processPendingUploads()
        }
        val stillPending = storageRepository.hasActionableUploads()
        return when {
            res.isFailure || (stillPending && !settingsRepository.getSnapshot().backupPaused) -> {
                if (runAttemptCount < 8) Result.retry() else Result.failure()
            }
            else -> Result.success()
        }
    }

    private fun createForegroundInfo(text: String): ForegroundInfo {
        BackupWorker.ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, BackupWorker.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_televault_notification)
            .setContentTitle(NotificationTextFormatter.bold(applicationContext.getString(R.string.app_name)))
            .setContentText(NotificationTextFormatter.bold(text))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4103
    }
}

@HiltWorker
class MediaPreloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val settingsRepository: AppSettingsRepository,
    private val mediaPreloadManager: com.example.storage.MediaPreloadManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        // Cloud-first zero-permanent-storage policy: do not pre-download full cloud media into device storage.
        return Result.success()
    }
}

