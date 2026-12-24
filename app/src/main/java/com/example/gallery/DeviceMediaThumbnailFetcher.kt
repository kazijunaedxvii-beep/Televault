package com.example.gallery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
                return@withContext DrawableResult(
                    drawable = BitmapDrawable(context.resources, cachedBitmap),
                    isSampled = true,
                    dataSource = DataSource.DISK
                )
            }
        }

        currentCoroutineContext().ensureActive()

        val uri = Uri.parse(data.contentUriString)
        val cancellationSignal = CancellationSignal()
        val job = currentCoroutineContext().job
        val completionHandle = job.invokeOnCompletion { cause ->
            if (cause != null) {
                cancellationSignal.cancel()
            }
        }
        try {
            val rawBitmap = loadThumbnailBitmap(uri, cancellationSignal) ?: return@withContext null
            if (cancellationSignal.isCanceled) {
                if (!rawBitmap.isRecycled) rawBitmap.recycle()
                return@withContext null
            }

            val targetMaxPx = max(data.widthPx, data.heightPx).coerceIn(160, 420)
            val sizedBitmap = downscaleIfOversized(rawBitmap, targetMaxPx)

            // 2. Persist compact thumbnail in Coil's bounded disk cache asynchronously
            // so the visible tile renders immediately without waiting for JPEG compression + commit.
            if (options.diskCachePolicy.writeEnabled && diskCache != null && !sizedBitmap.isRecycled) {
                enqueueBackgroundDiskWrite(diskCache, diskKey, sizedBitmap)
            }

            DrawableResult(
                drawable = BitmapDrawable(context.resources, sizedBitmap),
                isSampled = true,
                dataSource = DataSource.DISK
            )
        } finally {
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
        private val uriHashCache = BoundedLruCache<String, String>(MAX_URI_HASH_CACHE)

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
            heightPx: Int
        ): String {
            val uriHash = stableUriHash(contentUriString)
            val vol = normalizeVolume(volumeName)
            return "mediastore_thumb_${uniqueKey}_${vol}_${uriHash}_${dateModifiedSec}_${sizeBytes}_${widthPx}x${heightPx}"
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
                uriHashCache.clear()
            } else {
                knownDiskKeysByUniqueKey.trimToSize(MAX_KNOWN_THUMB_KEYS / 2)
                uriHashCache.trimToSize(MAX_URI_HASH_CACHE / 2)
            }
        }

        fun clearInMemoryCaches() {
            knownDiskKeysByUniqueKey.clear()
            uriHashCache.clear()
        }

        @OptIn(ExperimentalCoilApi::class)
        fun invalidateThumbnailsFor(
            context: Context,
            uniqueKey: String,
            oldUriString: String? = null
        ) {
            if (uniqueKey.isBlank()) return
            val imageLoader = coil.Coil.imageLoader(context)
            val memCache = imageLoader.memoryCache
            val diskCache = imageLoader.diskCache
            val previousEntry = knownDiskKeysByUniqueKey.remove(uniqueKey)
            if (previousEntry != null) {
                runCatching { diskCache?.remove(previousEntry.diskKey) }
                runCatching { memCache?.remove(coil.memory.MemoryCache.Key(previousEntry.diskKey)) }
            }
            if (memCache != null) {
                val prefixes = listOf("mediastore_thumb_${uniqueKey}_", "device_gallery_${uniqueKey}_", "dev_photo_${uniqueKey}_")
                val oldHashToken = oldUriString?.takeIf { it.isNotBlank() }?.let(::stableUriHash)
                for (key in memCache.keys.toList()) {
                    val raw = key.key
                    if (prefixes.any { raw.startsWith(it) } && (oldHashToken == null || raw.contains(oldHashToken) || !raw.startsWith("dev_photo_"))) {
                        memCache.remove(key)
                    }
                }
            }
        }

        internal fun downscaleIfOversized(raw: Bitmap, targetMaxPx: Int): Bitmap {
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
                if (!raw.isRecycled) {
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
        private fun enqueueBackgroundDiskWrite(diskCache: DiskCache, diskKey: String, bitmap: Bitmap) {
            if (bitmap.isRecycled || pendingDiskWrites.size > 256 || !pendingDiskWrites.add(diskKey)) return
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
                    if (snapshotCopy.isRecycled) return@launch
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
                        if (compressOk && outFile.exists() && outFile.length() > 0L) {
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

    @Suppress("DEPRECATION")
    private fun loadThumbnailBitmap(
        uri: Uri,
        cancellationSignal: CancellationSignal
    ): Bitmap? {
        val targetW = data.widthPx.coerceIn(144, 420)
        val targetH = data.heightPx.coerceIn(144, 420)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                return context.contentResolver.loadThumbnail(
                    uri,
                    Size(targetW, targetH),
                    cancellationSignal
                )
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
        if (legacyThumb != null) return legacyThumb

        if (data.isVideo && !cancellationSignal.isCanceled) {
            return runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, uri)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        retriever.getScaledFrameAtTime(
                            -1L,
                            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                            targetW,
                            targetH
                        )
                    } else {
                        retriever.getFrameAtTime(-1L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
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
