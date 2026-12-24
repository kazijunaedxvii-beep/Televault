package com.example.gallery

import android.content.Context
import com.example.core.util.HashUtils
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lightweight persistent SHA-256 index for device gallery items so local <-> cloud deduplication
 * works accurately across SAF backups, manual uploads, cache clears, and multiple devices
 * without re-hashing unchanged files or touching unbacked items whose fileSize doesn't match cloud.
 */
@Singleton
class LocalMediaHashCache @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val cacheFile by lazy { File(context.filesDir, "gallery_sha256_cache.tsv") }
    private val ioMutex = Mutex()
    private val entries = ConcurrentHashMap<String, String>()
    @Volatile
    private var loaded = false

    private fun buildCacheKey(item: DeviceMediaItem): String =
        "${item.uniqueKey}|${item.sizeBytes}|${item.dateModifiedSec}"

    private suspend fun ensureLoaded() {
        if (loaded) return
        ioMutex.withLock {
            if (loaded) return@withLock
            if (cacheFile.exists()) {
                runCatching {
                    cacheFile.forEachLine { line ->
                        val tab = line.indexOf('\t')
                        if (tab > 0 && tab + 1 < line.length) {
                            val key = line.substring(0, tab)
                            val sha = line.substring(tab + 1).trim()
                            if (key.isNotBlank() && sha.length >= 32) {
                                entries[key] = sha
                            }
                        }
                    }
                }
            }
            loaded = true
        }
    }

    private suspend fun persistCacheLocked() {
        runCatching {
            val trimmed = if (entries.size > MAX_PERSISTED_ENTRIES) {
                entries.entries.take(MAX_PERSISTED_ENTRIES)
            } else {
                entries.entries
            }
            val tmp = File(context.filesDir, "gallery_sha256_cache.tsv.tmp")
            tmp.bufferedWriter().use { writer ->
                for ((k, v) in trimmed) {
                    writer.write(k)
                    writer.write('\t'.code)
                    writer.write(v)
                    writer.newLine()
                }
            }
            if (!tmp.renameTo(cacheFile)) {
                tmp.copyTo(cacheFile, overwrite = true)
                tmp.delete()
            }
        }
    }

    suspend fun ensureInitialized() {
        ensureLoaded()
    }

    suspend fun getCachedByKey(cacheKey: String): String? {
        ensureLoaded()
        return entries[cacheKey]
    }

    fun getCachedSnapshotByKey(cacheKey: String): String? = entries[cacheKey]

    suspend fun putHashesAndPersist(newEntries: Map<String, String>) = withContext(Dispatchers.IO) {
        if (newEntries.isEmpty()) return@withContext
        ensureLoaded()
        var changed = false
        for ((k, v) in newEntries) {
            if (k.isNotBlank() && v.length >= 32) {
                if (entries.put(k, v) != v) changed = true
            }
        }
        if (changed) {
            ioMutex.withLock {
                persistCacheLocked()
            }
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            entries.clear()
            loaded = true
            runCatching { cacheFile.delete() }
        }
    }

    suspend fun resolveCandidateHashes(
        deviceItems: List<DeviceMediaItem>,
        candidateSizes: Set<Long>
    ): Map<String, String> = withContext(Dispatchers.IO) {
        if (deviceItems.isEmpty()) return@withContext emptyMap()
        ensureLoaded()

        val result = HashMap<String, String>(deviceItems.size.coerceAtMost(256))
        var anyComputed = false

        for (item in deviceItems) {
            currentCoroutineContext().ensureActive()
            val cacheKey = buildCacheKey(item)
            val cachedSha = entries[cacheKey]
            if (!cachedSha.isNullOrBlank()) {
                result[item.uniqueKey] = cachedSha
                continue
            }

            if (item.sizeBytes > 0L && item.sizeBytes in candidateSizes) {
                val computed = runCatching {
                    context.contentResolver.openInputStream(item.contentUri())?.use { stream ->
                        HashUtils.sha256(stream)
                    }
                }.getOrNull()?.takeIf { it.isNotBlank() }

                if (computed != null) {
                    entries[cacheKey] = computed
                    result[item.uniqueKey] = computed
                    anyComputed = true
                }
            }
        }

        if (anyComputed) {
            ioMutex.withLock {
                persistCacheLocked()
            }
        }

        result
    }

    companion object {
        private const val MAX_PERSISTED_ENTRIES = 12_000
    }
}
