package com.example.backup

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
import com.example.core.util.withTransferWakeLocks
import com.example.storage.MediaRepository
import com.example.storage.TransferManager
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@HiltWorker
class SingleMediaBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val transferManager: TransferManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val mediaId = inputData.getString(KEY_MEDIA_ID) ?: return Result.failure()
        val sourceUri = inputData.getString(KEY_SOURCE_URI) ?: return Result.failure()

        authManager.startIfCredentialsAvailable()
        val ready = withTimeoutOrNull(35_000L) {
            authManager.authState.first { it is TelegramAuthState.Ready }
        }
        if (ready == null) {
            return if (runAttemptCount < 6) Result.retry() else Result.failure()
        }

        runCatching { setForeground(createForegroundInfo(mediaId)) }

        val res = withTransferWakeLocks(applicationContext, "TeleVault:SingleMediaBackupWorker") {
            transferManager.performSingleItemBackup(mediaId, sourceUri)
        }
        return if (res.isSuccess) {
            Result.success()
        } else {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    private fun createForegroundInfo(mediaId: String): ForegroundInfo {
        transferManager.ensureNotificationChannel()
        val notification = NotificationCompat.Builder(applicationContext, TransferManager.TRANSFER_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_televault_notification)
            .setContentTitle(
                com.example.core.util.NotificationTextFormatter.bold(
                    applicationContext.getString(R.string.app_name)
                )
            )
            .setContentText(
                com.example.core.util.NotificationTextFormatter.bold(
                    "Backing up original media to Telegram..."
                )
            )
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        val id = (mediaId.hashCode() and 0x7FFFFFFF) + 6000
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id, notification)
        }
    }

    companion object {
        const val KEY_MEDIA_ID = "media_id"
        const val KEY_SOURCE_URI = "source_uri"
    }
}

@HiltWorker
class TrashPurgeWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val mediaRepository: MediaRepository
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        return runCatching {
            mediaRepository.purgeExpiredTrash()
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}
