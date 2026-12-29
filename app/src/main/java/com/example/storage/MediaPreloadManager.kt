package com.example.storage

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.gallery.DefaultMediaComparator
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import com.example.gallery.NegativeThumbnailCache
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

data class PreloadRequest(
    val file: CloudFileEntity,
    val priority: Int
)

/**
 * Coordinates smart background preloading for photos, videos, and thumbnails without interfering
 * with foreground viewer playback/downloads.
 *
 * Priority tiers:
 * - Active viewer selection (handled directly via StorageRepository with priority 32, unthrottled)
 * - Viewer adjacent photos (+/- 4, ordered closest-first): priority 12
 * - Viewer upcoming videos (next 2 ahead, plus 1 behind): priority 8
 * - Recent gallery warm cache: photos priority 6, videos priority 4
 */
@Singleton
class MediaPreloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageRepository: StorageRepository,
    private val cloudFileDao: CloudFileDao,
    private val tdLibGateway: TdLibGateway,
    private val settingsRepository: AppSettingsRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mediaSemaphore = Semaphore(2)

    private var viewerPreloadJob: Job? = null
    private var galleryPreloadJob: Job? = null

    @Volatile
    private var pendingViewerPlan: List<PreloadRequest> = emptyList()

    @Volatile
    private var pendingGalleryPlan: List<PreloadRequest> = emptyList()

    private val _isPausedForNetwork = MutableStateFlow(false)
    val isPausedForNetwork: StateFlow<Boolean> = _isPausedForNetwork.asStateFlow()

    private val _isSystemNetworkConnected = MutableStateFlow(true)

    init {
        registerConnectivityMonitoring()
        observeConnectionResume()
    }

    private fun registerConnectivityMonitoring() {
        runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return
            val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            _isSystemNetworkConnected.value =
                caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _isSystemNetworkConnected.value = true
                    if (_isPausedForNetwork.value &&
                        tdLibGateway.connectionStatus.value != ConnectionStatus.WAITING_FOR_NETWORK
                    ) {
                        resumePendingPreloads()
                    }
                }

                override fun onLost(network: Network) {
                    val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                    val stillOnline =
                        activeCaps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
                    _isSystemNetworkConnected.value = stillOnline
                    if (!stillOnline) {
                        _isPausedForNetwork.value = true
                    }
                }
            })
        }
    }

    private fun observeConnectionResume() {
        scope.launch {
            tdLibGateway.connectionStatus.collectLatest { status ->
                if (status == ConnectionStatus.WAITING_FOR_NETWORK) {
                    _isPausedForNetwork.value = true
                    pauseActiveJobsOnly()
                } else if (status == ConnectionStatus.READY &&
                    _isSystemNetworkConnected.value &&
                    (_isPausedForNetwork.value || pendingViewerPlan.isNotEmpty() || pendingGalleryPlan.isNotEmpty())
                ) {
                    _isPausedForNetwork.value = false
                    resumePendingPreloads()
                }
            }
        }
    }

    fun isOnlineForPreload(): Boolean {
        val tdStatus = tdLibGateway.connectionStatus.value
        return _isSystemNetworkConnected.value && tdStatus != ConnectionStatus.WAITING_FOR_NETWORK
    }

    fun canPreloadNow(): Boolean = isOnlineForPreload() && storageRepository.hasSafeAvailableRam()

    fun onViewerPageFocused(items: List<CloudFileEntity>, activeIndex: Int) {
        viewerPreloadJob?.cancel()
        pendingViewerPlan = emptyList()
        if (items.isEmpty() || activeIndex !in items.indices) return
        // Cloud-first zero-permanent-storage policy: warm only lightweight thumbnails for nearby
        // pages; never automatically download full photos, videos, or documents into local storage.
        for (delta in -2..2) {
            val candidate = items.getOrNull(activeIndex + delta) ?: continue
            if (!candidate.isClientEncrypted && !candidate.isDeleted) {
                enqueueThumbnailPreload(candidate)
            }
        }
    }

    fun preloadGalleryWindow(
        items: List<CloudFileEntity>,
        maxPhotos: Int = 6,
        maxVideos: Int = 2
    ) {
        galleryPreloadJob?.cancel()
        pendingGalleryPlan = emptyList()
        // Only warm tiny gallery thumbnails on demand; full files stay exclusively in Telegram Cloud.
        items.asSequence()
            .filter { !it.isClientEncrypted && !it.isDeleted && (it.isImage || it.isVideo) }
            .take(maxPhotos + maxVideos)
            .forEach { enqueueThumbnailPreload(it) }
    }

    suspend fun preloadGalleryWarmFromChannel(channelId: Long, maxPhotos: Int = 6, maxVideos: Int = 2) {
        val files = cloudFileDao.getAllFilesForChannel(channelId)
            .filter { !it.isDeleted && !it.isVaultLocked && (it.isImage || it.isVideo) }
            .sortedWith(DefaultMediaComparator)
        preloadGalleryWindow(files, maxPhotos = maxPhotos, maxVideos = maxVideos)
    }

    private val thumbQueue = LifoThumbnailRequestQueue<CloudFileEntity>(maxPending = MAX_PENDING_THUMBS)
    private val activeThumbnailJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val activeThumbnailKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val activeThumbnailInternalIds = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val negativeThumbCache = NegativeThumbnailCache(maxEntries = 4_096)
    private val thumbWakeSignal = Channel<Unit>(Channel.CONFLATED)
    private val thumbWorkerLock = Any()
    private var thumbWorkersStarted = false

    val thumbnailReadyEvents get() = storageRepository.thumbnailReadyEvents

    fun peekReadyThumbnailPath(internalId: String): String? =
        storageRepository.peekReadyThumbnailPath(internalId)

    fun peekMicroThumbnailBytes(file: CloudFileEntity): ByteArray? =
        storageRepository.peekMicroThumbnailBytes(file)

    fun isThumbnailPermanentlyMissing(file: CloudFileEntity): Boolean =
        storageRepository.isThumbnailPermanentlyMissing(file)

    private fun startThumbWorkersIfNeeded() {
        synchronized(thumbWorkerLock) {
            if (thumbWorkersStarted) return
            thumbWorkersStarted = true
        }
        repeat(THUMB_WORKER_COUNT) {
            scope.launch {
                while (true) {
                    val next = pollNextThumbnail()
                    if (next == null) {
                        thumbWakeSignal.receive()
                        continue
                    }
                    val file = next.payload
                    val itemJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            val hasLocalCached = file.localCachedPath?.let { path ->
                                val f = File(path)
                                MediaIdentityUtils.doesCachePathMatchEntityVersion(path, file) &&
                                    MediaIdentityUtils.validateCachedMediaFile(f, file.fileSize, file.sha256Hash, verifySha256 = false)
                            } == true
                            if (hasLocalCached || canPreloadNow()) {
                                val resultPath = storageRepository.ensureThumbnail(file)
                                if (resultPath.isNullOrBlank()) {
                                    // Avoid hammering Telegram for missing thumbs during scrolls.
                                    negativeThumbCache.markUnavailable(next.key, reason = "empty")
                                    if (!storageRepository.isThumbnailPermanentlyMissing(file)) {
                                        storageRepository.markThumbnailTransientFailure(file, reason = "empty")
                                    }
                                } else {
                                    negativeThumbCache.clearKey(next.key)
                                }
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            negativeThumbCache.markUnavailable(next.key, reason = "error", ttlMs = 90_000L)
                        } finally {
                            activeThumbnailJobs.remove(next.key)
                            activeThumbnailKeys.remove(next.key)
                            activeThumbnailInternalIds.remove(next.key)
                        }
                    }
                    activeThumbnailJobs[next.key] = itemJob
                    itemJob.start()
                    try {
                        itemJob.join()
                    } catch (ce: CancellationException) {
                        itemJob.cancel()
                        throw ce
                    }
                }
            }
        }
    }

    private fun pollNextThumbnail(): LifoThumbnailRequestQueue.Entry<CloudFileEntity>? {
        val next = thumbQueue.pollNext() ?: return null
        activeThumbnailKeys.add(next.key)
        activeThumbnailInternalIds[next.key] = next.payload.internalId
        return next
    }

    /**
     * Cancels a single thumbnail request (both queued and active in-flight download).
     */
    fun cancelThumbnailForFile(file: CloudFileEntity) {
        val dedupeKey = MediaIdentityUtils.buildAudioMetaKey(file)
        cancelThumbnailKey(dedupeKey, file.internalId)
    }

    private fun cancelThumbnailKey(key: String, internalId: String? = null) {
        thumbQueue.remove(key)
        val activeJob = activeThumbnailJobs.remove(key)
        val resolvedInternalId = internalId ?: activeThumbnailInternalIds.remove(key)
        if (activeJob != null) {
            activeJob.cancel()
            activeThumbnailKeys.remove(key)
            if (!resolvedInternalId.isNullOrBlank()) {
                scope.launch {
                    storageRepository.cancelActiveThumbnailDownload(resolvedInternalId)
                }
            }
        }
    }

    /**
     * Prunes queued AND cancels active in-flight thumbnail requests that are no longer in the
     * visible/lookahead window so newly visible rows immediately win network & decode slots.
     */
    fun retainOnlyThumbnailKeys(activeKeys: Set<String>) {
        thumbQueue.retainOnlyKeys(activeKeys)
        if (activeThumbnailJobs.isEmpty()) return
        val toCancel = ArrayList<Pair<String, String?>>()
        for ((key, _) in activeThumbnailJobs) {
            if (key !in activeKeys) {
                toCancel.add(key to activeThumbnailInternalIds[key])
            }
        }
        for ((key, internalId) in toCancel) {
            cancelThumbnailKey(key, internalId)
        }
    }

    /**
     * Immediately drops queued offscreen lookahead thumbnail requests (used on fast fling or
     * scroll direction reversal so visible items always win network & decode bandwidth).
     */
    fun cancelLookaheadThumbnails() {
        thumbQueue.removeBelowPriority(PRIORITY_VISIBLE_THUMB)
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            thumbQueue.clear()
            for ((key, _) in activeThumbnailJobs.entries.toList()) {
                cancelThumbnailKey(key)
            }
            negativeThumbCache.clear()
            storageRepository.trimThumbnailCaches(aggressive = true)
            pauseActiveJobsOnly()
        } else {
            thumbQueue.removeBelowPriority(PRIORITY_VISIBLE_THUMB)
            storageRepository.trimThumbnailCaches(aggressive = false)
        }
    }

    fun enqueueThumbnailPreload(file: CloudFileEntity, priority: Int = PRIORITY_VISIBLE_THUMB) {
        if (file.isClientEncrypted) return
        val existingThumb = file.thumbnailLocalPath ?: storageRepository.peekReadyThumbnailPath(file.internalId)
        if (!existingThumb.isNullOrBlank() &&
            MediaIdentityUtils.doesCachePathMatchEntityVersion(existingThumb, file) &&
            File(existingThumb).let { it.exists() && it.length() > 0L }
        ) {
            return
        }
        val dedupeKey = MediaIdentityUtils.buildAudioMetaKey(file)
        if (negativeThumbCache.isSuppressed(dedupeKey)) return
        val hasThumbHandle = file.thumbnailFileId != null || !file.thumbnailRemoteFileId.isNullOrBlank()
        if (!hasThumbHandle && storageRepository.isThumbnailPermanentlyMissing(file)) return
        if (dedupeKey in activeThumbnailKeys) return

        val cachedFile = file.localCachedPath?.let { File(it) }
        val hasLocalCached = cachedFile != null &&
            MediaIdentityUtils.doesCachePathMatchEntityVersion(file.localCachedPath, file) &&
            MediaIdentityUtils.validateCachedMediaFile(cachedFile, file.fileSize, file.sha256Hash, verifySha256 = false)
        val canQueryMessage = file.telegramMessageId > 0L && (file.isImage || file.isVideo || file.isAudio)
        if (!hasLocalCached && !hasThumbHandle && !canQueryMessage) return
        if (!hasLocalCached && !canPreloadNow()) return

        startThumbWorkersIfNeeded()
        if (thumbQueue.enqueue(dedupeKey, file, priority)) {
            thumbWakeSignal.trySend(Unit)
        }
    }

    fun resumePendingPreloads() {
        if (!canPreloadNow()) return
        _isPausedForNetwork.value = false
        val viewerPlan = pendingViewerPlan
        if (viewerPlan.isNotEmpty() && viewerPreloadJob?.isActive != true) {
            viewerPreloadJob = scope.launch { executePreloadPlan(viewerPlan, isViewerPlan = true) }
        }
        val galleryPlan = pendingGalleryPlan
        if (galleryPlan.isNotEmpty() && galleryPreloadJob?.isActive != true) {
            galleryPreloadJob = scope.launch { executePreloadPlan(galleryPlan, isViewerPlan = false) }
        }
    }

    fun pausePreloads() {
        pauseActiveJobsOnly()
    }

    private fun pauseActiveJobsOnly() {
        viewerPreloadJob?.cancel()
        viewerPreloadJob = null
        galleryPreloadJob?.cancel()
        galleryPreloadJob = null
    }

    private suspend fun executePreloadPlan(plan: List<PreloadRequest>, isViewerPlan: Boolean) {
        val remaining = plan.toMutableList()
        for (req in plan) {
            if (!isOnlineForPreload()) {
                _isPausedForNetwork.value = true
                if (isViewerPlan) pendingViewerPlan = remaining else pendingGalleryPlan = remaining
                return
            }
            if (!storageRepository.hasSafeAvailableRam()) {
                if (isViewerPlan) pendingViewerPlan = remaining else pendingGalleryPlan = remaining
                return
            }
            if (!hasCacheBudgetHeadroom(req.file)) {
                remaining.remove(req)
                continue
            }
            val latest = cloudFileDao.getFileById(req.file.internalId) ?: req.file
            val cached = latest.localCachedPath?.let { File(it) }
            val isValidCached = cached != null &&
                MediaIdentityUtils.doesCachePathMatchEntityVersion(latest.localCachedPath, latest) &&
                MediaIdentityUtils.validateCachedMediaFile(cached, latest.fileSize, latest.sha256Hash, verifySha256 = false)
            if (isValidCached) {
                remaining.remove(req)
                continue
            }
            try {
                mediaSemaphore.withPermit {
                    if (isOnlineForPreload() && storageRepository.hasSafeAvailableRam()) {
                        storageRepository.downloadFile(
                            internalId = latest.internalId,
                            pinOffline = false,
                            priority = req.priority
                        )
                    }
                }
                remaining.remove(req)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep quiet in background preload; user can always open & retry interactively.
            }
        }
        if (isViewerPlan) {
            pendingViewerPlan = emptyList()
        } else {
            pendingGalleryPlan = emptyList()
        }
    }

    private suspend fun hasCacheBudgetHeadroom(file: CloudFileEntity): Boolean {
        val maxBytes = settingsRepository.getSnapshot().maxCacheSizeMb * 1024L * 1024L
        if (maxBytes <= 0L) return false
        val currentBytes = storageRepository.getCacheSizeBytes()
        val estFileBytes = file.fileSize.coerceAtLeast(0L)
        return (currentBytes + estFileBytes) <= maxBytes
    }

    companion object {
        const val THUMB_WORKER_COUNT = 6
        const val MAX_PENDING_THUMBS = 128
        const val PRIORITY_VISIBLE_THUMB = 10
        const val PRIORITY_LOOKAHEAD_THUMB = 7
        const val PRIORITY_TRAILING_THUMB = 4
        const val PRIORITY_VIEWER_PHOTO = 12
        const val PRIORITY_VIEWER_VIDEO = 8
        const val PRIORITY_GALLERY_PHOTO = 6
        const val PRIORITY_GALLERY_VIDEO = 4

        fun computeViewerPreloadPlan(
            items: List<CloudFileEntity>,
            activeIndex: Int,
            photoRadius: Int = 4,
            maxAheadVideos: Int = 2
        ): List<PreloadRequest> {
            if (items.isEmpty() || activeIndex !in items.indices) return emptyList()

            val orderedOffsets = buildList {
                for (delta in 1..photoRadius) {
                    add(delta)
                    add(-delta)
                }
            }

            val seenIds = mutableSetOf<String>()
            val requests = mutableListOf<PreloadRequest>()

            // Nearby photos within +/- photoRadius ordered nearest first
            for (offset in orderedOffsets) {
                val idx = activeIndex + offset
                if (idx !in items.indices) continue
                val candidate = items[idx]
                if (!candidate.isImage || candidate.isClientEncrypted || candidate.isDeleted) continue
                val cached = candidate.localCachedPath?.let { File(it) }
                if (cached != null &&
                    MediaIdentityUtils.doesCachePathMatchEntityVersion(candidate.localCachedPath, candidate) &&
                    MediaIdentityUtils.validateCachedMediaFile(cached, candidate.fileSize, candidate.sha256Hash, verifySha256 = false)
                ) continue
                if (seenIds.add(candidate.internalId)) {
                    requests += PreloadRequest(candidate, PRIORITY_VIEWER_PHOTO)
                }
            }

            // Next videos ahead of activeIndex (and 1 immediately behind) bounded to maxAheadVideos
            var videosAdded = 0
            for (idx in (activeIndex + 1) until items.size) {
                if (videosAdded >= maxAheadVideos) break
                val candidate = items[idx]
                if (!candidate.isVideo || candidate.isClientEncrypted || candidate.isDeleted) continue
                val cached = candidate.localCachedPath?.let { File(it) }
                if (cached != null &&
                    MediaIdentityUtils.doesCachePathMatchEntityVersion(candidate.localCachedPath, candidate) &&
                    MediaIdentityUtils.validateCachedMediaFile(cached, candidate.fileSize, candidate.sha256Hash, verifySha256 = false)
                ) continue
                if (seenIds.add(candidate.internalId)) {
                    requests += PreloadRequest(candidate, PRIORITY_VIEWER_VIDEO)
                    videosAdded++
                }
            }

            return requests
        }

        fun computeGalleryWarmPlan(
            items: List<CloudFileEntity>,
            maxPhotos: Int = 6,
            maxVideos: Int = 2
        ): List<PreloadRequest> {
            if (items.isEmpty()) return emptyList()
            val sorted = items.sortedWith(DefaultMediaComparator)
            val requests = mutableListOf<PreloadRequest>()
            var photosCount = 0
            var videosCount = 0
            for (item in sorted) {
                if (item.isClientEncrypted || item.isDeleted) continue
                val cached = item.localCachedPath?.let { File(it) }
                if (cached != null &&
                    MediaIdentityUtils.doesCachePathMatchEntityVersion(item.localCachedPath, item) &&
                    MediaIdentityUtils.validateCachedMediaFile(cached, item.fileSize, item.sha256Hash, verifySha256 = false)
                ) continue
                if (item.isImage && photosCount < maxPhotos) {
                    requests += PreloadRequest(item, PRIORITY_GALLERY_PHOTO)
                    photosCount++
                } else if (item.isVideo && videosCount < maxVideos) {
                    requests += PreloadRequest(item, PRIORITY_GALLERY_VIDEO)
                    videosCount++
                }
                if (photosCount >= maxPhotos && videosCount >= maxVideos) break
            }
            return requests
        }
    }
}
