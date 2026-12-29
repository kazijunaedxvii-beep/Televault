package com.example

import android.app.Application
import android.os.Build
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.decode.VideoFrameDecoder
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.example.backup.BackupFolderMonitor
import com.example.backup.BackupScheduler
import com.example.core.prefs.AppSettingsRepository
import com.example.database.MediaItemDao
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.DeviceMediaThumbnailKeyer
import android.content.ComponentCallbacks2
import coil.Coil
import com.example.storage.MediaPreloadManager
import com.example.storage.StorageRepository
import com.example.viewer.ResilientImageDecoder
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class TeleVaultApplication : Application(), Configuration.Provider, ImageLoaderFactory {

    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var backupFolderMonitor: BackupFolderMonitor

    @Inject
    lateinit var settingsRepository: AppSettingsRepository

    @Inject
    lateinit var backupScheduler: BackupScheduler

    @Inject
    lateinit var storageRepository: StorageRepository

    @Inject
    lateinit var cloudOperationsRepository: com.example.storage.CloudOperationsRepository

    @Inject
    lateinit var deviceMediaRepository: DeviceMediaRepository

    @Inject
    lateinit var mediaItemDao: MediaItemDao

    @Inject
    lateinit var mediaPreloadManager: MediaPreloadManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        deviceMediaRepository.attachRoomCache(mediaItemDao)
        cloudOperationsRepository.attachMediaItemDao(mediaItemDao)
        deviceMediaRepository.ensureObserving()
        backupFolderMonitor.startObserving()
        appScope.launch {
            storageRepository.cleanupOrphanedUploadTempFiles()
            storageRepository.cleanupTemporaryViewingCachesOnStartup()
            storageRepository.reconcileInterruptedDownloadsOnStartup()
            storageRepository.evictThumbnailsIfExceedsCap(384L * 1024L * 1024L)
            backupScheduler.cancelMediaPreload()
            val settings = settingsRepository.getSnapshot()
            if (!settings.backupPaused) {
                val hasDownloads = storageRepository.hasActionableDownloads()
                if (hasDownloads) {
                    com.example.storage.TransferDownloadWorker.enqueue(this@TeleVaultApplication)
                }
                val hasUploads = storageRepository.hasActionableUploads()
                if (settings.selectedChannelId != null) {
                    if (settings.autoBackupEnabled) {
                        backupScheduler.schedulePeriodicBackup(true, settings.wifiOnlyBackup)
                        if (settings.backupFolderUris.isNotEmpty()) {
                            backupScheduler.scheduleTreeContentTriggers(
                                folderUris = settings.backupFolderUris,
                                wifiOnly = settings.wifiOnlyBackup
                            )
                            backupScheduler.triggerBackupScanNow(settings.wifiOnlyBackup, forceScan = false)
                        } else if (hasUploads) {
                            backupScheduler.triggerImmediateUpload(wifiOnly = false)
                        }
                    } else if (hasUploads) {
                        backupScheduler.triggerImmediateUpload(wifiOnly = false)
                    }
                }
            }
        }
        registerTransferNetworkCallback()
    }

    private fun registerTransferNetworkCallback() {
        runCatching {
            val connectivityManager = getSystemService(android.net.ConnectivityManager::class.java) ?: return
            val request = android.net.NetworkRequest.Builder()
                .addCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(
                request,
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        appScope.launch {
                            val settings = settingsRepository.getSnapshot()
                            if (settings.backupPaused) return@launch
                            val (resumedUploads, resumedDownloads) = storageRepository.resumeNetworkWaitingTransfers()
                            if (resumedDownloads || storageRepository.hasActionableDownloads()) {
                                com.example.storage.TransferDownloadWorker.enqueue(this@TeleVaultApplication)
                            }
                            if (settings.selectedChannelId != null &&
                                (resumedUploads || storageRepository.hasActionableUploads())
                            ) {
                                backupScheduler.triggerImmediateUpload(wifiOnly = false)
                            }
                        }
                    }
                }
            )
        }.onFailure { err ->
            android.util.Log.w("TeleVaultApp", "Failed to register transfer connectivity callback", err)
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .components {
                add(VideoFrameDecoder.Factory())
                add(ResilientImageDecoder.Factory(this@TeleVaultApplication))
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    add(ImageDecoderDecoder.Factory())
                } else {
                    add(GifDecoder.Factory())
                }
                add(DeviceMediaThumbnailKeyer())
                add(DeviceMediaThumbnailFetcher.Factory(this@TeleVaultApplication))
            }
            .fetcherDispatcher(Dispatchers.IO.limitedParallelism(6))
            .decoderDispatcher(Dispatchers.Default.limitedParallelism(4))
            .transformationDispatcher(Dispatchers.Default.limitedParallelism(2))
            .bitmapFactoryMaxParallelism(4)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.28)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(File(cacheDir, "coil_image_cache"))
                    .maxSizeBytes(256L * 1024L * 1024L)
                    .build()
            }
            .respectCacheHeaders(false)
            .crossfade(false)
            .build()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val aggressive = level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE
        val moderate = level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
            level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
        if (aggressive) {
            runCatching { Coil.imageLoader(this).memoryCache?.clear() }
            DeviceMediaThumbnailFetcher.trimMemory(aggressive = true)
            if (::mediaPreloadManager.isInitialized) {
                mediaPreloadManager.trimMemory(aggressive = true)
            }
        } else if (moderate) {
            runCatching { Coil.imageLoader(this).memoryCache?.trimMemory(level) }
            DeviceMediaThumbnailFetcher.trimMemory(aggressive = false)
            if (::mediaPreloadManager.isInitialized) {
                mediaPreloadManager.trimMemory(aggressive = false)
            }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching { Coil.imageLoader(this).memoryCache?.clear() }
        DeviceMediaThumbnailFetcher.trimMemory(aggressive = true)
        if (::mediaPreloadManager.isInitialized) {
            mediaPreloadManager.trimMemory(aggressive = true)
        }
    }
}
