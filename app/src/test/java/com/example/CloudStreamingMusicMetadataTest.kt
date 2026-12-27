package com.example

import com.example.audio.AudioBitrateEstimator
import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioMetadataPriorityResolver
import com.example.audio.AudioMetadataSource
import com.example.audio.AudioTagParser
import com.example.audio.StreamingHeaderProbe
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

class CloudStreamingMusicMetadataTest {

    private val minimalPng = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01
    )

    @Test
    fun priorityResolver_prefersEmbeddedOverTelegramAndFilename() {
        val resolved = AudioMetadataPriorityResolver.resolve(
            embeddedTitle = "Barbaad",
            embeddedArtist = "The RISH, Jubin Nautiyal",
            embeddedAlbum = "Saiyaara",
            telegramTitle = "Wrong Telegram Title",
            telegramPerformer = "Wrong Telegram Artist",
            filename = "Other Artist - Other Track.flac"
        )
        assertEquals("Barbaad", resolved.title)
        assertEquals("The RISH, Jubin Nautiyal", resolved.artist)
        assertEquals("Saiyaara", resolved.album)
        assertEquals(AudioMetadataSource.EMBEDDED_TAG, resolved.titleSource)
        assertEquals(AudioMetadataSource.EMBEDDED_TAG, resolved.artistSource)
    }

    @Test
    fun priorityResolver_usesTelegramExplicitFieldsWithoutSwappingWhenTagsMissing() {
        val resolved = AudioMetadataPriorityResolver.resolve(
            embeddedTitle = null,
            embeddedArtist = null,
            telegramTitle = "Barbaad",
            telegramPerformer = "The RISH, Jubin Nautiyal",
            filename = "Fallback Name.flac"
        )
        assertEquals("Barbaad", resolved.title)
        assertEquals("The RISH, Jubin Nautiyal", resolved.artist)
        assertEquals(AudioMetadataSource.TELEGRAM_EXPLICIT, resolved.titleSource)
        assertEquals(AudioMetadataSource.TELEGRAM_EXPLICIT, resolved.artistSource)
    }

    @Test
    fun priorityResolver_neverSwapsArtistAndTitleForFlacFilename() {
        val resolved = AudioMetadataPriorityResolver.resolve(
            filename = "The RISH, Jubin Nautiyal - Barbaad.flac"
        )
        assertEquals("Barbaad", resolved.title)
        assertEquals("The RISH, Jubin Nautiyal", resolved.artist)
        assertEquals(AudioMetadataSource.FILENAME_FALLBACK, resolved.titleSource)
        assertEquals(AudioMetadataSource.FILENAME_FALLBACK, resolved.artistSource)
    }

    @Test
    fun priorityResolver_handlesMissingDashAndAmbiguousMultipleDashesCleanly() {
        val singleName = AudioMetadataPriorityResolver.resolve(
            filename = "MidnightDrive.flac"
        )
        assertEquals("MidnightDrive", singleName.title)
        assertNull(singleName.artist)

        val ambiguous = AudioMetadataPriorityResolver.resolve(
            filename = "Artist - Song - Live Acoustic.flac"
        )
        assertEquals("Artist - Song - Live Acoustic", ambiguous.title)
        assertNull(ambiguous.artist)

        val internalCode = AudioMetadataPriorityResolver.resolve(
            embeddedTitle = "<unknown>",
            embeddedArtist = "550e8400-e29b-41d4-a716-446655440000",
            filename = "AUD-20260101-WA0002.m4a"
        )
        assertEquals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, internalCode.title)
        assertNull(internalCode.artist)
    }

    @Test
    fun bitrateEstimator_respectsPriorityAndArtworkSubtractionEdgeCases() {
        // Exact header bitrate wins
        val fromHeader = AudioBitrateEstimator.resolveBitrate(
            headerBitrateKbps = 920,
            media3BitrateBps = 320_000,
            fileSizeBytes = 25_000_000L,
            durationMs = 200_000L
        )
        assertNotNull(fromHeader)
        assertEquals(920, fromHeader?.kbps)
        assertEquals(false, fromHeader?.isEstimated)

        // Exact Media3 bitrate wins when header is missing
        val fromMedia3 = AudioBitrateEstimator.resolveBitrate(
            headerBitrateKbps = 0,
            media3BitrateBps = -1,
            media3AverageBitrateBps = 320_000,
            fileSizeBytes = 10_000_000L,
            durationMs = 200_000L
        )
        assertEquals(320, fromMedia3?.kbps)
        assertEquals(false, fromMedia3?.isEstimated)

        // Fallback formula subtracts embedded artwork bytes accurately:
        // (12_000_000 - 2_000_000) * 8 / (100 * 1000) = 800 kbps
        val estimated = AudioBitrateEstimator.resolveBitrate(
            headerBitrateKbps = 0,
            media3BitrateBps = -1,
            media3AverageBitrateBps = -1,
            fileSizeBytes = 12_000_000L,
            embeddedArtworkBytes = 2_000_000L,
            durationMs = 100_000L
        )
        assertEquals(800, estimated?.kbps)
        assertEquals(true, estimated?.isEstimated)

        // Edge cases return null safely (zero duration, null size, artwork >= fileSize)
        assertNull(AudioBitrateEstimator.estimateKbps(fileSizeBytes = 10_000_000L, durationMs = 0L))
        assertNull(AudioBitrateEstimator.estimateKbps(fileSizeBytes = null, durationMs = 100_000L))
        assertNull(AudioBitrateEstimator.estimateKbps(fileSizeBytes = 0L, durationMs = 100_000L))
        assertNull(
            AudioBitrateEstimator.estimateKbps(
                fileSizeBytes = 500_000L,
                embeddedArtworkBytes = 600_000L,
                durationMs = 100_000L
            )
        )
    }

    @Test
    fun qualityLine_formatsExactEstimatedAndSampleRateWithBitrate() {
        assertEquals(
            "FLAC • 920 kbps",
            AudioMetadataNormalizer.formatAudioQualityLine("FLAC", bitrateKbps = 920)
        )
        assertEquals(
            "FLAC • ~920 kbps",
            AudioMetadataNormalizer.formatAudioQualityLine("FLAC", bitrateKbps = 920, isEstimatedBitrate = true)
        )
        assertEquals(
            "FLAC • 44.1 kHz / 16-bit • 920 kbps",
            AudioMetadataNormalizer.formatAudioQualityLine(
                formatLabel = "FLAC",
                sampleRateHz = 44_100,
                bitDepth = 16,
                bitrateKbps = 920
            )
        )
    }

    @Test
    fun headerProbe_decodesFlacBlockLengthAndId3SynchsafeSizes() {
        // FLAC block header: type=6 (PICTURE), isLast=true (0x86), length=0x01_80_00 (98_304 bytes)
        val flacHeader = byteArrayOf(0x86.toByte(), 0x01, 0x80.toByte(), 0x00)
        assertEquals(98_304, StreamingHeaderProbe.decodeFlacBlockLength(flacHeader, 0))

        // ID3v2 synchsafe size: 0x00 0x0C 0x00 0x00 = (12 << 14) = 196_608 bytes
        val id3Header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00,
            0x00, 0x0C, 0x00, 0x00, 0x00, 0x00
        )
        assertEquals(196_608, StreamingHeaderProbe.decodeId3v2SynchsafeSize(id3Header, 6))
        assertEquals(
            10 + 196_608,
            StreamingHeaderProbe.nextRequiredPrefixBytes(id3Header, loadedLength = 64 * 1024)
        )

        // Invalid synchsafe byte with MSB set is rejected
        val invalidId3 = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00,
            0x00, 0x80.toByte(), 0x00, 0x00
        )
        assertEquals(-1, StreamingHeaderProbe.decodeId3v2SynchsafeSize(invalidId3, 6))

        // MP4 where mdat precedes moov stops immediately without expanding
        val mp4MdatFirst = ByteArrayOutputStream().apply {
            write(byteArrayOf(0, 0, 0, 16))
            write("ftypisom".toByteArray(StandardCharsets.ISO_8859_1))
            write(byteArrayOf(0, 0, 0, 0))
            write(byteArrayOf(0, 1, 0, 0))
            write("mdat".toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()
        assertNull(StreamingHeaderProbe.nextRequiredPrefixBytes(mp4MdatFirst))

        // Hard cap is strictly enforced for oversized ID3v2 headers
        val hugeId3 = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 0x03, 0x00, 0x00,
            0x0A, 0x00, 0x00, 0x00, 0x00, 0x00
        )
        assertEquals(
            StreamingHeaderProbe.DEFAULT_MAX_HEADER_BYTES,
            StreamingHeaderProbe.nextRequiredPrefixBytes(hugeId3, loadedLength = 64 * 1024)
        )
    }

    @Test
    fun parseFromBytes_extractsSyntheticFlacCommentsAndTracksArtworkBytes() {
        val comments = ByteArrayOutputStream().apply {
            // vendor length = 0
            write(byteArrayOf(0, 0, 0, 0))
            // 2 comments
            write(byteArrayOf(2, 0, 0, 0))
            val c1 = "TITLE=Barbaad".toByteArray(StandardCharsets.UTF_8)
            write(intLe(c1.size))
            write(c1)
            val c2 = "ARTIST=The RISH, Jubin Nautiyal".toByteArray(StandardCharsets.UTF_8)
            write(intLe(c2.size))
            write(c2)
        }.toByteArray()

        val picture = ByteArrayOutputStream().apply {
            write(intBe(3)) // front cover
            val mime = "image/png".toByteArray(StandardCharsets.US_ASCII)
            write(intBe(mime.size))
            write(mime)
            write(intBe(0)) // description length
            write(intBe(1)) // width
            write(intBe(1)) // height
            write(intBe(24)) // color depth
            write(intBe(0)) // indexed colors
            write(intBe(minimalPng.size))
            write(minimalPng)
        }.toByteArray()

        val flac = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(StandardCharsets.US_ASCII))
            // VORBIS_COMMENT block (type 4, not last)
            write(byteArrayOf(4, ((comments.size shr 16) and 0xFF).toByte(), ((comments.size shr 8) and 0xFF).toByte(), (comments.size and 0xFF).toByte()))
            write(comments)
            // PICTURE block (type 6, last => 0x86)
            write(byteArrayOf(0x86.toByte(), ((picture.size shr 16) and 0xFF).toByte(), ((picture.size shr 8) and 0xFF).toByte(), (picture.size and 0xFF).toByte()))
            write(picture)
        }.toByteArray()

        val parsed = AudioTagParser.parseFromBytes(flac)
        assertEquals("Barbaad", parsed.title)
        assertEquals("The RISH, Jubin Nautiyal", parsed.artist)
        assertArrayEquals(minimalPng, parsed.artworkBytes)
        assertEquals("image/png", parsed.artworkMimeType)
        assertTrue(parsed.embeddedArtworkBytes >= minimalPng.size.toLong())
    }

    private fun intBe(value: Int): ByteArray = byteArrayOf(
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )

    private fun intLe(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte()
    )
}
