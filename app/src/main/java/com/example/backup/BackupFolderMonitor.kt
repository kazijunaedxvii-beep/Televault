package com.example.backup

import android.content.Context
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.example.core.prefs.AppSettingsRepository
import com.example.storage.StorageRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Combines live SAF tree ContentObservers, zero-permission MediaStore change observers
 * (so Camera & browser photo saves trigger immediate SAF reconciliation), and a
 * ConnectivityManager network callback to auto-resume uploads upon reconnect.
 */
@Singleton
class BackupFolderMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: AppSettingsRepository,
    private val backupScheduler: BackupScheduler,
    private val backupEngine: BackupEngine,
    private val storageRepository: StorageRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val registeredObservers = mutableMapOf<String, ContentObserver>()
    private var mediaObserversRegistered = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var debounceJob: Job? = null
    private var isStarted = false

    fun startObserving() {
        if (isStarted) return
        isStarted = true
        registerNetworkCallback()
        scope.launch {
            settingsRepository.settingsFlow.collect { settings ->
                val hasPresets = settings.enabledPresetBackupFolders.isNotEmpty()
                val hasAudioPreset = PresetBackupFolderId.MUSIC.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.RECORDINGS.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.DOCUMENTS.key in settings.enabledPresetBackupFolders ||
                    PresetBackupFolderId.DOWNLOAD.key in settings.enabledPresetBackupFolders
                syncObservers(
                    folderUris = settings.backupFolderUris,
                    hasMediaBuckets = settings.selectedMediaBucketIds.isNotEmpty() || hasPresets,
                    hasPresetSources = hasPresets,
                    hasAudioPreset = hasAudioPreset,
                    enabled = (settings.autoBackupEnabled || settings.autoVideoBackupEnabled) && !settings.backupPaused,
                    wifiOnly = settings.wifiOnlyBackup
                )
            }
        }
    }

    fun triggerImmediateReconciliation() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(500L)
            reconcileAndUploadIfEligible()
        }
    }

    private fun scheduleDebouncedReconciliation() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(1_800L)
            reconcileAndUploadIfEligible()
        }
    }

    private suspend fun reconcileAndUploadIfEligible() {
        val snap = settingsRepository.getSnapshot()
        val anyAutoEnabled = snap.autoBackupEnabled || snap.autoVideoBackupEnabled
        if (snap.selectedChannelId == null || !anyAutoEnabled || snap.backupPaused) return
        if (snap.backupFolderUris.isEmpty() &&
            snap.selectedMediaBucketIds.isEmpty() &&
            snap.enabledPresetBackupFolders.isEmpty()
        ) return

        val enqueued = backupEngine.scanAndEnqueueAllFolders(forceScanEvenIfDisabled = false)
        if (isNetworkEligible(snap.wifiOnlyBackup)) {
            storageRepository.processPendingUploads()
        } else if (enqueued.uploadedCount > 0 || storageRepository.hasActionableUploads()) {
            backupScheduler.triggerBackupScanNow(snap.wifiOnlyBackup, forceScan = false)
        }
    }

    private fun isNetworkEligible(wifiOnly: Boolean): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        val hasInternet = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        if (!hasInternet) return false
        return if (wifiOnly) {
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } else {
            true
        }
    }

    @Synchronized
    private fun syncObservers(
        folderUris: Set<String>,
        hasMediaBuckets: Boolean,
        hasPresetSources: Boolean,
        hasAudioPreset: Boolean,
        enabled: Boolean,
        wifiOnly: Boolean
    ) {
        val resolver = context.contentResolver
        val toRemove = registeredObservers.keys.filter { !enabled || (it !in folderUris && !it.startsWith("__media_")) }
        toRemove.forEach { key ->
            registeredObservers.remove(key)?.let { obs ->
                runCatching { resolver.unregisterContentObserver(obs) }
            }
        }

        if (!enabled || (folderUris.isEmpty() && !hasMediaBuckets && !hasPresetSources)) {
            if (mediaObserversRegistered) {
                listOf(KEY_MEDIA_IMAGES, KEY_MEDIA_VIDEO, KEY_MEDIA_AUDIO, KEY_MEDIA_FILES).forEach { key ->
                    registeredObservers.remove(key)?.let { obs ->
                        runCatching { resolver.unregisterContentObserver(obs) }
                    }
                }
                mediaObserversRegistered = false
            }
            return
        }

        val sharedObserver = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                scheduleDebouncedReconciliation()
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                scheduleDebouncedReconciliation()
            }
        }

        // Register ContentObservers on SAF trees
        folderUris.forEach { uriStr ->
            if (registeredObservers.containsKey(uriStr)) return@forEach
            val treeUri = runCatching { Uri.parse(uriStr) }.getOrNull() ?: return@forEach
            val docId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return@forEach
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)

            runCatching {
                resolver.registerContentObserver(childrenUri, true, sharedObserver)
                registeredObservers[uriStr] = sharedObserver
            }
        }

        // Register zero-permission MediaStore ContentObservers so Camera / Downloads / Recordings wake scan fast
        if (!mediaObserversRegistered) {
            listOf(
                KEY_MEDIA_IMAGES to MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                KEY_MEDIA_VIDEO to MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                KEY_MEDIA_AUDIO to MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                KEY_MEDIA_FILES to MediaStore.Files.getContentUri("external")
            ).forEach { (key, uri) ->
                runCatching {
                    resolver.registerContentObserver(uri, true, sharedObserver)
                    registeredObservers[key] = sharedObserver
                }
            }
            mediaObserversRegistered = true
        }

        backupScheduler.scheduleTreeContentTriggers(
            folderUris = folderUris,
            wifiOnly = wifiOnly,
            includeMediaStore = hasMediaBuckets,
            includeAudioMediaStore = hasAudioPreset,
            hasPresetSources = hasPresetSources
        )
    }

    private fun registerNetworkCallback() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        if (networkCallback != null) return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    delay(1_200L)
                    val snap = settingsRepository.getSnapshot()
                    if (snap.selectedChannelId != null &&
                        (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) &&
                        !snap.backupPaused &&
                        isNetworkEligible(snap.wifiOnlyBackup)
                    ) {
                        if (storageRepository.hasActionableUploads()) {
                            storageRepository.processPendingUploads()
                        } else if (snap.backupFolderUris.isNotEmpty() ||
                            snap.selectedMediaBucketIds.isNotEmpty() ||
                            snap.enabledPresetBackupFolders.isNotEmpty()
                        ) {
                            reconcileAndUploadIfEligible()
                        }
                    }
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                scope.launch {
                    val snap = settingsRepository.getSnapshot()
                    if (snap.selectedChannelId != null &&
                        (snap.autoBackupEnabled || snap.autoVideoBackupEnabled) &&
                        !snap.backupPaused &&
                        isNetworkEligible(snap.wifiOnlyBackup) &&
                        storageRepository.hasActionableUploads()
                    ) {
                        storageRepository.processPendingUploads()
                    }
                }
            }
        }
        runCatching {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    companion object {
        private const val KEY_MEDIA_IMAGES = "__media_images_observer__"
        private const val KEY_MEDIA_VIDEO = "__media_video_observer__"
        private const val KEY_MEDIA_AUDIO = "__media_audio_observer__"
        private const val KEY_MEDIA_FILES = "__media_files_observer__"
    }
}
