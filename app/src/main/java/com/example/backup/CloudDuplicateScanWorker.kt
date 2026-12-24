package com.example.backup

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.core.prefs.AppSettingsRepository
import com.example.telegram.TelegramAuthManager
import com.example.telegram.TelegramAuthState
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@HiltWorker
class CloudDuplicateScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val authManager: TelegramAuthManager,
    private val settingsRepository: AppSettingsRepository,
    private val cloudDuplicateEngine: CloudDuplicateEngine
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = settingsRepository.getSnapshot()
        val channelId = settings.selectedChannelId ?: return Result.success()
        if (settings.duplicateScanPaused) {
            return Result.success()
        }

        authManager.startIfCredentialsAvailable()
        val ready = withTimeoutOrNull(30_000L) {
            authManager.authState.first { it is TelegramAuthState.Ready }
        }
        if (ready == null) {
            return if (runAttemptCount < 4) Result.retry() else Result.failure()
        }

        val result = cloudDuplicateEngine.scanCloudDuplicates(channelId = channelId)
        return when {
            result.isSuccess -> Result.success()
            runAttemptCount < 3 -> Result.retry()
            else -> Result.failure()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "cloud_duplicate_scan_work"

        fun enqueue(context: Context, wifiOnly: Boolean) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(
                    if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
                )
                .build()
            val request = OneTimeWorkRequestBuilder<CloudDuplicateScanWorker>()
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
