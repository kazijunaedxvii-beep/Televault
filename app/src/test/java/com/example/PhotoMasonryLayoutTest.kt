package com.example

import androidx.compose.ui.unit.dp
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.gallery.PhotoAspectRatioCache
import com.example.gallery.computeMasonryColumnCount
import com.example.gallery.groupPhotosByMonthYear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class PhotoMasonryLayoutTest {

    @Test
    fun `groupPhotosByMonthYear organizes photos chronologically by month and year`() {
        val zone = ZoneId.of("UTC")
        val nowMs = ZonedDateTime.of(2026, 12, 12, 10, 0, 0, 0, zone).toInstant().toEpochMilli()

        val dec1 = samplePhoto("p1", 10L, ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, zone).toInstant().toEpochMilli(), 1080, 1920)
        val dec2 = samplePhoto("p2", 11L, ZonedDateTime.of(2026, 12, 11, 15, 0, 0, 0, zone).toInstant().toEpochMilli(), 1920, 1080)
        val nov = samplePhoto("p3", 12L, ZonedDateTime.of(2026, 11, 22, 8, 0, 0, 0, zone).toInstant().toEpochMilli(), 1200, 1200)
        val lastYear = samplePhoto("p4", 13L, ZonedDateTime.of(2025, 12, 25, 18, 0, 0, 0, zone).toInstant().toEpochMilli(), 3000, 4000)

        val sections = groupPhotosByMonthYear(
            photos = listOf(nov, lastYear, dec1, dec2),
            nowMs = nowMs,
            zoneId = zone
        )

        assertEquals(3, sections.size)
        assertEquals("December", sections[0].label)
        assertEquals(listOf("p2", "p1"), sections[0].items.map { it.internalId })

        assertEquals("November", sections[1].label)
        assertEquals(listOf("p3"), sections[1].items.map { it.internalId })

        assertEquals("December 2025", sections[2].label)
        assertEquals(listOf("p4"), sections[2].items.map { it.internalId })
    }

    @Test
    fun `computeMasonryColumnCount returns 4 on mobile and scales cleanly on wider screens`() {
        assertEquals(4, computeMasonryColumnCount(360.dp))
        assertEquals(4, computeMasonryColumnCount(412.dp))
        assertEquals(4, computeMasonryColumnCount(599.dp))
        assertTrue(computeMasonryColumnCount(680.dp) >= 5)
        assertTrue(computeMasonryColumnCount(960.dp) >= 6)
    }

    @Test
    fun `PhotoAspectRatioCache preserves portrait and landscape natural aspect ratios`() {
        PhotoAspectRatioCache.clear()
        val nowMs = 1_700_000_000_000L

        val portrait = samplePhoto("portrait", 1L, nowMs, width = 1080, height = 1920)
        val landscape = samplePhoto("landscape", 2L, nowMs, width = 1920, height = 1080)
        val extremePan = samplePhoto("pan", 3L, nowMs, width = 4000, height = 400)
        val unknown = samplePhoto("unknown", 4L, nowMs, width = 0, height = 0)

        val pRatio = PhotoAspectRatioCache.resolveKnownRatio(portrait)
        val lRatio = PhotoAspectRatioCache.resolveKnownRatio(landscape)
        val panRatio = PhotoAspectRatioCache.resolveKnownRatio(extremePan)

        assertTrue("Portrait ratio should be < 1", pRatio < 1f)
        assertEquals(1080f / 1920f, pRatio, 0.001f)
        assertTrue("Landscape ratio should be > 1", lRatio > 1f)
        assertEquals(1920f / 1080f, lRatio, 0.001f)
        assertEquals(2.2f, panRatio, 0.001f)

        assertEquals(1f, PhotoAspectRatioCache.resolveKnownRatio(unknown), 0.001f)
        PhotoAspectRatioCache.put("unknown", 3f / 4f)
        assertEquals(0.75f, PhotoAspectRatioCache.resolveKnownRatio(unknown), 0.001f)
    }

    private fun samplePhoto(
        id: String,
        messageId: Long,
        timestampMs: Long,
        width: Int,
        height: Int
    ): CloudFileEntity = CloudFileEntity(
        internalId = id,
        telegramChannelId = -1001L,
        telegramMessageId = messageId,
        telegramFileId = messageId.toInt(),
        telegramRemoteFileId = "remote_$id",
        originalFilename = "$id.jpg",
        mimeType = "image/jpeg",
        fileSize = 2_000_000L,
        sha256Hash = "sha_$id",
        uploadTimestamp = timestampMs,
        mediaWidth = width,
        mediaHeight = height,
        syncStatus = SyncStatus.SYNCED.name
    )
}
