package com.example

import com.example.gallery.computeDirectionalLookaheadIndices
import com.example.share.FileTypeDetector
import com.example.share.SharedFileCategory
import com.example.viewer.NetworkAdaptiveImagePolicy
import com.example.viewer.NetworkQualityTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryPerfAndShareTest {

    @Test
    fun directionalLookahead_scrollingDown_prioritizesVisibleThenBelow() {
        val indices = computeDirectionalLookaheadIndices(
            totalSize = 100,
            firstVisibleIndex = 20,
            visibleCount = 9,
            columnCount = 3,
            scrollingUp = false
        )
        // Visible range 20..28 comes first in forward order.
        assertEquals((20..28).toList(), indices.take(9))
        // Next items look ahead below (29..40 = 12 items = cols * 4).
        assertEquals((29..40).toList(), indices.subList(9, 21))
        // Trailing buffer behind (14..19 = 6 items = cols * 2).
        assertEquals((19 downTo 14).toList(), indices.subList(21, 27))
        assertEquals(27, indices.size)
        assertEquals(indices.size, indices.toSet().size)
    }

    @Test
    fun directionalLookahead_scrollingUp_prioritizesVisibleThenAbove() {
        val indices = computeDirectionalLookaheadIndices(
            totalSize = 100,
            firstVisibleIndex = 20,
            visibleCount = 9,
            columnCount = 3,
            scrollingUp = true
        )
        // Visible range 28 downTo 20 comes first.
        assertEquals((28 downTo 20).toList(), indices.take(9))
        // Lookahead above (19 downTo 8 = 12 items).
        assertEquals((19 downTo 8).toList(), indices.subList(9, 21))
        // Trailing buffer below (29..34 = 6 items).
        assertEquals((29..34).toList(), indices.subList(21, 27))
        assertEquals(27, indices.size)
    }

    @Test
    fun directionalLookahead_boundsSafelyOnShortAndEmptyLists() {
        assertTrue(computeDirectionalLookaheadIndices(0, 0, 9, 3, false).isEmpty())
        val short = computeDirectionalLookaheadIndices(5, 0, 9, 3, false)
        assertEquals(listOf(0, 1, 2, 3, 4), short)
    }

    @Test
    fun networkAdaptivePolicy_scalesByConnectivityAndPromotesOnZoom() {
        assertEquals(
            NetworkQualityTier.OFFLINE,
            NetworkAdaptiveImagePolicy.resolveTier(
                isConnected = false,
                isMetered = false,
                isWifiOrEthernet = false,
                downstreamKbps = 0
            )
        )
        assertEquals(
            NetworkQualityTier.SLOW,
            NetworkAdaptiveImagePolicy.resolveTier(
                isConnected = true,
                isMetered = true,
                isWifiOrEthernet = false,
                downstreamKbps = 600
            )
        )
        assertEquals(
            NetworkQualityTier.MEDIUM,
            NetworkAdaptiveImagePolicy.resolveTier(
                isConnected = true,
                isMetered = true,
                isWifiOrEthernet = false,
                downstreamKbps = 3_000
            )
        )
        assertEquals(
            NetworkQualityTier.FAST,
            NetworkAdaptiveImagePolicy.resolveTier(
                isConnected = true,
                isMetered = false,
                isWifiOrEthernet = true,
                downstreamKbps = 25_000
            )
        )

        assertEquals(1080, NetworkAdaptiveImagePolicy.resolveViewerTargetPx(2400, NetworkQualityTier.SLOW, false))
        assertEquals(1600, NetworkAdaptiveImagePolicy.resolveViewerTargetPx(2400, NetworkQualityTier.MEDIUM, false))
        assertEquals(2400, NetworkAdaptiveImagePolicy.resolveViewerTargetPx(2400, NetworkQualityTier.FAST, false))
        // Zoom always promotes to full resolution even on slow networks.
        assertEquals(2400, NetworkAdaptiveImagePolicy.resolveViewerTargetPx(2400, NetworkQualityTier.SLOW, true))
    }

    @Test
    fun fileTypeDetector_prefersMagicBytesOverWrongOrMissingExtensions() {
        val jpegHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val pdfHeader = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
        val mp3Header = "ID3\u0004\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val flacHeader = "fLaC\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val oggOpusHeader = "OggS\u0000\u0002\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000OpusHead".toByteArray(Charsets.ISO_8859_1)
        val webpHeader = "RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)
        val mp4Header = "\u0000\u0000\u0000\u0018ftypisom".toByteArray(Charsets.ISO_8859_1)

        // Extensionless JPEG
        val jpg = FileTypeDetector.detect(jpegHeader, null, "photo_no_ext")
        assertEquals(SharedFileCategory.PHOTO, jpg.category)
        assertEquals("image/jpeg", jpg.mimeType)
        assertEquals("jpg", jpg.suggestedExtension)

        // PNG misnamed as .txt
        val png = FileTypeDetector.detect(pngHeader, "text/plain", "sneaky.txt")
        assertEquals(SharedFileCategory.PHOTO, png.category)
        assertEquals("image/png", png.mimeType)

        // PDF
        val pdf = FileTypeDetector.detect(pdfHeader, "application/octet-stream", "document")
        assertEquals(SharedFileCategory.DOCUMENT, pdf.category)
        assertEquals("application/pdf", pdf.mimeType)

        // MP3 misnamed as .jpg
        val mp3 = FileTypeDetector.detect(mp3Header, "image/jpeg", "fake_cover.jpg")
        assertEquals(SharedFileCategory.AUDIO, mp3.category)
        assertEquals("audio/mpeg", mp3.mimeType)

        // FLAC
        val flac = FileTypeDetector.detect(flacHeader, null, "track")
        assertEquals(SharedFileCategory.AUDIO, flac.category)
        assertEquals("audio/flac", flac.mimeType)

        // Opus inside OGG
        val opus = FileTypeDetector.detect(oggOpusHeader, "application/octet-stream", "voice_note")
        assertEquals(SharedFileCategory.AUDIO, opus.category)
        assertEquals("audio/opus", opus.mimeType)

        // WebP
        val webp = FileTypeDetector.detect(webpHeader, null, "sticker")
        assertEquals(SharedFileCategory.PHOTO, webp.category)
        assertEquals("image/webp", webp.mimeType)

        // MP4
        val mp4 = FileTypeDetector.detect(mp4Header, "application/octet-stream", "clip")
        assertEquals(SharedFileCategory.VIDEO, mp4.category)
        assertEquals("video/mp4", mp4.mimeType)
    }

    @Test
    fun fileTypeDetector_fallsBackToMimeAndExtensionForUnknownHeader() {
        val unknown = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val zipArchive = FileTypeDetector.detect(unknown, "application/zip", "archive.zip")
        assertEquals(SharedFileCategory.ARCHIVE, zipArchive.category)
        assertEquals("application/zip", zipArchive.mimeType)

        val docx = FileTypeDetector.detect(unknown, null, "report.docx")
        assertEquals(SharedFileCategory.DOCUMENT, docx.category)
    }
}
