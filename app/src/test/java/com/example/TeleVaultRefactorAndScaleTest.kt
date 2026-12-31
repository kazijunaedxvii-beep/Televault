package com.example

import com.example.audio.AudioMetadataNormalizer
import com.example.audio.MusicQueueEngine
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.gallery.GalleryMonthJumpEntry
import com.example.gallery.GalleryPinchZoomLogic
import com.example.search.SearchCategory
import com.example.search.SearchFilterQuery
import com.example.search.SmartSearchEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Focused JVM unit tests covering:
 * - 2 / 3 / 4 / 5 column clamping, bucketed decode sizing, key stability, and empty/large list safety
 * - Standard fast search (filename, folder, MIME, date, EXIF, music metadata) without OCR/object labels
 * - Safe null / corrupted audio metadata fallback for first-install music loading
 */
class TeleVaultRefactorAndScaleTest {

    @Test
    fun `gallery column clamping stays strictly within 2 to 5 columns`() {
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(-10))
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(0))
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(1))
        assertEquals(2, GalleryPinchZoomLogic.clampColumns(2))
        assertEquals(3, GalleryPinchZoomLogic.clampColumns(3))
        assertEquals(4, GalleryPinchZoomLogic.clampColumns(4))
        assertEquals(5, GalleryPinchZoomLogic.clampColumns(5))
        assertEquals(5, GalleryPinchZoomLogic.clampColumns(6))
        assertEquals(5, GalleryPinchZoomLogic.clampColumns(99))
    }

    @Test
    fun `settled thumbnail buckets adapt cleanly across 2 to 5 columns and invalid widths`() {
        val phoneWidth = 1080f
        val bucket2 = GalleryPinchZoomLogic.computeSettledTileBucketPx(phoneWidth, 2)
        val bucket3 = GalleryPinchZoomLogic.computeSettledTileBucketPx(phoneWidth, 3)
        val bucket4 = GalleryPinchZoomLogic.computeSettledTileBucketPx(phoneWidth, 4)
        val bucket5 = GalleryPinchZoomLogic.computeSettledTileBucketPx(phoneWidth, 5)

        assertTrue("2-col bucket should be at least as sharp as 5-col bucket", bucket2 >= bucket5)
        assertTrue(bucket3 >= bucket4)
        assertTrue(bucket4 >= bucket5)
        assertEquals(
            GalleryPinchZoomLogic.SHARED_THUMB_BUCKET_PHONE_PX,
            GalleryPinchZoomLogic.computeSettledTileBucketPx(Float.NaN, 3)
        )
        assertEquals(
            GalleryPinchZoomLogic.SHARED_THUMB_BUCKET_PHONE_PX,
            GalleryPinchZoomLogic.computeSettledTileBucketPx(-50f, 4)
        )
    }

    @Test
    fun `empty and large 10000-item gallery scroll targets stay non-negative and in bounds`() {
        assertNull(
            GalleryPinchZoomLogic.computeScrollTarget(
                anchorIndex = 0,
                desiredTopOffsetY = 120,
                totalCount = 0,
                newColumns = 3,
                gridWidthPx = 1080f,
                horizontalSpacingPx = 4f,
                verticalSpacingPx = 4f,
                headerHeightPx = 96f,
                monthSections = emptyList()
            )
        )

        val total = 10_000
        val sections = listOf(
            GalleryMonthJumpEntry("2026-12", "December 2026", headerGridIndex = 0, itemCount = 4_999),
            GalleryMonthJumpEntry("2026-11", "November 2026", headerGridIndex = 5_000, itemCount = 4_999)
        )
        for (cols in 2..5) {
            val target = GalleryPinchZoomLogic.computeScrollTarget(
                anchorIndex = 7_543,
                desiredTopOffsetY = 340,
                totalCount = total,
                newColumns = cols,
                gridWidthPx = 1080f,
                horizontalSpacingPx = 4f,
                verticalSpacingPx = 4f,
                headerHeightPx = 96f,
                monthSections = sections
            )
            assertNotNull(target)
            assertTrue("index in bounds for cols=$cols", target!!.index in 0 until total)
            assertTrue("scrollOffset non-negative for cols=$cols", target.scrollOffset >= 0)
        }
    }

    @Test
    fun `loaded key index map produces stable unique lookups and ignores missing keys`() {
        val map = GalleryPinchZoomLogic.buildLoadedKeyIndexMap(
            totalCount = 500,
            centerIndex = 200,
            windowRadius = 10,
            peekKey = { idx -> if (idx % 2 == 0) "item_$idx" else null }
        )
        assertEquals(190, map["item_190"])
        assertEquals(210, map["item_210"])
        assertNull(map["item_191"])
        assertTrue(map.keys.size == map.values.toSet().size)
    }

    @Test
    fun `standard search matches filenames folders mime dates exif and music metadata without ocr or object labels`() {
        val folders = listOf(
            VirtualFolderEntity("f_trips", "Kyoto Trip", null, 1_000L),
            VirtualFolderEntity("f_music", "Synth Collection", null, 1_000L)
        )
        val files = listOf(
            CloudFileEntity(
                internalId = "p1",
                telegramChannelId = -1L,
                telegramMessageId = 10L,
                telegramFileId = 100,
                telegramRemoteFileId = null,
                originalFilename = "Fushimi_Inari.jpg",
                mimeType = "image/jpeg",
                fileSize = 2_000L,
                sha256Hash = "sha1",
                uploadTimestamp = 20_000L,
                folderId = "f_trips",
                relativePath = "DCIM/Kyoto/Fushimi_Inari.jpg",
                exifSummary = "Camera: Sony A7IV • f/2.8",
                ocrText = "secret_removed_ocr_token",
                aiLabels = "temple_removed_object_token"
            ),
            CloudFileEntity(
                internalId = "a1",
                telegramChannelId = -1L,
                telegramMessageId = 11L,
                telegramFileId = 101,
                telegramRemoteFileId = null,
                originalFilename = "02_raw_file.m4a",
                mimeType = "audio/mp4",
                fileSize = 8_000L,
                sha256Hash = "sha2",
                uploadTimestamp = 30_000L,
                folderId = "f_music"
            )
        )

        assertEquals(
            listOf("p1"),
            SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "kyoto sony")).map { it.internalId }
        )
        assertEquals(
            listOf("p1"),
            SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "image/jpeg")).map { it.internalId }
        )
        assertTrue(
            SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "secret_removed_ocr_token")).isEmpty()
        )
        assertTrue(
            SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "temple_removed_object_token")).isEmpty()
        )
        assertEquals(
            listOf("a1"),
            SmartSearchEngine.filterFiles(
                files = files,
                folders = folders,
                query = SearchFilterQuery(text = "neon horizon", category = SearchCategory.AUDIO),
                extraTextById = { file -> if (file.internalId == "a1") "Neon Horizon Vaporwave" else null }
            ).map { it.internalId }
        )
    }

    @Test
    fun `audio metadata normalizer and format inference handle null and malformed inputs safely`() {
        assertTrue(AudioMetadataNormalizer.cleanDisplayTitle(null, null).isNotBlank())
        assertTrue(AudioMetadataNormalizer.cleanDisplayTitle("   ", "01_Night_Drive.mp3").isNotBlank())
        assertNull(AudioMetadataNormalizer.cleanDisplayArtist(null, null))
        assertNull(AudioMetadataNormalizer.cleanDisplayArtist("   ", null))
        assertEquals("FLAC", MusicQueueEngine.inferAudioFormatLabel("song.flac", ""))
        assertEquals("WAV", MusicQueueEngine.inferAudioFormatLabel("mixdown.wav", "audio/wav"))
        assertEquals("M4A", MusicQueueEngine.inferAudioFormatLabel("track.m4a", "audio/mp4"))
    }
}
