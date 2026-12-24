package com.example.backup

import androidx.compose.runtime.Immutable
import com.example.core.util.CloudHiddenFilter
import com.example.database.CloudFileEntity
import com.example.database.CloudFileFingerprintEntity
import com.example.database.DuplicateIndexStatus
import com.example.database.FingerprintStatus
import kotlin.math.abs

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

enum class DuplicateConfidenceTier(val label: String) {
    CONFIRMED_EXACT("Confirmed Exact"),
    HIGH_CONFIDENCE_VISUAL("High-Confidence Visual"),
    POSSIBLE_SIMILAR("Possible Similar")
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

enum class CloudDuplicateScanStage(val label: String) {
    IDLE("Ready"),
    METADATA_RETRIEVAL("Cloud metadata retrieval"),
    INDEX_COMPARISON("Local index comparison"),
    FINGERPRINT_VERIFICATION("Thumbnail fingerprint verification"),
    EXACT_HASH_VERIFICATION("Streaming SHA-256 verification"),
    DUPLICATE_GROUPING("Duplicate grouping"),
    COMPLETED("Scan complete"),
    PAUSED("Paused"),
    ERROR("Scan error")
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
    val folderLabel: String = "Cloud Vault",
    val indexStatus: String = DuplicateIndexStatus.PENDING.name,
    val sha256Verified: Boolean = false,
    val confidenceTier: DuplicateConfidenceTier = DuplicateConfidenceTier.CONFIRMED_EXACT
) {
    val pixelCount: Long
        get() = if (width > 0 && height > 0) width.toLong() * height.toLong() else 0L

    val resolutionLabel: String
        get() = if (width > 0 && height > 0) "${width}×${height}" else ""

    val allIdsToDelete: List<String>
        get() = if (splitPartIds.isNotEmpty()) splitPartIds else listOf(internalId)

    val cloudLocationLabel: String
        get() = if (telegramChannelId != 0L && telegramMessageId > 0L) {
            "Channel $telegramChannelId • Msg #$telegramMessageId"
        } else {
            folderLabel
        }
}

@Immutable
data class CloudDuplicateGroup(
    val groupId: String,
    val matchKind: CloudDuplicateMatchKind,
    val mediaFilter: CloudDuplicateMediaFilter,
    val reason: String,
    val similarityPercent: Int,
    val sha256Hash: String = "",
    val items: List<CloudDuplicateEntry>,
    val confidenceTier: DuplicateConfidenceTier = if (matchKind == CloudDuplicateMatchKind.EXACT) {
        DuplicateConfidenceTier.CONFIRMED_EXACT
    } else {
        DuplicateConfidenceTier.POSSIBLE_SIMILAR
    }
) {
    val extraCount: Int
        get() = (items.size - 1).coerceAtLeast(0)

    val reclaimableBytes: Long
        get() = if (items.size <= 1) 0L else items.drop(1).sumOf { it.sizeBytes }

    val isVerifiedExact: Boolean
        get() = confidenceTier == DuplicateConfidenceTier.CONFIRMED_EXACT &&
            items.all { it.sha256Verified }
}

@Immutable
data class CloudDuplicateDeleteSummary(
    val deletedIds: List<String> = emptyList(),
    val freedBytes: Long = 0L,
    val failedItems: Map<String, String> = emptyMap(),
    val skippedSharedMessageIds: List<String> = emptyList(),
    val protectedLastCopyIds: List<String> = emptyList(),
    val alreadyDeletedOnCloudIds: List<String> = emptyList(),
    val permissionDeniedError: String? = null,
    val sharedChannelWarning: String? = null,
    val channelId: Long = 0L,
    val verifiedAfterDelete: Boolean = false
)

@Immutable
data class CloudDuplicateScanState(
    val phase: CloudDuplicateScanPhase = CloudDuplicateScanPhase.IDLE,
    val scanStage: CloudDuplicateScanStage = CloudDuplicateScanStage.IDLE,
    val stageProgress: Float = 0f,
    val scannedCount: Int = 0,
    val totalCount: Int = 0,
    val totalCloudFiles: Int = 0,
    val totalCloudPhotos: Int = 0,
    val totalIndexedCount: Int = 0,
    val skippedCachedCount: Int = 0,
    val downloadedForHashCount: Int = 0,
    val bytesDownloadedForScan: Long = 0L,
    val fullResDownloadsSkippedCount: Int = 0,
    val exactVerificationPendingCount: Int = 0,
    val failedFingerprintCount: Int = 0,
    val scanDurationMs: Long = 0L,
    val currentFileName: String = "",
    val stageLabel: String = "",
    val wifiOnly: Boolean = true,
    val exactGroups: List<CloudDuplicateGroup> = emptyList(),
    val similarGroups: List<CloudDuplicateGroup> = emptyList(),
    val selectedIds: Set<String> = emptySet(),
    val keptOverridesByGroupId: Map<String, String> = emptyMap(),
    val isDeleting: Boolean = false,
    val isSharedChannel: Boolean = false,
    val canDeleteInChannel: Boolean = true,
    val sharedChannelWarning: String? = null,
    val lastDeleteSummary: CloudDuplicateDeleteSummary? = null,
    val errorMessage: String? = null,
    val lastCompletedAt: Long = 0L
) {
    val highConfidenceVisualGroups: List<CloudDuplicateGroup>
        get() = similarGroups.filter { it.confidenceTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL }

    val possibleSimilarGroups: List<CloudDuplicateGroup>
        get() = similarGroups.filter { it.confidenceTier != DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL }

    val exactGroupCount: Int get() = exactGroups.size
    val highConfidenceGroupCount: Int get() = highConfidenceVisualGroups.size
    val possibleSimilarGroupCount: Int get() = possibleSimilarGroups.size

    val exactExtraCount: Int get() = exactGroups.sumOf { it.extraCount }
    val highConfidenceExtraCount: Int get() = highConfidenceVisualGroups.sumOf { it.extraCount }
    val possibleSimilarExtraCount: Int get() = possibleSimilarGroups.sumOf { it.extraCount }
    val similarExtraCount: Int get() = similarGroups.sumOf { it.extraCount }

    val exactReclaimableBytes: Long get() = exactGroups.sumOf { it.reclaimableBytes }
    val verifiedReclaimableBytes: Long get() = exactGroups.filter { it.isVerifiedExact }.sumOf { it.reclaimableBytes }
    val potentialReclaimableBytes: Long get() = exactGroups.filter { !it.isVerifiedExact }.sumOf { it.reclaimableBytes } +
        similarGroups.sumOf { it.reclaimableBytes }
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
 * Pure-Kotlin, O(N) average-time cloud duplicate indexing, LSH clustering, and safety planner.
 * Strictly operates on cloud-backed entries and never touches device-only files.
 *
 * Key scale invariants for 10,000–100,000+ cloud photos:
 * - Zero O(N^2) all-pairs photo comparisons: uses 4x16-bit pHash + 4x16-bit dHash multi-index LSH bands
 *   with coarse aspect-ratio bucketing and zero-allocation per-row stamp deduplication.
 * - Solid/flat-color pathological buckets are capped at [MAX_LSH_BUCKET_SIZE] to guarantee bounded CPU.
 * - Separates CONFIRMED_EXACT, HIGH_CONFIDENCE_VISUAL, and POSSIBLE_SIMILAR cleanly with zero promotion leaks.
 */
object CloudDuplicateLogic {

    private const val MAX_LSH_BUCKET_SIZE = 512
    private const val MAX_ASPECT_BUCKET_DIFF = 4 // ~0.40 log aspect ratio (~1.49x), matching PerceptualImageHasher

    fun isVerifiedSha256Hex(sha: String): Boolean {
        if (sha.length != 64) return false
        for (i in 0 until 64) {
            val c = sha[i]
            val hex = (c in '0'..'9') || (c in 'a'..'f') || (c in 'A'..'F')
            if (!hex) return false
        }
        return true
    }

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

    fun populateIndexFields(entity: CloudFileFingerprintEntity, source: CloudFileEntity): CloudFileFingerprintEntity {
        val normalizedSha = entity.sha256Hash.trim().lowercase()
        val verifiedSha = entity.sha256Verified || isVerifiedSha256Hex(normalizedSha)
        val hasPhotoFp = entity.photoPHash != null && entity.photoDHash != null && entity.photoNormHash != null
        val indexStatus = when {
            entity.status == FingerprintStatus.FAILED.name -> DuplicateIndexStatus.FAILED.name
            verifiedSha && (!source.isImage || hasPhotoFp) -> DuplicateIndexStatus.VERIFIED_EXACT.name
            hasPhotoFp -> DuplicateIndexStatus.INDEXED_THUMBNAIL.name
            entity.status == FingerprintStatus.OK.name -> DuplicateIndexStatus.INDEXED_METADATA.name
            else -> DuplicateIndexStatus.PENDING.name
        }
        val pHash = entity.photoPHash
        val dHash = entity.photoDHash
        return entity.copy(
            sha256Hash = normalizedSha,
            telegramMessageId = source.telegramMessageId,
            mimeType = source.mimeType,
            uploadTimestamp = source.uploadTimestamp,
            indexStatus = indexStatus,
            sha256Verified = verifiedSha,
            lastVerifiedAt = if (verifiedSha || hasPhotoFp) entity.updatedAt else entity.lastVerifiedAt,
            pHashBand0 = pHash?.let { PerceptualImageHasher.hashBand(it, 0) },
            pHashBand1 = pHash?.let { PerceptualImageHasher.hashBand(it, 1) },
            pHashBand2 = pHash?.let { PerceptualImageHasher.hashBand(it, 2) },
            pHashBand3 = pHash?.let { PerceptualImageHasher.hashBand(it, 3) },
            dHashBand0 = dHash?.let { PerceptualImageHasher.hashBand(it, 0) },
            dHashBand1 = dHash?.let { PerceptualImageHasher.hashBand(it, 1) },
            aspectBucket = if (entity.photoAspectRatio > 0f) {
                PerceptualImageHasher.aspectBucket(entity.photoAspectRatio)
            } else if (source.mediaWidth > 0 && source.mediaHeight > 0) {
                PerceptualImageHasher.aspectBucket(source.mediaWidth.toFloat() / source.mediaHeight.toFloat())
            } else 0
        )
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

    private fun LogicalCloudFileGroup<CloudFileEntity>.toEntry(
        resolvedSha: String,
        shaVerified: Boolean,
        indexStatus: String,
        tier: DuplicateConfidenceTier
    ): CloudDuplicateEntry {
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
            folderLabel = primary.relativePath?.substringBeforeLast('/')?.takeIf { it.isNotBlank() } ?: "Cloud Vault",
            indexStatus = indexStatus,
            sha256Verified = shaVerified,
            confidenceTier = tier
        )
    }

    /**
     * Builds EXACT duplicate groups strictly by matching total byte size first,
     * then matching identical SHA-256 hash (including rejoined split archives).
     * Never matches solely by filename, timestamp, dimensions, or file size.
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
                val verified = (fp?.sha256Verified == true) || isVerifiedSha256Hex(sha)
                val status = fp?.indexStatus ?: if (verified) {
                    DuplicateIndexStatus.VERIFIED_EXACT.name
                } else {
                    DuplicateIndexStatus.INDEXED_METADATA.name
                }
                byHash.getOrPut(sha) { ArrayList() }.add(
                    logical.toEntry(
                        resolvedSha = sha,
                        shaVerified = verified,
                        indexStatus = status,
                        tier = DuplicateConfidenceTier.CONFIRMED_EXACT
                    )
                )
            }

            for ((sha, entries) in byHash) {
                if (entries.size < 2) continue
                val sorted = entries.sortedWith(bestOrder)
                val primaryMedia = sorted.first().mediaFilter
                val hasSplit = sorted.any { it.isSplitArchive }
                val allVerified = sorted.all { it.sha256Verified }
                result.add(
                    CloudDuplicateGroup(
                        groupId = "exact_${sha}_$size",
                        matchKind = CloudDuplicateMatchKind.EXACT,
                        mediaFilter = primaryMedia,
                        reason = when {
                            hasSplit -> "Confirmed exact SHA-256 (rejoined split)"
                            allVerified -> "Confirmed exact SHA-256 match"
                            else -> "Exact hash match (unverified length)"
                        },
                        similarityPercent = 100,
                        sha256Hash = sha,
                        items = sorted,
                        confidenceTier = DuplicateConfidenceTier.CONFIRMED_EXACT
                    )
                )
            }
        }

        return result.sortedByDescending { it.reclaimableBytes }
    }

    /**
     * Builds SIMILAR groups strictly separated from Exact matches using O(N) multi-index LSH
     * and duration/SimHash bucketing — scales cleanly to 100,000+ cloud photos without O(N^2) hangs.
     *
     * Emits two cleanly separated tiers:
     * - [DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL]: tight perceptual match (every member linked by high-confidence edge)
     * - [DuplicateConfidenceTier.POSSIBLE_SIMILAR]: looser perceptual/content match (never mixed into high-confidence groups)
     */
    fun buildSimilarGroups(
        files: List<CloudFileEntity>,
        fingerprintsById: Map<String, CloudFileFingerprintEntity>,
        exactGroups: List<CloudDuplicateGroup> = emptyList(),
        channelId: Long? = null
    ): List<CloudDuplicateGroup> {
        val logicalGroups = toLogicalEntries(files, channelId)
        val exactGroupByItemId = HashMap<String, String>()
        val bestByExactGroupId = HashMap<String, String>()
        for (eg in exactGroups) {
            eg.items.firstOrNull()?.internalId?.let { bestByExactGroupId[eg.groupId] = it }
            for (item in eg.items) exactGroupByItemId[item.internalId] = eg.groupId
        }

        // Exclude non-best exact duplicates from similar clustering to avoid noisy cross-cards
        val representativeLogical = logicalGroups.filter { lg ->
            val egId = exactGroupByItemId[lg.primaryItem.internalId] ?: return@filter true
            bestByExactGroupId[egId] == lg.primaryItem.internalId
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

            if (mediaType == CloudDuplicateMediaFilter.PHOTOS) {
                clusterPhotosLsh(fingerprinted, bestOrder, out)
            } else {
                clusterNonPhotoBucketed(mediaType, fingerprinted, bestOrder, out)
            }
        }

        return out.sortedWith(
            compareByDescending<CloudDuplicateGroup> { it.confidenceTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL }
                .thenByDescending { it.similarityPercent }
                .thenByDescending { it.reclaimableBytes }
        )
    }

    private fun clusterPhotosLsh(
        fingerprinted: List<Pair<LogicalCloudFileGroup<CloudFileEntity>, CloudFileFingerprintEntity>>,
        bestOrder: Comparator<CloudDuplicateEntry>,
        out: MutableList<CloudDuplicateGroup>
    ) {
        val n = fingerprinted.size
        val pHashes = LongArray(n)
        val dHashes = LongArray(n)
        val normHashes = LongArray(n)
        val aspects = FloatArray(n)
        val aspectBuckets = IntArray(n)
        val widths = IntArray(n)
        val heights = IntArray(n)

        // 8 LSH tables: 4 x 16-bit bands of pHash + 4 x 16-bit bands of dHash
        val tables = Array(8) { HashMap<Int, ArrayList<Int>>(minOf(n, 4096)) }

        for (i in 0 until n) {
            val fp = fingerprinted[i].second
            val p = fp.photoPHash!!
            val d = fp.photoDHash!!
            val norm = fp.photoNormHash!!
            val ar = if (fp.photoAspectRatio > 0f) fp.photoAspectRatio else {
                if (fp.photoWidth > 0 && fp.photoHeight > 0) fp.photoWidth.toFloat() / fp.photoHeight.toFloat() else 1f
            }
            pHashes[i] = p
            dHashes[i] = d
            normHashes[i] = norm
            aspects[i] = ar
            aspectBuckets[i] = PerceptualImageHasher.aspectBucket(ar)
            widths[i] = fp.photoWidth
            heights[i] = fp.photoHeight

            for (b in 0 until 4) {
                val pBand = PerceptualImageHasher.hashBand(p, b)
                tables[b].getOrPut(pBand) { ArrayList(2) }.add(i)
                val dBand = PerceptualImageHasher.hashBand(d, b)
                tables[4 + b].getOrPut(dBand) { ArrayList(2) }.add(i)
            }
        }

        val highUF = IntArray(n) { it }
        val highEdgeScores = HashMap<Long, Int>()
        val possibleEdges = ArrayList<Triple<Int, Int, Int>>() // (a, b, simPct)

        val seenStamp = IntArray(n)
        var stamp = 0

        for (i in 0 until n) {
            stamp++
            val pA = pHashes[i]
            val dA = dHashes[i]
            val normA = normHashes[i]
            val arA = aspects[i]
            val abA = aspectBuckets[i]
            val wA = widths[i]
            val hA = heights[i]

            for (t in 0 until 8) {
                val band = if (t < 4) {
                    PerceptualImageHasher.hashBand(pA, t)
                } else {
                    PerceptualImageHasher.hashBand(dA, t - 4)
                }
                val bucket = tables[t][band] ?: continue
                if (bucket.size <= 1) continue

                // Guard against pathological all-solid/identical buckets turning O(N^2)
                val limit = if (bucket.size > MAX_LSH_BUCKET_SIZE) {
                    // Compare nearby window only inside huge identical-band buckets
                    minOf(bucket.size, MAX_LSH_BUCKET_SIZE)
                } else {
                    bucket.size
                }
                val startIdx = if (bucket.size > MAX_LSH_BUCKET_SIZE) {
                    val pos = bucket.indexOf(i)
                    if (pos < 0) 0 else (pos - 32).coerceAtLeast(0)
                } else 0
                val endIdx = if (bucket.size > MAX_LSH_BUCKET_SIZE) {
                    (startIdx + 64).coerceAtMost(bucket.size)
                } else limit

                for (k in startIdx until endIdx) {
                    val j = bucket[k]
                    if (j <= i || seenStamp[j] == stamp) continue
                    seenStamp[j] = stamp
                    if (abs(abA - aspectBuckets[j]) > MAX_ASPECT_BUCKET_DIFF) continue

                    val match = PerceptualImageHasher.compare(
                        PerceptualFingerprint(pA, dA, normA, arA, wA, hA),
                        PerceptualFingerprint(pHashes[j], dHashes[j], normHashes[j], aspects[j], widths[j], heights[j])
                    )
                    when (match.tier) {
                        VisualMatchTier.HIGH_CONFIDENCE_VISUAL -> {
                            union(highUF, i, j)
                            val key = packPair(i, j)
                            highEdgeScores[key] = match.similarityPercent
                        }
                        VisualMatchTier.POSSIBLE_SIMILAR -> {
                            possibleEdges.add(Triple(i, j, match.similarityPercent))
                        }
                        VisualMatchTier.NONE -> Unit
                    }
                }
            }
        }

        // Emit pure HIGH_CONFIDENCE_VISUAL clusters first
        emitPhotoClusters(
            uf = highUF,
            edgeScores = highEdgeScores,
            fingerprinted = fingerprinted,
            tier = DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL,
            reasonLabel = "High-confidence visual match (tight pHash + dHash)",
            bestOrder = bestOrder,
            out = out
        )

        // Emit POSSIBLE_SIMILAR clusters without polluting any HIGH_CONFIDENCE_VISUAL group
        if (possibleEdges.isNotEmpty()) {
            val possibleUF = IntArray(n) { it }
            val possibleEdgeScores = HashMap<Long, Int>(possibleEdges.size * 2)
            for ((a, b, simPct) in possibleEdges) {
                if (find(highUF, a) == find(highUF, b)) continue
                union(possibleUF, a, b)
                possibleEdgeScores[packPair(a, b)] = simPct
            }
            emitPhotoClusters(
                uf = possibleUF,
                edgeScores = possibleEdgeScores,
                fingerprinted = fingerprinted,
                tier = DuplicateConfidenceTier.POSSIBLE_SIMILAR,
                reasonLabel = "Possible similar photo (manual review required)",
                bestOrder = bestOrder,
                out = out
            )
        }
    }

    private fun emitPhotoClusters(
        uf: IntArray,
        edgeScores: Map<Long, Int>,
        fingerprinted: List<Pair<LogicalCloudFileGroup<CloudFileEntity>, CloudFileFingerprintEntity>>,
        tier: DuplicateConfidenceTier,
        reasonLabel: String,
        bestOrder: Comparator<CloudDuplicateEntry>,
        out: MutableList<CloudDuplicateGroup>
    ) {
        val clusters = HashMap<Int, MutableList<Int>>()
        for (i in uf.indices) {
            val r = find(uf, i)
            if (r != i || clusters.containsKey(r)) {
                clusters.getOrPut(r) { ArrayList(2) }.add(i)
            }
        }
        // Make sure root node itself is included in every cluster where another node pointed to it
        for (root in clusters.keys) {
            val list = clusters[root]!!
            if (root !in list) list.add(root)
        }

        val prefix = if (tier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL) "hcv_photos" else "sim_photos"
        for (members in clusters.values) {
            if (members.size < 2) continue
            var scoreSum = 0
            var scoreCount = 0
            for (aIdx in members.indices) {
                for (bIdx in aIdx + 1 until members.size) {
                    val key = packPair(members[aIdx], members[bIdx])
                    edgeScores[key]?.let {
                        scoreSum += it
                        scoreCount++
                    }
                }
            }
            val avgSim = if (scoreCount > 0) (scoreSum / scoreCount).coerceIn(70, 99) else {
                if (tier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL) 93 else 82
            }
            val entries = members.map { idx ->
                val (lg, fp) = fingerprinted[idx]
                val sha = fp.sha256Hash.ifBlank { lg.primaryItem.sha256Hash }
                val verified = fp.sha256Verified || isVerifiedSha256Hex(sha)
                lg.toEntry(sha, verified, fp.indexStatus, tier).let { e ->
                    if (e.width <= 0 && fp.photoWidth > 0) e.copy(width = fp.photoWidth, height = fp.photoHeight) else e
                }
            }.sortedWith(bestOrder)

            val stableId = "${prefix}_${entries.map { it.internalId }.sorted().joinToString("_").hashCode().toUInt().toString(16)}"
            out.add(
                CloudDuplicateGroup(
                    groupId = stableId,
                    matchKind = CloudDuplicateMatchKind.SIMILAR,
                    mediaFilter = CloudDuplicateMediaFilter.PHOTOS,
                    reason = reasonLabel,
                    similarityPercent = avgSim,
                    items = entries,
                    confidenceTier = tier
                )
            )
        }
    }

    private fun clusterNonPhotoBucketed(
        mediaType: CloudDuplicateMediaFilter,
        fingerprinted: List<Pair<LogicalCloudFileGroup<CloudFileEntity>, CloudFileFingerprintEntity>>,
        bestOrder: Comparator<CloudDuplicateEntry>,
        out: MutableList<CloudDuplicateGroup>
    ) {
        val n = fingerprinted.size
        val uf = IntArray(n) { it }
        val edgeScores = HashMap<Long, Int>()
        val seenStamp = IntArray(n)
        var stamp = 0

        when (mediaType) {
            CloudDuplicateMediaFilter.VIDEOS, CloudDuplicateMediaFilter.AUDIO -> {
                // Bucket by coarse 5-second duration bins and check neighbor bins (±1)
                val byDurBin = HashMap<Int, ArrayList<Int>>()
                val decodedVideoFrames = if (mediaType == CloudDuplicateMediaFilter.VIDEOS) {
                    Array(n) { i -> MediaContentFingerprinter.decodeFrameHashes(fingerprinted[i].second.videoFrameHashes) }
                } else null
                for (i in 0 until n) {
                    val fp = fingerprinted[i].second
                    val dur = if (mediaType == CloudDuplicateMediaFilter.VIDEOS) fp.videoDurationSec else fp.audioDurationSec
                    byDurBin.getOrPut(dur / 5) { ArrayList(2) }.add(i)
                }
                for (i in 0 until n) {
                    stamp++
                    val fpA = fingerprinted[i].second
                    val durA = if (mediaType == CloudDuplicateMediaFilter.VIDEOS) fpA.videoDurationSec else fpA.audioDurationSec
                    val bin = durA / 5
                    for (db in -1..1) {
                        val bucket = byDurBin[bin + db] ?: continue
                        val cap = minOf(bucket.size, MAX_LSH_BUCKET_SIZE)
                        for (k in 0 until cap) {
                            val j = bucket[k]
                            if (j <= i || seenStamp[j] == stamp) continue
                            seenStamp[j] = stamp
                            val fpB = fingerprinted[j].second
                            val simPct = if (mediaType == CloudDuplicateMediaFilter.VIDEOS) {
                                MediaContentFingerprinter.compareVideoFingerprints(
                                    durationASec = fpA.videoDurationSec,
                                    frameHashesA = decodedVideoFrames!![i],
                                    durationBSec = fpB.videoDurationSec,
                                    frameHashesB = decodedVideoFrames[j]
                                )
                            } else {
                                MediaContentFingerprinter.compareAudioFingerprints(
                                    fpA = fpA.audioChromaprint,
                                    durationASec = fpA.audioDurationSec,
                                    fpB = fpB.audioChromaprint,
                                    durationBSec = fpB.audioDurationSec
                                )
                            }
                            if (simPct != null) {
                                union(uf, i, j)
                                edgeScores[packPair(i, j)] = simPct
                            }
                        }
                    }
                }
            }
            CloudDuplicateMediaFilter.DOCUMENTS -> {
                // 4 x 16-bit SimHash LSH bands for O(N) document clustering
                val docTables = Array(4) { HashMap<Int, ArrayList<Int>>() }
                for (i in 0 until n) {
                    val sh = fingerprinted[i].second.docSimHash ?: continue
                    for (b in 0 until 4) {
                        docTables[b].getOrPut(PerceptualImageHasher.hashBand(sh, b)) { ArrayList(2) }.add(i)
                    }
                }
                for (i in 0 until n) {
                    val fpA = fingerprinted[i].second
                    val shA = fpA.docSimHash ?: continue
                    stamp++
                    for (b in 0 until 4) {
                        val bucket = docTables[b][PerceptualImageHasher.hashBand(shA, b)] ?: continue
                        val cap = minOf(bucket.size, MAX_LSH_BUCKET_SIZE)
                        for (k in 0 until cap) {
                            val j = bucket[k]
                            if (j <= i || seenStamp[j] == stamp) continue
                            seenStamp[j] = stamp
                            val fpB = fingerprinted[j].second
                            val simPct = MediaContentFingerprinter.compareDocumentFingerprints(
                                simHashA = shA,
                                tokenSigA = fpA.docTokenSignature,
                                charCountA = fpA.docCharCount,
                                simHashB = fpB.docSimHash,
                                tokenSigB = fpB.docTokenSignature,
                                charCountB = fpB.docCharCount
                            )
                            if (simPct != null) {
                                union(uf, i, j)
                                edgeScores[packPair(i, j)] = simPct
                            }
                        }
                    }
                }
            }
            else -> return
        }

        val clusters = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            val r = find(uf, i)
            if (r != i || clusters.containsKey(r)) {
                clusters.getOrPut(r) { ArrayList(2) }.add(i)
            }
        }
        for (root in clusters.keys) {
            val list = clusters[root]!!
            if (root !in list) list.add(root)
        }

        val reasonLabel = when (mediaType) {
            CloudDuplicateMediaFilter.VIDEOS -> "Similar video (duration + frames)"
            CloudDuplicateMediaFilter.AUDIO -> "Similar audio (chroma fingerprint)"
            CloudDuplicateMediaFilter.DOCUMENTS -> "Similar document (normalized text)"
            else -> "Similar"
        }

        for (members in clusters.values) {
            if (members.size < 2) continue
            var scoreSum = 0
            var scoreCount = 0
            for (aIdx in members.indices) {
                for (bIdx in aIdx + 1 until members.size) {
                    edgeScores[packPair(members[aIdx], members[bIdx])]?.let {
                        scoreSum += it
                        scoreCount++
                    }
                }
            }
            val avgSim = if (scoreCount > 0) (scoreSum / scoreCount).coerceIn(70, 99) else 85
            val tier = if (avgSim >= 93) DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL else DuplicateConfidenceTier.POSSIBLE_SIMILAR
            val entries = members.map { idx ->
                val (lg, fp) = fingerprinted[idx]
                val sha = fp.sha256Hash.ifBlank { lg.primaryItem.sha256Hash }
                val verified = fp.sha256Verified || isVerifiedSha256Hex(sha)
                lg.toEntry(sha, verified, fp.indexStatus, tier)
            }.sortedWith(bestOrder)
            val stableId = "sim_${mediaType.name.lowercase()}_${entries.map { it.internalId }.sorted().joinToString("_").hashCode().toUInt().toString(16)}"
            out.add(
                CloudDuplicateGroup(
                    groupId = stableId,
                    matchKind = CloudDuplicateMatchKind.SIMILAR,
                    mediaFilter = mediaType,
                    reason = reasonLabel,
                    similarityPercent = avgSim,
                    items = entries,
                    confidenceTier = tier
                )
            )
        }
    }

    private fun find(parent: IntArray, x: Int): Int {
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

    private fun union(parent: IntArray, a: Int, b: Int) {
        val ra = find(parent, a)
        val rb = find(parent, b)
        if (ra != rb) parent[ra] = rb
    }

    private fun packPair(a: Int, b: Int): Long =
        (minOf(a, b).toLong() shl 32) or (maxOf(a, b).toLong() and 0xFFFF_FFFFL)

    /**
     * Enforces all permanent-deletion safety rules:
     * 1. Always keeps at least one copy in every duplicate group (respecting explicit user keep overrides).
     * 2. Never schedules deletion of a Telegram message that is also referenced by any kept row.
     */
    fun planSafeDeletion(
        selectedEntryIds: Set<String>,
        allGroups: List<CloudDuplicateGroup>,
        allActiveChannelFiles: List<CloudFileEntity>,
        keptOverridesByGroupId: Map<String, String> = emptyMap()
    ): SafeCloudDeletionPlan {
        if (selectedEntryIds.isEmpty()) {
            return SafeCloudDeletionPlan(emptyList(), emptyList(), emptyList(), emptyList())
        }

        val protectedLastCopy = LinkedHashSet<String>()
        val allowedEntryIds = LinkedHashSet<String>(selectedEntryIds)
        val expandedSelectedFileIds = LinkedHashSet<String>()

        for (group in allGroups) {
            val explicitKeepId = keptOverridesByGroupId[group.groupId]
            val selectedInGroup = group.items.filter { it.internalId in allowedEntryIds }
            if (selectedInGroup.isEmpty()) continue
            if (selectedInGroup.size >= group.items.size) {
                val keepItem = group.items.firstOrNull { it.internalId == explicitKeepId } ?: group.items.first()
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
     * Selects extra copies in EXACT groups only (keeps index 0 or user-chosen keep override).
     * Never selects HIGH_CONFIDENCE_VISUAL or POSSIBLE_SIMILAR items.
     */
    fun selectExactExtrasKeepBest(
        exactGroups: List<CloudDuplicateGroup>,
        keptOverridesByGroupId: Map<String, String> = emptyMap()
    ): Set<String> {
        val selected = LinkedHashSet<String>()
        for (group in exactGroups) {
            if (group.matchKind != CloudDuplicateMatchKind.EXACT ||
                group.confidenceTier != DuplicateConfidenceTier.CONFIRMED_EXACT
            ) continue
            if (group.items.size <= 1) continue
            val keepId = keptOverridesByGroupId[group.groupId]
                ?.takeIf { id -> group.items.any { it.internalId == id } }
                ?: group.items.first().internalId
            for (item in group.items) {
                if (item.internalId != keepId) {
                    selected.add(item.internalId)
                }
            }
        }
        return selected
    }

    /**
     * Explicit user action to select all other copies in a single group while keeping [keepInternalId].
     */
    fun selectGroupDuplicatesKeepingCopy(
        group: CloudDuplicateGroup,
        keepInternalId: String? = null
    ): Set<String> {
        if (group.items.size <= 1) return emptySet()
        val keepId = keepInternalId
            ?.takeIf { id -> group.items.any { it.internalId == id } }
            ?: group.items.first().internalId
        return group.items.mapNotNull { item ->
            if (item.internalId == keepId) null else item.internalId
        }.toSet()
    }
}
