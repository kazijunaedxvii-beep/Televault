package com.example.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.provider.MediaStore
import android.util.Size
import coil.ImageLoader
import coil.annotation.ExperimentalCoilApi
import coil.decode.DataSource
import coil.disk.DiskCache
import coil.fetch.DrawableResult
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.key.Keyer
import coil.request.CachePolicy
import coil.request.Options
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Strongly-typed Coil data model representing a MediaStore thumbnail request.
 * Ensures grid thumbnails always use ContentResolver.loadThumbnail (API 29+) or
 * MediaStore.Thumbnails (API 26-28) rather than decoding multi-megapixel originals,
 * and includes file size + modified timestamp so stale thumbnails are never reused.
 */
data class DeviceMediaThumbnailRequest(
    val uniqueKey: String,
    val mediaStoreId: Long,
    val contentUriString: String,
    val isVideo: Boolean,
    val dateModifiedSec: Long,
    val sizeBytes: Long = 0L,
    val volumeName: String? = null,
    val widthPx: Int = 288,
    val heightPx: Int = 288
)

class DeviceMediaThumbnailKeyer : Keyer<DeviceMediaThumbnailRequest> {
    override fun key(data: DeviceMediaThumbnailRequest, options: Options): String {
        return DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = data.uniqueKey,
            contentUriString = data.contentUriString,
            dateModifiedSec = data.dateModifiedSec,
            sizeBytes = data.sizeBytes,
            volumeName = data.volumeName,
            widthPx = data.widthPx,
            heightPx = data.heightPx
        )
    }
}

class DeviceMediaThumbnailFetcher(
    private val context: Context,
    private val data: DeviceMediaThumbnailRequest,
    private val options: Options,
    private val diskCache: DiskCache?
) : Fetcher {

    @OptIn(ExperimentalCoilApi::class)
    override suspend fun fetch(): FetchResult? = withContext(Dispatchers.IO) {
        currentCoroutineContext().ensureActive()
        if (isDeviceKeyDeletedGuard?.invoke(data.uniqueKey) == true) {
            return@withContext null
        }

        val diskKey = options.diskCacheKey
            ?: buildThumbnailCacheKey(
                uniqueKey = data.uniqueKey,
                contentUriString = data.contentUriString,
                dateModifiedSec = data.dateModifiedSec,
                sizeBytes = data.sizeBytes,
                volumeName = data.volumeName,
                widthPx = data.widthPx,
                heightPx = data.heightPx
            )
        recordKnownThumbKey(
            uniqueKey = data.uniqueKey,
            diskKey = diskKey,
            volumeName = data.volumeName,
            dateModifiedSec = data.dateModifiedSec,
            sizeBytes = data.sizeBytes,
            contentUriString = data.contentUriString
        )

        // 1. Check thumbnail disk cache first so fast re-scrolls and returns from full-screen
        // viewer avoid waking MediaMetadataRetriever or Binder thumbnail generation repeatedly.
        if (options.diskCachePolicy.readEnabled && diskCache != null) {
            var isCorruptEntry = false
            val cachedBitmap = runCatching {
                diskCache.openSnapshot(diskKey)?.use { snapshot ->
                    val file = snapshot.data.toFile()
                    if (!file.exists() || file.length() <= 0L) {
                        isCorruptEntry = true
                        return@use null
                    }
                    val targetMax = max(data.widthPx, data.heightPx).coerceIn(160, 420)
                    val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(file.absolutePath, boundsOpts)
                    val sampleSize = computeInSampleSize(boundsOpts.outWidth, boundsOpts.outHeight, targetMax)
                    val decodeOpts = BitmapFactory.Options().apply {
                        inPreferredConfig = Bitmap.Config.RGB_565
                        inSampleSize = sampleSize
                    }
                    val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
                    if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
                        isCorruptEntry = true
                        null
                    } else {
                        bmp
                    }
                }
            }.getOrNull()
            if (isCorruptEntry) {
                runCatching { diskCache.remove(diskKey) }
            }
            if (cachedBitmap != null) {
                if (isDeviceKeyDeletedGuard?.invoke(data.uniqueKey) == true) {
                    if (!cachedBitmap.isRecycled) cachedBitmap.recycle()
                    runCatching { diskCache.remove(diskKey) }
                    return@withContext null
                }
                return@withContext DrawableResult(
                    drawable = BitmapDrawable(context.resources, cachedBitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }

        currentCoroutineContext().ensureActive()

        val uri = runCatching { Uri.parse(data.contentUriString) }.getOrNull() ?: return@withContext null
        val cancellationSignal = CancellationSignal()
        registerActiveSignal(data.uniqueKey, cancellationSignal)
        val job = currentCoroutineContext().job
        val completionHandle = job.invokeOnCompletion { cause ->
            if (cause != null) {
                cancellationSignal.cancel()
            }
        }
        try {
            val rawBitmap = loadThumbnailBitmap(uri, cancellationSignal) ?: return@withContext null
            if (rawBitmap.isRecycled || cancellationSignal.isCanceled || isDeviceKeyDeletedGuard?.invoke(data.uniqueKey) == true) {
                if (!rawBitmap.isRecycled) rawBitmap.recycle()
                return@withContext null
            }

            val targetMaxPx = max(data.widthPx, data.heightPx).coerceIn(160, 420)
            val sizedBitmap = downscaleIfOversized(rawBitmap, targetMaxPx)
            if (sizedBitmap.isRecycled) return@withContext null

            // 2. Persist compact thumbnail in Coil's bounded disk cache asynchronously
            // so the visible tile renders immediately without waiting for JPEG compression + commit.
            if (options.diskCachePolicy.writeEnabled && diskCache != null && !sizedBitmap.isRecycled) {
                enqueueBackgroundDiskWrite(diskCache, diskKey, data.uniqueKey, sizedBitmap)
            }

            DrawableResult(
                drawable = BitmapDrawable(context.resources, sizedBitmap),
                isSampled = true,
                dataSource = DataSource.DISK
            )
        } finally {
            unregisterActiveSignal(data.uniqueKey, cancellationSignal)
            completionHandle.dispose()
        }
    }

    companion object {
        private data class KnownThumbEntry(
            val diskKey: String,
            val volumeName: String,
            val dateModifiedSec: Long,
            val sizeBytes: Long,
            val contentUriHash: String
        )

        private const val MAX_KNOWN_THUMB_KEYS = 32_768
        private const val MAX_URI_HASH_CACHE = 65_536

        private val knownDiskKeysByUniqueKey = BoundedLruCache<String, KnownThumbEntry>(MAX_KNOWN_THUMB_KEYS)
        private val allKnownDiskKeysByUniqueKey = ConcurrentHashMap<String, MutableSet<String>>()
        private val activeSignalsByUniqueKey = ConcurrentHashMap<String, MutableSet<CancellationSignal>>()
        private val uriHashCache = BoundedLruCache<String, String>(MAX_URI_HASH_CACHE)

        @Volatile
        var isDeviceKeyDeletedGuard: ((String) -> Boolean)? = null

        private fun registerActiveSignal(uniqueKey: String, signal: CancellationSignal) {
            if (uniqueKey.isBlank()) return
            activeSignalsByUniqueKey.getOrPut(uniqueKey) { ConcurrentHashMap.newKeySet() }.add(signal)
        }

        internal fun registerActiveSignalForTest(uniqueKey: String, signal: CancellationSignal) {
            registerActiveSignal(uniqueKey, signal)
        }

        private fun unregisterActiveSignal(uniqueKey: String, signal: CancellationSignal) {
            val set = activeSignalsByUniqueKey[uniqueKey] ?: return
            set.remove(signal)
            if (set.isEmpty()) {
                activeSignalsByUniqueKey.remove(uniqueKey, set)
            }
        }

        fun cancelActiveRequestsFor(uniqueKey: String) {
            if (uniqueKey.isBlank()) return
            val set = activeSignalsByUniqueKey.remove(uniqueKey) ?: return
            for (signal in set) {
                runCatching { signal.cancel() }
            }
        }

        internal fun normalizeVolume(volumeName: String?): String =
            volumeName?.takeIf { it.isNotBlank() }?.lowercase() ?: "ext"

        internal fun computeInSampleSize(outWidth: Int, outHeight: Int, targetMaxPx: Int): Int {
            if (outWidth <= 0 || outHeight <= 0 || targetMaxPx <= 0) return 1
            var sample = 1
            val maxDim = max(outWidth, outHeight)
            while ((maxDim / (sample * 2)) >= targetMaxPx) {
                sample *= 2
            }
            return sample.coerceAtLeast(1)
        }

        private fun stableUriHash(uriString: String): String {
            uriHashCache[uriString]?.let { return it }
            val computed = runCatching {
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(uriString.toByteArray(Charsets.UTF_8))
                buildString(16) {
                    for (i in 0 until 8) {
                        val v = digest[i].toInt() and 0xFF
                        append("0123456789abcdef"[v ushr 4])
                        append("0123456789abcdef"[v and 0x0F])
                    }
                }
            }.getOrElse { Integer.toHexString(uriString.hashCode()) }
            uriHashCache.putIfAbsent(uriString, computed)
            return computed
        }

        private fun recordKnownThumbKey(
            uniqueKey: String,
            diskKey: String,
            volumeName: String?,
            dateModifiedSec: Long,
            sizeBytes: Long,
            contentUriString: String
        ) {
            knownDiskKeysByUniqueKey.put(
                uniqueKey,
                KnownThumbEntry(
                    diskKey = diskKey,
                    volumeName = normalizeVolume(volumeName),
                    dateModifiedSec = dateModifiedSec,
                    sizeBytes = sizeBytes,
                    contentUriHash = stableUriHash(contentUriString)
                )
            )
            if (allKnownDiskKeysByUniqueKey.size > MAX_KNOWN_THUMB_KEYS) {
                allKnownDiskKeysByUniqueKey.clear()
            }
            allKnownDiskKeysByUniqueKey.getOrPut(uniqueKey) { ConcurrentHashMap.newKeySet() }.add(diskKey)
        }

        /**
         * Pure, read-only cache key computation suitable for Compose composition
         * without mutating the known-disk-key registry on the UI thread.
         */
        fun computeThumbnailCacheKeyPure(
            uniqueKey: String,
            contentUriString: String,
            dateModifiedSec: Long,
            sizeBytes: Long,
            volumeName: String? = null,
            widthPx: Int,
            heightPx: Int,
            isVideo: Boolean = false
        ): String {
            val uriHash = stableUriHash(contentUriString)
            val vol = normalizeVolume(volumeName)
            val mediaType = if (isVideo || contentUriString.contains("/video/", ignoreCase = true)) "VIDEO" else "PHOTO"
            return "media_thumb_v2_${mediaType}_LOCAL_${uniqueKey}_${vol}_${uriHash}_${dateModifiedSec}_${sizeBytes}_${widthPx}x${heightPx}"
        }

        fun buildThumbnailCacheKey(
            uniqueKey: String,
            contentUriString: String,
            dateModifiedSec: Long,
            sizeBytes: Long,
            volumeName: String? = null,
            widthPx: Int,
            heightPx: Int
        ): String {
            val key = computeThumbnailCacheKeyPure(
                uniqueKey = uniqueKey,
                contentUriString = contentUriString,
                dateModifiedSec = dateModifiedSec,
                sizeBytes = sizeBytes,
                volumeName = volumeName,
                widthPx = widthPx,
                heightPx = heightPx
            )
            recordKnownThumbKey(
                uniqueKey = uniqueKey,
                diskKey = key,
                volumeName = volumeName,
                dateModifiedSec = dateModifiedSec,
                sizeBytes = sizeBytes,
                contentUriString = contentUriString
            )
            return key
        }

        fun getKnownDiskKey(
            uniqueKey: String,
            dateModifiedSec: Long = -1L,
            sizeBytes: Long = -1L,
            volumeName: String? = null
        ): String? {
            val entry = knownDiskKeysByUniqueKey[uniqueKey] ?: return null
            if (dateModifiedSec > 0L && entry.dateModifiedSec > 0L && entry.dateModifiedSec != dateModifiedSec) {
                return null
            }
            if (sizeBytes > 0L && entry.sizeBytes > 0L && entry.sizeBytes != sizeBytes) {
                return null
            }
            if (!volumeName.isNullOrBlank() && entry.volumeName != normalizeVolume(volumeName)) {
                return null
            }
            return entry.diskKey
        }

        fun knownThumbCacheSize(): Int = knownDiskKeysByUniqueKey.size()
        fun uriHashCacheSize(): Int = uriHashCache.size()

        fun trimMemory(aggressive: Boolean) {
            if (aggressive) {
                knownDiskKeysByUniqueKey.clear()
                allKnownDiskKeysByUniqueKey.clear()
                uriHashCache.clear()
            } else {
                knownDiskKeysByUniqueKey.trimToSize(MAX_KNOWN_THUMB_KEYS / 2)
                uriHashCache.trimToSize(MAX_URI_HASH_CACHE / 2)
            }
        }

        fun clearInMemoryCaches() {
            knownDiskKeysByUniqueKey.clear()
            allKnownDiskKeysByUniqueKey.clear()
            uriHashCache.clear()
        }

        @OptIn(ExperimentalCoilApi::class)
        fun invalidateThumbnailsFor(
            context: Context,
            uniqueKey: String,
            oldUriString: String? = null
        ) {
            if (uniqueKey.isBlank()) return
            // Immediately cancel any active thumbnail decode for the deleted/changed item.
            cancelActiveRequestsFor(uniqueKey)
            val imageLoader = coil.Coil.imageLoader(context)
            val memCache = imageLoader.memoryCache
            val diskCache = imageLoader.diskCache
            val keysToEvict = LinkedHashSet<String>()
            knownDiskKeysByUniqueKey.remove(uniqueKey)?.let { keysToEvict.add(it.diskKey) }
            allKnownDiskKeysByUniqueKey.remove(uniqueKey)?.let { keysToEvict.addAll(it) }
            if (memCache != null) {
                val prefixes = listOf(
                    "media_thumb_v2_PHOTO_LOCAL_${uniqueKey}_",
                    "media_thumb_v2_VIDEO_LOCAL_${uniqueKey}_",
                    "mediastore_thumb_v2_${uniqueKey}_",
                    "mediastore_thumb_${uniqueKey}_",
                    "device_gallery_${uniqueKey}_",
                    "dev_photo_${uniqueKey}_"
                )
                val oldHashToken = oldUriString?.takeIf { it.isNotBlank() }?.let(::stableUriHash)
                for (key in memCache.keys.toList()) {
                    val raw = key.key
                    if (prefixes.any { raw.startsWith(it) } && (oldHashToken == null || raw.contains(oldHashToken) || !raw.startsWith("dev_photo_"))) {
                        keysToEvict.add(raw)
                        runCatching { memCache.remove(key) }
                    }
                }
            }
            for (diskKey in keysToEvict) {
                runCatching { diskCache?.remove(diskKey) }
                runCatching { memCache?.remove(coil.memory.MemoryCache.Key(diskKey)) }
            }
        }

        @OptIn(ExperimentalCoilApi::class)
        fun invalidateCloudThumbnailsFor(
            context: Context,
            internalId: String,
            candidatePaths: Collection<String?> = emptyList()
        ) {
            candidatePaths.forEach { com.example.core.util.VerifiedMediaPathCache.invalidate(it) }
            if (internalId.isBlank()) return
            val imageLoader = runCatching { coil.Coil.imageLoader(context) }.getOrNull() ?: return
            val memCache = imageLoader.memoryCache
            val diskCache = imageLoader.diskCache
            val pathTokens = candidatePaths.filterNotNull().filter(String::isNotBlank)
            val matchedKeys = LinkedHashSet<String>()
            if (memCache != null) {
                for (key in memCache.keys.toList()) {
                    val raw = key.key
                    val matchesId = raw.contains(internalId)
                    val matchesPath = pathTokens.any { raw.contains(it) }
                    if (matchesId || matchesPath) {
                        matchedKeys.add(raw)
                        runCatching { memCache.remove(key) }
                    }
                }
            }
            for (k in matchedKeys) {
                runCatching { diskCache?.remove(k) }
            }
        }

        internal fun downscaleIfOversized(raw: Bitmap, targetMaxPx: Int): Bitmap {
            if (raw.isRecycled) return raw
            val maxDim = max(raw.width, raw.height)
            if (maxDim <= (targetMaxPx * 1.35f).toInt() || raw.width <= 0 || raw.height <= 0) {
                return raw
            }
            val scale = targetMaxPx.toFloat() / maxDim.toFloat()
            val dstW = (raw.width * scale).roundToInt().coerceAtLeast(1)
            val dstH = (raw.height * scale).roundToInt().coerceAtLeast(1)
            return runCatching {
                val config = if (raw.hasAlpha()) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
                val scaled = Bitmap.createBitmap(dstW, dstH, config)
                val canvas = android.graphics.Canvas(scaled)
                val srcRect = android.graphics.Rect(0, 0, raw.width, raw.height)
                val dstRect = android.graphics.Rect(0, 0, dstW, dstH)
                val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(raw, srcRect, dstRect, paint)
                if (scaled !== raw && !raw.isRecycled) {
                    raw.recycle()
                }
                scaled
            }.getOrDefault(raw)
        }

        /**
         * Resolves an already-cached thumbnail file from Coil's disk cache for [uniqueKey]
         * strictly matching modification state and size so stale thumbnails from replaced
         * or edited files are never shown.
         */
        @OptIn(ExperimentalCoilApi::class)
        fun resolveCachedThumbnailFile(
            diskCache: DiskCache?,
            uniqueKey: String,
            dateModifiedSec: Long,
            sizeBytes: Long,
            volumeName: String? = null
        ): java.io.File? {
            if (diskCache == null || uniqueKey.isBlank()) return null
            val entry = knownDiskKeysByUniqueKey[uniqueKey]
            if (entry != null) {
                val volMatches = volumeName.isNullOrBlank() || entry.volumeName == normalizeVolume(volumeName)
                val modMatches = dateModifiedSec <= 0L || entry.dateModifiedSec == dateModifiedSec
                val sizeMatches = sizeBytes <= 0L || entry.sizeBytes == sizeBytes
                if (volMatches && modMatches && sizeMatches) {
                    val file = runCatching {
                        diskCache.openSnapshot(entry.diskKey)?.use { snap ->
                            snap.data.toFile().takeIf { it.exists() && it.length() > 0L }
                        }
                    }.getOrNull()
                    if (file != null) return file
                }
            }
            if (dateModifiedSec <= 0L && sizeBytes <= 0L) return null
            val candidateSizes = intArrayOf(288, 256, 320, 224, 352, 192, 384, 420)
            for (px in candidateSizes) {
                val legacyKeys = listOf(
                    "mediastore_thumb_v2_${uniqueKey}_${dateModifiedSec}_${sizeBytes}_${px}x${px}",
                    "device_gallery_${uniqueKey}_${dateModifiedSec}_${sizeBytes}_$px",
                    "mediastore_thumb_${uniqueKey}_${dateModifiedSec}_${sizeBytes}_${px}x${px}"
                )
                for (k in legacyKeys) {
                    val file = runCatching {
                        diskCache.openSnapshot(k)?.use { snap ->
                            snap.data.toFile().takeIf { it.exists() && it.length() > 0L }
                        }
                    }.getOrNull()
                    if (file != null) return file
                }
            }
            return null
        }

        @OptIn(ExperimentalCoroutinesApi::class)
        private val diskWriteScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(2))
        private val pendingDiskWrites = ConcurrentHashMap.newKeySet<String>()

        @OptIn(ExperimentalCoilApi::class)
        private fun enqueueBackgroundDiskWrite(
            diskCache: DiskCache,
            diskKey: String,
            uniqueKey: String,
            bitmap: Bitmap
        ) {
            if (bitmap.isRecycled || isDeviceKeyDeletedGuard?.invoke(uniqueKey) == true || pendingDiskWrites.size > 256 || !pendingDiskWrites.add(diskKey)) return
            val snapshotCopy = runCatching {
                val cfg = if (bitmap.hasAlpha()) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
                bitmap.copy(cfg, false)
            }.getOrNull()
            if (snapshotCopy == null) {
                pendingDiskWrites.remove(diskKey)
                return
            }
            diskWriteScope.launch {
                try {
                    if (snapshotCopy.isRecycled || isDeviceKeyDeletedGuard?.invoke(uniqueKey) == true) return@launch
                    val editor = runCatching { diskCache.openEditor(diskKey) }.getOrNull() ?: return@launch
                    var committed = false
                    try {
                        val format = if (snapshotCopy.hasAlpha()) {
                            Bitmap.CompressFormat.PNG
                        } else {
                            Bitmap.CompressFormat.JPEG
                        }
                        val outFile = editor.data.toFile()
                        var compressOk = false
                        FileOutputStream(outFile).use { out ->
                            compressOk = runCatching { snapshotCopy.compress(format, 82, out) }.getOrDefault(false)
                            out.flush()
                        }
                        if (compressOk && outFile.exists() && outFile.length() > 0L && isDeviceKeyDeletedGuard?.invoke(uniqueKey) != true) {
                            editor.commit()
                            committed = true
                        }
                    } catch (_: Throwable) {
                        // Ignore disk write failure; bitmap itself is already displayed cleanly.
                    } finally {
                        if (!committed) {
                            runCatching { editor.abort() }
                        }
                    }
                } finally {
                    if (!snapshotCopy.isRecycled) {
                        runCatching { snapshotCopy.recycle() }
                    }
                    pendingDiskWrites.remove(diskKey)
                }
            }
        }
    }

    private fun rotateBitmap(bmp: Bitmap, degrees: Float): Bitmap {
        if (bmp.isRecycled || degrees % 360f == 0f) return bmp
        val matrix = Matrix().apply { postRotate(degrees) }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        if (rotated !== bmp && !bmp.isRecycled) bmp.recycle()
        return rotated
    }

    private fun extractVideoRotation(context: Context, uri: Uri): Int {
        return runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            } finally {
                retriever.release()
            }
        }.getOrDefault(0)
    }

    @Suppress("DEPRECATION")
    private fun loadThumbnailBitmap(
        uri: Uri,
        cancellationSignal: CancellationSignal
    ): Bitmap? {
        val targetW = data.widthPx.coerceIn(144, 420)
        val targetH = data.heightPx.coerceIn(144, 420)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val thumb = context.contentResolver.loadThumbnail(
                    uri,
                    Size(targetW, targetH),
                    cancellationSignal
                )
                if (thumb != null) {
                    if (data.isVideo) {
                        val rot = extractVideoRotation(context, uri)
                        if ((rot == 90 || rot == 270) && thumb.width > thumb.height) {
                            return rotateBitmap(thumb, rot.toFloat())
                        } else if (rot == 180) {
                            return rotateBitmap(thumb, 180f)
                        }
                    }
                    return thumb
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: OutOfMemoryError) {
                return null
            } catch (_: Throwable) {
                if (cancellationSignal.isCanceled) return null
            }
        }

        // Legacy fallback for API 26-28 or OEMs that throw on loadThumbnail for specific codecs
        val legacyThumb = runCatching {
            if (data.isVideo) {
                MediaStore.Video.Thumbnails.getThumbnail(
                    context.contentResolver,
                    data.mediaStoreId,
                    MediaStore.Video.Thumbnails.MINI_KIND,
                    null
                )
            } else {
                MediaStore.Images.Thumbnails.getThumbnail(
                    context.contentResolver,
                    data.mediaStoreId,
                    MediaStore.Images.Thumbnails.MINI_KIND,
                    null
                )
            }
        }.getOrNull()
        if (legacyThumb != null) {
            if (data.isVideo) {
                val rot = extractVideoRotation(context, uri)
                if (rot != 0) {
                    return rotateBitmap(legacyThumb, rot.toFloat())
                }
            }
            return legacyThumb
        }

        if (data.isVideo && !cancellationSignal.isCanceled) {
            return runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    val rawBmp = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            -1L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            targetW,
                            targetH
                        )
                    } else {
                        retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    }
                    val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rawBmp != null && rot != 0) {
                        rotateBitmap(rawBmp, rot.toFloat())
                    } else {
                        rawBmp
                    }
                } finally {
                    retriever.release()
                }
            }.getOrNull()
        }

        return null
    }

    class Factory(private val context: Context) : Fetcher.Factory<DeviceMediaThumbnailRequest> {
        override fun create(
            data: DeviceMediaThumbnailRequest,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = DeviceMediaThumbnailFetcher(
            context = context.applicationContext,
            data = data,
            options = options,
            diskCache = imageLoader.diskCache
        )
    }
}
