package com.example.backup

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.compose.runtime.Immutable
import androidx.documentfile.provider.DocumentFile
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.BackupEventType
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderDao
import com.example.database.BackupHistoryDao
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileDao
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.LocalMediaHashCache
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.math.abs

enum class DeviceDuplicateSourceType {
    MEDIASTORE,
    SAF,
    CLOUD
}

enum class DeviceDuplicateScanPhase {
    IDLE,
    SCANNING,
    COMPLETED,
    CANCELLED
}

enum class DuplicateCategory(val label: String) {
    EXACT("Exact Duplicates"),
    SIMILAR("Similar Photos"),
    POTENTIAL("Possible duplicate")
}

@Immutable
data class DeviceDuplicateItem(
    val key: String,
    val uriString: String,
    val safTreeUri: String?,
    val sourceType: DeviceDuplicateSourceType,
    val displayName: String,
    val folderName: String,
    val dateModifiedMs: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val canonicalPathKey: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    val isBackedUp: Boolean = false,
    val cloudInternalId: String? = null,
    val durationSeconds: Int = 0,
    val sha256Hint: String? = null,
    val localFilePath: String? = null,
    val thumbnailPath: String? = null
) {
    val isImage: Boolean
        get() = CloudHiddenFilter.isImageMimeOrExtension(mimeType, displayName)

    val isVideo: Boolean
        get() = CloudHiddenFilter.isVideoMimeOrExtension(mimeType, displayName)

    val isAudio: Boolean
        get() = CloudHiddenFilter.isAudioMimeOrExtension(mimeType, displayName)

    val isCloud: Boolean
        get() = sourceType == DeviceDuplicateSourceType.CLOUD

    val fileTypeLabel: String
        get() = when {
            isImage -> "Photo"
            isVideo -> "Video"
            isAudio -> "Audio"
            CloudHiddenFilter.isDocumentMimeOrExtension(mimeType, displayName) -> "Document"
            displayName.endsWith(".apk", ignoreCase = true) -> "APK"
            else -> {
                val ext = displayName.substringAfterLast('.', "").lowercase()
                if (ext in setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")) "Archive" else "File"
            }
        }

    val pixelCount: Long
        get() = if (width > 0 && height > 0) width.toLong() * height.toLong() else 0L

    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}×${height}" else "Unknown size"

    val backupStatusLabel: String
        get() = when {
            isCloud -> "Cloud"
            isBackedUp -> "Backed up"
            else -> "Local only"
        }
}

@Immutable
data class DeviceDuplicateGroup(
    val sha256Hash: String,
    val fileSize: Long,
    val items: List<DeviceDuplicateItem>
) {
    val extraCount: Int
        get() = (items.size - 1).coerceAtLeast(0)

    val reclaimableBytes: Long
        get() = fileSize * extraCount

    val isCloudGroup: Boolean
        get() = items.any { it.isCloud }
}

@Immutable
data class SimilarPhotoGroup(
    val groupId: String,
    val averageSimilarityPercent: Int,
    val items: List<DeviceDuplicateItem>
) {
    val extraCount: Int
        get() = (items.size - 1).coerceAtLeast(0)

    val reclaimableBytes: Long
        get() = if (items.size <= 1) 0L else items.drop(1).sumOf { it.sizeBytes }

    val isCloudGroup: Boolean
        get() = items.any { it.isCloud }
}

@Immutable
data class PotentialDuplicateGroup(
    val groupId: String,
    val reason: String,
    val fileTypeLabel: String,
    val items: List<DeviceDuplicateItem>
) {
    val extraCount: Int
        get() = (items.size - 1).coerceAtLeast(0)

    val reclaimableBytes: Long
        get() = if (items.size <= 1) 0L else items.drop(1).sumOf { it.sizeBytes }

    val isCloudGroup: Boolean
        get() = items.any { it.isCloud }
}

@Immutable
data class DeviceDuplicateScanState(
    val phase: DeviceDuplicateScanPhase = DeviceDuplicateScanPhase.IDLE,
    val scannedCandidates: Int = 0,
    val totalCandidates: Int = 0,
    val currentFileName: String = "",
    val scanStageLabel: String = "",
    val hasSelectedFolders: Boolean = true,
    val groups: List<DeviceDuplicateGroup> = emptyList(),
    val similarGroups: List<SimilarPhotoGroup> = emptyList(),
    val potentialGroups: List<PotentialDuplicateGroup> = emptyList(),
    val selectedKeys: Set<String> = emptySet(),
    val isDeleting: Boolean = false,
    val errorMessage: String? = null
) {
    val duplicateExtraCount: Int
        get() = groups.sumOf { it.extraCount }

    val similarExtraCount: Int
        get() = similarGroups.sumOf { it.extraCount }

    val potentialExtraCount: Int
        get() = potentialGroups.sumOf { it.extraCount }

    val totalDuplicateFiles: Int
        get() = duplicateExtraCount + similarExtraCount + potentialExtraCount

    val reclaimableBytes: Long
        get() = groups.sumOf { it.reclaimableBytes }

    val similarReclaimableBytes: Long
        get() = similarGroups.sumOf { it.reclaimableBytes }

    val potentialReclaimableBytes: Long
        get() = potentialGroups.sumOf { it.reclaimableBytes }

    val totalRecoverableBytes: Long
        get() = reclaimableBytes + similarReclaimableBytes + potentialReclaimableBytes

    val totalGroupsCount: Int
        get() = groups.size + similarGroups.size + potentialGroups.size

    val selectedItems: List<DeviceDuplicateItem>
        get() {
            val out = LinkedHashMap<String, DeviceDuplicateItem>()
            for (g in groups) {
                for (item in g.items) {
                    if (item.key in selectedKeys) out.putIfAbsent(item.key, item)
                }
            }
            for (g in similarGroups) {
                for (item in g.items) {
                    if (item.key in selectedKeys) out.putIfAbsent(item.key, item)
                }
            }
            for (g in potentialGroups) {
                for (item in g.items) {
                    if (item.key in selectedKeys) out.putIfAbsent(item.key, item)
                }
            }
            return out.values.toList()
        }

    val selectedBytes: Long
        get() = selectedItems.sumOf { it.sizeBytes }

    val homeSubtitle: String
        get() = when (phase) {
            DeviceDuplicateScanPhase.SCANNING -> "Scanning…"
            DeviceDuplicateScanPhase.COMPLETED -> {
                when {
                    duplicateExtraCount > 0 && (similarExtraCount > 0 || potentialExtraCount > 0) ->
                        "$duplicateExtraCount exact • ${similarExtraCount + potentialExtraCount} review"
                    duplicateExtraCount > 0 ->
                        "$duplicateExtraCount found • ${HashUtils.formatBytes(reclaimableBytes)}"
                    similarExtraCount > 0 ->
                        "$similarExtraCount similar found"
                    potentialExtraCount > 0 ->
                        "$potentialExtraCount potential found"
                    else -> "No duplicates"
                }
            }
            DeviceDuplicateScanPhase.IDLE,
            DeviceDuplicateScanPhase.CANCELLED -> "Scan now"
        }
}

object DeviceDuplicateLogic {

    suspend fun findExactDuplicatesFromCandidates(
        candidates: List<DeviceDuplicateItem>,
        hashProvider: suspend (DeviceDuplicateItem) -> String?,
        onProgress: (scanned: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> }
    ): List<DeviceDuplicateGroup> {
        // 1. Deduplicate identical physical entries & keep non-empty files only
        val deduped = LinkedHashMap<String, DeviceDuplicateItem>(candidates.size)
        for (item in candidates) {
            if (item.sizeBytes <= 0L) continue
            val dedupKey = item.canonicalPathKey ?: item.uriString
            deduped.putIfAbsent(dedupKey, item)
        }

        // 2. Compare size first: only files sharing an exact byte size can match
        val sizeBuckets = deduped.values
            .groupBy { it.sizeBytes }
            .values
            .filter { it.size >= 2 }

        val toHash = sizeBuckets.flatten()
        val total = toHash.size
        if (total == 0) return emptyList()

        // 3. Compute SHA-256 only for size-matching candidates using bounded concurrency
        val semaphore = Semaphore(4)
        val progressCounter = AtomicInteger(0)
        val hashedPairs: List<Pair<DeviceDuplicateItem, String?>> = coroutineScope {
            toHash.map { candidate ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        val done = progressCounter.incrementAndGet()
                        onProgress(done, total, candidate.displayName)
                        val hash = hashProvider(candidate)?.trim()?.lowercase()?.takeIf { it.isNotBlank() }
                        candidate to hash
                    }
                }
            }.awaitAll()
        }

        val hashedBuckets = LinkedHashMap<Pair<Long, String>, MutableList<DeviceDuplicateItem>>()
        for ((candidate, hash) in hashedPairs) {
            if (hash == null) continue
            hashedBuckets.getOrPut(candidate.sizeBytes to hash) { mutableListOf() }.add(candidate)
        }

        return hashedBuckets.entries
            .filter { it.value.size >= 2 }
            .map { (keyPair, rawItems) ->
                val sortedItems = rawItems.sortedWith(bestQualityComparator)
                DeviceDuplicateGroup(
                    sha256Hash = keyPair.second,
                    fileSize = keyPair.first,
                    items = sortedItems
                )
            }
            .sortedWith(
                compareByDescending<DeviceDuplicateGroup> { it.reclaimableBytes }
                    .thenByDescending { it.fileSize }
            )
    }

    /**
     * Orders items inside a group so index 0 is ALWAYS the best copy to preserve:
     * 1. Vault/cloud copy first (for phone↔vault pairs, persists vault copy by default)
     * 2. Highest pixel count (width × height)
     * 3. Largest file size (less compressed / higher bitrate)
     * 4. Oldest modification date (likely the original capture)
     * 5. Stable filename / URI tiebreaker
     */
    val bestQualityComparator: Comparator<DeviceDuplicateItem> =
        compareByDescending<DeviceDuplicateItem> { it.isCloud }
            .thenByDescending { it.pixelCount }
            .thenByDescending { it.sizeBytes }
            .thenBy { it.dateModifiedMs }
            .thenBy { it.displayName.lowercase() }
            .thenBy { it.uriString }

    /**
     * Detects unhashed legacy cloud files sharing the exact same positive size with another
     * local or cloud file so they surface as "Possible duplicate" without auto-selecting.
     */
    fun findUnhashedLegacyPotentialGroups(
        allCandidates: List<DeviceDuplicateItem>,
        exactGroups: List<DeviceDuplicateGroup> = emptyList(),
        alreadyGroupedKeys: Set<String> = emptySet()
    ): List<PotentialDuplicateGroup> {
        val exactKeys = HashSet<String>()
        exactGroups.forEach { g -> g.items.forEach { exactKeys.add(it.key) } }

        val bySize = LinkedHashMap<Long, MutableList<DeviceDuplicateItem>>()
        val seenKeys = HashSet<String>()
        for (item in allCandidates) {
            if (item.sizeBytes <= 0L || item.key in exactKeys || item.key in alreadyGroupedKeys) continue
            if (!seenKeys.add(item.key)) continue
            bySize.getOrPut(item.sizeBytes) { mutableListOf() }.add(item)
        }

        val out = mutableListOf<PotentialDuplicateGroup>()
        for ((sizeBytes, items) in bySize) {
            if (items.size < 2) continue
            val hasUnhashedCloud = items.any { it.isCloud && !isValidSha256Hex(it.sha256Hint) }
            if (!hasUnhashedCloud) continue
            val sorted = items.sortedWith(bestQualityComparator)
            val types = sorted.map { it.fileTypeLabel }.distinct()
            val label = if (types.size == 1) types.first() else "Mixed"
            out.add(
                PotentialDuplicateGroup(
                    groupId = "legacy_size_${sizeBytes}_${sorted.first().key.hashCode()}",
                    reason = "Possible duplicate • unhashed legacy cloud file (same size, verify before deleting)",
                    fileTypeLabel = label,
                    items = sorted
                )
            )
        }
        return out.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * Clusters visually similar photos using perceptual hashes (pHash + dHash + normalized gradient)
     * and Union-Find grouping. Excludes non-primary members of [exactGroups] so identical files
     * are not double-counted across both categories while still detecting resized/edited matches.
     */
    suspend fun findSimilarPhotoGroupsFromCandidates(
        candidates: List<DeviceDuplicateItem>,
        exactGroups: List<DeviceDuplicateGroup> = emptyList(),
        fingerprintProvider: suspend (DeviceDuplicateItem) -> PerceptualFingerprint?,
        onProgress: (scanned: Int, total: Int, fileName: String) -> Unit = { _, _, _ -> }
    ): List<SimilarPhotoGroup> {
        val exactSecondaryKeys = HashSet<String>()
        for (g in exactGroups) {
            g.items.drop(1).forEach { exactSecondaryKeys.add(it.key) }
        }

        val deduped = LinkedHashMap<String, DeviceDuplicateItem>(candidates.size)
        for (item in candidates) {
            if (!item.isImage || item.sizeBytes <= 0L) continue
            if (item.key in exactSecondaryKeys) continue
            val dedupKey = item.canonicalPathKey ?: item.uriString
            deduped.putIfAbsent(dedupKey, item)
        }

        val imageCandidates = deduped.values.toList()
        if (imageCandidates.size < 2) return emptyList()

        val total = imageCandidates.size
        val semaphore = Semaphore(4)
        val progressCounter = AtomicInteger(0)
        val fingerprinted = coroutineScope {
            imageCandidates.map { item ->
                async {
                    semaphore.withPermit {
                        coroutineContext.ensureActive()
                        val done = progressCounter.incrementAndGet()
                        onProgress(done, total, item.displayName)
                        val fp = fingerprintProvider(item) ?: return@withPermit null
                        val enrichedItem = if ((item.width <= 0 || item.height <= 0) && fp.widthPx > 0 && fp.heightPx > 0) {
                            item.copy(width = fp.widthPx, height = fp.heightPx)
                        } else {
                            item
                        }
                        enrichedItem to fp
                    }
                }
            }.awaitAll().filterNotNull()
        }

        val n = fingerprinted.size
        if (n < 2) return emptyList()

        // Union-Find clustering
        val parent = IntArray(n) { it }
        val rank = IntArray(n)
        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }
        fun union(a: Int, b: Int) {
            val ra = find(a)
            val rb = find(b)
            if (ra == rb) return
            when {
                rank[ra] < rank[rb] -> parent[ra] = rb
                rank[ra] > rank[rb] -> parent[rb] = ra
                else -> {
                    parent[rb] = ra
                    rank[ra]++
                }
            }
        }

        val pairSimilarities = HashMap<Long, Int>()
        for (i in 0 until n) {
            coroutineContext.ensureActive()
            val fpA = fingerprinted[i].second
            for (j in (i + 1) until n) {
                val match = PerceptualImageHasher.compare(fpA, fingerprinted[j].second)
                if (match.isSimilar) {
                    union(i, j)
                    val pairKey = (i.toLong() shl 32) or (j.toLong() and 0xFFFFFFFFL)
                    pairSimilarities[pairKey] = match.similarityPercent
                }
            }
        }

        val clusters = LinkedHashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            clusters.getOrPut(find(i)) { mutableListOf() }.add(i)
        }

        return clusters.values
            .filter { it.size >= 2 }
            .map { indices ->
                var simSum = 0
                var simCount = 0
                for (aIdx in indices.indices) {
                    val i = indices[aIdx]
                    for (bIdx in (aIdx + 1) until indices.size) {
                        val j = indices[bIdx]
                        val lo = minOf(i, j)
                        val hi = maxOf(i, j)
                        val key = (lo.toLong() shl 32) or (hi.toLong() and 0xFFFFFFFFL)
                        val sim = pairSimilarities[key]
                            ?: PerceptualImageHasher.compare(
                                fingerprinted[lo].second,
                                fingerprinted[hi].second
                            ).similarityPercent
                        simSum += sim
                        simCount++
                    }
                }
                val avgSim = if (simCount > 0) (simSum / simCount).coerceIn(1, 99) else 85
                val sortedItems = indices.map { fingerprinted[it].first }.sortedWith(bestQualityComparator)
                val groupId = "sim_${sortedItems.first().key.hashCode()}_${sortedItems.size}"
                SimilarPhotoGroup(
                    groupId = groupId,
                    averageSimilarityPercent = avgSim,
                    items = sortedItems
                )
            }
            .sortedWith(
                compareByDescending<SimilarPhotoGroup> { it.averageSimilarityPercent }
                    .thenByDescending { it.items.size }
                    .thenByDescending { it.reclaimableBytes }
            )
    }

    /**
     * Keeps one copy (index 0, highest quality / oldest) unselected by default and selects all extra copies.
     * NOTE: Only operates on exact duplicates — similar photos are NEVER auto-selected.
     */
    fun defaultKeepOneSelectedKeys(groups: List<DeviceDuplicateGroup>): Set<String> {
        val out = LinkedHashSet<String>()
        for (group in groups) {
            group.items.drop(1).forEach { out.add(it.key) }
        }
        return out
    }

    /**
     * Checks whether [itemKey] can be toggled ON without selecting every copy in its group.
     */
    fun canSelectItem(
        group: DeviceDuplicateGroup,
        itemKey: String,
        selectedKeys: Set<String>
    ): Boolean {
        if (itemKey in selectedKeys) return true
        val selectedInGroup = group.items.count { it.key in selectedKeys }
        return selectedInGroup < (group.items.size - 1)
    }

    fun canSelectSimilarItem(
        group: SimilarPhotoGroup,
        itemKey: String,
        selectedKeys: Set<String>
    ): Boolean {
        if (itemKey in selectedKeys) return true
        val selectedInGroup = group.items.count { it.key in selectedKeys }
        return selectedInGroup < (group.items.size - 1)
    }

    fun canSelectPotentialItem(
        group: PotentialDuplicateGroup,
        itemKey: String,
        selectedKeys: Set<String>
    ): Boolean {
        if (itemKey in selectedKeys) return true
        val selectedInGroup = group.items.count { it.key in selectedKeys }
        return selectedInGroup < (group.items.size - 1)
    }

    /**
     * Toggles [targetKey] while guaranteeing at least one copy remains unselected in its group.
     */
    fun toggleSelection(
        groups: List<DeviceDuplicateGroup>,
        currentSelected: Set<String>,
        targetKey: String,
        similarGroups: List<SimilarPhotoGroup> = emptyList(),
        potentialGroups: List<PotentialDuplicateGroup> = emptyList()
    ): Set<String> {
        if (targetKey in currentSelected) {
            return currentSelected - targetKey
        }
        val exactGroup = groups.find { g -> g.items.any { it.key == targetKey } }
        val similarGroup = similarGroups.find { g -> g.items.any { it.key == targetKey } }
        val potentialGroup = potentialGroups.find { g -> g.items.any { it.key == targetKey } }
        if (exactGroup == null && similarGroup == null && potentialGroup == null) {
            return currentSelected
        }
        val allowedInExact = exactGroup == null || canSelectItem(exactGroup, targetKey, currentSelected)
        val allowedInSimilar = similarGroup == null || canSelectSimilarItem(similarGroup, targetKey, currentSelected)
        val allowedInPotential = potentialGroup == null || canSelectPotentialItem(potentialGroup, targetKey, currentSelected)
        return if (allowedInExact && allowedInSimilar && allowedInPotential) {
            currentSelected + targetKey
        } else {
            currentSelected
        }
    }

    /**
     * Finds exact duplicates among Telegram cloud files (2+ distinct CloudFileEntity records
     * sharing the same SHA-256 hash — including identical backed-up photos/videos/docs/audio/APKs).
     */
    suspend fun findCloudExactDuplicates(
        cloudItems: List<DeviceDuplicateItem>,
        hashProvider: suspend (DeviceDuplicateItem) -> String? = { it.sha256Hint }
    ): List<DeviceDuplicateGroup> {
        if (cloudItems.size < 2) return emptyList()
        val deduped = LinkedHashMap<String, DeviceDuplicateItem>(cloudItems.size)
        for (item in cloudItems) {
            if (item.sizeBytes <= 0L) continue
            deduped.putIfAbsent(item.key, item)
        }
        val hashedBuckets = LinkedHashMap<String, MutableList<DeviceDuplicateItem>>()
        for (item in deduped.values) {
            coroutineContext.ensureActive()
            val sha = hashProvider(item)?.trim()?.lowercase()?.takeIf { it.length >= 32 } ?: continue
            hashedBuckets.getOrPut(sha) { mutableListOf() }.add(item)
        }
        return hashedBuckets.entries
            .filter { it.value.size >= 2 }
            .map { (sha, items) ->
                val sorted = items.sortedWith(bestQualityComparator)
                DeviceDuplicateGroup(
                    sha256Hash = sha,
                    fileSize = sorted.first().sizeBytes,
                    items = sorted
                )
            }
            .sortedWith(
                compareByDescending<DeviceDuplicateGroup> { it.reclaimableBytes }
                    .thenByDescending { it.fileSize }
            )
    }

    /**
     * Computes a compact content-aware fingerprint (head + middle + tail sampled SHA-256)
     * suitable for videos, audio files, documents, archives, and APKs without reading multi-GB files.
     */
    fun computePartialContentFingerprint(file: File, chunkBytes: Int = 64 * 1024): String? {
        if (!file.exists() || !file.isFile || file.length() <= 0L) return null
        return runCatching {
            val len = file.length()
            val digest = MessageDigest.getInstance("SHA-256")
            RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(minOf(chunkBytes.toLong(), len).toInt())
                // Head
                raf.seek(0L)
                val h = raf.read(buf)
                if (h > 0) digest.update(buf, 0, h)
                // Middle (for larger files)
                if (len > chunkBytes * 3L) {
                    raf.seek((len / 2L) - (buf.size / 2L))
                    val m = raf.read(buf)
                    if (m > 0) digest.update(buf, 0, m)
                }
                // Tail
                if (len > chunkBytes.toLong()) {
                    raf.seek((len - buf.size).coerceAtLeast(0L))
                    val t = raf.read(buf)
                    if (t > 0) digest.update(buf, 0, t)
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }.getOrNull()
    }

    fun isValidSha256Hex(hash: String?): Boolean {
        if (hash.isNullOrBlank()) return false
        val trimmed = hash.trim()
        return trimmed.length == 64 && trimmed.all {
            it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F'
        }
    }

    fun computePartialContentFingerprintFromUri(
        context: Context,
        uriString: String,
        chunkBytes: Int = 64 * 1024
    ): String? {
        if (uriString.isBlank()) return null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        return runCatching {
            val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
            if (afd != null) {
                afd.use { descriptor ->
                    java.io.FileInputStream(descriptor.fileDescriptor).use { fis ->
                        val ch = fis.channel
                        val total = descriptor.length.takeIf { it > 0L } ?: ch.size()
                        if (total <= 0L) return@use null
                        val digest = MessageDigest.getInstance("SHA-256")
                        val bufSize = minOf(chunkBytes.toLong(), total).toInt()
                        val bb = java.nio.ByteBuffer.allocate(bufSize)
                        val baseOffset = descriptor.startOffset.coerceAtLeast(0L)

                        // Head
                        ch.position(baseOffset)
                        bb.clear()
                        val h = ch.read(bb)
                        if (h > 0) digest.update(bb.array(), 0, h)

                        // Middle
                        if (total > chunkBytes * 3L) {
                            ch.position(baseOffset + (total / 2L) - (bufSize / 2L))
                            bb.clear()
                            val m = ch.read(bb)
                            if (m > 0) digest.update(bb.array(), 0, m)
                        }

                        // Tail
                        if (total > chunkBytes.toLong()) {
                            ch.position(baseOffset + (total - bufSize).coerceAtLeast(0L))
                            bb.clear()
                            val t = ch.read(bb)
                            if (t > 0) digest.update(bb.array(), 0, t)
                        }
                        digest.digest().joinToString("") { "%02x".format(it) }
                    }
                }
            } else {
                // Non-seekable stream fallback: hash first + bounded prefix
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buf = ByteArray(chunkBytes)
                    val n = stream.read(buf)
                    if (n <= 0) return@use null
                    digest.update(buf, 0, n)
                    digest.digest().joinToString("") { "%02x".format(it) }
                }
            }
        }.getOrNull()
    }

    /**
     * Strips trailing duplicate numbering such as " (1)", "_copy", "- Copy" from base filenames
     * for potential duplicate grouping of documents/archives/APKs.
     */
    fun normalizeBaseFilename(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        var base = name.substringBeforeLast('.', name).lowercase().trim()
        base = base.replace(Regex("""\s*\(\d+\)$"""), "")
            .replace(Regex("""[_\-\s]+copy(\s*\d+)?$"""), "")
            .replace(Regex("""[_\-\s]+duplicate(\s*\d+)?$"""), "")
            .trim()
        return if (ext.isNotBlank()) "$base.$ext" else base
    }

    /**
     * Detects potential duplicates requiring user review across videos, audio, documents, archives, and APKs.
     * Excludes items already grouped in [exactGroups] or [similarGroups] so nothing is double-counted.
     */
    fun findPotentialDuplicates(
        candidates: List<DeviceDuplicateItem>,
        exactGroups: List<DeviceDuplicateGroup>,
        similarGroups: List<SimilarPhotoGroup>,
        partialHashByKey: Map<String, String> = emptyMap()
    ): List<PotentialDuplicateGroup> {
        val alreadyGroupedKeys = HashSet<String>()
        exactGroups.forEach { g -> g.items.forEach { alreadyGroupedKeys.add(it.key) } }
        similarGroups.forEach { g -> g.items.forEach { alreadyGroupedKeys.add(it.key) } }

        val remaining = candidates
            .filter { it.sizeBytes > 0L && it.key !in alreadyGroupedKeys }
            .distinctBy { it.key }
        if (remaining.size < 2) return emptyList()

        val result = mutableListOf<PotentialDuplicateGroup>()
        val usedKeys = HashSet<String>()

        // 1. Videos with matching sampled content fingerprint OR matching duration + resolution + close size
        val videos = remaining.filter { it.isVideo }
        val videoByFp = videos.mapNotNull { item ->
            val fp = partialHashByKey[item.key] ?: return@mapNotNull null
            fp to item
        }.groupBy({ it.first }, { it.second }).values.filter { it.size >= 2 }
        for (groupItems in videoByFp) {
            val sorted = groupItems.sortedWith(bestQualityComparator)
            sorted.forEach { usedKeys.add(it.key) }
            result.add(
                PotentialDuplicateGroup(
                    groupId = "pot_vid_fp_${sorted.first().key.hashCode()}_${sorted.size}",
                    reason = "Matching video content fingerprint",
                    fileTypeLabel = "Video",
                    items = sorted
                )
            )
        }
        val videosUnmatched = videos.filter {
            it.key !in usedKeys && it.durationSeconds > 0 && it.width > 0 && it.height > 0
        }
        val videoByMeta = videosUnmatched.groupBy { "${it.durationSeconds / 2}_${it.width}x${it.height}" }
            .values
            .filter { it.size >= 2 }
        for (bucket in videoByMeta) {
            val sorted = bucket.sortedWith(bestQualityComparator)
            val baseSize = sorted.first().sizeBytes.coerceAtLeast(1L)
            val closeItems = sorted.filter { abs(it.sizeBytes - baseSize).toDouble() / baseSize <= 0.05 }
            if (closeItems.size >= 2) {
                closeItems.forEach { usedKeys.add(it.key) }
                result.add(
                    PotentialDuplicateGroup(
                        groupId = "pot_vid_meta_${closeItems.first().key.hashCode()}_${closeItems.size}",
                        reason = "Same video duration & resolution",
                        fileTypeLabel = "Video",
                        items = closeItems
                    )
                )
            }
        }

        // 2. Audio with matching content fingerprint OR same duration + normalized filename
        val audios = remaining.filter { it.isAudio && it.key !in usedKeys }
        val audioByFp = audios.mapNotNull { item ->
            val fp = partialHashByKey[item.key] ?: return@mapNotNull null
            fp to item
        }.groupBy({ it.first }, { it.second }).values.filter { it.size >= 2 }
        for (groupItems in audioByFp) {
            val sorted = groupItems.sortedWith(bestQualityComparator)
            sorted.forEach { usedKeys.add(it.key) }
            result.add(
                PotentialDuplicateGroup(
                    groupId = "pot_aud_fp_${sorted.first().key.hashCode()}_${sorted.size}",
                    reason = "Matching audio content fingerprint",
                    fileTypeLabel = "Audio",
                    items = sorted
                )
            )
        }
        val audioByMeta = audios.filter { it.key !in usedKeys }
            .groupBy { normalizeBaseFilename(it.displayName) to (it.durationSeconds / 2) }
            .values
            .filter { it.size >= 2 }
        for (bucket in audioByMeta) {
            val sorted = bucket.sortedWith(bestQualityComparator)
            sorted.forEach { usedKeys.add(it.key) }
            result.add(
                PotentialDuplicateGroup(
                    groupId = "pot_aud_meta_${sorted.first().key.hashCode()}_${sorted.size}",
                    reason = "Same track name & duration",
                    fileTypeLabel = "Audio",
                    items = sorted
                )
            )
        }

        // 3. Documents, archives, APKs, and other files with matching normalized name + close size
        val docsAndOther = remaining.filter { !it.isImage && !it.isVideo && !it.isAudio && it.key !in usedKeys }
        val byNormName = docsAndOther.groupBy { normalizeBaseFilename(it.displayName) }
            .values
            .filter { it.size >= 2 }
        for (bucket in byNormName) {
            val sorted = bucket.sortedWith(bestQualityComparator)
            val baseSize = sorted.first().sizeBytes.coerceAtLeast(1L)
            val closeItems = sorted.filter { abs(it.sizeBytes - baseSize).toDouble() / baseSize <= 0.03 }
            if (closeItems.size >= 2) {
                closeItems.forEach { usedKeys.add(it.key) }
                result.add(
                    PotentialDuplicateGroup(
                        groupId = "pot_doc_${closeItems.first().key.hashCode()}_${closeItems.size}",
                        reason = "Matching filename & similar size",
                        fileTypeLabel = closeItems.first().fileTypeLabel,
                        items = closeItems
                    )
                )
            }
        }

        return result.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * Removes deleted item keys from groups and trims groups that now have fewer than 2 copies.
     */
    fun removeDeletedKeys(
        groups: List<DeviceDuplicateGroup>,
        selectedKeys: Set<String>,
        deletedKeys: Set<String>
    ): Pair<List<DeviceDuplicateGroup>, Set<String>> {
        if (deletedKeys.isEmpty()) return groups to selectedKeys
        val updatedGroups = groups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val remainingKeys = updatedGroups.flatMap { g -> g.items.map { it.key } }.toSet()
        val updatedSelected = (selectedKeys - deletedKeys).intersect(remainingKeys)
        return updatedGroups to updatedSelected
    }

    fun removeDeletedKeysAll(
        exactGroups: List<DeviceDuplicateGroup>,
        similarGroups: List<SimilarPhotoGroup>,
        selectedKeys: Set<String>,
        deletedKeys: Set<String>
    ): Triple<List<DeviceDuplicateGroup>, List<SimilarPhotoGroup>, Set<String>> {
        if (deletedKeys.isEmpty()) return Triple(exactGroups, similarGroups, selectedKeys)
        val updatedExact = exactGroups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val updatedSimilar = similarGroups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val remainingKeys = buildSet {
            updatedExact.forEach { g -> g.items.forEach { add(it.key) } }
            updatedSimilar.forEach { g -> g.items.forEach { add(it.key) } }
        }
        val updatedSelected = (selectedKeys - deletedKeys).intersect(remainingKeys)
        return Triple(updatedExact, updatedSimilar, updatedSelected)
    }

    fun removeDeletedKeysFromAllCategories(
        exactGroups: List<DeviceDuplicateGroup>,
        similarGroups: List<SimilarPhotoGroup>,
        potentialGroups: List<PotentialDuplicateGroup>,
        selectedKeys: Set<String>,
        deletedKeys: Set<String>
    ): FullTrimmedDuplicateState {
        if (deletedKeys.isEmpty()) {
            return FullTrimmedDuplicateState(exactGroups, similarGroups, potentialGroups, selectedKeys)
        }
        val updatedExact = exactGroups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val updatedSimilar = similarGroups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val updatedPotential = potentialGroups.mapNotNull { group ->
            val remaining = group.items.filterNot { it.key in deletedKeys }
            if (remaining.size >= 2) group.copy(items = remaining) else null
        }
        val remainingKeys = buildSet {
            updatedExact.forEach { g -> g.items.forEach { add(it.key) } }
            updatedSimilar.forEach { g -> g.items.forEach { add(it.key) } }
            updatedPotential.forEach { g -> g.items.forEach { add(it.key) } }
        }
        val updatedSelected = (selectedKeys - deletedKeys).intersect(remainingKeys)
        return FullTrimmedDuplicateState(updatedExact, updatedSimilar, updatedPotential, updatedSelected)
    }
}

data class FullTrimmedDuplicateState(
    val exactGroups: List<DeviceDuplicateGroup>,
    val similarGroups: List<SimilarPhotoGroup>,
    val potentialGroups: List<PotentialDuplicateGroup>,
    val selectedKeys: Set<String>
)

data class FullDuplicateScanResult(
    val hasSources: Boolean,
    val exactGroups: List<DeviceDuplicateGroup>,
    val similarGroups: List<SimilarPhotoGroup>,
    val potentialGroups: List<PotentialDuplicateGroup> = emptyList()
)

@Singleton
class DeviceDuplicateScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: AppSettingsRepository,
    private val backupFolderDao: BackupFolderDao,
    private val backupTrackedFileDao: BackupTrackedFileDao,
    private val backupHistoryDao: BackupHistoryDao,
    private val cloudFileDao: CloudFileDao,
    private val deviceMediaRepository: DeviceMediaRepository,
    private val localMediaHashCache: LocalMediaHashCache
) {

    suspend fun hasAnySelectedBackupFolders(): Boolean = withContext(Dispatchers.IO) {
        val safFolders = backupFolderDao.getAllFolders().filter {
            it.isEnabled && !CloudHiddenFilter.isHiddenDotEntry(it.displayName)
        }
        val hasGalleryAccess = GalleryPermissionHelper.hasAnyMediaAccess(
            GalleryPermissionHelper.checkPermissionState(context)
        )
        val channelId = settingsRepository.getSnapshot().selectedChannelId
        val hasCloudFiles = channelId != null &&
            cloudFileDao.getAllFilesForChannel(channelId).any { !it.isDeleted }
        safFolders.isNotEmpty() || hasGalleryAccess || deviceMediaRepository.mediaItems.value.isNotEmpty() || hasCloudFiles
    }

    suspend fun scanSelectedBackupFolders(
        onProgress: (scanned: Int, total: Int, fileName: String) -> Unit
    ): Pair<Boolean, List<DeviceDuplicateGroup>> {
        val result = scanExactAndSimilar { _, scanned, total, fileName ->
            onProgress(scanned, total, fileName)
        }
        return result.hasSources to result.exactGroups
    }

    suspend fun scanExactAndSimilar(
        forceRefreshMedia: Boolean = false,
        onProgress: (stage: String, scanned: Int, total: Int, fileName: String) -> Unit
    ): FullDuplicateScanResult = withContext(Dispatchers.IO) {
        val settings = settingsRepository.getSnapshot()
        val safFolders = backupFolderDao.getAllFolders().filter {
            it.isEnabled && !CloudHiddenFilter.isHiddenDotEntry(it.displayName)
        }
        val hasGalleryAccess = GalleryPermissionHelper.hasAnyMediaAccess(
            GalleryPermissionHelper.checkPermissionState(context)
        )

        // Load backup state & cloud files FIRST so cloud-only libraries are never skipped!
        localMediaHashCache.ensureInitialized()
        PerceptualImageHasher.loadPersistentCache(context)
        val channelId = settings.selectedChannelId
        val activeCloudFiles: List<CloudFileEntity> = if (channelId != null) {
            cloudFileDao.getAllFilesForChannel(channelId).filter {
                !it.isDeleted && !CloudHiddenFilter.isHiddenOrBlankImage(it)
            }
        } else {
            emptyList()
        }

        if (safFolders.isEmpty() && !hasGalleryAccess && deviceMediaRepository.mediaItems.value.isEmpty() && activeCloudFiles.isEmpty()) {
            return@withContext FullDuplicateScanResult(
                hasSources = false,
                exactGroups = emptyList(),
                similarGroups = emptyList(),
                potentialGroups = emptyList()
            )
        }

        val backedUpTracked = backupTrackedFileDao.getAllTrackedFiles().filter {
            it.status == BackupFileStatus.BACKED_UP.name
        }

        val backedUpSourceUris = HashSet<String>(backedUpTracked.size)
        val backedUpTrackedHashes = HashSet<String>(backedUpTracked.size)
        val backedUpNameSizeKeys = HashSet<Pair<String, Long>>(backedUpTracked.size)
        for (tracked in backedUpTracked) {
            if (tracked.sourceUri.isNotBlank()) backedUpSourceUris.add(tracked.sourceUri)
            val sha = tracked.sha256Hash.trim().lowercase()
            if (sha.length >= 32) backedUpTrackedHashes.add(sha)
            if (tracked.fileSize > 0L) {
                backedUpNameSizeKeys.add(tracked.fileName.lowercase() to tracked.fileSize)
            }
        }

        val cloudShaSizePairs = HashSet<Pair<Long, String>>(activeCloudFiles.size)
        val cloudRelPathSizePairs = HashSet<Pair<String, Long>>(activeCloudFiles.size)
        val cloudNameSizePairs = HashSet<Pair<String, Long>>(activeCloudFiles.size)
        val cloudSizes = HashSet<Long>(activeCloudFiles.size)
        val cloudCandidates = ArrayList<DeviceDuplicateItem>(activeCloudFiles.size)
        for (cf in activeCloudFiles) {
            if (cf.fileSize > 0L) cloudSizes.add(cf.fileSize)
            val sha = cf.sha256Hash.trim().lowercase()
            if (sha.length >= 32 && cf.fileSize > 0L) {
                cloudShaSizePairs.add(cf.fileSize to sha)
            }
            val rel = cf.relativePath?.trim('/')?.lowercase()
            if (!rel.isNullOrBlank() && cf.fileSize > 0L) {
                cloudRelPathSizePairs.add(rel to cf.fileSize)
            }
            if (cf.fileSize > 0L) {
                cloudNameSizePairs.add(cf.originalFilename.lowercase() to cf.fileSize)
            }
            val previewPath = cf.localCachedPath?.takeIf { File(it).exists() }
                ?: cf.thumbnailLocalPath?.takeIf { File(it).exists() }
            cloudCandidates.add(
                DeviceDuplicateItem(
                    key = "cloud://${cf.internalId}",
                    uriString = previewPath?.let { Uri.fromFile(File(it)).toString() }.orEmpty(),
                    safTreeUri = null,
                    sourceType = DeviceDuplicateSourceType.CLOUD,
                    displayName = cf.originalFilename,
                    folderName = cf.relativePath?.substringBeforeLast('/', "Cloud")?.ifBlank { "Cloud" } ?: "Cloud",
                    dateModifiedMs = cf.uploadTimestamp,
                    sizeBytes = cf.fileSize,
                    mimeType = cf.mimeType,
                    canonicalPathKey = "cloud://${cf.internalId}",
                    width = cf.mediaWidth,
                    height = cf.mediaHeight,
                    isBackedUp = true,
                    cloudInternalId = cf.internalId,
                    durationSeconds = cf.durationSeconds,
                    sha256Hint = sha.takeIf { it.length >= 32 },
                    localFilePath = cf.localCachedPath?.takeIf { File(it).exists() },
                    thumbnailPath = cf.thumbnailLocalPath?.takeIf { File(it).exists() }
                )
            )
        }

        val candidates = mutableListOf<DeviceDuplicateItem>()
        val cacheKeyByItemKey = HashMap<String, String>()

        // 1. Collect ALL accessible MediaStore items (backed-up AND non-backed-up) without bucket exclusion
        if (hasGalleryAccess) {
            if (forceRefreshMedia || deviceMediaRepository.mediaItems.value.isEmpty()) {
                deviceMediaRepository.refresh()
            }
            val allMedia = deviceMediaRepository.mediaItems.value
            val cachedByUri = if (cloudSizes.isNotEmpty()) {
                localMediaHashCache.resolveCandidateHashes(allMedia, cloudSizes)
            } else {
                emptyMap()
            }

            for (item in allMedia) {
                coroutineContext.ensureActive()
                if (CloudHiddenFilter.isHiddenDotEntry(item.displayName, item.relativePath)) continue
                val modifiedMs = when {
                    item.dateModifiedSec > 0L -> item.dateModifiedSec * 1000L
                    item.dateTakenMs > 0L -> item.dateTakenMs
                    item.dateAddedSec > 0L -> item.dateAddedSec * 1000L
                    else -> 0L
                }
                val rel = item.relativePath?.trim('/')?.takeIf { it.isNotBlank() }
                val canonical = if (rel != null) "${rel.lowercase()}/${item.displayName.lowercase()}" else null
                val cacheKey = "${item.uniqueKey}|${item.sizeBytes}|${item.dateModifiedSec}"
                cacheKeyByItemKey[item.contentUriString] = cacheKey

                val cachedSha = (cachedByUri[item.uniqueKey]
                    ?: localMediaHashCache.getCachedSnapshotByKey(cacheKey))
                    ?.trim()?.lowercase()
                val backedUp = item.contentUriString in backedUpSourceUris ||
                    (cachedSha != null && ((item.sizeBytes to cachedSha) in cloudShaSizePairs || cachedSha in backedUpTrackedHashes)) ||
                    (canonical != null && (canonical to item.sizeBytes) in cloudRelPathSizePairs) ||
                    (item.displayName.lowercase() to item.sizeBytes) in backedUpNameSizeKeys ||
                    (item.displayName.lowercase() to item.sizeBytes) in cloudNameSizePairs

                candidates.add(
                    DeviceDuplicateItem(
                        key = item.contentUriString,
                        uriString = item.contentUriString,
                        safTreeUri = null,
                        sourceType = DeviceDuplicateSourceType.MEDIASTORE,
                        displayName = item.displayName,
                        folderName = item.bucketName.ifBlank { "Media" },
                        dateModifiedMs = modifiedMs,
                        sizeBytes = item.sizeBytes,
                        mimeType = item.mimeType,
                        canonicalPathKey = canonical,
                        width = item.width,
                        height = item.height,
                        isBackedUp = backedUp,
                        durationSeconds = (item.durationMs / 1000L).toInt().coerceAtLeast(0),
                        sha256Hint = cachedSha
                    )
                )
            }
        }

        // 2. Collect files from enabled SAF folders
        val safRaw = mutableListOf<DeviceDuplicateItem>()
        for (folderConfig in safFolders) {
            coroutineContext.ensureActive()
            val treeUri = runCatching { Uri.parse(folderConfig.treeUri) }.getOrNull() ?: continue
            val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            if (BackupEngine.checkRestrictedSafDocumentId(rootDocId) != null) continue
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri) ?: continue
            if (!rootDoc.exists() || !rootDoc.canRead()) continue

            collectSafCandidatesFast(
                treeUri = treeUri,
                rootDoc = rootDoc,
                treeUriStr = folderConfig.treeUri,
                rootDisplayName = folderConfig.displayName,
                out = safRaw
            )
        }
        for (safItem in safRaw) {
            val cacheKey = "${safItem.key}|${safItem.sizeBytes}|${safItem.dateModifiedMs}"
            cacheKeyByItemKey[safItem.key] = cacheKey
            val cachedSha = localMediaHashCache.getCachedSnapshotByKey(cacheKey)?.trim()?.lowercase()
            val backedUp = safItem.uriString in backedUpSourceUris ||
                (cachedSha != null && ((safItem.sizeBytes to cachedSha) in cloudShaSizePairs || cachedSha in backedUpTrackedHashes)) ||
                (safItem.canonicalPathKey != null && (safItem.canonicalPathKey to safItem.sizeBytes) in cloudRelPathSizePairs) ||
                (safItem.displayName.lowercase() to safItem.sizeBytes) in backedUpNameSizeKeys ||
                (safItem.displayName.lowercase() to safItem.sizeBytes) in cloudNameSizePairs
            candidates.add(
                if (backedUp) safItem.copy(isBackedUp = true, sha256Hint = cachedSha)
                else safItem.copy(sha256Hint = cachedSha)
            )
        }

        // Stage 1: Unified cross-storage exact SHA-256 duplicate detection
        // (detects phone↔vault, phone↔phone, AND vault↔vault in a single size-pre-filtered pass).
        val newlyComputedHashes = ConcurrentHashMap<String, String>()
        val unifiedCandidates = candidates + cloudCandidates
        val unifiedExactRaw = DeviceDuplicateLogic.findExactDuplicatesFromCandidates(
            candidates = unifiedCandidates,
            hashProvider = { candidate ->
                coroutineContext.ensureActive()
                if (candidate.isCloud) {
                    val hint = candidate.sha256Hint?.trim()?.lowercase()
                    if (DeviceDuplicateLogic.isValidSha256Hex(hint) || (hint != null && hint.length >= 32)) {
                        hint
                    } else {
                        candidate.localFilePath?.let { path ->
                            val f = File(path)
                            if (f.exists() && f.length() > 0L) {
                                runCatching { f.inputStream().use { HashUtils.sha256(it) } }
                                    .getOrNull()?.trim()?.lowercase()
                            } else null
                        }
                    }
                } else {
                    val cacheKey = cacheKeyByItemKey[candidate.key]
                        ?: "${candidate.key}|${candidate.sizeBytes}|${candidate.dateModifiedMs}"
                    val cached = (localMediaHashCache.getCachedSnapshotByKey(cacheKey)
                        ?: candidate.sha256Hint)?.trim()?.lowercase()
                    if (DeviceDuplicateLogic.isValidSha256Hex(cached)) {
                        cached
                    } else {
                        val computed = runCatching {
                            context.contentResolver.openInputStream(Uri.parse(candidate.uriString))?.use { stream ->
                                HashUtils.sha256(stream)
                            }
                        }.getOrNull()?.trim()?.lowercase()
                        if (DeviceDuplicateLogic.isValidSha256Hex(computed)) {
                            newlyComputedHashes[cacheKey] = computed!!
                            computed
                        } else {
                            null
                        }
                    }
                }
            },
            onProgress = { scanned, total, fileName ->
                onProgress("Checking cross-storage SHA-256 duplicates…", scanned, total, fileName)
            }
        )

        if (newlyComputedHashes.isNotEmpty()) {
            localMediaHashCache.putHashesAndPersist(newlyComputedHashes)
        }

        val exactGroups = unifiedExactRaw.map { group ->
            val sha = group.sha256Hash.trim().lowercase()
            val hasCloudCopy = group.items.any { it.isCloud }
            val shaBackedUp = hasCloudCopy || (group.fileSize to sha) in cloudShaSizePairs || sha in backedUpTrackedHashes
            if (shaBackedUp) {
                group.copy(items = group.items.map { if (it.isBackedUp || it.isCloud) it else it.copy(isBackedUp = true) })
            } else {
                group
            }
        }.sortedWith(
            compareByDescending<DeviceDuplicateGroup> { it.reclaimableBytes }
                .thenByDescending { it.fileSize }
        )

        // Stage 2: Unified cross-storage visually similar photos (>= 80%)
        val cloudImageCandidates = cloudCandidates.filter {
            it.isImage && (!it.localFilePath.isNullOrBlank() || !it.thumbnailPath.isNullOrBlank())
        }
        val similarGroups = DeviceDuplicateLogic.findSimilarPhotoGroupsFromCandidates(
            candidates = candidates + cloudImageCandidates,
            exactGroups = exactGroups,
            fingerprintProvider = { candidate ->
                coroutineContext.ensureActive()
                if (candidate.isCloud) {
                    val file = candidate.localFilePath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                        ?: candidate.thumbnailPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                        ?: return@findSimilarPhotoGroupsFromCandidates null
                    PerceptualImageHasher.computeFingerprintFromFile(
                        file = file,
                        knownWidth = candidate.width,
                        knownHeight = candidate.height
                    )
                } else {
                    PerceptualImageHasher.computeFingerprintFromUri(
                        context = context,
                        uriString = candidate.uriString,
                        sizeBytes = candidate.sizeBytes,
                        dateModifiedMs = candidate.dateModifiedMs,
                        knownWidth = candidate.width,
                        knownHeight = candidate.height
                    )
                }
            },
            onProgress = { scanned, total, fileName ->
                onProgress("Analyzing visually similar photos…", scanned, total, fileName)
            }
        ).sortedWith(
            compareByDescending<SimilarPhotoGroup> { it.averageSimilarityPercent }
                .thenByDescending { it.items.size }
                .thenByDescending { it.reclaimableBytes }
        )

        PerceptualImageHasher.savePersistentCache(context)

        // Stage 3: Unified cross-storage potential / possible duplicates (including unhashed legacy cloud files)
        onProgress("Checking video, audio, documents & legacy cloud files…", 0, 1, "")
        val partialHashes = ConcurrentHashMap<String, String>()
        val mediaForPartial = unifiedCandidates.filter {
            (it.isVideo || it.isAudio) && it.sizeBytes > 0L
        }
        val partialSemaphore = Semaphore(4)
        coroutineScope {
            mediaForPartial.map { item ->
                async {
                    partialSemaphore.withPermit {
                        coroutineContext.ensureActive()
                        val localFile = item.localFilePath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                        val fp = if (localFile != null) {
                            DeviceDuplicateLogic.computePartialContentFingerprint(localFile)
                        } else if (item.sourceType != DeviceDuplicateSourceType.CLOUD && item.uriString.isNotBlank()) {
                            DeviceDuplicateLogic.computePartialContentFingerprintFromUri(context, item.uriString)
                        } else {
                            null
                        }
                        if (!fp.isNullOrBlank()) {
                            partialHashes[item.key] = fp
                        }
                    }
                }
            }.awaitAll()
        }
        val heuristicPotentialGroups = DeviceDuplicateLogic.findPotentialDuplicates(
            candidates = unifiedCandidates,
            exactGroups = exactGroups,
            similarGroups = similarGroups,
            partialHashByKey = partialHashes
        )
        val alreadyGroupedKeys = heuristicPotentialGroups.flatMapTo(HashSet()) { g -> g.items.map { it.key } }
        val legacyPotentialGroups = DeviceDuplicateLogic.findUnhashedLegacyPotentialGroups(
            allCandidates = unifiedCandidates,
            exactGroups = exactGroups,
            alreadyGroupedKeys = alreadyGroupedKeys
        )
        val potentialGroups = (heuristicPotentialGroups + legacyPotentialGroups)
            .sortedByDescending { it.reclaimableBytes }

        FullDuplicateScanResult(
            hasSources = true,
            exactGroups = exactGroups,
            similarGroups = similarGroups,
            potentialGroups = potentialGroups
        )
    }

    /**
     * Deletes selected SAF duplicate copies locally ONLY (never deletes Telegram cloud copies).
     * Returns deleted keys mapped to freed bytes.
     */
    suspend fun deleteSafDuplicateItems(
        items: List<DeviceDuplicateItem>
    ): Pair<Set<String>, Long> = withContext(Dispatchers.IO) {
        val deletedKeys = LinkedHashSet<String>()
        var freedBytes = 0L
        for (item in items) {
            if (item.sourceType != DeviceDuplicateSourceType.SAF) continue
            val uri = runCatching { Uri.parse(item.uriString) }.getOrNull() ?: continue
            val removed = runCatching {
                DocumentsContract.deleteDocument(context.contentResolver, uri)
            }.getOrElse {
                runCatching { DocumentFile.fromSingleUri(context, uri)?.delete() == true }.getOrDefault(false)
            }
            if (removed) {
                deletedKeys.add(item.key)
                freedBytes += item.sizeBytes
                val tracked = backupTrackedFileDao.findBySourceUri(item.uriString)
                if (tracked != null) {
                    backupTrackedFileDao.upsert(
                        tracked.copy(
                            status = BackupFileStatus.LOCAL_DELETED.name,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                }
                backupHistoryDao.insert(
                    BackupHistoryEntity(
                        historyId = UUID.randomUUID().toString(),
                        eventType = BackupEventType.LOCAL_DELETED.name,
                        fileName = item.displayName,
                        relativePath = "${item.folderName}/${item.displayName}",
                        fileSize = item.sizeBytes,
                        status = "INFO",
                        detail = "Deleted local duplicate copy (cloud backup untouched)"
                    )
                )
            }
        }
        deletedKeys to freedBytes
    }

    private suspend fun collectSafCandidatesFast(
        treeUri: Uri,
        rootDoc: DocumentFile,
        treeUriStr: String,
        rootDisplayName: String,
        out: MutableList<DeviceDuplicateItem>
    ) {
        val rootDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
        if (rootDocId == null) {
            collectSafWithDocumentFile(rootDoc, treeUriStr, rootDisplayName, out)
            return
        }

        val queue = ArrayDeque<Pair<String, List<String>>>()
        queue.add(rootDocId to listOf(rootDisplayName))

        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        var anyQuerySucceeded = false
        while (queue.isNotEmpty()) {
            coroutineContext.ensureActive()
            val (docId, currentSegments) = queue.removeFirst()
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
            val queryOk = runCatching {
                context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                    anyQuerySucceeded = true
                    val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    val sizeIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                    val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                    while (cursor.moveToNext()) {
                        coroutineContext.ensureActive()
                        val childId = if (idIdx >= 0) cursor.getString(idIdx) else continue
                        val childName = (if (nameIdx >= 0) cursor.getString(nameIdx) else null) ?: continue
                        val rawMime = if (mimeIdx >= 0) cursor.getString(mimeIdx) else null
                        val fileSize = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 0L
                        val lastMod = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else 0L

                        if (CloudHiddenFilter.isHiddenDotEntry(childName)) continue
                        val isDir = rawMime == DocumentsContract.Document.MIME_TYPE_DIR
                        if (isDir) {
                            queue.add(childId to (currentSegments + childName))
                        } else if (fileSize > 0L) {
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            val mime = resolveMime(childName, rawMime)
                            val subPath = childId.substringAfter(':', "").trim('/').lowercase().takeIf { it.isNotBlank() }
                            out.add(
                                DeviceDuplicateItem(
                                    key = fileUri.toString(),
                                    uriString = fileUri.toString(),
                                    safTreeUri = treeUriStr,
                                    sourceType = DeviceDuplicateSourceType.SAF,
                                    displayName = childName,
                                    folderName = currentSegments.joinToString("/"),
                                    dateModifiedMs = lastMod,
                                    sizeBytes = fileSize,
                                    mimeType = mime,
                                    canonicalPathKey = subPath
                                )
                            )
                        }
                    }
                }
            }.isSuccess

            if (!queryOk && !anyQuerySucceeded) {
                collectSafWithDocumentFile(rootDoc, treeUriStr, rootDisplayName, out)
                return
            }
        }
    }

    private suspend fun collectSafWithDocumentFile(
        dir: DocumentFile,
        treeUriStr: String,
        folderLabel: String,
        out: MutableList<DeviceDuplicateItem>
    ) {
        if (!dir.canRead()) return
        val children = runCatching { dir.listFiles() }.getOrElse { emptyArray() }
        for (child in children) {
            coroutineContext.ensureActive()
            val name = child.name ?: continue
            if (CloudHiddenFilter.isHiddenDotEntry(name)) continue
            if (child.isDirectory) {
                collectSafWithDocumentFile(child, treeUriStr, "$folderLabel/$name", out)
            } else if (child.isFile) {
                val size = child.length()
                if (size <= 0L) continue
                val subPath = runCatching { DocumentsContract.getDocumentId(child.uri) }.getOrNull()
                    ?.substringAfter(':', "")?.trim('/')?.lowercase()?.takeIf { it.isNotBlank() }
                out.add(
                    DeviceDuplicateItem(
                        key = child.uri.toString(),
                        uriString = child.uri.toString(),
                        safTreeUri = treeUriStr,
                        sourceType = DeviceDuplicateSourceType.SAF,
                        displayName = name,
                        folderName = folderLabel,
                        dateModifiedMs = child.lastModified(),
                        sizeBytes = size,
                        mimeType = resolveMime(name, child.type),
                        canonicalPathKey = subPath
                    )
                )
            }
        }
    }

    private fun resolveMime(fileName: String, rawMime: String?): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val extMime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        return when {
            !extMime.isNullOrBlank() && (rawMime.isNullOrBlank() || rawMime == "application/octet-stream") -> extMime
            !rawMime.isNullOrBlank() -> rawMime
            !extMime.isNullOrBlank() -> extMime
            else -> "application/octet-stream"
        }
    }
}
