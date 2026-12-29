package com.example.storage

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.R
import com.example.core.util.NotificationTextFormatter
import com.example.core.util.withTransferWakeLocks
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

@HiltWorker
class TransferDownloadWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val storageRepository: StorageRepository
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        authManager.startIfCredentialsAvailable()
        val ready = withTimeoutOrNull(35_000L) {
            authManager.authState.first { it is TelegramAuthState.Ready }
        }
        if (ready == null) {
            return if (runAttemptCount < 8) Result.retry() else Result.failure()
        }

        try {
            setForeground(createForegroundInfo("Downloading files from TeleVault..."))
        } catch (_: SecurityException) {
            // Continue in background quota when foreground start permission is unavailable.
        } catch (_: IllegalStateException) {
            // Avoid ForegroundServiceStartNotAllowedException when invoked from restricted background.
        }

        withTransferWakeLocks(applicationContext, "TeleVault:DownloadWorker") {
            storageRepository.processPendingDownloads()
        }

        val hasMoreActionable = storageRepository.hasActionableDownloads()
        return if (hasMoreActionable) {
            if (runAttemptCount < 10) Result.retry() else Result.success()
        } else {
            Result.success()
        }
    }

    private fun createForegroundInfo(text: String): ForegroundInfo {
        ensureNotificationChannel(applicationContext)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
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
        const val UNIQUE_WORK_NAME = "televault_transfer_downloads"
        const val CHANNEL_ID = "televault_transfers_worker_channel"
        const val NOTIFICATION_ID = 4208

        fun ensureNotificationChannel(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val manager = context.getSystemService(NotificationManager::class.java)
                if (manager?.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        "TeleVault Transfers",
                        NotificationManager.IMPORTANCE_LOW
                    ).apply {
                        description = "Background file downloads and gallery saves"
                    }
                    manager?.createNotificationChannel(channel)
                }
            }
        }

        fun enqueue(context: Context, replaceExisting: Boolean = false) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = OneTimeWorkRequestBuilder<TransferDownloadWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()

            runCatching {
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    UNIQUE_WORK_NAME,
                    if (replaceExisting) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
                    request
                )
            }
        }
    }
}
