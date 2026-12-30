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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

    private class ActiveThumbnailEntry(
        val key: String,
        val internalId: String,
        var priority: Int,
        val lookaheadGeneration: Long,
        @Volatile var cancelled: Boolean = false,
        var job: Job? = null
    )

    private val thumbQueue = LifoThumbnailRequestQueue<CloudFileEntity>(maxPending = MAX_PENDING_THUMBS)
    private val thumbStateLock = Any()
    private val activeThumbnailEntries = HashMap<String, ActiveThumbnailEntry>()
    private var lookaheadGeneration: Long = 0L
    private val negativeThumbCache = NegativeThumbnailCache(maxEntries = 4_096)
    private val thumbWakeSignal = Channel<Unit>(Channel.CONFLATED)
    private var thumbWorkersStarted = false

    val thumbnailReadyEvents get() = storageRepository.thumbnailReadyEvents

    fun peekReadyThumbnailPath(internalId: String): String? =
        storageRepository.peekReadyThumbnailPath(internalId)

    fun peekMicroThumbnailBytes(file: CloudFileEntity): ByteArray? =
        storageRepository.peekMicroThumbnailBytes(file)

    fun isThumbnailPermanentlyMissing(file: CloudFileEntity): Boolean =
        storageRepository.isThumbnailPermanentlyMissing(file)

    private fun startThumbWorkersIfNeeded() {
        synchronized(thumbStateLock) {
            if (thumbWorkersStarted) return
            thumbWorkersStarted = true
        }
        repeat(THUMB_WORKER_COUNT) {
            scope.launch {
                while (true) {
                    val dispatched = pollNextThumbnail()
                    if (dispatched == null) {
                        thumbWakeSignal.receive()
                        continue
                    }
                    val (next, activeEntry) = dispatched
                    val file = next.payload
                    val itemJob = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                        try {
                            currentCoroutineContext().ensureActive()
                            if (!isThumbnailEntryStillActive(activeEntry)) {
                                return@launch
                            }
                            val hasLocalCached = file.localCachedPath?.let { path ->
                                val f = File(path)
                                MediaIdentityUtils.doesCachePathMatchEntityVersion(path, file) &&
                                    MediaIdentityUtils.validateCachedMediaFile(f, file.fileSize, file.sha256Hash, verifySha256 = false)
                            } == true
                            if (hasLocalCached || canPreloadNow()) {
                                currentCoroutineContext().ensureActive()
                                if (!isThumbnailEntryStillActive(activeEntry)) {
                                    return@launch
                                }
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
                            synchronized(thumbStateLock) {
                                if (activeThumbnailEntries[next.key] === activeEntry) {
                                    activeThumbnailEntries.remove(next.key)
                                }
                            }
                        }
                    }
                    val shouldStart = synchronized(thumbStateLock) {
                        if (!activeEntry.cancelled && activeThumbnailEntries[next.key] === activeEntry) {
                            activeEntry.job = itemJob
                            true
                        } else {
                            false
                        }
                    }
                    if (!shouldStart) {
                        itemJob.cancel()
                        continue
                    }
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

    private fun isThumbnailEntryStillActive(entry: ActiveThumbnailEntry): Boolean {
        synchronized(thumbStateLock) {
            if (entry.cancelled) return false
            if (activeThumbnailEntries[entry.key] !== entry) return false
            if (entry.priority < PRIORITY_VISIBLE_THUMB && entry.lookaheadGeneration != lookaheadGeneration) {
                return false
            }
            return true
        }
    }

    private fun pollNextThumbnail(): Pair<LifoThumbnailRequestQueue.Entry<CloudFileEntity>, ActiveThumbnailEntry>? {
        val result: Pair<LifoThumbnailRequestQueue.Entry<CloudFileEntity>, ActiveThumbnailEntry>?
        val hasMore: Boolean
        synchronized(thumbStateLock) {
            val next = thumbQueue.pollNext() ?: return null
            val entry = ActiveThumbnailEntry(
                key = next.key,
                internalId = next.payload.internalId,
                priority = next.priority,
                lookaheadGeneration = lookaheadGeneration
            )
            activeThumbnailEntries[next.key] = entry
            hasMore = thumbQueue.size() > 0
            result = next to entry
        }
        // Propagate wakeup across sibling workers when multiple items were enqueued back-to-back
        // into the CONFLATED wake channel.
        if (hasMore) {
            thumbWakeSignal.trySend(Unit)
        }
        return result
    }

    /**
     * Cancels a single thumbnail request (both queued and active in-flight download).
     */
    fun cancelThumbnailForFile(file: CloudFileEntity) {
        val dedupeKey = MediaIdentityUtils.buildAudioMetaKey(file)
        cancelThumbnailKey(dedupeKey, file.internalId)
    }

    private fun cancelThumbnailKey(key: String, internalId: String? = null) {
        var jobToCancel: Job? = null
        var resolvedInternalId: String? = internalId
        synchronized(thumbStateLock) {
            thumbQueue.remove(key)
            val activeEntry = activeThumbnailEntries.remove(key)
            if (activeEntry != null) {
                activeEntry.cancelled = true
                jobToCancel = activeEntry.job
                if (resolvedInternalId.isNullOrBlank()) {
                    resolvedInternalId = activeEntry.internalId
                }
            }
        }
        jobToCancel?.cancel()
        val idToCancel = resolvedInternalId
        if (jobToCancel != null && !idToCancel.isNullOrBlank()) {
            scope.launch {
                storageRepository.cancelActiveThumbnailDownload(idToCancel)
            }
        }
    }

    /**
     * Prunes queued AND cancels active in-flight thumbnail requests that are no longer in the
     * visible/lookahead window so newly visible rows immediately win network & decode slots.
     */
    fun retainOnlyThumbnailKeys(activeKeys: Set<String>) {
        val toCancel = ArrayList<Pair<Job?, String>>()
        synchronized(thumbStateLock) {
            thumbQueue.retainOnlyKeys(activeKeys)
            val iter = activeThumbnailEntries.entries.iterator()
            while (iter.hasNext()) {
                val (key, entry) = iter.next()
                if (key !in activeKeys) {
                    entry.cancelled = true
                    iter.remove()
                    toCancel.add(entry.job to entry.internalId)
                }
            }
        }
        for ((job, internalId) in toCancel) {
            job?.cancel()
            if (job != null && internalId.isNotBlank()) {
                scope.launch {
                    storageRepository.cancelActiveThumbnailDownload(internalId)
                }
            }
        }
    }

    /**
     * Immediately drops queued offscreen lookahead thumbnail requests and cancels any dispatched
     * lookahead jobs from older generations (used on fast fling or scroll direction reversal so
     * visible items always win network & decode bandwidth).
     */
    fun cancelLookaheadThumbnails() {
        val toCancel = ArrayList<Pair<Job?, String>>()
        synchronized(thumbStateLock) {
            lookaheadGeneration++
            thumbQueue.removeBelowPriority(PRIORITY_VISIBLE_THUMB)
            val iter = activeThumbnailEntries.entries.iterator()
            while (iter.hasNext()) {
                val (_, entry) = iter.next()
                if (entry.priority < PRIORITY_VISIBLE_THUMB) {
                    entry.cancelled = true
                    iter.remove()
                    toCancel.add(entry.job to entry.internalId)
                }
            }
        }
        for ((job, internalId) in toCancel) {
            job?.cancel()
            if (job != null && internalId.isNotBlank()) {
                scope.launch {
                    storageRepository.cancelActiveThumbnailDownload(internalId)
                }
            }
        }
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            val toCancel = ArrayList<Pair<Job?, String>>()
            synchronized(thumbStateLock) {
                lookaheadGeneration++
                thumbQueue.clear()
                val iter = activeThumbnailEntries.entries.iterator()
                while (iter.hasNext()) {
                    val (_, entry) = iter.next()
                    entry.cancelled = true
                    iter.remove()
                    toCancel.add(entry.job to entry.internalId)
                }
            }
            for ((job, internalId) in toCancel) {
                job?.cancel()
                if (job != null && internalId.isNotBlank()) {
                    scope.launch {
                        storageRepository.cancelActiveThumbnailDownload(internalId)
                    }
                }
            }
            negativeThumbCache.clear()
            storageRepository.trimThumbnailCaches(aggressive = true)
            pauseActiveJobsOnly()
        } else {
            cancelLookaheadThumbnails()
            storageRepository.trimThumbnailCaches(aggressive = false)
        }
    }

    fun enqueueThumbnailPreload(file: CloudFileEntity, priority: Int = PRIORITY_VISIBLE_THUMB) {
        if (file.isClientEncrypted) return
        val existingThumb = file.thumbnailLocalPath ?: storageRepository.peekReadyThumbnailPath(file.internalId)
        if (!existingThumb.isNullOrBlank() &&
            MediaIdentityUtils.doesCachePathMatchEntityVersion(existingThumb, file)
        ) {
            val cachedValidity = com.example.core.util.VerifiedMediaPathCache.peekIfKnownValid(existingThumb)
            if (cachedValidity == true) {
                return
            }
            if (cachedValidity == null && File(existingThumb).let { it.exists() && it.length() > 0L }) {
                com.example.core.util.VerifiedMediaPathCache.markValidity(existingThumb, true)
                return
            }
        }
        val dedupeKey = MediaIdentityUtils.buildAudioMetaKey(file)
        if (negativeThumbCache.isSuppressed(dedupeKey)) return
        val hasThumbHandle = file.thumbnailFileId != null || !file.thumbnailRemoteFileId.isNullOrBlank()
        if (!hasThumbHandle && storageRepository.isThumbnailPermanentlyMissing(file)) return

        val cachedFile = file.localCachedPath?.let { File(it) }
        val hasLocalCached = cachedFile != null &&
            MediaIdentityUtils.doesCachePathMatchEntityVersion(file.localCachedPath, file) &&
            com.example.core.util.VerifiedMediaPathCache.peekIfKnownValid(file.localCachedPath) != false &&
            MediaIdentityUtils.validateCachedMediaFile(cachedFile, file.fileSize, file.sha256Hash, verifySha256 = false)
        val canQueryMessage = file.telegramMessageId > 0L && (file.isImage || file.isVideo || file.isAudio)
        if (!hasLocalCached && !hasThumbHandle && !canQueryMessage) return
        if (!hasLocalCached && !canPreloadNow()) return

        startThumbWorkersIfNeeded()
        val shouldWake = synchronized(thumbStateLock) {
            val active = activeThumbnailEntries[dedupeKey]
            if (active != null && !active.cancelled) {
                // Promote in-flight lookahead entry when it becomes visible so fling cancellation preserves it.
                if (active.priority < priority) {
                    active.priority = priority
                }
                return@synchronized false
            }
            thumbQueue.enqueue(dedupeKey, file, priority)
        }
        if (shouldWake) {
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
