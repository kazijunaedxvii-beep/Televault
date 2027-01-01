package com.example.backup

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.prefs.AppSettingsRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Reschedules WorkManager periodic backup and content URI observers after device reboot
 * or app package update so Auto Backup remains active without opening the app.
 */
class BackupBootReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface BootReceiverEntryPoint {
        fun settingsRepository(): AppSettingsRepository
        fun backupScheduler(): BackupScheduler
        fun storageRepository(): com.example.storage.StorageRepository
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != ACTION_QUICKBOOT_POWERON
        ) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val entryPoint = EntryPointAccessors.fromApplication(
                    appContext,
                    BootReceiverEntryPoint::class.java
                )
                val settings = entryPoint.settingsRepository().getSnapshot()
                val scheduler = entryPoint.backupScheduler()
                val storageRepository = entryPoint.storageRepository()
                val anyAuto = (settings.autoBackupEnabled || settings.autoVideoBackupEnabled) && !settings.backupPaused
                val hasPresets = settings.enabledPresetBackupFolders.isNotEmpty()
                val hasFolders = settings.backupFolderUris.isNotEmpty() ||
                    settings.selectedMediaBucketIds.isNotEmpty() ||
                    hasPresets
                if (anyAuto && hasFolders && settings.selectedChannelId != null) {
                    val hasAudioPreset = PresetBackupFolderId.MUSIC.key in settings.enabledPresetBackupFolders ||
                        PresetBackupFolderId.RECORDINGS.key in settings.enabledPresetBackupFolders ||
                        PresetBackupFolderId.DOCUMENTS.key in settings.enabledPresetBackupFolders ||
                        PresetBackupFolderId.DOWNLOAD.key in settings.enabledPresetBackupFolders
                    scheduler.schedulePeriodicBackup(enabled = true, wifiOnly = settings.wifiOnlyBackup)
                    scheduler.scheduleTreeContentTriggers(
                        folderUris = settings.backupFolderUris,
                        wifiOnly = settings.wifiOnlyBackup,
                        includeMediaStore = settings.selectedMediaBucketIds.isNotEmpty() || hasPresets,
                        includeAudioMediaStore = hasAudioPreset,
                        hasPresetSources = hasPresets
                    )
                    scheduler.triggerBackupScanNow(wifiOnly = settings.wifiOnlyBackup, forceScan = false)
                } else if (!settings.backupPaused && settings.selectedChannelId != null && storageRepository.hasActionableUploads()) {
                    scheduler.triggerImmediateUpload(wifiOnly = false)
                }
                if (!settings.backupPaused && storageRepository.hasActionableDownloads()) {
                    com.example.storage.TransferDownloadWorker.enqueue(appContext)
                }
            } catch (t: Throwable) {
                android.util.Log.e("BackupBootReceiver", "Failed to reschedule transfers on boot/update", t)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
    }
}
