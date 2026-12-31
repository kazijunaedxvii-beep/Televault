package com.example.gallery

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.memory.MemoryCache
import coil.request.CachePolicy
import coil.request.Disposable
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * Shared sizing, request-building, background preloading, and memory-eviction helpers
 * for full-screen photo viewers so preloaded and visible pages share identical cache keys
 * and heavy full-screen bitmaps are released immediately once scrolled out of range.
 */
object ViewerImageCacheHelper {

    private val inFlightPreloadKeys = ConcurrentHashMap.newKeySet<String>()

    fun hasViewerBitmapInMemory(context: Context, fullCacheKey: String): Boolean {
        if (fullCacheKey.isBlank()) return false
        val memCache = context.imageLoader.memoryCache ?: return false
        val hwHit = memCache[MemoryCache.Key(fullCacheKey)]?.bitmap?.takeIf { !it.isRecycled }
        if (hwHit != null) return true
        val swHit = memCache[MemoryCache.Key("${fullCacheKey}_sw")]?.bitmap?.takeIf { !it.isRecycled }
        return swHit != null
    }

    fun getCachedBitmapInMemory(context: Context, cacheKey: String?): android.graphics.Bitmap? {
        if (cacheKey.isNullOrBlank()) return null
        return context.imageLoader.memoryCache
            ?.get(MemoryCache.Key(cacheKey))
            ?.bitmap
            ?.takeIf { !it.isRecycled }
    }

    fun computeViewerTargetPx(containerWidthPx: Int, containerHeightPx: Int): Int {
        val raw = max(containerWidthPx, containerHeightPx).coerceAtLeast(1080)
        // 1.5x display max side (bucketed to 64px, capped at 2400px) keeps photos sharp
        // during zoom while capping bitmap RAM and respecting OpenGL texture limits.
        val scaled = ((raw * 3) / 2).coerceIn(1440, 2400)
        return ((scaled + 31) / 64) * 64
    }

    fun buildViewerCacheKey(baseKey: String, targetPx: Int): String = "${baseKey}_v$targetPx"

    /**
     * Canonical base cache key shared between [preloadDevicePhoto] and DeviceMediaViewerScreen
     * so preloaded images hit the exact same Coil memory cache entry on first display.
     */
    fun buildDeviceViewerBaseKey(
        item: DeviceMediaItem,
        uriString: String = item.contentUriString,
        retryNonce: Int = 0
    ): String {
        val vol = item.volumeName?.takeIf { it.isNotBlank() } ?: "default"
        val base = "dev_photo_${item.uniqueKey}_${vol}_${item.dateModifiedSec}_${item.sizeBytes}_${uriString.hashCode()}"
        return if (retryNonce > 0) "${base}_r$retryNonce" else base
    }

    /**
     * Fallback readability check used only when a viewer caller does not inject
     * [MediaStoreUriResolver] verification (e.g., standalone previews or tests).
     */
    fun isLocalUriReadableQuick(context: Context, uriString: String?): Boolean {
        val raw = uriString?.trim()?.takeIf { it.isNotBlank() } ?: return false
        val parsed = runCatching { Uri.parse(raw) }.getOrNull() ?: return false
        if (parsed.scheme.equals("file", ignoreCase = true)) {
            val path = parsed.path ?: return false
            val file = File(path)
            return file.exists() && file.length() > 0L
        }
        if (parsed.scheme.equals("content", ignoreCase = true)) {
            val afdOk = runCatching {
                context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { afd ->
                    when {
                        afd.length > 0L -> true
                        afd.length < 0L -> java.io.FileInputStream(afd.fileDescriptor).read() != -1
                        else -> false
                    }
                }
            }.getOrNull()
            if (afdOk == true) return true
            return runCatching {
                context.contentResolver.openInputStream(parsed)?.use { it.read() != -1 } ?: false
            }.getOrDefault(false)
        }
        return false
    }

    fun buildViewerPhotoRequest(
        context: Context,
        data: Any,
        cacheKey: String,
        targetPx: Int,
        disableDiskCache: Boolean,
        allowHardware: Boolean = true,
        placeholderMemoryCacheKey: String? = null
    ): ImageRequest {
        val isVolatileLocalPayload = data is Uri ||
            data is ByteArray ||
            (data is String && (
                data.startsWith("content://", ignoreCase = true) ||
                    data.startsWith("file://", ignoreCase = true) ||
                    data.startsWith("/")
                ))
        val effectiveDisableDiskCache = disableDiskCache || isVolatileLocalPayload
        return ImageRequest.Builder(context)
            .data(data)
            .size(targetPx, targetPx)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .allowHardware(allowHardware)
            .allowRgb565(false)
            .memoryCacheKey(cacheKey)
            .diskCacheKey(cacheKey)
            .apply {
                if (!placeholderMemoryCacheKey.isNullOrBlank()) {
                    placeholderMemoryCacheKey(MemoryCache.Key(placeholderMemoryCacheKey))
                } else {
                    placeholder(null)
                }
            }
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(if (effectiveDisableDiskCache) CachePolicy.DISABLED else CachePolicy.ENABLED)
            .crossfade(false)
            .error(null)
            .build()
    }

    fun preloadDevicePhoto(
        context: Context,
        item: DeviceMediaItem,
        targetPx: Int,
        resolvedUriString: String = item.contentUriString
    ): Disposable? {
        if (item.isVideo) return null
        val baseKey = buildDeviceViewerBaseKey(item, uriString = resolvedUriString, retryNonce = 0)
        val fullKey = buildViewerCacheKey(baseKey, targetPx)
        if (hasViewerBitmapInMemory(context, fullKey)) return null
        if (!inFlightPreloadKeys.add(fullKey)) return null
        val targetUri = runCatching { Uri.parse(resolvedUriString) }.getOrNull() ?: run {
            inFlightPreloadKeys.remove(fullKey)
            return null
        }
        val req = buildViewerPhotoRequest(
            context = context,
            data = targetUri,
            cacheKey = fullKey,
            targetPx = targetPx,
            disableDiskCache = true
        ).newBuilder()
            .listener(
                onSuccess = { _, _ -> inFlightPreloadKeys.remove(fullKey) },
                onError = { _, _ -> inFlightPreloadKeys.remove(fullKey) },
                onCancel = { inFlightPreloadKeys.remove(fullKey) }
            )
            .build()
        return runCatching { context.imageLoader.enqueue(req) }.getOrElse {
            inFlightPreloadKeys.remove(fullKey)
            null
        }
    }

    fun preloadLocalOrBytePhoto(
        context: Context,
        imageFile: File? = null,
        imageBytes: ByteArray? = null,
        imageUri: Uri? = null,
        baseCacheKey: String,
        targetPx: Int,
        disableDiskCache: Boolean
    ): Disposable? {
        val payload: Any = imageBytes ?: imageFile ?: imageUri ?: return null
        val fullKey = buildViewerCacheKey(baseCacheKey, targetPx)
        if (hasViewerBitmapInMemory(context, fullKey)) return null
        if (!inFlightPreloadKeys.add(fullKey)) return null
        val req = buildViewerPhotoRequest(
            context = context,
            data = payload,
            cacheKey = fullKey,
            targetPx = targetPx,
            disableDiskCache = disableDiskCache
        ).newBuilder()
            .listener(
                onSuccess = { _, _ -> inFlightPreloadKeys.remove(fullKey) },
                onError = { _, _ -> inFlightPreloadKeys.remove(fullKey) },
                onCancel = { inFlightPreloadKeys.remove(fullKey) }
            )
            .build()
        return runCatching { context.imageLoader.enqueue(req) }.getOrElse {
            inFlightPreloadKeys.remove(fullKey)
            null
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun evictViewerMemoryKey(context: Context, fullCacheKey: String) {
        if (fullCacheKey.isBlank()) return
        runCatching {
            context.imageLoader.memoryCache?.remove(MemoryCache.Key(fullCacheKey))
        }
    }

    fun evictViewerKeysForBaseKey(
        context: Context,
        baseCacheKey: String,
        targetPx: Int,
        evictThumb: Boolean = false
    ) {
        if (baseCacheKey.isBlank()) return
        val fullKey = buildViewerCacheKey(baseCacheKey, targetPx)
        evictViewerMemoryKey(context, fullKey)
        evictViewerMemoryKey(context, "${fullKey}_sw")
        if (evictThumb) {
            evictViewerMemoryKey(context, "${fullKey}_thumb")
        }
    }

    @OptIn(ExperimentalCoilApi::class)
    fun resolveCachedThumbnailFileForItem(
        context: Context,
        deviceUniqueKey: String?,
        sizeBytes: Long,
        dateTakenMs: Long,
        cloudThumbFile: File?,
        dateModifiedSec: Long = -1L,
        volumeName: String? = null
    ): File? {
        if (cloudThumbFile != null && cloudThumbFile.exists() && cloudThumbFile.length() > 0L) {
            return cloudThumbFile
        }
        val unique = deviceUniqueKey?.takeIf { it.isNotBlank() } ?: return null
        val diskCache = context.imageLoader.diskCache ?: return null
        val effectiveDateSec = if (dateModifiedSec > 0L) {
            dateModifiedSec
        } else if (dateTakenMs > 100_000_000_000L) {
            dateTakenMs / 1000L
        } else {
            dateTakenMs
        }
        return DeviceMediaThumbnailFetcher.resolveCachedThumbnailFile(
            diskCache = diskCache,
            uniqueKey = unique,
            dateModifiedSec = effectiveDateSec,
            sizeBytes = sizeBytes,
            volumeName = volumeName
        )
    }

    private val THUMB_LOOKUP_BUCKETS = listOf(560, 420, 360, 352, 320, 288, 280, 256, 240, 224, 192)

    /**
     * Resolves an already-cached grid thumbnail's Coil memory cache key so full-screen viewers
     * can pass it as `placeholderMemoryCacheKey` for zero-flash, instant transitions.
     */
    fun resolveCachedThumbnailMemoryCacheKeyForItem(
        context: Context,
        deviceUniqueKey: String?,
        sizeBytes: Long,
        dateModifiedSec: Long = -1L,
        volumeName: String? = null,
        additionalKeyCandidates: List<String> = emptyList(),
        contentUriString: String? = null
    ): String? {
        val memCache = context.imageLoader.memoryCache ?: return null
        if (!deviceUniqueKey.isNullOrBlank()) {
            DeviceMediaThumbnailFetcher.getKnownDiskKey(
                uniqueKey = deviceUniqueKey,
                dateModifiedSec = dateModifiedSec,
                sizeBytes = sizeBytes,
                volumeName = volumeName
            )?.let { knownKey ->
                if (memCache[MemoryCache.Key(knownKey)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                    return knownKey
                }
            }
            val normalizedVol = DeviceMediaThumbnailFetcher.normalizeVolume(volumeName)
            for (px in THUMB_LOOKUP_BUCKETS) {
                if (!contentUriString.isNullOrBlank()) {
                    val exactGridKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
                        uniqueKey = deviceUniqueKey,
                        contentUriString = contentUriString,
                        dateModifiedSec = dateModifiedSec,
                        sizeBytes = sizeBytes,
                        volumeName = volumeName,
                        widthPx = px,
                        heightPx = px
                    )
                    if (memCache[MemoryCache.Key(exactGridKey)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                        return exactGridKey
                    }
                }
                val galleryKey = "device_gallery_${deviceUniqueKey}_${normalizedVol}_${dateModifiedSec}_${sizeBytes}_$px"
                if (memCache[MemoryCache.Key(galleryKey)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                    return galleryKey
                }
                val legacyGalleryKey = "device_gallery_${deviceUniqueKey}_${dateModifiedSec}_${sizeBytes}_$px"
                if (memCache[MemoryCache.Key(legacyGalleryKey)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                    return legacyGalleryKey
                }
                val thumbKeyV2 = "mediastore_thumb_v2_${deviceUniqueKey}_${dateModifiedSec}_${sizeBytes}_${px}x${px}"
                if (memCache[MemoryCache.Key(thumbKeyV2)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                    return thumbKeyV2
                }
                val thumbKey = "mediastore_thumb_${deviceUniqueKey}_${dateModifiedSec}_${sizeBytes}_${px}x${px}"
                if (memCache[MemoryCache.Key(thumbKey)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                    return thumbKey
                }
            }
        }
        for (candidate in additionalKeyCandidates) {
            if (candidate.isBlank()) continue
            if (memCache[MemoryCache.Key(candidate)]?.bitmap?.takeIf { !it.isRecycled } != null) {
                return candidate
            }
        }
        return null
    }

    fun resolveCachedThumbnailBitmapForItem(
        context: Context,
        deviceUniqueKey: String?,
        sizeBytes: Long,
        dateModifiedSec: Long = -1L,
        volumeName: String? = null,
        additionalKeyCandidates: List<String> = emptyList()
    ): android.graphics.Bitmap? {
        val memCache = context.imageLoader.memoryCache ?: return null
        val key = resolveCachedThumbnailMemoryCacheKeyForItem(
            context = context,
            deviceUniqueKey = deviceUniqueKey,
            sizeBytes = sizeBytes,
            dateModifiedSec = dateModifiedSec,
            volumeName = volumeName,
            additionalKeyCandidates = additionalKeyCandidates
        ) ?: return null
        return memCache[MemoryCache.Key(key)]?.bitmap?.takeIf { !it.isRecycled }
    }

    /**
     * Warms a cached thumbnail bitmap into Coil's memory cache under `${fullCacheKey}_thumb`
     * so adjacent pages display instantly with zero frame delay on swipe even before the full
     * image decode completes.
     */
    fun preloadThumbForViewer(
        context: Context,
        thumbFile: File?,
        fullCacheKey: String
    ): Disposable? = preloadThumbForViewerWithKey(
        context = context,
        thumbFile = thumbFile,
        thumbCacheKey = "${fullCacheKey}_thumb"
    )

    /**
     * Warms a tiny 384px thumbnail bitmap under an explicit, targetPx-independent memory cache key
     * so rapid swiping renders immediately from RAM even before full-res decoding finishes.
     */
    fun preloadThumbForViewerWithKey(
        context: Context,
        thumbFile: File?,
        thumbCacheKey: String,
        onComplete: (() -> Unit)? = null
    ): Disposable? {
        if (thumbFile == null || thumbCacheKey.isBlank()) return null
        if (hasViewerBitmapInMemory(context, thumbCacheKey)) return null
        if (!inFlightPreloadKeys.add(thumbCacheKey)) return null
        val req = ImageRequest.Builder(context)
            .data(thumbFile)
            .size(384, 384)
            .scale(Scale.FIT)
            .precision(Precision.INEXACT)
            .allowHardware(false)
            .memoryCacheKey(thumbCacheKey)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.DISABLED)
            .crossfade(false)
            .listener(
                onSuccess = { _, _ ->
                    inFlightPreloadKeys.remove(thumbCacheKey)
                    onComplete?.invoke()
                },
                onError = { _, _ -> inFlightPreloadKeys.remove(thumbCacheKey) },
                onCancel = { inFlightPreloadKeys.remove(thumbCacheKey) }
            )
            .build()
        return runCatching { context.imageLoader.enqueue(req) }.getOrElse {
            inFlightPreloadKeys.remove(thumbCacheKey)
            null
        }
    }
}

/**
 * Pure pagination & deduplication helpers for full-screen swipe viewers.
 */
object ViewerPaginationHelper {

    /**
     * Dynamically adjusts preload distance based on runtime available memory and image dimensions
     * to prevent memory pressure or OOM during swiping.
     */
    fun computeAdaptivePreloadRadius(
        context: Context? = null,
        targetPx: Int = 1440
    ): Int {
        if (targetPx >= 2048) return 1
        if (context == null) return 2
        val am = runCatching {
            context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        }.getOrNull()
        if (am?.isLowRamDevice == true) return 1
        val memInfo = ActivityManager.MemoryInfo()
        val hasSysMemInfo = runCatching {
            am?.getMemoryInfo(memInfo)
            memInfo.totalMem > 0L
        }.getOrDefault(false)
        if (hasSysMemInfo && (memInfo.lowMemory || memInfo.availMem < 128L * 1024L * 1024L)) {
            return 1
        }
        val runtime = Runtime.getRuntime()
        val maxMem = runtime.maxMemory()
        val totalMem = runtime.totalMemory()
        val freeMem = runtime.freeMemory()
        val availableMemBytes = maxMem - (totalMem - freeMem)
        return if (availableMemBytes < 64L * 1024L * 1024L) {
            1
        } else {
            2
        }
    }

    fun computePreloadIndices(
        currentPage: Int,
        totalCount: Int,
        radius: Int = 2
    ): List<Int> {
        if (totalCount <= 1 || currentPage !in 0 until totalCount || radius <= 0) return emptyList()
        val ordered = ArrayList<Int>(radius * 2)
        for (offset in 1..radius) {
            val next = currentPage + offset
            if (next in 0 until totalCount) ordered.add(next)
            val prev = currentPage - offset
            if (prev in 0 until totalCount) ordered.add(prev)
        }
        return ordered
    }

    fun computeThumbPreloadIndices(
        currentPage: Int,
        totalCount: Int,
        radius: Int = 3
    ): List<Int> = computePreloadIndices(currentPage, totalCount, radius)

    fun <T> deduplicateById(items: List<T>, idSelector: (T) -> String): List<T> {
        if (items.size <= 1) return items
        val seen = HashSet<String>(items.size)
        var needsCopy = false
        for (item in items) {
            val id = idSelector(item)
            if (id.isBlank() || !seen.add(id)) {
                needsCopy = true
                break
            }
        }
        if (!needsCopy) return items
        seen.clear()
        val out = ArrayList<T>(items.size)
        for (item in items) {
            val id = idSelector(item)
            if (id.isNotBlank() && seen.add(id)) {
                out.add(item)
            }
        }
        return out
    }
}
