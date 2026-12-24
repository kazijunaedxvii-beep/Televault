package com.example.backup

import android.content.Context
import android.os.StatFs
import androidx.compose.runtime.Immutable
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.CloudFileDao
import com.example.database.CloudFileEntity
import com.example.database.CloudFileFingerprintDao
import com.example.database.CloudFileFingerprintEntity
import com.example.database.FingerprintStatus
import com.example.storage.StorageRepository
import com.example.telegram.TdLibRateLimitParser
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

enum class CloudDuplicateMediaFilter(val label: String) {
    ALL("All"),
    PHOTOS("Photos"),
    VIDEOS("Videos"),
    AUDIO("Audio"),
    DOCUMENTS("Documents")
}

enum class CloudDuplicateMatchKind {
    EXACT,
    SIMILAR
}

enum class CloudDuplicateScanPhase {
    IDLE,
    SCANNING,
    PAUSED,
    WAITING_FOR_WIFI,
    COMPLETED,
    CANCELLED,
    ERROR
}

@Immutable
data class CloudDuplicateEntry(
    val internalId: String,
    val logicalKey: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val uploadTimestamp: Long,
    val telegramChannelId: Long,
    val telegramMessageId: Long,
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Int = 0,
    val thumbnailLocalPath: String? = null,
    val localCachedPath: String? = null,
    val sha256Hash: String = "",
    val mediaFilter: CloudDuplicateMediaFilter,
    val isSplitArchive: Boolean = false,
    val splitPartCount: Int = 1,
    val splitPartIds: List<String> = emptyList(),
    val folderLabel: String = "Cloud Vault"
) {
    val pixelCount: Long
        get() = if (width > 0 && height > 0) width.toLong() * height.toLong() else 0L

    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}×${height}" else ""

    val allIdsToDelete: List<String>
        get() = if (splitPartIds.isNotEmpty()) splitPartIds else listOf(internalId)
}

@Immutable
data class CloudDuplicateGroup(
    val groupId: String,
    val matchKind: CloudDuplicateMatchKind,
    val mediaFilter: CloudDuplicateMediaFilter,
    val reason: String,
    val similarityPercent: Int,
    val sha256Hash: String = "",
    val items: List<CloudDuplicateEntry>
) {
    val extraCount: Int
        get() = (items.size - 1).coerceAtLeast(0)

    val reclaimableBytes: Long
        get() = if (items.size <= 1) 0L else items.drop(1).sumOf { it.sizeBytes }
}

@Immutable
data class CloudDuplicateDeleteSummary(
    val deletedIds: List<String> = emptyList(),
    val freedBytes: Long = 0L,
    val failedItems: Map<String, String> = emptyMap(),
    val skippedSharedMessageIds: List<String> = emptyList(),
    val protectedLastCopyIds: List<String> = emptyList()
)

@Immutable
data class CloudDuplicateScanState(
    val phase: CloudDuplicateScanPhase = CloudDuplicateScanPhase.IDLE,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val skippedCachedCount: Int = 0,
    val downloadedForHashCount: Int = 0,
    val failedFingerprintCount: Int = 0,
    val currentFileName: String = "",
    val stageLabel: String = "",
    val wifiOnly: Boolean = true,
    val exactGroups: List<CloudDuplicateGroup> = emptyList(),
    val similarGroups: List<CloudDuplicateGroup> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val isDeleting: Boolean = false,
    val lastDeleteSummary: CloudDuplicateDeleteSummary? = null,
    val errorMessage: String? = null,
    val lastCompletedAt: Long = 0L
) {
    val exactExtraCount: Int get() = exactGroups.sumOf { it.extraCount }
    val similarExtraCount: Int get() = similarGroups.sumOf { it.extraCount }
    val exactReclaimableBytes: Long get() = exactGroups.sumOf { it.reclaimableBytes }
    val similarReclaimableBytes: Long get() = similarGroups.sumOf { it.reclaimableBytes }
    val totalReclaimableBytes: Long get() = exactReclaimableBytes + similarReclaimableBytes

    val selectedEntries: List<CloudDuplicateEntry>
        get() {
            val out = LinkedHashMap<String, CloudDuplicateEntry>()
            for (group in exactGroups + similarGroups) {
                for (item in group.items) {
                    if (item.internalId in selectedIds) out.putIfAbsent(item.internalId, item)
                }
            }
            return out.values.toList()
        }

    val selectedCount: Int get() = selectedEntries.size
    val selectedBytes: Long get() = selectedEntries.sumOf { it.sizeBytes }
}

data class SafeCloudDeletionPlan(
    val deletableEntities: List<CloudFileEntity>,
    val unsharedMessageIdsToDelete: List<Long>,
    val skippedSharedMessageIds: List<String>,
    val protectedLastCopyIds: List<String>
)

/**
 * Pure-Kotlin cloud duplicate grouping & safety planner.
 * Strictly operates on cloud-backed entries and never touches device-only files.
 */
object CloudDuplicateLogic {

    fun classifyMediaFilter(mimeType: String, filename: String): CloudDuplicateMediaFilter = when {
        CloudHiddenFilter.isImageMimeOrExtension(mimeType, filename) -> CloudDuplicateMediaFilter.PHOTOS
        CloudHiddenFilter.isVideoMimeOrExtension(mimeType, filename) -> CloudDuplicateMediaFilter.VIDEOS
        CloudHiddenFilter.isAudioMimeOrExtension(mimeType, filename) -> CloudDuplicateMediaFilter.AUDIO
        else -> CloudDuplicateMediaFilter.DOCUMENTS
    }

    fun isBackedUpCloudFile(entity: CloudFileEntity, channelId: Long? = null): Boolean {
        if (entity.isDeleted) return false
        if (entity.telegramChannelId == 0L || entity.telegramMessageId <= 0L) return false
        if (channelId != null && entity.telegramChannelId != channelId) return false
        return true
    }

    fun buildBestOrderComparator(): Comparator<CloudDuplicateEntry> = compareByDescending<CloudDuplicateEntry> {
        it.pixelCount
    }.thenByDescending {
        it.sizeBytes
    }.thenBy {
        it.uploadTimestamp
    }.thenBy {
        it.internalId
    }

    /**
     * Checks whether a cached fingerprint is still valid for the given cloud file metadata.
     */
    fun isFingerprintFresh(
        file: CloudFileEntity,
        cached: CloudFileFingerprintEntity?,
        isSplitPart: Boolean = false
    ): Boolean {
        if (cached == null) return false
        if (cached.status != FingerprintStatus.OK.name) return false
        if (cached.fingerprintVersion != MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION) return false
        if (!isSplitPart && cached.fileSize != file.fileSize) return false
        if (cached.versionNumber != file.versionNumber) return false
        if (!isSplitPart && file.sha256Hash.isNotBlank() && cached.sha256Hash.isNotBlank() &&
            !file.sha256Hash.equals(cached.sha256Hash, ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    fun toLogicalEntries(
        files: List<CloudFileEntity>,
        channelId: Long? = null
    ): List<LogicalCloudFileGroup<CloudFileEntity>> {
        val cloudOnly = files.filter { isBackedUpCloudFile(it, channelId) }
        return SplitFileHashHelper.groupLogicalFiles(
            items = cloudOnly,
            idProvider = { it.internalId },
            filenameProvider = { it.originalFilename },
            pathKeyProvider = { it.relativePath ?: it.folderId ?: "" },
            sizeProvider = { it.fileSize }
        )
    }

    private fun LogicalCloudFileGroup<CloudFileEntity>.toEntry(resolvedSha: String): CloudDuplicateEntry {
        val primary = primaryItem
        val firstName = if (isSplit) baseFilename else primary.originalFilename
        val media = classifyMediaFilter(primary.mimeType, firstName)
        return CloudDuplicateEntry(
            internalId = primary.internalId,
            logicalKey = logicalKey,
            displayName = firstName,
            mimeType = primary.mimeType,
            sizeBytes = totalSizeBytes,
            uploadTimestamp = parts.minOfOrNull { it.second.uploadTimestamp } ?: primary.uploadTimestamp,
            telegramChannelId = primary.telegramChannelId,
            telegramMessageId = primary.telegramMessageId,
            width = primary.mediaWidth,
            height = primary.mediaHeight,
            durationSeconds = primary.durationSeconds,
            thumbnailLocalPath = primary.thumbnailLocalPath,
            localCachedPath = primary.localCachedPath,
            sha256Hash = resolvedSha,
            mediaFilter = media,
            isSplitArchive = isSplit,
            splitPartCount = partCount,
            splitPartIds = parts.map { it.second.internalId },
            folderLabel = primary.relativePath?.substringBeforeLast('/')?.takeIf { it.isNotBlank() } ?: "Cloud Vault"
        )
    }

    /**
     * Builds EXACT duplicate groups strictly by matching total byte size first,
     * then matching verified full-file SHA-256 hash (including rejoined split archives).
     */
    fun buildExactGroups(
        files: List<CloudFileEntity>,
        fingerprintsById: Map<String, CloudFileFingerprintEntity>,
        channelId: Long? = null
    ): List<CloudDuplicateGroup> {
        val logicalGroups = toLogicalEntries(files, channelId)
        val bySize = logicalGroups.groupBy { it.totalSizeBytes }.filterKeys { it > 0L }
        val result = ArrayList<CloudDuplicateGroup>()
        val bestOrder = buildBestOrderComparator()

        for ((size, sameSizeCandidates) in bySize) {
            if (sameSizeCandidates.size < 2) continue
            val byHash = LinkedHashMap<String, MutableList<CloudDuplicateEntry>>()
            for (logical in sameSizeCandidates) {
                val fp = fingerprintsById[logical.primaryItem.internalId]
                val sha = when {
                    logical.isSplit -> fp?.sha256Hash.orEmpty()
                    !fp?.sha256Hash.isNullOrBlank() -> fp!!.sha256Hash
                    else -> logical.primaryItem.sha256Hash
                }.trim().lowercase()
                if (sha.isBlank()) continue
                byHash.getOrPut(sha) { ArrayList() }.add(logical.toEntry(sha))
            }

            for ((sha, entries) in byHash) {
                if (entries.size < 2) continue
                val sorted = entries.sortedWith(bestOrder)
                val primaryMedia = sorted.first().mediaFilter
                val hasSplit = sorted.any { it.isSplitArchive }
                result.add(
                    CloudDuplicateGroup(
                        groupId = "exact_${sha}_$size",
                        matchKind = CloudDuplicateMatchKind.EXACT,
                        mediaFilter = primaryMedia,
                        reason = if (hasSplit) "Exact SHA-256 (rejoined split)" else "Exact SHA-256 match",
                        similarityPercent = 100,
                        sha256Hash = sha,
                        items = sorted
                    )
                )
            }
        }

        return result.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * Builds SIMILAR groups strictly separated from Exact matches:
     * - Photos: PerceptualImageHasher (pHash + dHash + normalized gradient + aspect guard)
     * - Videos: duration tolerance + sampled perceptual frame hashes
     * - Audio: Chromaprint-style acoustic chroma delta sub-fingerprints
     * - Documents: normalized extracted text SimHash + 3-gram shingle Jaccard similarity
     */
    fun buildSimilarGroups(
        files: List<CloudFileEntity>,
        fingerprintsById: Map<String, CloudFileFingerprintEntity>,
        exactGroups: List<CloudDuplicateGroup> = emptyList(),
        channelId: Long? = null
    ): List<CloudDuplicateGroup> {
        val logicalGroups = toLogicalEntries(files, channelId)
        val exactGroupByItemId = HashMap<String, String>()
        for (eg in exactGroups) {
            for (item in eg.items) exactGroupByItemId[item.internalId] = eg.groupId
        }

        // Exclude non-best exact duplicates from similar clustering so users don't get noisy cross-cards
        val representativeLogical = logicalGroups.filter { lg ->
            val egId = exactGroupByItemId[lg.primaryItem.internalId] ?: return@filter true
            exactGroups.find { it.groupId == egId }?.items?.firstOrNull()?.internalId == lg.primaryItem.internalId
        }

        val candidatesByType = representativeLogical
            .filter { !it.isSplit }
            .groupBy { classifyMediaFilter(it.primaryItem.mimeType, it.primaryItem.originalFilename) }

        val out = ArrayList<CloudDuplicateGroup>()
        val bestOrder = buildBestOrderComparator()

        for ((mediaType, groupList) in candidatesByType) {
            val fingerprinted = groupList.mapNotNull { lg ->
                val fp = fingerprintsById[lg.primaryItem.internalId] ?: return@mapNotNull null
                if (fp.status != FingerprintStatus.OK.name) return@mapNotNull null
                val hasFeature = when (mediaType) {
                    CloudDuplicateMediaFilter.PHOTOS -> fp.photoPHash != null && fp.photoDHash != null && fp.photoNormHash != null
                    CloudDuplicateMediaFilter.VIDEOS -> !fp.videoFrameHashes.isNullOrBlank()
                    CloudDuplicateMediaFilter.AUDIO -> !fp.audioChromaprint.isNullOrBlank()
                    CloudDuplicateMediaFilter.DOCUMENTS -> fp.docSimHash != null
                    CloudDuplicateMediaFilter.ALL -> false
                }
                if (!hasFeature) null else (lg to fp)
            }
            if (fingerprinted.size < 2) continue

            val n = fingerprinted.size
            val parent = IntArray(n) { it }
            val edgeScores = HashMap<Long, Int>()

            fun find(x: Int): Int {
                var r = x
                while (parent[r] != r) r = parent[r]
                var cur = x
                while (parent[cur] != r) {
                    val next = parent[cur]
                    parent[cur] = r
                    cur = next
                }
                return r
            }

            fun union(a: Int, b: Int) {
                val ra = find(a)
                val rb = find(b)
                if (ra != rb) parent[ra] = rb
            }

            for (i in 0 until n) {
                val (lgA, fpA) = fingerprinted[i]
                for (j in i + 1 until n) {
                    val (lgB, fpB) = fingerprinted[j]
                    val simPct: Int? = when (mediaType) {
                        CloudDuplicateMediaFilter.PHOTOS -> {
                            val pA = PerceptualFingerprint(
                                pHash = fpA.photoPHash!!,
                                dHash = fpA.photoDHash!!,
                                normHash = fpA.photoNormHash!!,
                                aspectRatio = fpA.photoAspectRatio,
                                widthPx = fpA.photoWidth,
                                heightPx = fpA.photoHeight
                            )
                            val pB = PerceptualFingerprint(
                                pHash = fpB.photoPHash!!,
                                dHash = fpB.photoDHash!!,
                                normHash = fpB.photoNormHash!!,
                                aspectRatio = fpB.photoAspectRatio,
                                widthPx = fpB.photoWidth,
                                heightPx = fpB.photoHeight
                            )
                            PerceptualImageHasher.compare(pA, pB).takeIf { it.isSimilar }?.similarityPercent
                        }

                        CloudDuplicateMediaFilter.VIDEOS -> {
                            MediaContentFingerprinter.compareVideoFingerprints(
                                durationASec = fpA.videoDurationSec,
                                frameHashesA = MediaContentFingerprinter.decodeFrameHashes(fpA.videoFrameHashes),
                                durationBSec = fpB.videoDurationSec,
                                frameHashesB = MediaContentFingerprinter.decodeFrameHashes(fpB.videoFrameHashes)
                            )
                        }

                        CloudDuplicateMediaFilter.AUDIO -> {
                            MediaContentFingerprinter.compareAudioFingerprints(
                                fpA = fpA.audioChromaprint,
                                durationASec = fpA.audioDurationSec,
                                fpB = fpB.audioChromaprint,
                                durationBSec = fpB.audioDurationSec
                            )
                        }

                        CloudDuplicateMediaFilter.DOCUMENTS -> {
                            MediaContentFingerprinter.compareDocumentFingerprints(
                                simHashA = fpA.docSimHash,
                                tokenSigA = fpA.docTokenSignature,
                                charCountA = fpA.docCharCount,
                                simHashB = fpB.docSimHash,
                                tokenSigB = fpB.docTokenSignature,
                                charCountB = fpB.docCharCount
                            )
                        }

                        CloudDuplicateMediaFilter.ALL -> null
                    }
                    if (simPct != null) {
                        union(i, j)
                        val key = (minOf(i, j).toLong() shl 32) or (maxOf(i, j).toLong() and 0xFFFF_FFFFL)
                        edgeScores[key] = simPct
                    }
                }
            }

            val clusters = HashMap<Int, MutableList<Int>>()
            for (i in 0 until n) clusters.getOrPut(find(i)) { ArrayList() }.add(i)

            val reasonLabel = when (mediaType) {
                CloudDuplicateMediaFilter.PHOTOS -> "Similar photo (perceptual hash)"
                CloudDuplicateMediaFilter.VIDEOS -> "Similar video (duration + frames)"
                CloudDuplicateMediaFilter.AUDIO -> "Similar audio (chroma fingerprint)"
                CloudDuplicateMediaFilter.DOCUMENTS -> "Similar document (normalized text)"
                CloudDuplicateMediaFilter.ALL -> "Similar"
            }

            for (members in clusters.values) {
                if (members.size < 2) continue
                var scoreSum = 0
                var scoreCount = 0
                for (aIdx in members.indices) {
                    for (bIdx in aIdx + 1 until members.size) {
                        val a = members[aIdx]
                        val b = members[bIdx]
                        val key = (minOf(a, b).toLong() shl 32) or (maxOf(a, b).toLong() and 0xFFFF_FFFFL)
                        edgeScores[key]?.let {
                            scoreSum += it
                            scoreCount++
                        }
                    }
                }
                val avgSim = if (scoreCount > 0) (scoreSum / scoreCount).coerceIn(70, 99) else 85
                val entries = members.map { idx ->
                    val (lg, fp) = fingerprinted[idx]
                    val sha = fp.sha256Hash.ifBlank { lg.primaryItem.sha256Hash }
                    lg.toEntry(sha).let { e ->
                        if (e.width <= 0 && fp.photoWidth > 0) e.copy(width = fp.photoWidth, height = fp.photoHeight) else e
                    }
                }.sortedWith(bestOrder)

                val stableId = "sim_${mediaType.name.lowercase()}_${entries.map { it.internalId }.sorted().joinToString("_").hashCode().toUInt().toString(16)}"
                out.add(
                    CloudDuplicateGroup(
                        groupId = stableId,
                        matchKind = CloudDuplicateMatchKind.SIMILAR,
                        mediaFilter = mediaType,
                        reason = reasonLabel,
                        similarityPercent = avgSim,
                        items = entries
                    )
                )
            }
        }

        return out.sortedWith(compareByDescending<CloudDuplicateGroup> { it.similarityPercent }.thenByDescending { it.reclaimableBytes })
    }

    /**
     * Enforces all permanent-deletion safety rules:
     * 1. Always keeps at least one copy in every duplicate group.
     * 2. Never schedules deletion of a Telegram message that is also referenced by any kept row.
     */
    fun planSafeDeletion(
        selectedEntryIds: Set<String>,
        allGroups: List<CloudDuplicateGroup>,
        allActiveChannelFiles: List<CloudFileEntity>
    ): SafeCloudDeletionPlan {
        if (selectedEntryIds.isEmpty()) {
            return SafeCloudDeletionPlan(emptyList(), emptyList(), emptyList(), emptyList())
        }

        val protectedLastCopy = LinkedHashSet<String>()
        val allowedEntryIds = LinkedHashSet<String>(selectedEntryIds)
        val expandedSelectedFileIds = LinkedHashSet<String>()

        for (group in allGroups) {
            val selectedInGroup = group.items.filter { it.internalId in allowedEntryIds }
            if (selectedInGroup.isEmpty()) continue
            if (selectedInGroup.size >= group.items.size) {
                // Keep the best-ranked item (index 0) and forbid deleting the last copy
                val keepItem = group.items.first()
                allowedEntryIds.remove(keepItem.internalId)
                protectedLastCopy.add(keepItem.internalId)
            }
        }

        for (group in allGroups) {
            for (item in group.items) {
                if (item.internalId in allowedEntryIds) {
                    expandedSelectedFileIds.addAll(item.allIdsToDelete)
                }
            }
        }
        // Fallback if a selected ID was outside current group list
        if (expandedSelectedFileIds.isEmpty()) {
            expandedSelectedFileIds.addAll(allowedEntryIds)
        }

        val activeById = allActiveChannelFiles.filter { !it.isDeleted }.associateBy { it.internalId }
        val deletableEntities = expandedSelectedFileIds.mapNotNull { activeById[it] }
        val deletableIdSet = deletableEntities.map { it.internalId }.toSet()

        // Any telegramMessageId still referenced by a non-deleted file that is NOT being deleted MUST be preserved!
        val keptMessageIds = allActiveChannelFiles
            .filter { !it.isDeleted && it.internalId !in deletableIdSet && it.telegramMessageId > 0L }
            .map { it.telegramMessageId }
            .toSet()

        val unsharedMessageIds = LinkedHashSet<Long>()
        val skippedSharedIds = LinkedHashSet<String>()
        for (entity in deletableEntities) {
            if (entity.telegramMessageId > 0L) {
                if (entity.telegramMessageId in keptMessageIds) {
                    skippedSharedIds.add(entity.internalId)
                } else {
                    unsharedMessageIds.add(entity.telegramMessageId)
                }
            }
        }

        return SafeCloudDeletionPlan(
            deletableEntities = deletableEntities,
            unsharedMessageIdsToDelete = unsharedMessageIds.toList(),
            skippedSharedMessageIds = skippedSharedIds.toList(),
            protectedLastCopyIds = protectedLastCopy.toList()
        )
    }

    /**
     * Selects extra copies in EXACT groups only (keeps index 0 = best copy).
     * Never selects SIMILAR items.
     */
    fun selectExactExtrasKeepBest(exactGroups: List<CloudDuplicateGroup>): Set<String> {
        val selected = LinkedHashSet<String>()
        for (group in exactGroups) {
            if (group.matchKind != CloudDuplicateMatchKind.EXACT) continue
            if (group.items.size <= 1) continue
            for (item in group.items.drop(1)) {
                selected.add(item.internalId)
            }
        }
        return selected
    }
}

@Singleton
class CloudDuplicateEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cloudFileDao: CloudFileDao,
    private val fingerprintDao: CloudFileFingerprintDao,
    private val storageRepository: StorageRepository,
    private val settingsRepository: AppSettingsRepository
) {
    private val _scanState = MutableStateFlow(CloudDuplicateScanState())
    val scanState: StateFlow<CloudDuplicateScanState> = _scanState.asStateFlow()

    private val scanMutex = Mutex()
    private val tempScanDir by lazy { File(context.cacheDir, "duplicate_scan_tmp").apply { mkdirs() } }

    @Volatile
    private var pausedRequested: Boolean = false

    @Volatile
    private var cancelledRequested: Boolean = false

    private var activeJob: Job? = null

    init {
        // Attach fingerprint DAO so StorageRepository saves upload-time photo fingerprints and clears on logout
        storageRepository.attachedFingerprintDao = fingerprintDao
    }

    fun refreshWifiPreference(wifiOnly: Boolean) {
        _scanState.update { it.copy(wifiOnly = wifiOnly) }
    }

    fun pause() {
        pausedRequested = true
        _scanState.update {
            if (it.phase == CloudDuplicateScanPhase.SCANNING) {
                it.copy(phase = CloudDuplicateScanPhase.PAUSED, stageLabel = "Paused — progress saved")
            } else it
        }
    }

    fun resumeFlag() {
        pausedRequested = false
        cancelledRequested = false
    }

    fun cancel() {
        cancelledRequested = true
        pausedRequested = false
        activeJob?.cancel()
        cleanupTempDir()
        _scanState.update {
            it.copy(
                phase = CloudDuplicateScanPhase.CANCELLED,
                currentFileName = "",
                stageLabel = "Scan cancelled"
            )
        }
    }

    fun toggleSelection(internalId: String) {
        _scanState.update { current ->
            val next = current.selectedIds.toMutableSet()
            if (internalId in next) {
                next.remove(internalId)
            } else {
                // Prevent selecting the last remaining copy of any group
                val wouldEmptyGroup = (current.exactGroups + current.similarGroups).any { g ->
                    g.items.any { it.internalId == internalId } &&
                        g.items.count { it.internalId !in next } <= 1
                }
                if (!wouldEmptyGroup) next.add(internalId)
            }
            current.copy(selectedIds = next)
        }
    }

    fun selectAllExactExtrasKeepBest() {
        _scanState.update { current ->
            // STRICT RULE: Never pre-select SIMILAR files; only Exact extras
            current.copy(selectedIds = CloudDuplicateLogic.selectExactExtrasKeepBest(current.exactGroups))
        }
    }

    fun clearSelection() {
        _scanState.update { it.copy(selectedIds = emptySet()) }
    }

    fun dismissDeleteSummary() {
        _scanState.update { it.copy(lastDeleteSummary = null) }
    }

    suspend fun clearFingerprintsForChannel(channelId: Long) = withContext(Dispatchers.IO) {
        fingerprintDao.deleteForChannel(channelId)
        cleanupTempDir()
        _scanState.value = CloudDuplicateScanState(wifiOnly = settingsRepository.getSnapshot().duplicateScanWifiOnly)
    }

    suspend fun scanCloudDuplicates(
        channelId: Long,
        batchSize: Int = 10
    ): Result<CloudDuplicateScanState> = withContext(Dispatchers.IO) {
        if (!scanMutex.tryLock()) {
            return@withContext Result.success(_scanState.value)
        }
        activeJob = currentCoroutineContext()[Job]
        pausedRequested = false
        cancelledRequested = false
        val settings = settingsRepository.getSnapshot()
        settingsRepository.setDuplicateScanPaused(false)

        try {
            val allBackedUp = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val logicalGroups = CloudDuplicateLogic.toLogicalEntries(allBackedUp, channelId)
            val cachedMap = fingerprintDao.getAllForChannel(channelId)
                .associateBy { it.internalId }
                .toMutableMap()

            // Prune orphan fingerprint rows for deleted/removed cloud files
            val liveIds = allBackedUp.map { it.internalId }.toSet()
            val orphanIds = cachedMap.keys.filter { it !in liveIds }
            if (orphanIds.isNotEmpty()) {
                orphanIds.chunked(200).forEach { fingerprintDao.deleteByIds(it) }
                orphanIds.forEach { cachedMap.remove(it) }
            }

            // Pre-compute size frequencies for exact SHA-256 download gating (never download unique-size files just for exact hash)
            val sizeFreq = logicalGroups.groupingBy { it.totalSizeBytes }.eachCount()

            var skippedCount = 0
            val pendingWork = ArrayList<LogicalCloudFileGroup<CloudFileEntity>>()
            for (lg in logicalGroups) {
                val primary = lg.primaryItem
                val cached = cachedMap[primary.internalId]
                val needsExactDownload = !lg.isSplit &&
                    primary.sha256Hash.isBlank() &&
                    (sizeFreq[lg.totalSizeBytes] ?: 0) >= 2 &&
                    cached?.sha256Hash.isNullOrBlank()
                val needsSplitHash = lg.isSplit &&
                    (sizeFreq[lg.totalSizeBytes] ?: 0) >= 2 &&
                    cached?.sha256Hash.isNullOrBlank()
                val fresh = CloudDuplicateLogic.isFingerprintFresh(primary, cached, lg.isSplit)
                if (fresh && !needsExactDownload && !needsSplitHash) {
                    skippedCount++
                } else {
                    pendingWork.add(lg)
                }
            }

            // Show cached results immediately before starting downloads
            val initialExact = CloudDuplicateLogic.buildExactGroups(allBackedUp, cachedMap, channelId)
            val initialSimilar = CloudDuplicateLogic.buildSimilarGroups(allBackedUp, cachedMap, initialExact, channelId)
            _scanState.update {
                CloudDuplicateScanState(
                    phase = if (pendingWork.isEmpty()) CloudDuplicateScanPhase.COMPLETED else CloudDuplicateScanPhase.SCANNING,
                    scannedCount = skippedCount,
                    totalCount = logicalGroups.size,
                    skippedCachedCount = skippedCount,
                    downloadedForHashCount = 0,
                    failedFingerprintCount = 0,
                    currentFileName = "",
                    stageLabel = if (pendingWork.isEmpty()) "Up to date" else "Checking ${pendingWork.size} new or changed cloud files…",
                    wifiOnly = settings.duplicateScanWifiOnly,
                    exactGroups = initialExact,
                    similarGroups = initialSimilar,
                    selectedIds = emptySet(),
                    lastCompletedAt = settings.duplicateScanLastCompletedAt
                )
            }

            var downloadedCount = 0
            var failedCount = 0
            var scannedSoFar = skippedCount
            val batchToSave = ArrayList<CloudFileFingerprintEntity>(batchSize)

            for (logical in pendingWork) {
                currentCoroutineContext().ensureActive()
                if (cancelledRequested) {
                    flushBatch(batchToSave)
                    return@withContext Result.success(_scanState.value)
                }
                if (pausedRequested) {
                    flushBatch(batchToSave)
                    settingsRepository.setDuplicateScanPaused(true)
                    _scanState.update {
                        it.copy(
                            phase = CloudDuplicateScanPhase.PAUSED,
                            stageLabel = "Paused at $scannedSoFar of ${logicalGroups.size}"
                        )
                    }
                    return@withContext Result.success(_scanState.value)
                }

                val primary = logical.primaryItem
                val mediaType = CloudDuplicateLogic.classifyMediaFilter(primary.mimeType, logical.baseFilename)
                _scanState.update {
                    it.copy(
                        scannedCount = scannedSoFar,
                        currentFileName = logical.baseFilename,
                        stageLabel = "Analyzing ${mediaType.label.lowercase()} ($scannedSoFar/${logicalGroups.size})"
                    )
                }

                val cached = cachedMap[primary.internalId]
                val needsExactHash = ((sizeFreq[logical.totalSizeBytes] ?: 0) >= 2) &&
                    ((logical.isSplit && cached?.sha256Hash.isNullOrBlank()) ||
                        (!logical.isSplit && primary.sha256Hash.isBlank() && cached?.sha256Hash.isNullOrBlank()))
                val shouldComputeSimilarity = !logical.isSplit && when (mediaType) {
                    CloudDuplicateMediaFilter.PHOTOS -> cached?.photoPHash == null
                    CloudDuplicateMediaFilter.VIDEOS -> cached?.videoFrameHashes.isNullOrBlank()
                    CloudDuplicateMediaFilter.AUDIO -> cached?.audioChromaprint.isNullOrBlank()
                    CloudDuplicateMediaFilter.DOCUMENTS -> cached?.docSimHash == null
                    CloudDuplicateMediaFilter.ALL -> false
                }

                val fpEntity = try {
                    if (logical.isSplit) {
                        if (needsExactHash) {
                            computeSplitFingerprint(logical, channelId) { downloadedCount++ }
                        } else {
                            buildLightweightOkFingerprint(primary, primary.sha256Hash)
                        }
                    } else {
                        computeSingleFileFingerprint(
                            entity = primary,
                            mediaType = mediaType,
                            existing = cached,
                            needsExactHash = needsExactHash,
                            needsSimilarity = shouldComputeSimilarity,
                            onDownloaded = { downloadedCount++ }
                        )
                    }
                } catch (e: CancellationException) {
                    flushBatch(batchToSave)
                    throw e
                } catch (t: Throwable) {
                    failedCount++
                    CloudFileFingerprintEntity(
                        internalId = primary.internalId,
                        telegramChannelId = channelId,
                        fileSize = logical.totalSizeBytes,
                        versionNumber = primary.versionNumber,
                        sha256Hash = primary.sha256Hash,
                        fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                        status = FingerprintStatus.FAILED.name,
                        errorMessage = t.message?.take(200) ?: "Failed to fingerprint file",
                        updatedAt = System.currentTimeMillis()
                    )
                }

                cachedMap[fpEntity.internalId] = fpEntity
                batchToSave.add(fpEntity)
                scannedSoFar++

                if (batchToSave.size >= batchSize) {
                    flushBatch(batchToSave)
                    val exactNow = CloudDuplicateLogic.buildExactGroups(allBackedUp, cachedMap, channelId)
                    val similarNow = CloudDuplicateLogic.buildSimilarGroups(allBackedUp, cachedMap, exactNow, channelId)
                    _scanState.update {
                        it.copy(
                            scannedCount = scannedSoFar,
                            downloadedForHashCount = downloadedCount,
                            failedFingerprintCount = failedCount,
                            exactGroups = exactNow,
                            similarGroups = similarNow
                        )
                    }
                }
            }

            flushBatch(batchToSave)
            cleanupTempDir()

            val finalExact = CloudDuplicateLogic.buildExactGroups(allBackedUp, cachedMap, channelId)
            val finalSimilar = CloudDuplicateLogic.buildSimilarGroups(allBackedUp, cachedMap, finalExact, channelId)
            val completedAt = System.currentTimeMillis()
            settingsRepository.setDuplicateScanLastCompletedAt(completedAt)

            _scanState.update {
                CloudDuplicateScanState(
                    phase = CloudDuplicateScanPhase.COMPLETED,
                    scannedCount = scannedSoFar,
                    totalCount = logicalGroups.size,
                    skippedCachedCount = skippedCount,
                    downloadedForHashCount = downloadedCount,
                    failedFingerprintCount = failedCount,
                    currentFileName = "",
                    stageLabel = if (finalExact.isEmpty() && finalSimilar.isEmpty()) {
                        "No cloud duplicates found"
                    } else {
                        "Scan complete"
                    },
                    wifiOnly = settingsRepository.getSnapshot().duplicateScanWifiOnly,
                    exactGroups = finalExact,
                    similarGroups = finalSimilar,
                    // STRICT RULE: Never pre-select any files automatically
                    selectedIds = emptySet(),
                    lastCompletedAt = completedAt
                )
            }
            Result.success(_scanState.value)
        } catch (e: CancellationException) {
            cleanupTempDir()
            _scanState.update {
                it.copy(
                    phase = if (pausedRequested) CloudDuplicateScanPhase.PAUSED else CloudDuplicateScanPhase.CANCELLED,
                    stageLabel = if (pausedRequested) "Paused — progress saved" else "Scan cancelled"
                )
            }
            throw e
        } catch (t: Throwable) {
            cleanupTempDir()
            _scanState.update {
                it.copy(
                    phase = CloudDuplicateScanPhase.ERROR,
                    errorMessage = t.message ?: "Cloud duplicate scan failed",
                    stageLabel = "Scan paused due to error"
                )
            }
            Result.failure(t)
        } finally {
            activeJob = null
            scanMutex.unlock()
        }
    }

    private suspend fun flushBatch(batch: MutableList<CloudFileFingerprintEntity>) {
        if (batch.isEmpty()) return
        fingerprintDao.upsertAll(batch.toList())
        batch.clear()
    }

    private fun buildLightweightOkFingerprint(
        entity: CloudFileEntity,
        sha: String
    ): CloudFileFingerprintEntity = CloudFileFingerprintEntity(
        internalId = entity.internalId,
        telegramChannelId = entity.telegramChannelId,
        fileSize = entity.fileSize,
        versionNumber = entity.versionNumber,
        sha256Hash = sha,
        fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
        status = FingerprintStatus.OK.name,
        updatedAt = System.currentTimeMillis()
    )

    private suspend fun computeSplitFingerprint(
        logical: LogicalCloudFileGroup<CloudFileEntity>,
        channelId: Long,
        onDownloaded: () -> Unit
    ): CloudFileFingerprintEntity {
        val primary = logical.primaryItem
        val neededBytes = logical.totalSizeBytes
        if (neededBytes > 0L && !hasEnoughFreeSpace(neededBytes + 32L * 1024L * 1024L)) {
            return CloudFileFingerprintEntity(
                internalId = primary.internalId,
                telegramChannelId = channelId,
                fileSize = logical.totalSizeBytes,
                versionNumber = primary.versionNumber,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.FAILED.name,
                errorMessage = "Insufficient free space to rejoin split file for hashing",
                updatedAt = System.currentTimeMillis()
            )
        }
        val partFiles = ArrayList<File>(logical.parts.size)
        try {
            for ((_, part) in logical.parts) {
                currentCoroutineContext().ensureActive()
                val file = downloadWithRateLimitRetry(part)
                onDownloaded()
                partFiles.add(file)
            }
            val combinedSha = SplitFileHashHelper.computeCombinedSha256(partFiles)
            return CloudFileFingerprintEntity(
                internalId = primary.internalId,
                telegramChannelId = channelId,
                fileSize = logical.totalSizeBytes,
                versionNumber = primary.versionNumber,
                sha256Hash = combinedSha,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.OK.name,
                updatedAt = System.currentTimeMillis()
            )
        } finally {
            partFiles.forEach { file ->
                if (file.parentFile?.canonicalPath == tempScanDir.canonicalPath) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private suspend fun computeSingleFileFingerprint(
        entity: CloudFileEntity,
        mediaType: CloudDuplicateMediaFilter,
        existing: CloudFileFingerprintEntity?,
        needsExactHash: Boolean,
        needsSimilarity: Boolean,
        onDownloaded: () -> Unit
    ): CloudFileFingerprintEntity {
        var sha = existing?.sha256Hash?.ifBlank { entity.sha256Hash } ?: entity.sha256Hash
        var photoFp: PerceptualFingerprint? = existing?.takeIf {
            it.photoPHash != null && it.photoDHash != null && it.photoNormHash != null
        }?.let {
            PerceptualFingerprint(
                pHash = it.photoPHash!!,
                dHash = it.photoDHash!!,
                normHash = it.photoNormHash!!,
                aspectRatio = it.photoAspectRatio,
                widthPx = it.photoWidth,
                heightPx = it.photoHeight
            )
        }
        var videoDur = existing?.videoDurationSec ?: entity.durationSeconds
        var videoFrames = existing?.videoFrameHashes
        var audioDur = existing?.audioDurationSec ?: entity.durationSeconds
        var audioFp = existing?.audioChromaprint
        var docSim = existing?.docSimHash
        var docSig = existing?.docTokenSignature
        var docChars = existing?.docCharCount ?: 0

        // Fast path for photos: try existing local thumbnail before downloading full original!
        if (mediaType == CloudDuplicateMediaFilter.PHOTOS && photoFp == null && !needsExactHash) {
            val thumbFile = entity.thumbnailLocalPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
            if (thumbFile != null) {
                photoFp = PerceptualImageHasher.computeFingerprintFromFile(
                    file = thumbFile,
                    knownWidth = entity.mediaWidth,
                    knownHeight = entity.mediaHeight
                )
            }
        }

        // Fast path if file is already cached locally & verified
        val localCached = entity.localCachedPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
        val stillNeedsFile = (needsExactHash && sha.isBlank()) ||
            (needsSimilarity && when (mediaType) {
                CloudDuplicateMediaFilter.PHOTOS -> photoFp == null
                CloudDuplicateMediaFilter.VIDEOS -> videoFrames.isNullOrBlank()
                CloudDuplicateMediaFilter.AUDIO -> audioFp.isNullOrBlank()
                CloudDuplicateMediaFilter.DOCUMENTS -> docSim == null
                CloudDuplicateMediaFilter.ALL -> false
            })

        var tempDownloaded: File? = null
        try {
            val targetFile = when {
                !stillNeedsFile -> null
                localCached != null -> localCached
                else -> {
                    val estBytes = entity.fileSize.coerceAtLeast(0L)
                    if (estBytes > 0L && !hasEnoughFreeSpace(estBytes + 32L * 1024L * 1024L)) {
                        return CloudFileFingerprintEntity(
                            internalId = entity.internalId,
                            telegramChannelId = entity.telegramChannelId,
                            fileSize = entity.fileSize,
                            versionNumber = entity.versionNumber,
                            sha256Hash = sha,
                            photoPHash = photoFp?.pHash,
                            photoDHash = photoFp?.dHash,
                            photoNormHash = photoFp?.normHash,
                            photoAspectRatio = photoFp?.aspectRatio ?: 0f,
                            photoWidth = photoFp?.widthPx ?: entity.mediaWidth,
                            photoHeight = photoFp?.heightPx ?: entity.mediaHeight,
                            fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                            status = FingerprintStatus.FAILED.name,
                            errorMessage = "Insufficient free space to download temp copy",
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                    downloadWithRateLimitRetry(entity).also {
                        tempDownloaded = it
                        onDownloaded()
                    }
                }
            }

            if (targetFile != null && targetFile.exists() && targetFile.length() > 0L) {
                if (needsExactHash && sha.isBlank()) {
                    sha = HashUtils.sha256(targetFile)
                }
                when (mediaType) {
                    CloudDuplicateMediaFilter.PHOTOS -> if (photoFp == null) {
                        photoFp = PerceptualImageHasher.computeFingerprintFromFile(
                            file = targetFile,
                            knownWidth = entity.mediaWidth,
                            knownHeight = entity.mediaHeight
                        )
                    }
                    CloudDuplicateMediaFilter.VIDEOS -> if (videoFrames.isNullOrBlank()) {
                        val vf = MediaContentFingerprinter.extractVideoFingerprint(targetFile, entity.durationSeconds)
                        if (vf != null) {
                            videoDur = vf.durationSec
                            videoFrames = MediaContentFingerprinter.encodeFrameHashes(vf.frameHashes)
                        }
                    }
                    CloudDuplicateMediaFilter.AUDIO -> if (audioFp.isNullOrBlank()) {
                        val af = MediaContentFingerprinter.extractAudioChromaFingerprint(targetFile, entity.durationSeconds)
                        if (af != null) {
                            audioDur = af.durationSec
                            audioFp = af.subFingerprintsHex
                        }
                    }
                    CloudDuplicateMediaFilter.DOCUMENTS -> if (docSim == null) {
                        val rawText = MediaContentFingerprinter.extractDocumentText(
                            file = targetFile,
                            filename = entity.originalFilename,
                            mimeType = entity.mimeType
                        )
                        val df = rawText?.let { MediaContentFingerprinter.computeDocumentFingerprintFromText(it) }
                        if (df != null) {
                            docSim = df.simHash
                            docSig = df.tokenSignature
                            docChars = df.charCount
                        }
                    }
                    CloudDuplicateMediaFilter.ALL -> Unit
                }
            }

            return CloudFileFingerprintEntity(
                internalId = entity.internalId,
                telegramChannelId = entity.telegramChannelId,
                fileSize = entity.fileSize,
                versionNumber = entity.versionNumber,
                sha256Hash = sha,
                photoPHash = photoFp?.pHash,
                photoDHash = photoFp?.dHash,
                photoNormHash = photoFp?.normHash,
                photoAspectRatio = photoFp?.aspectRatio ?: 0f,
                photoWidth = photoFp?.widthPx ?: entity.mediaWidth,
                photoHeight = photoFp?.heightPx ?: entity.mediaHeight,
                videoDurationSec = videoDur,
                videoFrameHashes = videoFrames,
                audioChromaprint = audioFp,
                audioDurationSec = audioDur,
                docSimHash = docSim,
                docTokenSignature = docSig,
                docCharCount = docChars,
                fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
                status = FingerprintStatus.OK.name,
                updatedAt = System.currentTimeMillis()
            )
        } finally {
            // ALWAYS delete temporary downloaded copy immediately after hashing/fingerprinting
            tempDownloaded?.let { file ->
                if (file.parentFile?.canonicalPath == tempScanDir.canonicalPath) {
                    runCatching { file.delete() }
                }
            }
        }
    }

    private suspend fun downloadWithRateLimitRetry(entity: CloudFileEntity): File {
        var lastError: Throwable? = null
        val maxAttempts = 4
        for (attempt in 1..maxAttempts) {
            currentCoroutineContext().ensureActive()
            val res = storageRepository.downloadCloudFileToTempDir(entity.internalId, tempScanDir)
            if (res.isSuccess) return res.getOrThrow()
            val err = res.exceptionOrNull() ?: IllegalStateException("Download failed")
            lastError = err
            val waitSec = TdLibRateLimitParser.parseRetryAfterSeconds(429, err.message)
            val delayMs = if (waitSec != null) {
                (waitSec.coerceIn(1L, 60L) * 1000L)
            } else {
                min(30_000L, 1_500L * (1L shl (attempt - 1)))
            }
            if (attempt < maxAttempts) {
                _scanState.update {
                    it.copy(
                        stageLabel = if (waitSec != null) {
                            "Telegram rate limit — waiting ${waitSec}s…"
                        } else {
                            "Retrying download ($attempt/$maxAttempts)…"
                        }
                    )
                }
                delay(delayMs)
            }
        }
        throw lastError ?: IllegalStateException("Download failed after $maxAttempts attempts")
    }

    private fun hasEnoughFreeSpace(requiredBytes: Long): Boolean {
        return runCatching {
            val stat = StatFs(tempScanDir.absolutePath)
            stat.availableBytes >= requiredBytes
        }.getOrDefault(true)
    }

    private fun cleanupTempDir() {
        runCatching {
            tempScanDir.listFiles()?.forEach { child -> child.deleteRecursively() }
        }
    }

    suspend fun deleteSelectedCloudDuplicates(channelId: Long): CloudDuplicateDeleteSummary = withContext(Dispatchers.IO) {
        val current = _scanState.value
        if (current.selectedIds.isEmpty() || current.isDeleting) {
            return@withContext CloudDuplicateDeleteSummary()
        }

        _scanState.update { it.copy(isDeleting = true, errorMessage = null, lastDeleteSummary = null) }
        try {
            val allActive = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val allGroups = current.exactGroups + current.similarGroups
            val plan = CloudDuplicateLogic.planSafeDeletion(
                selectedEntryIds = current.selectedIds,
                allGroups = allGroups,
                allActiveChannelFiles = allActive
            )

            val result = storageRepository.deleteCloudDuplicatesConfirmed(
                channelId = channelId,
                plan = plan
            )

            val deletedSet = result.deletedIds.toSet()
            val refreshedFiles = cloudFileDao.getBackedUpFilesForChannel(channelId)
            val cachedMap = fingerprintDao.getAllForChannel(channelId).associateBy { it.internalId }
            val nextExact = CloudDuplicateLogic.buildExactGroups(refreshedFiles, cachedMap, channelId)
            val nextSimilar = CloudDuplicateLogic.buildSimilarGroups(refreshedFiles, cachedMap, nextExact, channelId)

            val errSummary = when {
                result.failedItems.isNotEmpty() -> {
                    val sample = result.failedItems.values.firstOrNull().orEmpty()
                    "${result.failedItems.size} file(s) failed to delete on Telegram${if (sample.isNotBlank()) ": $sample" else ""}"
                }
                else -> null
            }

            _scanState.update {
                it.copy(
                    isDeleting = false,
                    exactGroups = nextExact,
                    similarGroups = nextSimilar,
                    // Clear only successfully deleted items; keep failed items selectable for retry
                    selectedIds = it.selectedIds - deletedSet,
                    lastDeleteSummary = result,
                    errorMessage = errSummary
                )
            }
            result
        } finally {
            _scanState.update { it.copy(isDeleting = false) }
        }
    }
}
