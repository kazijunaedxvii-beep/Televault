package com.example

import androidx.paging.PagingSource
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.gallery.UnifiedGalleryGridPagingSource
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UnifiedGalleryPagerFactory
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class GalleryPagingAndPerfTest {

    private fun buildSyntheticTimeline(itemCount: Int): List<UnifiedGalleryGridEntry> {
        val baseDate = LocalDate.of(2026, 12, 15)
        val items = (0 until itemCount).map { idx ->
            val date = baseDate.minusDays((idx / 12).toLong())
            val tsMs = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() + (idx % 12) * 1000L
            UnifiedGalleryItem(
                stableKey = "local_img_$idx",
                deviceItem = DeviceMediaItem(
                    uniqueKey = "img_$idx",
                    mediaStoreId = idx.toLong() + 1L,
                    contentUriString = "content://media/external/images/media/${idx + 1}",
                    displayName = "IMG_$idx.jpg",
                    mimeType = "image/jpeg",
                    isVideo = false,
                    dateTakenMs = tsMs,
                    dateModifiedSec = tsMs / 1000L,
                    dateAddedSec = tsMs / 1000L,
                    sortTimestampMs = tsMs,
                    durationMs = 0L,
                    sizeBytes = 1024L * (1 + (idx % 50)),
                    width = 4000,
                    height = 3000,
                    bucketId = "camera",
                    bucketName = "Camera",
                    relativePath = "DCIM/Camera/"
                ),
                cloudFile = null,
                isBackedUp = idx % 3 == 0,
                isCloudOnly = false,
                displayName = "IMG_$idx.jpg",
                isVideo = false,
                sortTimestampMs = tsMs,
                durationMs = 0L,
                sizeBytes = 1024L * (1 + (idx % 50)),
                bucketName = "Camera",
                mimeType = "image/jpeg"
            )
        }
        val sections = UnifiedGalleryMerger.groupByMonthYear(items, nowMs = baseDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), zoneId = ZoneOffset.UTC)
        return UnifiedGalleryMerger.buildFlattenedGridEntries(sections)
    }

    @Test
    fun pagingSource_3200Items_supportsInitialLoadAndRandomJumpWithAccuratePlaceholders() = runTest {
        val entries = buildSyntheticTimeline(3200)
        val source = UnifiedGalleryGridPagingSource(entries)
        assertTrue(source.jumpingSupported)

        val initial = source.load(
            PagingSource.LoadParams.Refresh(
                key = null,
                loadSize = 90,
                placeholdersEnabled = true
            )
        ) as PagingSource.LoadResult.Page

        assertEquals(90, initial.data.size)
        assertEquals(0, initial.itemsBefore)
        assertEquals(entries.size - 90, initial.itemsAfter)
        assertNull(initial.prevKey)
        assertEquals(90, initial.nextKey)

        // Simulate fast-scrollbar jumping deep into the 3,200-item gallery
        val jumpStart = 2100
        val jumped = source.load(
            PagingSource.LoadParams.Refresh(
                key = jumpStart,
                loadSize = 60,
                placeholdersEnabled = true
            )
        ) as PagingSource.LoadResult.Page

        assertEquals(60, jumped.data.size)
        assertEquals(jumpStart, jumped.itemsBefore)
        assertEquals(entries.size - (jumpStart + 60), jumped.itemsAfter)
        assertEquals(jumpStart - 60, jumped.prevKey)
        assertEquals(jumpStart + 60, jumped.nextKey)
        assertEquals(entries[jumpStart].gridKey, jumped.data.first().gridKey)
    }

    @Test
    fun pagingSource_emptyList_returnsEmptyPage() = runTest {
        val source = UnifiedGalleryGridPagingSource(emptyList())
        val result = source.load(
            PagingSource.LoadParams.Refresh(
                key = null,
                loadSize = 60,
                placeholdersEnabled = true
            )
        ) as PagingSource.LoadResult.Page

        assertTrue(result.data.isEmpty())
        assertEquals(0, result.itemsBefore)
        assertEquals(0, result.itemsAfter)
        assertNull(result.prevKey)
        assertNull(result.nextKey)
    }

    @Test
    fun timelineIndex_resolvesEveryMonthHeaderAndTileViaBinarySearch() {
        val entries = buildSyntheticTimeline(3000)
        val index = UnifiedGalleryPagerFactory.buildTimelineIndex(entries)

        assertEquals(entries.size, index.totalEntries)
        assertEquals(3000, index.totalItems)
        assertTrue(index.monthSections.size >= 8)

        for (i in entries.indices step 17) {
            val expected = UnifiedGalleryMerger.resolveStickyHeaderLabel(entries, i)
            val actual = index.resolveLabelForGridIndex(i)
            assertEquals("Mismatch at grid index $i", expected, actual)
        }

        // Clamping safety
        assertEquals(index.monthSections.first().label, index.resolveLabelForGridIndex(-5))
        assertEquals(index.monthSections.last().label, index.resolveLabelForGridIndex(entries.size + 100))

        // Direct section lookup
        val sampleSection = index.monthSections[index.monthSections.size / 2]
        assertEquals(sampleSection.headerGridIndex, index.resolveHeaderIndexForSection(sampleSection.sectionKey))
    }

    @Test
    fun thumbnailCacheKey_isDeterministicAndSensitiveToMetadata() {
        val uri = "content://media/external/images/media/42"
        val key1 = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "u42",
            contentUriString = uri,
            dateModifiedSec = 1000L,
            sizeBytes = 2048L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        val key2 = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "u42",
            contentUriString = uri,
            dateModifiedSec = 1000L,
            sizeBytes = 2048L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        val keyModified = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "u42",
            contentUriString = uri,
            dateModifiedSec = 1001L,
            sizeBytes = 2048L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        val keyDifferentUri = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "u42",
            contentUriString = "content://media/external/images/media/99",
            dateModifiedSec = 1000L,
            sizeBytes = 2048L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )

        assertEquals(key1, key2)
        assertNotEquals(key1, keyModified)
        assertNotEquals(key1, keyDifferentUri)
        assertNotNull(
            DeviceMediaThumbnailFetcher.getKnownDiskKey(
                uniqueKey = "u42",
                dateModifiedSec = 1000L,
                sizeBytes = 2048L,
                volumeName = "external_primary"
            )
        )
    }

    @Test
    fun coilCacheKeyNoStat_isStableWithoutFilesystemAccess() {
        val cloud = CloudFileEntity(
            internalId = "cf_10",
            telegramMessageId = 55L,
            telegramChannelId = -100123L,
            originalFilename = "photo.jpg",
            mimeType = "image/jpeg",
            fileSize = 512_000L,
            sha256Hash = "abcdef1234567890",
            uploadTimestamp = 1_700_000_000_000L,
            syncStatus = SyncStatus.SYNCED.name,
            versionNumber = 2
        )
        val k1 = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", cloud, "/nonexistent/thumb_v2.jpg")
        val k2 = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", cloud, "/nonexistent/thumb_v2.jpg")
        val k3 = MediaIdentityUtils.coilCacheKeyNoStat("unified_gallery_cloud", cloud.copy(versionNumber = 3), "/nonexistent/thumb_v3.jpg")

        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
        assertTrue(k1.contains("abcdef12"))
        assertTrue(k1.contains("_v2_"))
    }
}
