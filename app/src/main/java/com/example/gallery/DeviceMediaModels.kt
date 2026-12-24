package com.example.gallery

import android.net.Uri
import androidx.compose.runtime.Immutable
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Immutable
data class DeviceMediaItem(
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
) {
    fun contentUri(): Uri = Uri.parse(contentUriString)
}

@Immutable
data class DeviceMediaMonthSection(
    val key: String,
    val label: String,
    val items: List<DeviceMediaItem>
)

@Immutable
data class DeviceMediaAlbum(
    val bucketId: String,
    val bucketName: String,
    val itemCount: Int,
    val coverItem: DeviceMediaItem
)

sealed interface GalleryGridEntry {
    val gridKey: String

    data class MonthHeader(
        override val gridKey: String,
        val sectionKey: String,
        val label: String,
        val itemCount: Int,
        val itemKeys: List<String>
    ) : GalleryGridEntry

    data class MediaTile(
        override val gridKey: String,
        val sectionKey: String,
        val sectionLabel: String,
        val item: DeviceMediaItem
    ) : GalleryGridEntry
}

object DeviceMediaTimelineHelper {

    fun resolveMediaSortTimestampMs(
        dateTakenMs: Long,
        dateModifiedSec: Long,
        dateAddedSec: Long
    ): Long {
        val normalizedTaken = when {
            dateTakenMs >= 100_000_000_000L -> dateTakenMs
            dateTakenMs > 0L -> dateTakenMs * 1000L
            else -> 0L
        }
        if (normalizedTaken > 0L) return normalizedTaken
        val sec = maxOf(dateModifiedSec.coerceAtLeast(0L), dateAddedSec.coerceAtLeast(0L))
        return sec * 1000L
    }

    fun deduplicateAndSort(items: List<DeviceMediaItem>): List<DeviceMediaItem> {
        if (items.isEmpty()) return emptyList()
        val seenKeys = HashSet<String>(items.size)
        val seenUris = HashSet<String>(items.size)
        val seenVolumeIds = HashSet<String>(items.size)
        val seenPathSigs = HashSet<String>(items.size)
        val preSorted = items.sortedWith(
            compareByDescending<DeviceMediaItem> { it.sortTimestampMs }
                .thenByDescending { it.width.toLong() * it.height.toLong() }
                .thenByDescending { it.mediaStoreId }
                .thenBy { it.uniqueKey }
        )
        val unique = ArrayList<DeviceMediaItem>(preSorted.size)
        for (item in preSorted) {
            if (!seenKeys.add(item.uniqueKey)) continue
            if (!seenUris.add(item.contentUriString)) continue
            if (item.mediaStoreId > 0L) {
                val volNorm = item.volumeName?.trim()?.lowercase(Locale.US)
                    ?.takeUnless { it.isBlank() || it == "external" || it == "external_primary" }
                    ?: "primary"
                val kind = if (item.isVideo) "vid" else "img"
                val volIdKey = "${kind}_${volNorm}_${item.mediaStoreId}"
                if (!seenVolumeIds.add(volIdKey)) continue
            }
            if (!item.relativePath.isNullOrBlank() && item.sizeBytes > 0L) {
                val kind = if (item.isVideo) "vid" else "img"
                val normPath = item.relativePath.replace('\\', '/').trim('/').lowercase(Locale.US)
                val normName = item.displayName.trim().lowercase(Locale.US)
                val pathSig = "$kind:$normPath/$normName:${item.sizeBytes}"
                if (!seenPathSigs.add(pathSig)) continue
            }
            unique.add(item)
        }
        unique.sortWith(
            compareByDescending<DeviceMediaItem> { it.sortTimestampMs }
                .thenByDescending { it.mediaStoreId }
                .thenBy { it.uniqueKey }
        )
        return unique
    }

    fun groupByMonthYear(
        items: List<DeviceMediaItem>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DeviceMediaMonthSection> {
        if (items.isEmpty()) return emptyList()
        val sorted = deduplicateAndSort(items)
        val currentYear = Instant.ofEpochMilli(nowMs).atZone(zoneId).year
        val sameYearFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())
        val withYearFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

        val grouped = LinkedHashMap<YearMonth, MutableList<DeviceMediaItem>>()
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
            DeviceMediaMonthSection(
                key = "${ym.year}-${ym.monthValue}",
                label = label,
                items = sectionItems
            )
        }
    }

    fun buildFlattenedGridEntries(
        sections: List<DeviceMediaMonthSection>
    ): List<GalleryGridEntry> {
        if (sections.isEmpty()) return emptyList()
        val entries = ArrayList<GalleryGridEntry>(sections.sumOf { it.items.size + 1 })
        for (section in sections) {
            entries.add(
                GalleryGridEntry.MonthHeader(
                    gridKey = "header_${section.key}",
                    sectionKey = section.key,
                    label = section.label,
                    itemCount = section.items.size,
                    itemKeys = section.items.map { it.uniqueKey }
                )
            )
            for (item in section.items) {
                entries.add(
                    GalleryGridEntry.MediaTile(
                        gridKey = item.uniqueKey,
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
        entries: List<GalleryGridEntry>,
        firstVisibleItemIndex: Int
    ): String? {
        if (entries.isEmpty()) return null
        val safeIdx = firstVisibleItemIndex.coerceIn(0, entries.lastIndex)
        return when (val entry = entries[safeIdx]) {
            is GalleryGridEntry.MonthHeader -> entry.label
            is GalleryGridEntry.MediaTile -> entry.sectionLabel
        }
    }

    fun buildAlbums(items: List<DeviceMediaItem>): List<DeviceMediaAlbum> {
        if (items.isEmpty()) return emptyList()
        val sorted = deduplicateAndSort(items)
        val byBucket = LinkedHashMap<String, MutableList<DeviceMediaItem>>()
        for (item in sorted) {
            val normalizedId = item.bucketId.ifBlank {
                item.bucketName.ifBlank { "device_media" }
            }
            byBucket.getOrPut(normalizedId) { mutableListOf() }.add(item)
        }
        return byBucket.entries.map { (bucketId, bucketItems) ->
            val cover = bucketItems.first()
            val name = cover.bucketName.ifBlank { "Device Media" }
            DeviceMediaAlbum(
                bucketId = bucketId,
                bucketName = name,
                itemCount = bucketItems.size,
                coverItem = cover
            )
        }.sortedWith(
            compareByDescending<DeviceMediaAlbum> {
                it.bucketName.equals("Camera", ignoreCase = true)
            }.thenByDescending {
                it.bucketName.equals("Screenshots", ignoreCase = true)
            }.thenByDescending {
                it.bucketName.equals("Download", ignoreCase = true) ||
                    it.bucketName.equals("Downloads", ignoreCase = true)
            }.thenByDescending { it.itemCount }
                .thenBy { it.bucketName.lowercase(Locale.getDefault()) }
        )
    }

    fun formatVideoDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%d:%02d", minutes, seconds)
        }
    }
}
