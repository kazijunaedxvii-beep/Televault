package com.example.gallery

import android.content.ContentUris
import android.content.Context
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.example.database.MediaItemDao
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.storage.DeletedMediaTombstoneStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class CachedDeviceMediaEntry(
    val uniqueKey: String,
    val mediaStoreId: Long,
    val contentUriString: String,
    val displayName: String,
    val mimeType: String,
    val isVideo: Boolean,
    val dateTakenMs: Long,
    val dateModifiedSec: Long,
    val dateAddedSec: Long,
    val sortTimestampMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val width: Int,
    val height: Int,
    val bucketId: String,
    val bucketName: String,
    val relativePath: String? = null,
    val volumeName: String? = null
)

private val SnapshotJson = Json { ignoreUnknownKeys = true }

@Singleton
class DeviceMediaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val uriResolver: MediaStoreUriResolver,
    private val tombstoneStore: DeletedMediaTombstoneStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val refreshMutex = Mutex()
    private val snapshotMutex = Mutex()
    private val refreshInFlight = AtomicBoolean(false)
    private val refreshQueued = AtomicBoolean(false)
    @Volatile
    private var lastRefreshCompletedAtMs: Long = 0L
    @Volatile
    private var attachedMediaItemDao: MediaItemDao? = null
    @Volatile
    private var lastMediaStoreFingerprint: MediaStoreChangeFingerprint? = null
    @Volatile
    private var hasCompletedInitialHydration: Boolean = false

    data class MediaStoreChangeFingerprint(
        val imageCount: Int,
        val imageMaxModifiedSec: Long,
        val imageMaxId: Long,
        val videoCount: Int,
        val videoMaxModifiedSec: Long,
        val videoMaxId: Long
    )

    private val snapshotFile: File
        get() = File(context.filesDir, "device_media_snapshot_v1.json")

    private val _mediaItems = MutableStateFlow<List<DeviceMediaItem>>(emptyList())
    val mediaItems: StateFlow<List<DeviceMediaItem>> = _mediaItems.asStateFlow()

    private val _imageItems = MutableStateFlow<List<DeviceMediaItem>>(emptyList())
    /** Strictly image-only items from `MediaStore.Images.Media` (never includes videos or audio). */
    val imageItems: StateFlow<List<DeviceMediaItem>> = _imageItems.asStateFlow()

    private val _albums = MutableStateFlow<List<DeviceMediaAlbum>>(emptyList())
    val albums: StateFlow<List<DeviceMediaAlbum>> = _albums.asStateFlow()

    private val _permissionState = MutableStateFlow(GalleryPermissionHelper.checkPermissionState(context))
    val permissionState: StateFlow<GalleryPermissionState> = _permissionState.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _newItemKeys = MutableStateFlow<Set<String>>(emptySet())
    val newItemKeys: StateFlow<Set<String>> = _newItemKeys.asStateFlow()

    private var observersRegistered = false
    private var debounceJob: Job? = null
    private var contentObserver: ContentObserver? = null

    init {
        DeviceMediaThumbnailFetcher.isDeviceKeyDeletedGuard = { key -> tombstoneStore.isDeviceDeleted(key) }
        scope.launch {
            runCatching { hydrateFromLocalCacheIfEmpty() }
        }
    }

    /**
     * Attaches the local Room [MediaItemDao] so gallery metadata hydrates directly from SQLite
     * on cold launch (falling back to the legacy JSON snapshot only if Room has no cached rows yet).
     */
    fun attachRoomCache(dao: MediaItemDao) {
        attachedMediaItemDao = dao
        if (_mediaItems.value.isEmpty()) {
            scope.launch {
                runCatching { hydrateFromLocalCacheIfEmpty() }
            }
        }
    }

    fun clearNewItemBadges() {
        _newItemKeys.value = emptySet()
    }

    suspend fun clearCachedMetadata() = withContext(Dispatchers.IO) {
        lastMediaStoreFingerprint = null
        lastRefreshCompletedAtMs = 0L
        hasCompletedInitialHydration = false
        _newItemKeys.value = emptySet()
        _mediaItems.value = emptyList()
        _imageItems.value = emptyList()
        _albums.value = emptyList()
        _isLoading.value = false
        clearSnapshot()
    }

    fun ensureObserving() {
        if (observersRegistered) return
        val observer = object : ContentObserver(mainHandler) {
            override fun onChange(selfChange: Boolean) {
                uriResolver.clearNegativeCacheFor(null)
                scheduleDebouncedRefresh()
            }

            override fun onChange(selfChange: Boolean, uri: Uri?) {
                uriResolver.clearNegativeCacheFor(uri?.toString())
                scheduleDebouncedRefresh()
            }
        }
        val resolver = context.contentResolver
        val observerUris = LinkedHashSet<Uri>().apply {
            add(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            add(MediaStore.Images.Media.INTERNAL_CONTENT_URI)
            add(MediaStore.Video.Media.INTERNAL_CONTENT_URI)
            addAll(uriResolver.getGalleryVolumeCollectionUris(isVideo = false))
            addAll(uriResolver.getGalleryVolumeCollectionUris(isVideo = true))
        }
        var registeredAny = false
        for (targetUri in observerUris) {
            runCatching {
                resolver.registerContentObserver(targetUri, true, observer)
                registeredAny = true
            }
        }
        if (registeredAny) {
            contentObserver = observer
            observersRegistered = true
        }
    }

    private fun scheduleDebouncedRefresh() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(250L)
            refreshInternal()
        }
    }

    fun refreshAsync(force: Boolean = false) {
        ensureObserving()
        if (force) {
            uriResolver.clearNegativeCacheFor(null)
        }
        if (!refreshInFlight.compareAndSet(false, true)) {
            refreshQueued.set(true)
            return
        }
        scope.launch {
            try {
                do {
                    refreshQueued.set(false)
                    refreshInternal(forceFullScan = force)
                } while (refreshQueued.getAndSet(false))
            } finally {
                refreshInFlight.set(false)
            }
        }
    }

    fun refreshIfStaleAsync(maxAgeMs: Long = 8_000L) {
        ensureObserving()
        val currentPermission = GalleryPermissionHelper.checkPermissionState(context)
        val permissionChanged = currentPermission != _permissionState.value
        val ageMs = System.currentTimeMillis() - lastRefreshCompletedAtMs
        // On Android 14+ PARTIAL_GRANTED, user can re-select photos via Settings/picker while state
        // remains PARTIAL_GRANTED, so refresh immediately on resume or permission change.
        if (permissionChanged) {
            uriResolver.clearNegativeCacheFor(null)
        }
        val partialResumeRefresh = currentPermission == GalleryPermissionState.PARTIAL_GRANTED
        if (!permissionChanged && !partialResumeRefresh && refreshInFlight.get()) {
            return
        }
        if (permissionChanged || partialResumeRefresh || !observersRegistered || lastRefreshCompletedAtMs == 0L || ageMs >= maxAgeMs) {
            refreshAsync(force = permissionChanged || partialResumeRefresh)
        }
    }

    /**
     * Immediately removes deleted local items from memory, snapshot cache, and thumbnail cache,
     * and records durable tombstones so stale MediaStore queries never resurrect them.
     */
    fun optimisticallyDeleteItems(uniqueKeys: Collection<String>) {
        if (uniqueKeys.isEmpty()) return
        val keySet = uniqueKeys.filterTo(HashSet()) { it.isNotBlank() }
        if (keySet.isEmpty()) return
        tombstoneStore.markDeviceDeleted(keySet)
        lastMediaStoreFingerprint = null

        val currentAll = _mediaItems.value
        val removedByKey = currentAll.filter { it.uniqueKey in keySet }.associateBy { it.uniqueKey }
        for (key in keySet) {
            val item = removedByKey[key]
            DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, key, item?.contentUriString)
            item?.contentUriString?.let { uriResolver.clearNegativeCacheFor(it) }
        }
        if (removedByKey.isNotEmpty()) {
            val remainingAll = currentAll.filterNot { it.uniqueKey in keySet }
            val remainingImages = _imageItems.value.filterNot { it.uniqueKey in keySet }
            _mediaItems.value = remainingAll
            _imageItems.value = remainingImages
            _albums.value = DeviceMediaTimelineHelper.buildAlbums(remainingAll)
            _newItemKeys.value = _newItemKeys.value - keySet.map { "local_$it" }.toSet()
            scope.launch { saveSnapshot(remainingAll) }
        }
        attachedMediaItemDao?.let { dao ->
            val now = System.currentTimeMillis()
            val keysList = keySet.toList()
            scope.launch(Dispatchers.IO) {
                runCatching {
                    keysList.chunked(200).forEach { chunk ->
                        dao.trashByDeviceKeys(chunk, now, "DEVICE_ONLY")
                    }
                }
            }
        }
    }

    /**
     * Reverts optimistic tombstones (e.g., if user cancels Android's system trash/delete sheet)
     * and triggers a fresh MediaStore reconciliation.
     */
    fun rollbackDeletedItems(uniqueKeys: Collection<String>) {
        if (uniqueKeys.isEmpty()) return
        val keysList = uniqueKeys.filter(String::isNotBlank).distinct()
        if (keysList.isEmpty()) return
        tombstoneStore.unmarkDeviceDeleted(keysList)
        lastMediaStoreFingerprint = null
        attachedMediaItemDao?.let { dao ->
            val now = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                runCatching {
                    keysList.chunked(200).forEach { chunk ->
                        dao.restoreByDeviceKeys(chunk, now)
                    }
                }
            }
        }
        refreshAsync(force = true)
    }

    suspend fun refresh() {
        ensureObserving()
        uriResolver.clearNegativeCacheFor(null)
        refreshInternal()
    }

    suspend fun verifyOrRecoverDeviceItem(
        item: DeviceMediaItem,
        expectedSha256: String = "",
        forceRetry: Boolean = false
    ): UriRecoveryResult {
        val result = uriResolver.resolveOrRecover(
            item = item,
            expectedSha256 = expectedSha256,
            forceRetry = forceRetry
        )
        when (result) {
            is UriRecoveryResult.Recovered -> {
                applyRecoveredItem(item.uniqueKey, item.contentUriString, result.matchedItem)
            }
            is UriRecoveryResult.Unavailable -> {
                // Trigger background MediaStore refresh so stale tile is reconciled cleanly
                scheduleDebouncedRefresh()
            }
            is UriRecoveryResult.Valid -> Unit
        }
        return result
    }

    fun isUriReadableSync(uriString: String?, isVideo: Boolean = false): Boolean =
        uriResolver.verifyUriWithDiagnosisSync(uriString, isVideo) is UriVerificationOutcome.Readable

    fun applyRecoveredItem(
        staleUniqueKey: String,
        staleUriString: String,
        recovered: DeviceMediaItem
    ) {
        if (staleUniqueKey.isNotBlank()) {
            DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, staleUniqueKey, staleUriString)
        }
        val current = _mediaItems.value
        if (current.isEmpty()) return
        var changed = false
        val updated = current.map { existing ->
            if (existing.uniqueKey == staleUniqueKey || existing.contentUriString == staleUriString) {
                changed = true
                recovered.copy(
                    uniqueKey = existing.uniqueKey,
                    durationMs = recovered.durationMs.takeIf { it > 0L } ?: existing.durationMs
                )
            } else {
                existing
            }
        }
        if (changed) {
            val deduped = DeviceMediaTimelineHelper.deduplicateAndSort(updated)
            _mediaItems.value = deduped
            _imageItems.value = deduped.filterNot { it.isVideo }
            _albums.value = DeviceMediaTimelineHelper.buildAlbums(deduped)
        }
    }

    fun reportBrokenUri(uriString: String) {
        if (uriString.isBlank()) return
        val match = _mediaItems.value.firstOrNull { it.contentUriString == uriString }
        if (match != null) {
            DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, match.uniqueKey, uriString)
            uriResolver.clearNegativeCacheFor(uriString)
        }
        scheduleDebouncedRefresh()
    }

    private suspend fun refreshInternal(forceFullScan: Boolean = false) {
        refreshMutex.withLock {
            val currentPermission = GalleryPermissionHelper.checkPermissionState(context)
            val previousPermission = _permissionState.value
            _permissionState.value = currentPermission

            if (!GalleryPermissionHelper.hasAnyMediaAccess(currentPermission)) {
                val previousImages = _imageItems.value
                for (removed in previousImages) {
                    DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(context, removed.uniqueKey, removed.contentUriString)
                }
                _mediaItems.value = emptyList()
                _imageItems.value = emptyList()
                _albums.value = emptyList()
                _newItemKeys.value = emptySet()
                _isLoading.value = false
                lastMediaStoreFingerprint = null
                lastRefreshCompletedAtMs = System.currentTimeMillis()
                clearSnapshot()
                return@withLock
            }

            if (_mediaItems.value.isEmpty()) {
                hydrateFromLocalCacheIfEmpty()
            }

            if (!forceFullScan && currentPermission == previousPermission && _mediaItems.value.isNotEmpty()) {
                val currentFp = withContext(Dispatchers.IO) { computeMediaStoreFingerprint() }
                if (currentFp != null && currentFp == lastMediaStoreFingerprint) {
                    lastRefreshCompletedAtMs = System.currentTimeMillis()
                    _isLoading.value = false
                    return@withLock
                }
            }

            if (_mediaItems.value.isEmpty() || currentPermission != previousPermission) {
                _isLoading.value = true
            }

            val previousAll = _mediaItems.value
            val previousImages = _imageItems.value
            val (queriedAll, queriedImages) = withContext(Dispatchers.IO) {
                coroutineScope {
                    val imagesDeferred = if (GalleryPermissionHelper.canQueryImages(context)) {
                        async { queryImages() }
                    } else null
                    val videosDeferred = if (GalleryPermissionHelper.canQueryVideos(context)) {
                        async { queryVideos() }
                    } else null

                    val rawImages = DeviceMediaTimelineHelper.deduplicateAndSort(
                        imagesDeferred?.await().orEmpty()
                    )
                    val rawVideos = videosDeferred?.await().orEmpty()
                    val presentKeys = HashSet<String>(rawImages.size + rawVideos.size)
                    rawImages.forEach { presentKeys.add(it.uniqueKey) }
                    rawVideos.forEach { presentKeys.add(it.uniqueKey) }
                    tombstoneStore.pruneAbsentDeviceKeys(presentKeys, maxRetentionMs = 120_000L)

                    val filteredImages = rawImages.filterNot { tombstoneStore.isDeviceDeleted(it.uniqueKey) }
                    val filteredVideos = rawVideos.filterNot { tombstoneStore.isDeviceDeleted(it.uniqueKey) }
                    val collected = ArrayList<DeviceMediaItem>(filteredImages.size + filteredVideos.size)
                    collected.addAll(filteredImages)
                    collected.addAll(filteredVideos)
                    DeviceMediaTimelineHelper.deduplicateAndSort(collected) to filteredImages
                }
            }

            // Invalidate thumbnails for ALL removed or changed media (both photos AND videos)
            if (previousAll.isNotEmpty()) {
                val nextAllByKey = queriedAll.associateBy { it.uniqueKey }
                for (oldItem in previousAll) {
                    val newItem = nextAllByKey[oldItem.uniqueKey]
                    val changed = newItem == null ||
                        newItem.contentUriString != oldItem.contentUriString ||
                        newItem.dateModifiedSec != oldItem.dateModifiedSec ||
                        newItem.sizeBytes != oldItem.sizeBytes
                    if (changed) {
                        DeviceMediaThumbnailFetcher.invalidateThumbnailsFor(
                            context,
                            oldItem.uniqueKey,
                            oldItem.contentUriString
                        )
                    }
                }
            }

            // Track newly arrived items (only after initial cached baseline exists)
            if (previousAll.isNotEmpty()) {
                val previousKeys = previousAll.mapTo(HashSet(previousAll.size)) { it.uniqueKey }
                val addedLocalKeys = queriedAll
                    .asSequence()
                    .filter { it.uniqueKey !in previousKeys }
                    .map { "local_${it.uniqueKey}" }
                    .toSet()
                if (addedLocalKeys.isNotEmpty()) {
                    _newItemKeys.value = _newItemKeys.value + addedLocalKeys
                }
            }

            var updated = false
            if (_imageItems.value != queriedImages) {
                _imageItems.value = queriedImages
                updated = true
            }
            if (_mediaItems.value != queriedAll) {
                _mediaItems.value = queriedAll
                _albums.value = DeviceMediaTimelineHelper.buildAlbums(queriedAll)
                updated = true
            }
            val allowPruneStaleRows = currentPermission == GalleryPermissionState.FULL_GRANTED
            if (updated || !snapshotFile.exists() || forceFullScan) {
                saveSnapshot(queriedAll)
                persistDeviceMetadataToRoom(queriedAll, allowPruneStaleRows = allowPruneStaleRows)
            }
            lastMediaStoreFingerprint = withContext(Dispatchers.IO) { computeMediaStoreFingerprint() }
            hasCompletedInitialHydration = true
            lastRefreshCompletedAtMs = System.currentTimeMillis()
            _isLoading.value = false
        }
    }

    private fun computeMediaStoreFingerprint(): MediaStoreChangeFingerprint? = runCatching {
        fun queryStats(collection: Uri): Triple<Int, Long, Long> {
            val selection = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                    "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
                else -> "${MediaStore.MediaColumns.SIZE} > 0"
            }
            val proj = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_MODIFIED)
            var count = 0
            var maxMod = 0L
            var maxId = 0L
            context.contentResolver.query(collection, proj, selection, null, null)?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
                val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                count = cursor.count
                while (cursor.moveToNext()) {
                    if (idIdx >= 0) {
                        val id = cursor.getLong(idIdx)
                        if (id > maxId) maxId = id
                    }
                    if (modIdx >= 0) {
                        val mod = cursor.getLong(modIdx)
                        if (mod > maxMod) maxMod = mod
                    }
                }
            }
            return Triple(count, maxMod, maxId)
        }

        val imgStats = if (GalleryPermissionHelper.canQueryImages(context)) {
            queryStats(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        } else Triple(0, 0L, 0L)
        val vidStats = if (GalleryPermissionHelper.canQueryVideos(context)) {
            queryStats(MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
        } else Triple(0, 0L, 0L)

        MediaStoreChangeFingerprint(
            imageCount = imgStats.first,
            imageMaxModifiedSec = imgStats.second,
            imageMaxId = imgStats.third,
            videoCount = vidStats.first,
            videoMaxModifiedSec = vidStats.second,
            videoMaxId = vidStats.third
        )
    }.getOrNull()

    private suspend fun persistDeviceMetadataToRoom(
        items: List<DeviceMediaItem>,
        allowPruneStaleRows: Boolean = false
    ) = withContext(Dispatchers.IO) {
        val dao = attachedMediaItemDao ?: return@withContext
        runCatching {
            val existingByKey = dao.loadAllActiveDeviceCachedBatched().associateBy { it.deviceUniqueKey }
            val toUpsert = ArrayList<MediaItemEntity>()
            val presentKeys = HashSet<String>(items.size)
            val now = System.currentTimeMillis()
            for (item in items) {
                presentKeys.add(item.uniqueKey)
                val existing = existingByKey[item.uniqueKey]
                val candidate = MediaItemEntity(
                    id = existing?.id ?: "local_${item.uniqueKey}",
                    cloudInternalId = existing?.cloudInternalId,
                    deviceUniqueKey = item.uniqueKey,
                    telegramFileId = existing?.telegramFileId,
                    telegramMessageId = existing?.telegramMessageId,
                    telegramChannelId = existing?.telegramChannelId,
                    localUri = item.contentUriString,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    type = if (item.isVideo) MediaItemType.VIDEO.name else MediaItemType.PHOTO.name,
                    size = item.sizeBytes,
                    width = item.width,
                    height = item.height,
                    durationMs = item.durationMs,
                    dateTaken = item.sortTimestampMs,
                    bucketName = item.bucketName,
                    favorite = existing?.favorite ?: false,
                    backupState = existing?.backupState ?: com.example.database.MediaBackupState.NOT_BACKED_UP.name,
                    uploadProgress = existing?.uploadProgress ?: 0,
                    hash = existing?.hash.orEmpty(),
                    albumId = existing?.albumId,
                    isVaultLocked = existing?.isVaultLocked ?: false,
                    trashedAt = existing?.trashedAt,
                    trashedScope = existing?.trashedScope,
                    playbackPositionMs = existing?.playbackPositionMs ?: 0L,
                    subtitleUri = existing?.subtitleUri,
                    lastError = existing?.lastError,
                    relativePath = item.relativePath,
                    volumeName = item.volumeName,
                    dateModifiedSec = item.dateModifiedSec,
                    mediaStoreId = item.mediaStoreId,
                    uriStatus = existing?.uriStatus ?: "VALID",
                    thumbnailLocalPath = existing?.thumbnailLocalPath,
                    updatedAt = existing?.updatedAt ?: now
                )
                if (existing == null || existing != candidate) {
                    toUpsert.add(candidate.copy(updatedAt = now))
                }
            }
            if (toUpsert.isNotEmpty()) {
                toUpsert.chunked(200).forEach { dao.upsertAll(it) }
            }
            // Permanently prune stale active device rows that MediaStore no longer returns
            // (preserving cloud-backed rows by detaching only their dead local URI/key).
            if (allowPruneStaleRows) {
                val staleKeys = existingByKey.keys
                    .filterNotNull()
                    .filter { it !in presentKeys }
                if (staleKeys.isNotEmpty()) {
                    staleKeys.chunked(200).forEach { chunk ->
                        dao.deleteLocalOnlyByDeviceKeys(chunk)
                        dao.detachDeviceCopyByDeviceKeys(chunk, now)
                    }
                }
            }
        }
    }

    private suspend fun hydrateFromLocalCacheIfEmpty() = withContext(Dispatchers.IO) {
        if (_mediaItems.value.isNotEmpty()) return@withContext
        val currentPermission = GalleryPermissionHelper.checkPermissionState(context)
        if (!GalleryPermissionHelper.hasAnyMediaAccess(currentPermission)) return@withContext

        // 1. Prefer Room SQLite indexed cache for instant cold launch (<0.5s target)
        val dao = attachedMediaItemDao
        if (dao != null) {
            val roomRows = runCatching { dao.loadAllActiveDeviceCachedBatched() }.getOrNull().orEmpty()
            if (roomRows.isNotEmpty() && _mediaItems.value.isEmpty()) {
                val restored = roomRows.mapNotNull { row ->
                    val key = row.deviceUniqueKey?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    val uri = row.localUri?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    if (tombstoneStore.isDeviceDeleted(key)) return@mapNotNull null
                    DeviceMediaItem(
                        uniqueKey = key,
                        mediaStoreId = row.mediaStoreId,
                        contentUriString = uri,
                        displayName = row.displayName,
                        mimeType = row.mimeType,
                        isVideo = row.isVideo,
                        dateTakenMs = row.dateTaken,
                        dateModifiedSec = row.dateModifiedSec,
                        dateAddedSec = row.dateTaken / 1000L,
                        sortTimestampMs = row.dateTaken,
                        durationMs = row.durationMs,
                        sizeBytes = row.size,
                        width = row.width,
                        height = row.height,
                        bucketId = row.bucketName.lowercase(),
                        bucketName = row.bucketName,
                        relativePath = row.relativePath,
                        volumeName = row.volumeName
                    )
                }
                val sortedRoom = DeviceMediaTimelineHelper.deduplicateAndSort(restored)
                if (sortedRoom.isNotEmpty() && _mediaItems.value.isEmpty()) {
                    _imageItems.value = sortedRoom.filterNot { it.isVideo }
                    _mediaItems.value = sortedRoom
                    _albums.value = DeviceMediaTimelineHelper.buildAlbums(sortedRoom)
                    hasCompletedInitialHydration = true
                    _isLoading.value = false
                    return@withContext
                }
            }
        }

        // 2. Legacy JSON snapshot fallback (upgrade path when Room cache is still empty)
        val file = snapshotFile
        if (!file.exists() || file.length() <= 2L) return@withContext
        val loaded = snapshotMutex.withLock {
            runCatching {
                SnapshotJson.decodeFromString<List<CachedDeviceMediaEntry>>(file.readText())
            }.getOrNull()
        }.orEmpty()
        if (loaded.isEmpty() || _mediaItems.value.isNotEmpty()) return@withContext

        val items = loaded.mapNotNull { entry ->
            if (tombstoneStore.isDeviceDeleted(entry.uniqueKey)) return@mapNotNull null
            DeviceMediaItem(
                uniqueKey = entry.uniqueKey,
                mediaStoreId = entry.mediaStoreId,
                contentUriString = entry.contentUriString,
                displayName = entry.displayName,
                mimeType = entry.mimeType,
                isVideo = entry.isVideo,
                dateTakenMs = entry.dateTakenMs,
                dateModifiedSec = entry.dateModifiedSec,
                dateAddedSec = entry.dateAddedSec,
                sortTimestampMs = entry.sortTimestampMs,
                durationMs = entry.durationMs,
                sizeBytes = entry.sizeBytes,
                width = entry.width,
                height = entry.height,
                bucketId = entry.bucketId,
                bucketName = entry.bucketName,
                relativePath = entry.relativePath,
                volumeName = entry.volumeName
            )
        }
        val sortedAll = DeviceMediaTimelineHelper.deduplicateAndSort(items)
        if (sortedAll.isNotEmpty() && _mediaItems.value.isEmpty()) {
            _imageItems.value = sortedAll.filterNot { it.isVideo }
            _mediaItems.value = sortedAll
            _albums.value = DeviceMediaTimelineHelper.buildAlbums(sortedAll)
            hasCompletedInitialHydration = true
            _isLoading.value = false
        }
    }

    private suspend fun saveSnapshot(items: List<DeviceMediaItem>) = withContext(Dispatchers.IO) {
        snapshotMutex.withLock {
            runCatching {
                val entries = items.map { item ->
                    CachedDeviceMediaEntry(
                        uniqueKey = item.uniqueKey,
                        mediaStoreId = item.mediaStoreId,
                        contentUriString = item.contentUriString,
                        displayName = item.displayName,
                        mimeType = item.mimeType,
                        isVideo = item.isVideo,
                        dateTakenMs = item.dateTakenMs,
                        dateModifiedSec = item.dateModifiedSec,
                        dateAddedSec = item.dateAddedSec,
                        sortTimestampMs = item.sortTimestampMs,
                        durationMs = item.durationMs,
                        sizeBytes = item.sizeBytes,
                        width = item.width,
                        height = item.height,
                        bucketId = item.bucketId,
                        bucketName = item.bucketName,
                        relativePath = item.relativePath,
                        volumeName = item.volumeName
                    )
                }
                val encoded = SnapshotJson.encodeToString(entries)
                val target = snapshotFile
                val tmp = File(context.filesDir, "${target.name}.tmp")
                tmp.writeText(encoded)
                if (!tmp.renameTo(target)) {
                    target.writeText(encoded)
                    tmp.delete()
                }
            }
        }
    }

    private suspend fun clearSnapshot() = withContext(Dispatchers.IO) {
        snapshotMutex.withLock {
            runCatching { snapshotFile.delete() }
        }
    }

    private fun queryImages(): List<DeviceMediaItem> {
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.DATE_TAKEN)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.SIZE)
            add(MediaStore.Images.Media.WIDTH)
            add(MediaStore.Images.Media.HEIGHT)
            add(MediaStore.Images.Media.BUCKET_ID)
            add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.MediaColumns.VOLUME_NAME)
            }
        }.toTypedArray()

        val selection = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            else -> "${MediaStore.MediaColumns.SIZE} > 0"
        }

        val collections = uriResolver.getGalleryVolumeCollectionUris(isVideo = false)
        val items = ArrayList<DeviceMediaItem>(256)
        val seenUris = HashSet<String>(256)
        for (collectionUri in collections) {
            runCatching {
                context.contentResolver.query(
                    collectionUri,
                    projection,
                    selection,
                    null,
                    "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                    val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                    val takenCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                    val modCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                    val addCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                    val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                    val widthCol = cursor.getColumnIndex(MediaStore.Images.Media.WIDTH)
                    val heightCol = cursor.getColumnIndex(MediaStore.Images.Media.HEIGHT)
                    val bucketIdCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_ID)
                    val bucketNameCol = cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                    val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                    } else -1
                    val volumeCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                    } else -1

                    while (cursor.moveToNext()) {
                        if (idCol < 0) continue
                        val id = cursor.getLong(idCol)
                        val volumeName = cursor.safeString(volumeCol)
                        val baseCollectionUri = if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            !volumeName.isNullOrBlank() &&
                            volumeName != MediaStore.VOLUME_EXTERNAL &&
                            volumeName != MediaStore.VOLUME_EXTERNAL_PRIMARY
                        ) {
                            runCatching { MediaStore.Images.Media.getContentUri(volumeName) }
                                .getOrDefault(collectionUri)
                        } else {
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                        }
                        val uri = ContentUris.withAppendedId(baseCollectionUri, id)
                        val uriStr = uri.toString()
                        if (!seenUris.add(uriStr)) continue
                        val displayName = cursor.safeString(nameCol) ?: "IMG_$id.jpg"
                        val rawMime = cursor.safeString(mimeCol)?.takeIf { it.isNotBlank() }
                        val mimeType = com.example.core.util.CloudHiddenFilter.inferMimeType(rawMime, displayName)
                        val dateTaken = cursor.safeLong(takenCol)
                        val dateModified = cursor.safeLong(modCol)
                        val dateAdded = cursor.safeLong(addCol)
                        val size = cursor.safeLong(sizeCol)
                        val width = cursor.safeInt(widthCol)
                        val height = cursor.safeInt(heightCol)
                        val relativePath = cursor.safeString(relPathCol)
                        val rawBucketName = cursor.safeString(bucketNameCol)
                            ?: inferFolderNameFromPath(relativePath)
                            ?: "Camera"
                        val bucketId = cursor.safeString(bucketIdCol) ?: rawBucketName
                        val resolvedVol = volumeName ?: MediaRecoveryMatcher.extractVolumeName(uriStr)

                        // Strictly exclude hidden files, audio files, video files, and music album art/previews
                        if (!com.example.core.util.CloudHiddenFilter.isGenuinePhotoCandidate(
                                mimeType = mimeType,
                                fileName = displayName,
                                relativePath = relativePath,
                                bucketName = rawBucketName
                            )
                        ) {
                            continue
                        }

                        val isPrimaryVolume = resolvedVol.isNullOrBlank() ||
                            resolvedVol == MediaStore.VOLUME_EXTERNAL ||
                            resolvedVol == MediaStore.VOLUME_EXTERNAL_PRIMARY
                        val stableKey = if (isPrimaryVolume) "img_$id" else "img_${resolvedVol}_$id"

                        items.add(
                            DeviceMediaItem(
                                uniqueKey = stableKey,
                                mediaStoreId = id,
                                contentUriString = uriStr,
                                displayName = displayName,
                                mimeType = mimeType,
                                isVideo = false,
                                dateTakenMs = dateTaken,
                                dateModifiedSec = dateModified,
                                dateAddedSec = dateAdded,
                                sortTimestampMs = DeviceMediaTimelineHelper.resolveMediaSortTimestampMs(
                                    dateTakenMs = dateTaken,
                                    dateModifiedSec = dateModified,
                                    dateAddedSec = dateAdded
                                ),
                                durationMs = 0L,
                                sizeBytes = size,
                                width = width,
                                height = height,
                                bucketId = bucketId,
                                bucketName = rawBucketName,
                                relativePath = relativePath,
                                volumeName = resolvedVol
                            )
                        )
                    }
                }
            }
        }
        return items
    }

    private fun queryVideos(): List<DeviceMediaItem> {
        val projection = buildList {
            add(MediaStore.Video.Media._ID)
            add(MediaStore.Video.Media.DISPLAY_NAME)
            add(MediaStore.Video.Media.MIME_TYPE)
            add(MediaStore.Video.Media.DATE_TAKEN)
            add(MediaStore.Video.Media.DATE_MODIFIED)
            add(MediaStore.Video.Media.DATE_ADDED)
            add(MediaStore.Video.Media.DURATION)
            add(MediaStore.Video.Media.SIZE)
            add(MediaStore.Video.Media.WIDTH)
            add(MediaStore.Video.Media.HEIGHT)
            add(MediaStore.Video.Media.BUCKET_ID)
            add(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Video.Media.RELATIVE_PATH)
                add(MediaStore.MediaColumns.VOLUME_NAME)
            }
        }.toTypedArray()

        val selection = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0 AND ${MediaStore.MediaColumns.IS_TRASHED} = 0"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ->
                "${MediaStore.MediaColumns.SIZE} > 0 AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
            else -> "${MediaStore.MediaColumns.SIZE} > 0"
        }

        val collections = uriResolver.getGalleryVolumeCollectionUris(isVideo = true)
        val items = ArrayList<DeviceMediaItem>(128)
        val seenUris = HashSet<String>(128)
        for (collectionUri in collections) {
            runCatching {
                context.contentResolver.query(
                    collectionUri,
                    projection,
                    selection,
                    null,
                    "${MediaStore.Video.Media.DATE_MODIFIED} DESC"
                )?.use { cursor ->
                    val idCol = cursor.getColumnIndex(MediaStore.Video.Media._ID)
                    val nameCol = cursor.getColumnIndex(MediaStore.Video.Media.DISPLAY_NAME)
                    val mimeCol = cursor.getColumnIndex(MediaStore.Video.Media.MIME_TYPE)
                    val takenCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_TAKEN)
                    val modCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_MODIFIED)
                    val addCol = cursor.getColumnIndex(MediaStore.Video.Media.DATE_ADDED)
                    val durCol = cursor.getColumnIndex(MediaStore.Video.Media.DURATION)
                    val sizeCol = cursor.getColumnIndex(MediaStore.Video.Media.SIZE)
                    val widthCol = cursor.getColumnIndex(MediaStore.Video.Media.WIDTH)
                    val heightCol = cursor.getColumnIndex(MediaStore.Video.Media.HEIGHT)
                    val bucketIdCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_ID)
                    val bucketNameCol = cursor.getColumnIndex(MediaStore.Video.Media.BUCKET_DISPLAY_NAME)
                    val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.Video.Media.RELATIVE_PATH)
                    } else -1
                    val volumeCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        cursor.getColumnIndex(MediaStore.MediaColumns.VOLUME_NAME)
                    } else -1

                    while (cursor.moveToNext()) {
                        if (idCol < 0) continue
                        val id = cursor.getLong(idCol)
                        val volumeName = cursor.safeString(volumeCol)
                        val baseCollectionUri = if (
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                            !volumeName.isNullOrBlank() &&
                            volumeName != MediaStore.VOLUME_EXTERNAL &&
                            volumeName != MediaStore.VOLUME_EXTERNAL_PRIMARY
                        ) {
                            runCatching { MediaStore.Video.Media.getContentUri(volumeName) }
                                .getOrDefault(collectionUri)
                        } else {
                            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                        }
                        val uri = ContentUris.withAppendedId(baseCollectionUri, id)
                        val uriStr = uri.toString()
                        if (!seenUris.add(uriStr)) continue
                        val displayName = cursor.safeString(nameCol) ?: "VID_$id.mp4"
                        val rawMime = cursor.safeString(mimeCol)?.takeIf { it.isNotBlank() }
                        val mimeType = com.example.core.util.CloudHiddenFilter.inferMimeType(rawMime, displayName)
                        val dateTaken = cursor.safeLong(takenCol)
                        val dateModified = cursor.safeLong(modCol)
                        val dateAdded = cursor.safeLong(addCol)
                        val duration = cursor.safeLong(durCol)
                        val size = cursor.safeLong(sizeCol)
                        val width = cursor.safeInt(widthCol)
                        val height = cursor.safeInt(heightCol)
                        val relativePath = cursor.safeString(relPathCol)
                        val rawBucketName = cursor.safeString(bucketNameCol)
                            ?: inferFolderNameFromPath(relativePath)
                            ?: "Videos"
                        val bucketId = cursor.safeString(bucketIdCol) ?: rawBucketName
                        val resolvedVol = volumeName ?: MediaRecoveryMatcher.extractVolumeName(uriStr)

                        if (com.example.core.util.CloudHiddenFilter.isHiddenDotEntry(displayName, relativePath) ||
                            com.example.core.util.CloudHiddenFilter.isAudioMimeOrExtension(mimeType, displayName) ||
                            com.example.core.util.CloudHiddenFilter.isImageMimeOrExtension(mimeType, displayName)
                        ) {
                            continue
                        }

                        val isPrimaryVolume = resolvedVol.isNullOrBlank() ||
                            resolvedVol == MediaStore.VOLUME_EXTERNAL ||
                            resolvedVol == MediaStore.VOLUME_EXTERNAL_PRIMARY
                        val stableKey = if (isPrimaryVolume) "vid_$id" else "vid_${resolvedVol}_$id"

                        items.add(
                            DeviceMediaItem(
                                uniqueKey = stableKey,
                                mediaStoreId = id,
                                contentUriString = uriStr,
                                displayName = displayName,
                                mimeType = mimeType,
                                isVideo = true,
                                dateTakenMs = dateTaken,
                                dateModifiedSec = dateModified,
                                dateAddedSec = dateAdded,
                                sortTimestampMs = DeviceMediaTimelineHelper.resolveMediaSortTimestampMs(
                                    dateTakenMs = dateTaken,
                                    dateModifiedSec = dateModified,
                                    dateAddedSec = dateAdded
                                ),
                                durationMs = duration,
                                sizeBytes = size,
                                width = width,
                                height = height,
                                bucketId = bucketId,
                                bucketName = rawBucketName,
                                relativePath = relativePath,
                                volumeName = resolvedVol
                            )
                        )
                    }
                }
            }
        }
        return items
    }

    private fun inferFolderNameFromPath(relativePath: String?): String? {
        val cleaned = relativePath?.trim('/')?.takeIf { it.isNotBlank() } ?: return null
        return cleaned.substringAfterLast('/').takeIf { it.isNotBlank() }
    }

    private fun Cursor.safeString(colIndex: Int): String? {
        if (colIndex < 0 || isNull(colIndex)) return null
        return runCatching { getString(colIndex) }.getOrNull()
    }

    private fun Cursor.safeLong(colIndex: Int): Long {
        if (colIndex < 0 || isNull(colIndex)) return 0L
        return runCatching { getLong(colIndex) }.getOrDefault(0L)
    }

    private fun Cursor.safeInt(colIndex: Int): Int {
        if (colIndex < 0 || isNull(colIndex)) return 0
        return runCatching { getInt(colIndex) }.getOrDefault(0)
    }
}
