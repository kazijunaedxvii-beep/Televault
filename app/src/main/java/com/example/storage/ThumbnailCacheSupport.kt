package com.example.storage

import com.example.gallery.BoundedLruCache
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.LinkedHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Builds stable thumbnail and audio-artwork cache keys anchored on persistent unique IDs
 * (`file_unique_id` / `thumbnailRemoteFileId` / `telegramRemoteFileId` / MediaStore ID)
 * and namespaced strictly by media type and source type so thumbnails NEVER collide across
 * photos, videos, audio tracks, local items, cloud items, or takeout imports.
 */
object ThumbnailCacheKeyBuilder {

    const val THUMB_CACHE_VERSION = 2
    const val AUDIO_ART_CACHE_VERSION = 2
    const val AUDIO_THUMBS_DIR_NAME = "audio_thumbs"
    private const val PREFS_NAME = "televault_thumb_cache_migrations"
    private const val KEY_PURGED_AUDIO_ART_V2 = "purged_audio_art_v2"
    private const val KEY_PURGED_MEDIA_THUMB_V2 = "purged_media_thumb_v2"

    private val UNSAFE_TOKEN_CHARS = Regex("[^A-Za-z0-9._-]")

    private fun sanitize(raw: String, maxLen: Int = 64): String {
        val cleaned = raw.replace(UNSAFE_TOKEN_CHARS, "_").trim('_')
        return cleaned.ifBlank { "id" }.take(maxLen)
    }

    /**
     * Rounds arbitrary pixel sizes up into stable cache buckets (e.g., 160, 240, 320, 480)
     * so pinch-to-zoom or minor layout differences share the exact same cached thumbnail.
     */
    fun normalizeSizeBucket(rawPx: Int): Int {
        return when {
            rawPx <= 160 -> 160
            rawPx <= 240 -> 240
            rawPx <= 320 -> 320
            rawPx <= 480 -> 480
            else -> 640
        }
    }

    /**
     * Globally unique photo/video thumbnail cache key:
     * `media_thumb_v2_${mediaType}_${sourceType}_${stableUniqueId}_${versionOrChecksum}`
     */
    fun buildMediaThumbKeyV2(
        mediaType: String,
        sourceType: String,
        stableUniqueId: String,
        versionOrChecksum: String,
        sizeBucketPx: Int = 0
    ): String {
        val cleanMedia = sanitize(mediaType.uppercase(java.util.Locale.US), 16)
        val cleanSource = sanitize(sourceType.uppercase(java.util.Locale.US), 16)
        val cleanId = sanitize(stableUniqueId, 96)
        val cleanVer = sanitize(versionOrChecksum, 96)
        val base = "media_thumb_v${THUMB_CACHE_VERSION}_${cleanMedia}_${cleanSource}_${cleanId}_${cleanVer}"
        return if (sizeBucketPx > 0) "${base}_s${normalizeSizeBucket(sizeBucketPx)}" else base
    }

    /**
     * Isolated audio artwork cache key:
     * `audio_art_v2_${storageSource}_${stableUniqueIdOrHash}`
     */
    fun buildAudioArtKeyV2(
        storageSource: String,
        stableUniqueIdOrHash: String,
        sizeBucketPx: Int = 0
    ): String {
        val cleanSource = sanitize(storageSource.uppercase(java.util.Locale.US), 20)
        val cleanId = sanitize(stableUniqueIdOrHash, 96)
        val base = "audio_art_v${AUDIO_ART_CACHE_VERSION}_${cleanSource}_${cleanId}"
        return if (sizeBucketPx > 0) "${base}_s${normalizeSizeBucket(sizeBucketPx)}" else base
    }

    /**
     * Blocks any photo/gallery/vault thumbnail directory from bleeding into music UI.
     * When [requireAudioThumbsDir] is true (used for raw `CloudFileEntity.thumbnailLocalPath`
     * fallbacks), the path must also reside strictly inside `audio_thumbs/`.
     */
    fun isIsolatedAudioArtworkPath(
        path: String?,
        requireAudioThumbsDir: Boolean = false
    ): Boolean {
        if (path.isNullOrBlank()) return false
        val normalized = path.replace('\\', '/').lowercase(java.util.Locale.US)
        val inBlockedMediaDir = normalized.contains("/vault_thumbs/") ||
            normalized.contains("/vault_minithumbs/") ||
            normalized.contains("/vault_decrypted/") ||
            normalized.contains("/vault_cache/") ||
            normalized.contains("/dcim/") ||
            normalized.contains("/pictures/") ||
            normalized.contains("/movies/") ||
            normalized.contains("/screenshots/")
        if (inBlockedMediaDir) return false
        return if (requireAudioThumbsDir) {
            normalized.contains("/$AUDIO_THUMBS_DIR_NAME/")
        } else {
            true
        }
    }

    fun buildStableThumbnailKey(
        thumbnailRemoteFileId: String?,
        telegramRemoteFileId: String?,
        channelId: Long,
        messageId: Long,
        versionNumber: Int,
        sizeBucketPx: Int,
        mediaType: String = "MEDIA",
        sourceType: String = "CLOUD",
        checksumPrefix: String = "nosha"
    ): String {
        val normalizedBucket = normalizeSizeBucket(sizeBucketPx)
        val stableId = when {
            !thumbnailRemoteFileId.isNullOrBlank() -> "tgr_${sanitize(thumbnailRemoteFileId, 64)}"
            !telegramRemoteFileId.isNullOrBlank() -> "tgm_${sanitize(telegramRemoteFileId, 64)}"
            channelId != 0L || messageId > 0L -> "msg_${channelId}_${messageId}"
            else -> "unknown"
        }
        return buildMediaThumbKeyV2(
            mediaType = mediaType,
            sourceType = sourceType,
            stableUniqueId = stableId,
            versionOrChecksum = "v${versionNumber}_${sanitize(checksumPrefix, 12)}",
            sizeBucketPx = normalizedBucket
        )
    }

    fun buildMicroThumbKey(
        channelId: Long,
        messageId: Long,
        thumbnailRemoteFileId: String? = null,
        telegramRemoteFileId: String? = null
    ): String {
        return when {
            channelId != 0L && messageId > 0L -> "mini_${channelId}_${messageId}"
            !thumbnailRemoteFileId.isNullOrBlank() -> "mini_t_${sanitize(thumbnailRemoteFileId, 64)}"
            !telegramRemoteFileId.isNullOrBlank() -> "mini_m_${sanitize(telegramRemoteFileId, 64)}"
            else -> ""
        }
    }

    /**
     * One-time safe purge of generated audio artwork cache files ONLY (never touches user media,
     * cloud records, or Room tables).
     */
    fun purgeLegacyAudioArtworkCacheOnce(context: android.content.Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PURGED_AUDIO_ART_V2, false)) return
        runCatching {
            val legacyMetaDir = File(context.cacheDir, "audio_meta")
            if (legacyMetaDir.exists() && legacyMetaDir.isDirectory) {
                legacyMetaDir.listFiles()?.forEach { file ->
                    if (file.isFile && (file.name.contains("_art.") || file.name.endsWith(".jpg") || file.name.endsWith(".png") || file.name.endsWith(".webp"))) {
                        file.delete()
                    }
                }
            }
            val isolatedDir = File(context.filesDir, AUDIO_THUMBS_DIR_NAME)
            if (isolatedDir.exists() && isolatedDir.isDirectory) {
                isolatedDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name != ".nomedia") {
                        file.delete()
                    }
                }
            }
            prefs.edit().putBoolean(KEY_PURGED_AUDIO_ART_V2, true).apply()
        }
    }

    /**
     * One-time bump helper discarding only stale generated thumbnail disk cache files on upgrade
     * to v2 namespaced keys (never touches user files or Room records).
     */
    fun purgeLegacyPhotoThumbCacheOnce(context: android.content.Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PURGED_MEDIA_THUMB_V2, false)) return
        runCatching {
            val miniDir = File(context.filesDir, "vault_minithumbs")
            if (miniDir.exists() && miniDir.isDirectory) {
                miniDir.listFiles()?.forEach { file ->
                    if (file.isFile && file.name.endsWith(".mini")) file.delete()
                }
            }
            prefs.edit().putBoolean(KEY_PURGED_MEDIA_THUMB_V2, true).apply()
        }
    }
}

/**
 * Thread-safe bounded priority + LIFO queue for thumbnail fetches.
 * Higher priority always wins; within the same priority, the MOST RECENTLY enqueued (largest
 * sequence number) visible item is dispatched first so scrolled-past tiles never starve new rows.
 */
class LifoThumbnailRequestQueue<T>(
    private val maxPending: Int = 128
) {
    data class Entry<T>(
        val key: String,
        val payload: T,
        val priority: Int,
        val sequence: Long
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry<T>>()
    private val sequenceCounter = AtomicLong(0L)

    fun enqueue(key: String, payload: T, priority: Int): Boolean {
        synchronized(lock) {
            val seq = sequenceCounter.incrementAndGet()
            val existing = entries[key]
            if (existing != null) {
                entries[key] = existing.copy(
                    payload = payload,
                    priority = maxOf(existing.priority, priority),
                    sequence = seq
                )
                return true
            }
            if (entries.size >= maxPending) {
                var worst: Entry<T>? = null
                for (entry in entries.values) {
                    if (worst == null ||
                        entry.priority < worst.priority ||
                        (entry.priority == worst.priority && entry.sequence < worst.sequence)
                    ) {
                        worst = entry
                    }
                }
                if (worst != null) {
                    if (worst.priority > priority) return false
                    entries.remove(worst.key)
                }
            }
            entries[key] = Entry(
                key = key,
                payload = payload,
                priority = priority,
                sequence = seq
            )
            return true
        }
    }

    fun pollNext(): Entry<T>? {
        synchronized(lock) {
            if (entries.isEmpty()) return null
            var best: Entry<T>? = null
            for (entry in entries.values) {
                if (best == null ||
                    entry.priority > best.priority ||
                    (entry.priority == best.priority && entry.sequence > best.sequence)
                ) {
                    best = entry
                }
            }
            if (best != null) {
                entries.remove(best.key)
            }
            return best
        }
    }

    fun remove(key: String): Entry<T>? {
        synchronized(lock) {
            return entries.remove(key)
        }
    }

    fun retainOnlyKeys(activeKeys: Set<String>): List<String> {
        synchronized(lock) {
            if (entries.isEmpty()) return emptyList()
            val removed = mutableListOf<String>()
            val iter = entries.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.key !in activeKeys) {
                    removed.add(entry.key)
                    iter.remove()
                }
            }
            return removed
        }
    }

    fun removeBelowPriority(minPriority: Int): List<String> {
        synchronized(lock) {
            if (entries.isEmpty()) return emptyList()
            val removed = mutableListOf<String>()
            val iter = entries.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (entry.value.priority < minPriority) {
                    removed.add(entry.key)
                    iter.remove()
                }
            }
            return removed
        }
    }

    fun clear() {
        synchronized(lock) {
            entries.clear()
        }
    }

    fun size(): Int {
        synchronized(lock) {
            return entries.size
        }
    }
}

/**
 * Persistent negative cache for cloud media whose Telegram thumbnail is confirmed missing
 * (e.g., legacy videos uploaded without a thumbnail `file_id`).
 *
 * Permanent misses survive memory pressure (`trimMemory`) and app restarts so scrolling never
 * re-triggers `getMessage` storms against Telegram. Transient failures expire after a short TTL.
 */
class PersistentNegativeThumbnailStore(
    private val backingFile: File?,
    private val maxEntries: Int = 8_192,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    data class MissRecord(
        val reason: String,
        val expiresAtMs: Long,
        val permanent: Boolean
    )

    private val lock = Any()
    private val entries = LinkedHashMap<String, MissRecord>(128, 0.75f, true)
    private var loaded = false

    private fun ensureLoadedLocked() {
        if (loaded) return
        loaded = true
        val file = backingFile ?: return
        if (!file.exists() || !file.isFile) return
        runCatching {
            val now = clockMs()
            file.useLines(Charsets.UTF_8) { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    val parts = line.split('\t')
                    if (parts.size < 4) continue
                    val key = parts[0]
                    val permanent = parts[1] == "1"
                    val expiresAt = parts[2].toLongOrNull() ?: 0L
                    val reason = parts[3]
                    if (key.isNotBlank() && (permanent || expiresAt > now)) {
                        entries[key] = MissRecord(reason = reason, expiresAtMs = expiresAt, permanent = permanent)
                    }
                }
            }
            trimLocked()
        }
    }

    private fun trimLocked() {
        while (entries.size > maxEntries) {
            val iter = entries.entries.iterator()
            if (iter.hasNext()) {
                iter.next()
                iter.remove()
            } else {
                break
            }
        }
    }

    private fun persistLocked() {
        val file = backingFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            val now = clockMs()
            tmp.bufferedWriter(Charsets.UTF_8).use { writer ->
                for ((key, rec) in entries) {
                    if (!rec.permanent && rec.expiresAtMs <= now) continue
                    val cleanKey = key.replace('\t', '_').replace('\n', '_')
                    val cleanReason = rec.reason.replace('\t', '_').replace('\n', '_')
                    writer.write(cleanKey)
                    writer.write("\t")
                    writer.write(if (rec.permanent) "1" else "0")
                    writer.write("\t")
                    writer.write(rec.expiresAtMs.toString())
                    writer.write("\t")
                    writer.write(cleanReason)
                    writer.newLine()
                }
            }
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun markPermanentMissing(key: String, reason: String = "no_thumb_file_id") {
        if (key.isBlank()) return
        synchronized(lock) {
            ensureLoadedLocked()
            entries[key] = MissRecord(reason = reason, expiresAtMs = Long.MAX_VALUE, permanent = true)
            trimLocked()
            persistLocked()
        }
    }

    fun markTransientFailure(
        key: String,
        reason: String = "error",
        ttlMs: Long = TimeUnit.SECONDS.toMillis(90)
    ) {
        if (key.isBlank() || ttlMs <= 0L) return
        synchronized(lock) {
            ensureLoadedLocked()
            val existing = entries[key]
            if (existing?.permanent == true) return
            entries[key] = MissRecord(reason = reason, expiresAtMs = clockMs() + ttlMs, permanent = false)
            trimLocked()
        }
    }

    fun isSuppressed(key: String): Boolean {
        if (key.isBlank()) return false
        synchronized(lock) {
            ensureLoadedLocked()
            val rec = entries[key] ?: return false
            if (!rec.permanent && clockMs() >= rec.expiresAtMs) {
                entries.remove(key)
                return false
            }
            return true
        }
    }

    fun isPermanentMissing(key: String): Boolean {
        if (key.isBlank()) return false
        synchronized(lock) {
            ensureLoadedLocked()
            return entries[key]?.permanent == true
        }
    }

    fun clearKey(key: String) {
        if (key.isBlank()) return
        synchronized(lock) {
            ensureLoadedLocked()
            val removed = entries.remove(key)
            if (removed?.permanent == true) {
                persistLocked()
            }
        }
    }

    fun clearTransientOnly() {
        synchronized(lock) {
            ensureLoadedLocked()
            val iter = entries.entries.iterator()
            while (iter.hasNext()) {
                if (!iter.next().value.permanent) {
                    iter.remove()
                }
            }
        }
    }

    fun size(): Int {
        synchronized(lock) {
            ensureLoadedLocked()
            return entries.size
        }
    }
}

/**
 * Bounded in-memory + compact disk store for TDLib stripped minithumbnail JPEG payloads
 * (typically 200B–2KB). Provides instant frame-0 progressive placeholders without extra network
 * round-trips or expensive per-frame Compose blur passes.
 */
class MicroThumbnailStore(
    private val diskDir: File? = null,
    maxMemoryEntries: Int = 2_048,
    private val maxDiskBytes: Long = 8L * 1024L * 1024L
) {
    private val memoryCache = BoundedLruCache<String, ByteArray>(maxMemoryEntries)
    private val writeCount = AtomicLong(0L)

    fun put(key: String, bytes: ByteArray?) {
        if (key.isBlank() || bytes == null || bytes.isEmpty() || bytes.size > MAX_SINGLE_MICRO_BYTES) return
        val copy = bytes.copyOf()
        memoryCache.put(key, copy)
        val dir = diskDir ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val out = File(dir, safeFileName(key))
            val tmp = File(dir, "${out.name}.tmp")
            tmp.writeBytes(copy)
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            if (writeCount.incrementAndGet() % 64L == 0L) {
                trimDiskIfNeeded(dir)
            }
        }
    }

    fun get(key: String): ByteArray? {
        if (key.isBlank()) return null
        memoryCache[key]?.let { return it }
        val dir = diskDir ?: return null
        val file = File(dir, safeFileName(key))
        if (!file.exists() || !file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > MAX_SINGLE_MICRO_BYTES.toLong()) return null
        return runCatching {
            file.readBytes().also { memoryCache.put(key, it) }
        }.getOrNull()
    }

    fun trimMemory(aggressive: Boolean) {
        if (aggressive) {
            memoryCache.clear()
        } else {
            memoryCache.trimToSize(512)
        }
    }

    private fun safeFileName(key: String): String =
        "${key.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)}.mini"

    private fun trimDiskIfNeeded(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".mini") }.orEmpty()
        var total = files.sumOf { it.length().coerceAtLeast(0L) }
        if (total <= maxDiskBytes) return
        for (file in files.sortedBy { it.lastModified() }) {
            if (total <= maxDiskBytes) break
            val len = file.length().coerceAtLeast(0L)
            if (file.delete()) total -= len
        }
    }

    companion object {
        const val MAX_SINGLE_MICRO_BYTES = 8 * 1024
        val shared = MicroThumbnailStore(diskDir = null, maxMemoryEntries = 2_048)
    }
}

/**
 * Lightweight per-tile completion bus so finished thumbnails render individually the millisecond
 * they hit disk instead of waiting for Room's full gallery merge + Paging diffing pass.
 */
class ThumbnailEventBus(
    private val maxReadyPaths: Int = 4_096
) {
    private val readyPaths = BoundedLruCache<String, String>(maxReadyPaths)
    private val _events = MutableSharedFlow<Pair<String, String>>(
        replay = 0,
        extraBufferCapacity = 256,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val events: SharedFlow<Pair<String, String>> = _events.asSharedFlow()

    fun emitReady(internalId: String, localPath: String) {
        if (internalId.isBlank() || localPath.isBlank()) return
        readyPaths.put(internalId, localPath)
        _events.tryEmit(internalId to localPath)
    }

    fun peekReadyPath(internalId: String): String? {
        if (internalId.isBlank()) return null
        return readyPaths[internalId]
    }

    fun invalidate(internalId: String) {
        readyPaths.remove(internalId)
    }

    fun clear() {
        readyPaths.clear()
    }
}

/**
 * TTL cache mapping Telegram `remoteFileId` (`file_unique_id` / remote handle) to the latest
 * local TDLib integer `fileId` so repeated thumbnail lookups skip redundant RPC calls.
 */
class ResolvedFileIdCache(
    maxEntries: Int = 4_096,
    private val defaultTtlMs: Long = TimeUnit.MINUTES.toMillis(25),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class Entry(val fileId: Int, val expiresAtMs: Long)

    private val cache = BoundedLruCache<String, Entry>(maxEntries)

    fun get(remoteFileId: String?): Int? {
        if (remoteFileId.isNullOrBlank()) return null
        val entry = cache[remoteFileId] ?: return null
        if (clockMs() >= entry.expiresAtMs) {
            cache.remove(remoteFileId)
            return null
        }
        return entry.fileId
    }

    fun put(remoteFileId: String?, fileId: Int, ttlMs: Long = defaultTtlMs) {
        if (remoteFileId.isNullOrBlank() || fileId <= 0 || ttlMs <= 0L) return
        cache.put(remoteFileId, Entry(fileId = fileId, expiresAtMs = clockMs() + ttlMs))
    }

    fun invalidate(remoteFileId: String?) {
        if (!remoteFileId.isNullOrBlank()) {
            cache.remove(remoteFileId)
        }
    }

    fun clear() {
        cache.clear()
    }
}

/**
 * Coordinates gallery scrolling with background sync engines so page fetches and Room bulk writes
 * yield immediately while the user is scrolling, eliminating mid-scroll contention.
 */
class GalleryScrollGate {
    private val _isScrolling = MutableStateFlow(false)
    val isScrolling: StateFlow<Boolean> = _isScrolling.asStateFlow()

    fun setScrolling(scrolling: Boolean) {
        _isScrolling.value = scrolling
    }

    suspend fun awaitIdle(maxWaitMs: Long = 10_000L): Boolean {
        if (!_isScrolling.value) return true
        return withTimeoutOrNull(maxWaitMs) {
            _isScrolling.first { !it }
            true
        } ?: false
    }

    companion object {
        val shared = GalleryScrollGate()
    }
}
