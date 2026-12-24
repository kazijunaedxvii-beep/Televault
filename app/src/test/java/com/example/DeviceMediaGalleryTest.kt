package com.example

import android.Manifest
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaTimelineHelper
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class DeviceMediaGalleryTest {

    private fun sampleItem(
        id: Long,
        isVideo: Boolean = false,
        dateTakenMs: Long,
        dateModifiedSec: Long = 0L,
        dateAddedSec: Long = 0L,
        durationMs: Long = 0L,
        bucketName: String = "Camera",
        uriOverride: String? = null
    ): DeviceMediaItem {
        val prefix = if (isVideo) "vid" else "img"
        val resolvedSort = DeviceMediaTimelineHelper.resolveMediaSortTimestampMs(
            dateTakenMs = dateTakenMs,
            dateModifiedSec = dateModifiedSec,
            dateAddedSec = dateAddedSec
        )
        return DeviceMediaItem(
            uniqueKey = "${prefix}_$id",
            mediaStoreId = id,
            contentUriString = uriOverride ?: "content://media/external/$prefix/$id",
            displayName = if (isVideo) "VID_$id.mp4" else "IMG_$id.jpg",
            mimeType = if (isVideo) "video/mp4" else "image/jpeg",
            isVideo = isVideo,
            dateTakenMs = dateTakenMs,
            dateModifiedSec = dateModifiedSec,
            dateAddedSec = dateAddedSec,
            sortTimestampMs = resolvedSort,
            durationMs = durationMs,
            sizeBytes = 1_500_000L,
            width = 1080,
            height = 1920,
            bucketId = "bucket_$bucketName",
            bucketName = bucketName,
            relativePath = "DCIM/$bucketName/"
        )
    }

    @Test
    fun `permission evaluation handles Android 14 partial, full, and denied states`() {
        val full = GalleryPermissionHelper.evaluatePermissionState(34) { perm ->
            perm == Manifest.permission.READ_MEDIA_IMAGES || perm == Manifest.permission.READ_MEDIA_VIDEO
        }
        assertEquals(GalleryPermissionState.FULL_GRANTED, full)

        val partial = GalleryPermissionHelper.evaluatePermissionState(34) { perm ->
            perm == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        assertEquals(GalleryPermissionState.PARTIAL_GRANTED, partial)
        assertTrue(GalleryPermissionHelper.hasAnyMediaAccess(partial))
        assertTrue(GalleryPermissionHelper.canQueryImages(34) { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED })
        assertTrue(GalleryPermissionHelper.canQueryVideos(34) { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED })

        val denied = GalleryPermissionHelper.evaluatePermissionState(34) { false }
        assertEquals(GalleryPermissionState.DENIED, denied)
        assertFalse(GalleryPermissionHelper.hasAnyMediaAccess(denied))
    }

    @Test
    fun `permission evaluation handles Android 13 and legacy API levels`() {
        val api33Partial = GalleryPermissionHelper.evaluatePermissionState(33) { perm ->
            perm == Manifest.permission.READ_MEDIA_IMAGES
        }
        assertEquals(GalleryPermissionState.PARTIAL_GRANTED, api33Partial)
        assertTrue(GalleryPermissionHelper.canQueryImages(33) { it == Manifest.permission.READ_MEDIA_IMAGES })
        assertFalse(GalleryPermissionHelper.canQueryVideos(33) { it == Manifest.permission.READ_MEDIA_IMAGES })

        val api32Granted = GalleryPermissionHelper.evaluatePermissionState(32) { perm ->
            perm == Manifest.permission.READ_EXTERNAL_STORAGE
        }
        assertEquals(GalleryPermissionState.FULL_GRANTED, api32Granted)

        val api32Denied = GalleryPermissionHelper.evaluatePermissionState(32) { false }
        assertEquals(GalleryPermissionState.DENIED, api32Denied)
    }

    @Test
    fun `deduplicateAndSort removes duplicates and orders newest first`() {
        val t1 = 1_700_000_000_000L
        val t2 = 1_710_000_000_000L
        val t3 = 1_720_000_000_000L

        val result = DeviceMediaTimelineHelper.deduplicateAndSort(
            listOf(
                sampleItem(1, dateTakenMs = t1),
                sampleItem(2, isVideo = true, dateTakenMs = t3, durationMs = 5_000L),
                sampleItem(1, dateTakenMs = t1), // duplicate uniqueKey
                sampleItem(3, dateTakenMs = 0L, dateModifiedSec = t2 / 1000L),
                sampleItem(4, dateTakenMs = t2, uriOverride = "content://media/external/img/1") // duplicate URI
            )
        )

        assertEquals(listOf("vid_2", "img_4", "img_3"), result.map { it.uniqueKey })
    }

    @Test
    fun `groupByMonthYear and sticky header resolution track scroll index accurately`() {
        val zone = ZoneOffset.UTC
        val nowMs = ZonedDateTime.of(2026, 12, 20, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val dec2026 = ZonedDateTime.of(2026, 12, 10, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val nov2026 = ZonedDateTime.of(2026, 11, 15, 9, 0, 0, 0, zone).toInstant().toEpochMilli()
        val dec2025 = ZonedDateTime.of(2025, 12, 2, 9, 0, 0, 0, zone).toInstant().toEpochMilli()

        val sections = DeviceMediaTimelineHelper.groupByMonthYear(
            items = listOf(
                sampleItem(1, dateTakenMs = dec2025),
                sampleItem(2, dateTakenMs = dec2026),
                sampleItem(3, isVideo = true, dateTakenMs = nov2026, durationMs = 9_000L)
            ),
            nowMs = nowMs,
            zoneId = zone
        )

        assertEquals(listOf("December", "November", "December 2025"), sections.map { it.label })

        val entries = DeviceMediaTimelineHelper.buildFlattenedGridEntries(sections)
        assertEquals(6, entries.size)
        assertEquals("December", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 0))
        assertEquals("December", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 1))
        assertEquals("November", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 2))
        assertEquals("November", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 3))
        assertEquals("December 2025", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 4))
        assertEquals("December 2025", DeviceMediaTimelineHelper.resolveStickyHeaderLabel(entries, 5))
    }

    @Test
    fun `buildAlbums groups Camera, Screenshots, Downloads, and WhatsApp with newest covers`() {
        val items = listOf(
            sampleItem(10, dateTakenMs = 1_700_000_000_000L, bucketName = "WhatsApp Images"),
            sampleItem(11, dateTakenMs = 1_705_000_000_000L, bucketName = "Downloads"),
            sampleItem(12, dateTakenMs = 1_710_000_000_000L, bucketName = "Camera"),
            sampleItem(13, dateTakenMs = 1_720_000_000_000L, bucketName = "Camera"),
            sampleItem(14, dateTakenMs = 1_715_000_000_000L, bucketName = "Screenshots")
        )

        val albums = DeviceMediaTimelineHelper.buildAlbums(items)
        assertEquals(4, albums.size)
        assertEquals("Camera", albums[0].bucketName)
        assertEquals(2, albums[0].itemCount)
        assertEquals("img_13", albums[0].coverItem.uniqueKey)
        assertEquals("Screenshots", albums[1].bucketName)
    }

    @Test
    fun `formatVideoDuration formats seconds, minutes, and hours`() {
        assertEquals("0:05", DeviceMediaTimelineHelper.formatVideoDuration(5_000L))
        assertEquals("0:09", DeviceMediaTimelineHelper.formatVideoDuration(9_400L))
        assertEquals("1:05", DeviceMediaTimelineHelper.formatVideoDuration(65_000L))
        assertEquals("1:01:05", DeviceMediaTimelineHelper.formatVideoDuration(3_665_000L))
    }

    @Test
    fun `large gallery benchmark groups and flattens 1500 items rapidly`() {
        val base = 1_750_000_000_000L
        val items = (1..1500).map { idx ->
            sampleItem(
                id = idx.toLong(),
                isVideo = idx % 7 == 0,
                dateTakenMs = base - (idx * 3_600_000L),
                durationMs = if (idx % 7 == 0) 8_000L else 0L
            )
        }
        val start = System.currentTimeMillis()
        val sections = DeviceMediaTimelineHelper.groupByMonthYear(items, nowMs = base)
        val flattened = DeviceMediaTimelineHelper.buildFlattenedGridEntries(sections)
        val albums = DeviceMediaTimelineHelper.buildAlbums(items)
        val elapsedMs = System.currentTimeMillis() - start

        assertTrue(sections.isNotEmpty())
        assertEquals(1500 + sections.size, flattened.size)
        assertEquals(1, albums.size)
        assertTrue("Expected < 500ms, got ${elapsedMs}ms", elapsedMs < 500L)
    }
}
