package com.example.gallery

import androidx.compose.runtime.Immutable
import com.example.core.util.CloudHiddenFilter
import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class GalleryBackupFilter(val label: String) {
    ALL("All"),
    BACKED_UP("Backed Up"),
    NOT_BACKED_UP("Not Backed Up")
}

enum class GalleryBackupVisualState {
    NONE,
    BACKED_UP,
    UPLOADING,
    FAILED
}

@Immutable
data class GalleryTileBackupOverlay(
    val state: GalleryBackupVisualState = GalleryBackupVisualState.NONE,
    val uploadId: String? = null,
    val initialProgress: Float = 0f
)

@Immutable
data class UnifiedGalleryItem(
    val stableKey: String,
    val deviceItem: DeviceMediaItem?,
    val cloudFile: CloudFileEntity?,
    val isBackedUp: Boolean,
    val isCloudOnly: Boolean,
    val displayName: String,
    val isVideo: Boolean,
    val sortTimestampMs: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val bucketName: String,
    val mimeType: String,
    val formattedDuration: String = if (isVideo && durationMs > 0L) {
        DeviceMediaTimelineHelper.formatVideoDuration(durationMs)
    } else {
        ""
    }
)

@Immutable
data class UnifiedGalleryMonthSection(
    val key: String,
    val label: String,
    val items: List<UnifiedGalleryItem>
)

sealed interface UnifiedGalleryGridEntry {
    val gridKey: String

    @Immutable
    data class MonthHeader(
        override val gridKey: String,
        val sectionKey: String,
        val label: String,
        val itemCount: Int,
        val itemKeys: List<String>
    ) : UnifiedGalleryGridEntry

    @Immutable
    data class MediaTile(
        override val gridKey: String,
        val sectionKey: String,
        val sectionLabel: String,
        val item: UnifiedGalleryItem
    ) : UnifiedGalleryGridEntry
}

@Immutable
data class UnifiedGalleryTimelineData(
    val allItems: List<UnifiedGalleryItem> = emptyList(),
    val backedUpCount: Int = 0,
    val notBackedUpCount: Int = 0,
    val itemsByFilter: Map<GalleryBackupFilter, List<UnifiedGalleryItem>> = emptyMap(),
    val entriesByFilter: Map<GalleryBackupFilter, List<UnifiedGalleryGridEntry>> = emptyMap(),
    val timelineIndexByFilter: Map<GalleryBackupFilter, GalleryTimelineIndex> = emptyMap(),
    val contentVersion: Long = 0L
) {
    fun itemsFor(filter: GalleryBackupFilter): List<UnifiedGalleryItem> =
        itemsByFilter[filter] ?: if (filter == GalleryBackupFilter.ALL) allItems else emptyList()

    fun entriesFor(filter: GalleryBackupFilter): List<UnifiedGalleryGridEntry> =
        entriesByFilter[filter] ?: emptyList()

    fun timelineIndexFor(filter: GalleryBackupFilter): GalleryTimelineIndex =
        timelineIndexByFilter[filter] ?: GalleryTimelineIndex()
}

/**
 * Pure, deterministic merger & backup-status detector combining local MediaStore items and
 * confirmed Telegram Cloud media items into a deduplicated Google Photos-style timeline.
 */
object UnifiedGalleryMerger {

    fun isConfirmedBackedUpCloudFile(file: CloudFileEntity): Boolean {
        if (file.isDeleted || file.isVaultLocked) return false
        if (file.isAudio) return false
        if (!file.isImage && !file.isVideo) return false
        if (file.isImage && CloudHiddenFilter.isLikelyMusicArtworkOrPreview(file.originalFilename, file.relativePath)) {
            return false
        }
        if (CloudHiddenFilter.isHiddenOrBlankImage(file)) return false
        if (file.syncStatus != SyncStatus.SYNCED.name) return false
        if (file.telegramChannelId == 0L || file.telegramMessageId <= 0L) return false
        if (file.telegramFileId == null && file.telegramRemoteFileId.isNullOrBlank()) return false
        return true
    }

    fun resolveCloudMediaTimestampMs(file: CloudFileEntity): Long {
        val capturedMs = MediaViewerMetadataHelper.extractCapturedTimestampMs(file.exifSummary)
        if (capturedMs != null && capturedMs > 0L) return capturedMs
        return file.uploadTimestamp.coerceAtLeast(0L)
    }

    fun merge(
        deviceItems: List<DeviceMediaItem>,
        cloudFiles: List<CloudFileEntity>,
        trackedFiles: List<BackupTrackedFileEntity>,
        pendingUploads: List<PendingUploadEntity> = emptyList(),
        localSha256ByKey: Map<String, String> = emptyMap()
    ): List<UnifiedGalleryItem> {
        val confirmedCloudFiles = cloudFiles
            .filter { isConfirmedBackedUpCloudFile(it) }
            .distinctBy { it.internalId }
            .sortedWith(
                compareByDescending<CloudFileEntity> { resolveCloudMediaTimestampMs(it) }
                    .thenByDescending { it.telegramMessageId }
                    .thenBy { it.internalId }
            )

        val confirmedById = confirmedCloudFiles.associateBy { it.internalId }

        // Only uploads still in flight / failed should never be treated as backed up on their own.
        // We keep pendingUploads parameter explicitly so callers/tests can verify in-flight rows
        // never prematurely mark items as backed up.
        @Suppress("UNUSED_VARIABLE")
        val unusedPendingSize = pendingUploads.size

        val cloudBySha = LinkedHashMap<String, MutableList<CloudFileEntity>>()
        val cloudByNameSizeNoSha = LinkedHashMap<Pair<String, Long>, MutableList<CloudFileEntity>>()
        for (cloud in confirmedCloudFiles) {
            val sha = cloud.sha256Hash.trim().lowercase(Locale.US)
            if (sha.isNotBlank()) {
                cloudBySha.getOrPut(sha) { mutableListOf() }.add(cloud)
            } else if (cloud.fileSize > 0L) {
                val key = cloud.originalFilename.trim().lowercase(Locale.US) to cloud.fileSize
                cloudByNameSizeNoSha.getOrPut(key) { mutableListOf() }.add(cloud)
            }
        }

        val trackedConfirmedByUri = LinkedHashMap<String, CloudFileEntity>()
        val trackedConfirmedBySha = LinkedHashMap<String, CloudFileEntity>()
        for (tracked in trackedFiles) {
            if (tracked.status != BackupFileStatus.BACKED_UP.name) continue
            val targetId = tracked.cloudFileInternalId ?: continue
            val liveCloud = confirmedById[targetId] ?: continue
            if (tracked.sourceUri.isNotBlank()) {
                trackedConfirmedByUri.putIfAbsent(tracked.sourceUri, liveCloud)
            }
            val sha = tracked.sha256Hash.trim().lowercase(Locale.US)
            if (sha.isNotBlank()) {
                trackedConfirmedBySha.putIfAbsent(sha, liveCloud)
            }
        }

        val strictlyFilteredDevice = deviceItems.filter { dev ->
            if (dev.isVideo) {
                !CloudHiddenFilter.isHiddenDotEntry(dev.displayName, dev.relativePath) &&
                    !CloudHiddenFilter.isAudioMimeOrExtension(dev.mimeType, dev.displayName)
            } else {
                CloudHiddenFilter.isGenuinePhotoCandidate(
                    mimeType = dev.mimeType,
                    fileName = dev.displayName,
                    relativePath = dev.relativePath,
                    bucketName = dev.bucketName
                )
            }
        }
        val deduplicatedDevice = DeviceMediaTimelineHelper.deduplicateAndSort(strictlyFilteredDevice)
        val matchedCloudIds = HashSet<String>(confirmedCloudFiles.size)
        val coveredSha256s = HashSet<String>(confirmedCloudFiles.size)
        val merged = ArrayList<UnifiedGalleryItem>(deduplicatedDevice.size + confirmedCloudFiles.size)

        val seenStableKeys = HashSet<String>(deduplicatedDevice.size + confirmedCloudFiles.size)
        for (dev in deduplicatedDevice) {
            val devSha = localSha256ByKey[dev.uniqueKey]?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }

            var matchedCloud: CloudFileEntity? = null

            // 1. Cryptographic SHA-256 match against confirmed cloud files
            if (devSha != null) {
                val shaCandidates = cloudBySha[devSha]
                if (!shaCandidates.isNullOrEmpty()) {
                    matchedCloud = shaCandidates.firstOrNull { it.internalId !in matchedCloudIds }
                        ?: shaCandidates.first()
                }
            }

            // 2. Confirmed tracked backup record by exact MediaStore URI (verified size if known)
            if (matchedCloud == null) {
                val uriCandidate = trackedConfirmedByUri[dev.contentUriString]
                if (uriCandidate != null &&
                    (uriCandidate.fileSize <= 0L || dev.sizeBytes <= 0L || uriCandidate.fileSize == dev.sizeBytes) &&
                    (devSha == null || uriCandidate.sha256Hash.isBlank() || uriCandidate.sha256Hash.equals(devSha, ignoreCase = true))
                ) {
                    matchedCloud = uriCandidate
                }
            }

            // 3. Confirmed tracked backup record by SHA-256
            if (matchedCloud == null && devSha != null) {
                matchedCloud = trackedConfirmedBySha[devSha]
            }

            // 4. Metadata fallback ONLY for cloud records lacking SHA-256 (e.g. external Telegram messages)
            if (matchedCloud == null && dev.sizeBytes > 0L) {
                val nameSizeKey = dev.displayName.trim().lowercase(Locale.US) to dev.sizeBytes
                val fallbackCandidates = cloudByNameSizeNoSha[nameSizeKey]
                if (!fallbackCandidates.isNullOrEmpty()) {
                    matchedCloud = fallbackCandidates.firstOrNull {
                        it.internalId !in matchedCloudIds && it.isVideo == dev.isVideo
                    }
                }
            }

            if (matchedCloud != null) {
                matchedCloudIds.add(matchedCloud.internalId)
                val matchedSha = matchedCloud.sha256Hash.trim().lowercase(Locale.US)
                if (matchedSha.isNotBlank()) {
                    coveredSha256s.add(matchedSha)
                }
            }

            val localStableKey = "local_${dev.uniqueKey}"
            if (!seenStableKeys.add(localStableKey)) continue

            merged.add(
                UnifiedGalleryItem(
                    stableKey = localStableKey,
                    deviceItem = dev,
                    cloudFile = matchedCloud,
                    isBackedUp = matchedCloud != null,
                    isCloudOnly = false,
                    displayName = dev.displayName,
                    isVideo = dev.isVideo,
                    sortTimestampMs = dev.sortTimestampMs,
                    durationMs = dev.durationMs,
                    sizeBytes = dev.sizeBytes,
                    bucketName = dev.bucketName,
                    mimeType = dev.mimeType
                )
            )
        }

        // Add cloud-only backed up photos & videos (deleted locally, cache cleared, or from another device)
        val seenCloudOnlyShas = HashSet<String>(confirmedCloudFiles.size)
        for (cloud in confirmedCloudFiles) {
            if (cloud.internalId in matchedCloudIds) continue
            val cloudSha = cloud.sha256Hash.trim().lowercase(Locale.US)
            if (cloudSha.isNotBlank()) {
                if (cloudSha in coveredSha256s) continue
                if (!seenCloudOnlyShas.add(cloudSha)) continue
            }

            val cloudStableKey = "cloud_${cloud.internalId}"
            if (!seenStableKeys.add(cloudStableKey)) continue

            merged.add(
                UnifiedGalleryItem(
                    stableKey = cloudStableKey,
                    deviceItem = null,
                    cloudFile = cloud,
                    isBackedUp = true,
                    isCloudOnly = true,
                    displayName = cloud.originalFilename,
                    isVideo = cloud.isVideo,
                    sortTimestampMs = resolveCloudMediaTimestampMs(cloud),
                    durationMs = cloud.durationSeconds.coerceAtLeast(0) * 1000L,
                    sizeBytes = cloud.fileSize,
                    bucketName = cloud.relativePath?.substringBeforeLast('/', "")
                        ?.substringAfterLast('/')
                        ?.takeIf { it.isNotBlank() }
                        ?: "TeleVault Cloud",
                    mimeType = cloud.mimeType
                )
            )
        }

        merged.sortWith(
            compareByDescending<UnifiedGalleryItem> { it.sortTimestampMs }
                .thenByDescending { it.cloudFile?.telegramMessageId ?: 0L }
                .thenByDescending { it.deviceItem?.mediaStoreId ?: 0L }
                .thenBy { it.stableKey }
        )

        return merged
    }

    fun filterItems(
        items: List<UnifiedGalleryItem>,
        filter: GalleryBackupFilter
    ): List<UnifiedGalleryItem> = when (filter) {
        GalleryBackupFilter.ALL -> items
        GalleryBackupFilter.BACKED_UP -> items.filter { it.isBackedUp }
        GalleryBackupFilter.NOT_BACKED_UP -> items.filter { !it.isBackedUp }
    }

    fun groupByMonthYear(
        items: List<UnifiedGalleryItem>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<UnifiedGalleryMonthSection> {
        if (items.isEmpty()) return emptyList()
        val sorted = items.sortedWith(
            compareByDescending<UnifiedGalleryItem> { it.sortTimestampMs }
                .thenByDescending { it.cloudFile?.telegramMessageId ?: 0L }
                .thenByDescending { it.deviceItem?.mediaStoreId ?: 0L }
                .thenBy { it.stableKey }
        )
        return groupSortedByMonthYear(sorted, nowMs, zoneId)
    }

    private fun groupSortedByMonthYear(
        sorted: List<UnifiedGalleryItem>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<UnifiedGalleryMonthSection> {
        if (sorted.isEmpty()) return emptyList()
        val currentYear = Instant.ofEpochMilli(nowMs).atZone(zoneId).year
        val sameYearFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())
        val withYearFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

        val grouped = LinkedHashMap<YearMonth, MutableList<UnifiedGalleryItem>>()
        for (item in sorted) {
            val ts = item.sortTimestampMs.coerceAtLeast(0L)
            val localDate = Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate()
            val ym = YearMonth.from(localDate)
            grouped.getOrPut(ym) { mutableListOf() }.add(item)
        }

        return grouped.entries.map { (ym, sectionItems) ->
            val sampleDate = ym.atDay(1)
            val label = if (ym.year == currentYear) {
                sameYearFormatter.format(sampleDate)
            } else {
                withYearFormatter.format(sampleDate)
            }
            UnifiedGalleryMonthSection(
                key = "${ym.year}-${ym.monthValue}",
                label = label,
                items = sectionItems
            )
        }
    }

    private val unifiedComparator = compareByDescending<UnifiedGalleryItem> { it.sortTimestampMs }
        .thenByDescending { it.cloudFile?.telegramMessageId ?: 0L }
        .thenByDescending { it.deviceItem?.mediaStoreId ?: 0L }
        .thenBy { it.stableKey }

    private fun isSortedByTimelineOrder(items: List<UnifiedGalleryItem>): Boolean {
        for (i in 1 until items.size) {
            if (unifiedComparator.compare(items[i - 1], items[i]) > 0) return false
        }
        return true
    }

    fun buildTimelineData(
        items: List<UnifiedGalleryItem>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): UnifiedGalleryTimelineData {
        if (items.isEmpty()) return UnifiedGalleryTimelineData()
        val sortedAll = if (isSortedByTimelineOrder(items)) items else items.sortedWith(unifiedComparator)
        val backedUp = ArrayList<UnifiedGalleryItem>(sortedAll.size / 2)
        val notBackedUp = ArrayList<UnifiedGalleryItem>(sortedAll.size / 2)
        for (item in sortedAll) {
            if (item.isBackedUp) backedUp.add(item) else notBackedUp.add(item)
        }
        val allEntries = buildFlattenedGridEntries(groupSortedByMonthYear(sortedAll, nowMs, zoneId))
        val backedEntries = buildFlattenedGridEntries(groupSortedByMonthYear(backedUp, nowMs, zoneId))
        val unbackedEntries = buildFlattenedGridEntries(groupSortedByMonthYear(notBackedUp, nowMs, zoneId))
        val allIndex = UnifiedGalleryPagerFactory.buildTimelineIndex(allEntries)
        val backedIndex = UnifiedGalleryPagerFactory.buildTimelineIndex(backedEntries)
        val unbackedIndex = UnifiedGalleryPagerFactory.buildTimelineIndex(unbackedEntries)
        val contentVersion = computeTimelineContentVersion(sortedAll)
        return UnifiedGalleryTimelineData(
            allItems = sortedAll,
            backedUpCount = backedUp.size,
            notBackedUpCount = notBackedUp.size,
            itemsByFilter = mapOf(
                GalleryBackupFilter.ALL to sortedAll,
                GalleryBackupFilter.BACKED_UP to backedUp,
                GalleryBackupFilter.NOT_BACKED_UP to notBackedUp
            ),
            entriesByFilter = mapOf(
                GalleryBackupFilter.ALL to allEntries,
                GalleryBackupFilter.BACKED_UP to backedEntries,
                GalleryBackupFilter.NOT_BACKED_UP to unbackedEntries
            ),
            timelineIndexByFilter = mapOf(
                GalleryBackupFilter.ALL to allIndex,
                GalleryBackupFilter.BACKED_UP to backedIndex,
                GalleryBackupFilter.NOT_BACKED_UP to unbackedIndex
            ),
            contentVersion = contentVersion
        )
    }

    private fun computeTimelineContentVersion(items: List<UnifiedGalleryItem>): Long {
        var h = 1125899906842597L xor items.size.toLong()
        for (item in items) {
            h = h * 31L + item.stableKey.hashCode()
            h = h * 31L + item.sortTimestampMs
            h = h * 31L + (if (item.isBackedUp) 1L else 0L)
            h = h * 31L + (item.cloudFile?.thumbnailLocalPath?.hashCode()?.toLong() ?: 0L)
            h = h * 31L + (item.deviceItem?.dateModifiedSec ?: 0L)
            h = h * 31L + item.sizeBytes
            h = h * 31L + (if (item.isVideo) 1L else 0L)
            h = h * 31L + item.displayName.hashCode()
        }
        return h
    }

    fun buildFlattenedGridEntries(
        sections: List<UnifiedGalleryMonthSection>
    ): List<UnifiedGalleryGridEntry> {
        if (sections.isEmpty()) return emptyList()
        val expectedSize = sections.sumOf { it.items.size + 1 }
        val entries = ArrayList<UnifiedGalleryGridEntry>(expectedSize)
        val seenKeys = HashSet<String>(expectedSize)
        for (section in sections) {
            val baseHeaderKey = "header_${section.key}"
            val headerKey = if (seenKeys.add(baseHeaderKey)) {
                baseHeaderKey
            } else {
                var suffix = 2
                var candidate = "${baseHeaderKey}_$suffix"
                while (!seenKeys.add(candidate)) {
                    suffix++
                    candidate = "${baseHeaderKey}_$suffix"
                }
                candidate
            }
            val uniqueSectionItems = ArrayList<UnifiedGalleryItem>(section.items.size)
            for (item in section.items) {
                if (seenKeys.add(item.stableKey)) {
                    uniqueSectionItems.add(item)
                }
            }
            entries.add(
                UnifiedGalleryGridEntry.MonthHeader(
                    gridKey = headerKey,
                    sectionKey = section.key,
                    label = section.label,
                    itemCount = uniqueSectionItems.size,
                    itemKeys = uniqueSectionItems.map { it.stableKey }
                )
            )
            for (item in uniqueSectionItems) {
                entries.add(
                    UnifiedGalleryGridEntry.MediaTile(
                        gridKey = item.stableKey,
                        sectionKey = section.key,
                        sectionLabel = section.label,
                        item = item
                    )
                )
            }
        }
        return entries
    }

    fun resolveStickyHeaderLabel(
        entries: List<UnifiedGalleryGridEntry>,
        firstVisibleItemIndex: Int
    ): String? {
        if (entries.isEmpty()) return null
        val safeIdx = firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
        return when (val entry = entries[safeIdx]) {
            is UnifiedGalleryGridEntry.MonthHeader -> entry.label
            is UnifiedGalleryGridEntry.MediaTile -> entry.sectionLabel
        }
    }
}

object UnifiedGalleryBackupOverlayResolver {

    fun resolveUploadOverlays(
        items: List<UnifiedGalleryItem>,
        pendingUploads: List<PendingUploadEntity>,
        trackedFiles: List<BackupTrackedFileEntity> = emptyList(),
        localSha256ByKey: Map<String, String> = emptyMap()
    ): Map<String, GalleryTileBackupOverlay> {
        if (items.isEmpty() || (pendingUploads.isEmpty() && trackedFiles.isEmpty())) {
            return emptyMap()
        }

        val relevantPending = pendingUploads.filter {
            it.status == SyncStatus.PENDING.name ||
                it.status == SyncStatus.UPLOADING.name ||
                it.status == SyncStatus.FAILED.name
        }
        val relevantTracked = trackedFiles.filter {
            it.status == BackupFileStatus.UPLOADING.name ||
                it.status == BackupFileStatus.FAILED.name
        }
        if (relevantPending.isEmpty() && relevantTracked.isEmpty()) {
            return emptyMap()
        }

        val pendingByReplaceId = HashMap<String, PendingUploadEntity>()
        val pendingByUri = HashMap<String, PendingUploadEntity>()
        val pendingBySha = HashMap<String, PendingUploadEntity>()
        val pendingByNameSize = HashMap<Pair<String, Long>, PendingUploadEntity>()

        for (pending in relevantPending) {
            pending.replaceExistingFileId?.takeIf { it.isNotBlank() }?.let { repId ->
                pendingByReplaceId.merge(repId, pending, ::preferHigherPriorityPending)
            }
            if (pending.sourceUri.isNotBlank()) {
                pendingByUri.merge(pending.sourceUri, pending, ::preferHigherPriorityPending)
            }
            val sha = pending.sha256Hash.trim().lowercase(Locale.US)
            if (sha.isNotBlank()) {
                pendingBySha.merge(sha, pending, ::preferHigherPriorityPending)
            }
            if (pending.fileSize > 0L && pending.originalFilename.isNotBlank()) {
                val key = pending.originalFilename.trim().lowercase(Locale.US) to pending.fileSize
                pendingByNameSize.merge(key, pending, ::preferHigherPriorityPending)
            }
        }

        val trackedByUri = HashMap<String, BackupTrackedFileEntity>()
        val trackedBySha = HashMap<String, BackupTrackedFileEntity>()
        val trackedByNameSize = HashMap<Pair<String, Long>, BackupTrackedFileEntity>()

        for (tracked in relevantTracked) {
            if (tracked.sourceUri.isNotBlank()) {
                trackedByUri.merge(tracked.sourceUri, tracked, ::preferHigherPriorityTracked)
            }
            val sha = tracked.sha256Hash.trim().lowercase(Locale.US)
            if (sha.isNotBlank()) {
                trackedBySha.merge(sha, tracked, ::preferHigherPriorityTracked)
            }
            if (tracked.fileSize > 0L && tracked.fileName.isNotBlank()) {
                val key = tracked.fileName.trim().lowercase(Locale.US) to tracked.fileSize
                trackedByNameSize.merge(key, tracked, ::preferHigherPriorityTracked)
            }
        }

        val result = HashMap<String, GalleryTileBackupOverlay>()
        for (item in items) {
            if (item.isBackedUp) {
                val repId = item.cloudFile?.internalId
                val replacePending = repId?.let { pendingByReplaceId[it] }
                if (replacePending != null) {
                    toOverlay(replacePending)?.let { result[item.stableKey] = it }
                }
                continue
            }

            val dev = item.deviceItem ?: continue
            val devSha = localSha256ByKey[dev.uniqueKey]?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
            val nameSizeKey = dev.displayName.trim().lowercase(Locale.US) to dev.sizeBytes

            val matchedPending = pendingByUri[dev.contentUriString]
                ?: devSha?.let { pendingBySha[it] }
                ?: if (dev.sizeBytes > 0L) pendingByNameSize[nameSizeKey] else null

            if (matchedPending != null) {
                toOverlay(matchedPending)?.let { result[item.stableKey] = it }
                continue
            }

            val matchedTracked = trackedByUri[dev.contentUriString]
                ?: devSha?.let { trackedBySha[it] }
                ?: if (dev.sizeBytes > 0L) trackedByNameSize[nameSizeKey] else null

            if (matchedTracked != null) {
                toOverlay(matchedTracked)?.let { result[item.stableKey] = it }
            }
        }

        return result
    }

    fun resolveTileOverlay(
        item: UnifiedGalleryItem,
        activeOverlays: Map<String, GalleryTileBackupOverlay>
    ): GalleryTileBackupOverlay {
        activeOverlays[item.stableKey]?.let { return it }
        return if (item.isBackedUp) {
            GalleryTileBackupOverlay(state = GalleryBackupVisualState.BACKED_UP)
        } else {
            GalleryTileBackupOverlay(state = GalleryBackupVisualState.NONE)
        }
    }

    private fun pendingPriority(status: String): Int = when (status) {
        SyncStatus.UPLOADING.name -> 3
        SyncStatus.PENDING.name -> 2
        SyncStatus.FAILED.name -> 1
        else -> 0
    }

    private fun preferHigherPriorityPending(a: PendingUploadEntity, b: PendingUploadEntity): PendingUploadEntity =
        if (pendingPriority(b.status) > pendingPriority(a.status)) b else a

    private fun trackedPriority(status: String): Int = when (status) {
        BackupFileStatus.UPLOADING.name -> 2
        BackupFileStatus.FAILED.name -> 1
        else -> 0
    }

    private fun preferHigherPriorityTracked(a: BackupTrackedFileEntity, b: BackupTrackedFileEntity): BackupTrackedFileEntity =
        if (trackedPriority(b.status) > trackedPriority(a.status)) b else a

    private fun toOverlay(pending: PendingUploadEntity): GalleryTileBackupOverlay? = when (pending.status) {
        SyncStatus.UPLOADING.name -> {
            val initial = if (pending.fileSize > 0L) {
                (pending.bytesUploaded.toFloat() / pending.fileSize.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
            GalleryTileBackupOverlay(
                state = GalleryBackupVisualState.UPLOADING,
                uploadId = pending.uploadId,
                initialProgress = initial
            )
        }
        SyncStatus.FAILED.name -> GalleryTileBackupOverlay(
            state = GalleryBackupVisualState.FAILED,
            uploadId = pending.uploadId
        )
        else -> null
    }

    private fun toOverlay(tracked: BackupTrackedFileEntity): GalleryTileBackupOverlay? = when (tracked.status) {
        BackupFileStatus.UPLOADING.name -> GalleryTileBackupOverlay(
            state = GalleryBackupVisualState.UPLOADING,
            uploadId = tracked.pendingUploadId
        )
        BackupFileStatus.FAILED.name -> GalleryTileBackupOverlay(
            state = GalleryBackupVisualState.FAILED,
            uploadId = tracked.pendingUploadId
        )
        else -> null
    }
}

