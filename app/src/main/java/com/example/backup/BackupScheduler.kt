package com.example.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupScheduler @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val workManager: WorkManager
        get() = WorkManager.getInstance(context)

    fun schedulePeriodicBackup(enabled: Boolean, wifiOnly: Boolean) {
        if (!enabled) {
            workManager.cancelUniqueWork(UNIQUE_PERIODIC_BACKUP)
            workManager.cancelUniqueWork(UNIQUE_TREE_OBSERVER)
            return
        }
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .setRequiresBatteryNotLow(true)
            .build()

        // WorkManager enforces a minimum 15-minute interval; we never promise exact 30s execution.
        val request = PeriodicWorkRequestBuilder<BackupWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_BACKUP,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    /**
     * Registers WorkManager ContentUri triggers for each authorized SAF directory AND standard
     * MediaStore photo/video URIs so Android wakes SAF reconciliation in the background even
     * when Camera/Browser saves photos while TeleVault is closed.
     */
    fun scheduleTreeContentTriggers(
        folderUris: Set<String>,
        wifiOnly: Boolean,
        includeMediaStore: Boolean = true,
        includeAudioMediaStore: Boolean = false,
        hasPresetSources: Boolean = false
    ) {
        if (folderUris.isEmpty() && !includeMediaStore && !includeAudioMediaStore && !hasPresetSources) {
            workManager.cancelUniqueWork(UNIQUE_TREE_OBSERVER)
            return
        }
        val constraintsBuilder = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .setTriggerContentUpdateDelay(2, TimeUnit.SECONDS)
            .setTriggerContentMaxDelay(15, TimeUnit.SECONDS)

        var addedTrigger = false
        for (uriStr in folderUris) {
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: continue
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: continue
            val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            constraintsBuilder.addContentUriTrigger(childUri, true)
            addedTrigger = true
        }

        if (includeMediaStore || hasPresetSources || folderUris.isNotEmpty()) {
            constraintsBuilder.addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
            constraintsBuilder.addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
            addedTrigger = true
        }
        if (includeAudioMediaStore) {
            constraintsBuilder.addContentUriTrigger(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true)
            addedTrigger = true
        }

        if (!addedTrigger) return

        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraintsBuilder.build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_TREE_OBSERVER,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun triggerImmediateUpload(wifiOnly: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()

        val request = OneTimeWorkRequestBuilder<UploadNowWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_IMMEDIATE_UPLOAD,
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }

    fun triggerBackupScanNow(wifiOnly: Boolean, forceScan: Boolean = false) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(
                if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            )
            .build()

        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints)
            .setInputData(workDataOf(BackupWorker.KEY_FORCE_SCAN to forceScan))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 20, TimeUnit.SECONDS)
            .build()

        workManager.enqueueUniqueWork(
            UNIQUE_MANUAL_BACKUP,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    fun pauseAllBackupWork() {
        workManager.cancelUniqueWork(UNIQUE_PERIODIC_BACKUP)
        workManager.cancelUniqueWork(UNIQUE_TREE_OBSERVER)
        workManager.cancelUniqueWork(UNIQUE_IMMEDIATE_UPLOAD)
        workManager.cancelUniqueWork(UNIQUE_MANUAL_BACKUP)
    }

    fun cancelMediaPreload() {
        workManager.cancelUniqueWork(UNIQUE_MEDIA_PRELOAD)
    }

    fun scheduleMediaPreload(wifiOnly: Boolean) {
        // Cloud-first viewer policy: cancel any background full-file pre-downloads.
        cancelMediaPreload()
    }

    fun schedulePeriodicTrashPurge() {
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<TrashPurgeWorker>(1, TimeUnit.DAYS)
            .setConstraints(constraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            UNIQUE_TRASH_PURGE,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    companion object {
        const val UNIQUE_PERIODIC_BACKUP = "televault_periodic_backup"
        const val UNIQUE_IMMEDIATE_UPLOAD = "televault_immediate_upload"
        const val UNIQUE_MANUAL_BACKUP = "televault_manual_backup"
        const val UNIQUE_TREE_OBSERVER = "televault_tree_observer"
        const val UNIQUE_MEDIA_PRELOAD = "televault_media_preload"
        const val UNIQUE_TRASH_PURGE = "televault_trash_purge"
    }
}
