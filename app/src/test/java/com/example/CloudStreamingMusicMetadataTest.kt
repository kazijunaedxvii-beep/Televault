package com.example

import com.example.audio.AudioBitrateEstimator
import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioMetadataPriorityResolver
import com.example.audio.AudioMetadataReader
import com.example.audio.AudioMetadataSource
import com.example.audio.AudioTagParser
import com.example.audio.AudioTagReader
import com.example.audio.AudioTrackMeta
import com.example.audio.ByteArrayRangeByteSource
import com.example.audio.MusicQueueEngine
import com.example.audio.StreamingHeaderProbe
import com.example.database.AudioMetadataEntity
import com.example.database.AudioMetadataExtractionStatus
import com.example.database.CloudFileEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun mergeAndOrderTracks_replacesStaleRawFilenamesAndSuppressesBlankArtist() {
        val cloudTrack1 = CloudFileEntity(
            internalId = "track_rahman",
            telegramChannelId = -1001L,
            telegramMessageId = 101L,
            originalFilename = "A.R. Rahman & Javed Ali - Guzarish.mp3",
            mimeType = "audio/mpeg",
            fileSize = 8_400_000L,
            sha256Hash = "hash1",
            uploadTimestamp = 1_700_000_000L
        )
        val cloudTrack2 = CloudFileEntity(
            internalId = "track_wav",
            telegramChannelId = -1001L,
            telegramMessageId = 102L,
            originalFilename = "Ocean_Waves_01.wav",
            mimeType = "audio/wav",
            fileSize = 18_000_000L,
            sha256Hash = "hash2",
            uploadTimestamp = 1_700_000_100L
        )
        val cachedMeta = mapOf(
            "track_rahman" to AudioTrackMeta(
                internalId = "track_rahman",
                title = "Guzarish (HD)",
                artist = "A.R. Rahman, Javed Ali",
                album = "Ghajini",
                bitrateKbps = 320,
                extractionStatus = AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
            )
        )

        val merged = MusicQueueEngine.mergeAndOrderTracks(
            cloudTracks = listOf(cloudTrack1, cloudTrack2),
            localTracks = emptyList(),
            excludedCloudIds = emptySet(),
            queueOrder = emptyList(),
            metadataMap = cachedMeta
        )

        assertEquals(2, merged.size)
        val first = merged.first { it.id == "track_rahman" }
        assertEquals("Guzarish (HD)", first.displayTitle)
        assertEquals("A.R. Rahman, Javed Ali", AudioMetadataNormalizer.displayArtistOrNull(first.artist))
        assertEquals(320, first.bitrateKbps)

        val second = merged.first { it.id == "track_wav" }
        assertEquals("Ocean Waves 01", second.displayTitle)
        assertNull(AudioMetadataNormalizer.displayArtistOrNull(second.artist))
    }

    @Test
    fun normalizer_cleansWavFilenamesWithoutAudioTrackPlaceholderWhilePreservingOpaqueIds() {
        assertEquals("Ocean Waves 01", AudioMetadataNormalizer.cleanDisplayTitle(null, "Ocean_Waves_01.wav"))
        assertEquals("Recording_001", AudioMetadataNormalizer.cleanDisplayTitle(null, "Recording_001.m4a"))
        assertEquals(
            AudioMetadataNormalizer.DEFAULT_TRACK_TITLE,
            AudioMetadataNormalizer.cleanDisplayTitle(null, "1000065900.wav")
        )
        assertEquals(
            AudioMetadataNormalizer.DEFAULT_TRACK_TITLE,
            AudioMetadataNormalizer.cleanDisplayTitle(null, "AUD-20260101-WA0002.m4a")
        )
    }

    @Test
    fun parseFromBytes_extractsWavListInfoAndEmbeddedId3WithOddPaddingAndCorruptBoundsGuard() {
        // Odd-length INAM ("Midnight\u0000" = 9 bytes -> requires 1 pad byte) + IART + IPRD + ITRK + ICRD + IGNR
        val infoChunk = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(StandardCharsets.ISO_8859_1))
            writeRiffSubChunk("INAM", "Midnight\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("IART", "Studio Ensemble\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("IPRD", "Acoustic Sessions\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("ITRK", "4\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("ICRD", "2024\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("IGNR", "Ambient\u0000".toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()

        // fmt chunk: PCM stereo 48kHz 24-bit (byteRate = 48000 * 2 * 3 = 288000)
        val fmtChunk = ByteArrayOutputStream().apply {
            write(shortLe(1)) // PCM
            write(shortLe(2)) // channels
            write(intLe(48_000)) // sampleRate
            write(intLe(288_000)) // byteRate
            write(shortLe(6)) // blockAlign
            write(shortLe(24)) // bitDepth
        }.toByteArray()

        val id3Body = ByteArrayOutputStream().apply {
            writeId3TextFrame("TIT2", "Overriding ID3 Title")
            writeId3TextFrame("TALB", "High-Res WAV Album")
            writeId3ApicFrame("image/png", minimalPng)
        }.toByteArray()
        val id3Tag = ByteArrayOutputStream().apply {
            write("ID3".toByteArray(StandardCharsets.ISO_8859_1))
            write(byteArrayOf(0x03, 0x00, 0x00))
            write(synchsafeBe(id3Body.size))
            write(id3Body)
        }.toByteArray()

        val wavBytes = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(1024))
            write("WAVE".toByteArray(StandardCharsets.ISO_8859_1))
            writeRiffSubChunk("fmt ", fmtChunk)
            writeRiffSubChunk("LIST", infoChunk)
            writeRiffSubChunk("id3 ", id3Tag)
            // Corrupt truncated trailing chunk should not throw or loop
            write("JUNK".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(0x7F00_0000))
        }.toByteArray()

        val parsed = AudioTagParser.parseFromBytes(wavBytes)
        assertEquals("Overriding ID3 Title", parsed.title)
        assertEquals("Studio Ensemble", parsed.artist)
        assertEquals("High-Res WAV Album", parsed.album)
        assertEquals(4, parsed.trackNumber)
        assertEquals(2024, parsed.year)
        assertEquals("Ambient", parsed.genre)
        assertEquals(48_000, parsed.sampleRateHz)
        assertEquals(24, parsed.bitDepth)
        assertEquals(2, parsed.channels)
        assertArrayEquals(minimalPng, parsed.artworkBytes)
    }

    @Test
    fun parseWavTrailingChunks_andStreamingHeaderProbe_handlePostDataMetadataSafely() {
        val tailInfo = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(StandardCharsets.ISO_8859_1))
            writeRiffSubChunk("INAM", "After Data Title\u0000".toByteArray(StandardCharsets.UTF_8))
            writeRiffSubChunk("IART", "After Data Artist\u0000".toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()
        val tailSlice = ByteArrayOutputStream().apply {
            write(ByteArray(32) { 0x55 }) // simulated tail of PCM `data` payload
            writeRiffSubChunk("LIST", tailInfo)
        }.toByteArray()

        val trailingParsed = AudioTagParser.parseWavTrailingChunks(tailSlice)
        assertEquals("After Data Title", trailingParsed.title)
        assertEquals("After Data Artist", trailingParsed.artist)

        // Streaming WAV with large `data` chunk stops immediately instead of downloading audio payload
        val largeDataWavPrefix = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(40_000_044))
            write("WAVE".toByteArray(StandardCharsets.ISO_8859_1))
            writeRiffSubChunk("fmt ", ByteArray(16))
            write("data".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(40_000_000))
            write(ByteArray(64))
        }.toByteArray()
        assertNull(
            StreamingHeaderProbe.nextRequiredPrefixBytes(
                loaded = largeDataWavPrefix,
                loadedLength = largeDataWavPrefix.size
            )
        )

        // Streaming WAV with a small `data` chunk followed by a post-data LIST chunk expanding past 64KB
        val smallDataPostListHeader = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(80_000))
            write("WAVE".toByteArray(StandardCharsets.ISO_8859_1))
            writeRiffSubChunk("fmt ", ByteArray(16))
            writeRiffSubChunk("data", ByteArray(2048))
            write("LIST".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(70_000))
        }.toByteArray()
        val expanded = StreamingHeaderProbe.nextRequiredPrefixBytes(
            loaded = smallDataPostListHeader,
            loadedLength = 65_536
        )
        assertNotNull(expanded)
        assertTrue(expanded!! > 65_536)
    }

    @Test
    fun shouldBackfillCloudStream_respectsVerifiedStatusAndTtl() {
        val now = 1_750_000_000_000L
        val verifiedEntity = AudioMetadataEntity(
            fileId = "f1",
            stableFileKey = "key1",
            uriOrRef = "stream_probed://-100/1",
            extractionStatus = AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name,
            lastVerifiedMs = now,
            schemaVersion = AudioMetadataReader.META_SCHEMA_VERSION,
            parserVersion = AudioMetadataReader.CURRENT_PARSER_VERSION
        )
        assertFalse(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = verifiedEntity,
                hasCachedEmbeddedArt = true,
                stableKey = "key1",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )

        val recentFallback = verifiedEntity.copy(
            extractionStatus = AudioMetadataExtractionStatus.FALLBACK_FILENAME.name,
            lastVerifiedMs = now - 10_000L
        )
        assertFalse(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = recentFallback,
                hasCachedEmbeddedArt = false,
                stableKey = "key1",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )
        assertTrue(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = recentFallback,
                hasCachedEmbeddedArt = false,
                stableKey = "key1",
                isStreamableAudio = true,
                forceRefresh = true,
                nowMs = now
            )
        )

        val expiredFallback = recentFallback.copy(
            lastVerifiedMs = now - AudioMetadataReader.FALLBACK_RETRY_TTL_MS - 1_000L
        )
        assertTrue(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = expiredFallback,
                hasCachedEmbeddedArt = false,
                stableKey = "key1",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )
    }

    private fun ByteArrayOutputStream.writeRiffSubChunk(id: String, payload: ByteArray) {
        write(id.toByteArray(StandardCharsets.ISO_8859_1))
        write(intLe(payload.size))
        write(payload)
        if ((payload.size and 1) != 0) write(0)
    }

    private fun ByteArrayOutputStream.writeId3TextFrame(frameId: String, text: String) {
        val textBytes = text.toByteArray(StandardCharsets.UTF_8)
        val frameSize = 1 + textBytes.size
        write(frameId.toByteArray(StandardCharsets.ISO_8859_1))
        write(intBe(frameSize))
        write(byteArrayOf(0, 0))
        write(3) // UTF-8
        write(textBytes)
    }

    private fun ByteArrayOutputStream.writeId3ApicFrame(mime: String, imageBytes: ByteArray) {
        val mimeBytes = mime.toByteArray(StandardCharsets.ISO_8859_1)
        val frameSize = 1 + mimeBytes.size + 1 + 1 + 1 + imageBytes.size
        write("APIC".toByteArray(StandardCharsets.ISO_8859_1))
        write(intBe(frameSize))
        write(byteArrayOf(0, 0))
        write(0) // ISO-8859-1
        write(mimeBytes)
        write(0)
        write(3) // Front cover
        write(0) // Empty description
        write(imageBytes)
    }

    private fun synchsafeBe(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7F).toByte(),
        ((value shr 14) and 0x7F).toByte(),
        ((value shr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte()
    )

    private fun shortLe(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte()
    )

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

    private fun longBe(value: Long): ByteArray = byteArrayOf(
        ((value ushr 56) and 0xFF).toByte(),
        ((value ushr 48) and 0xFF).toByte(),
        ((value ushr 40) and 0xFF).toByte(),
        ((value ushr 32) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        (value and 0xFF).toByte()
    )

    @Test
    fun audioTagReader_parsesWavTrailingChunksPastAudioPayload() {
        val baos = ByteArrayOutputStream()
        baos.write("RIFF".toByteArray(StandardCharsets.ISO_8859_1))
        val riffLenPos = baos.size()
        baos.write(intLe(0)) // placeholder
        baos.write("WAVE".toByteArray(StandardCharsets.ISO_8859_1))

        // fmt chunk (PCM 16-bit 44100Hz 2ch)
        val fmtPayload = ByteArrayOutputStream().apply {
            write(shortLe(1)) // PCM format
            write(shortLe(2)) // 2 channels
            write(intLe(44100)) // sample rate
            write(intLe(44100 * 2 * 2)) // byte rate
            write(shortLe(4)) // block align
            write(shortLe(16)) // bits per sample
        }.toByteArray()
        baos.writeRiffSubChunk("fmt ", fmtPayload)

        // data chunk (audio payload of 64KB)
        val dataPayload = ByteArray(64 * 1024)
        baos.writeRiffSubChunk("data", dataPayload)

        // LIST / INFO chunk AFTER data payload
        val infoList = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(StandardCharsets.ISO_8859_1))
            val inam = "Wav Song Title".toByteArray(StandardCharsets.UTF_8)
            write("INAM".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(inam.size))
            write(inam)
            if ((inam.size and 1) != 0) write(0)

            val iart = "Wav Artist".toByteArray(StandardCharsets.UTF_8)
            write("IART".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(iart.size))
            write(iart)
            if ((iart.size and 1) != 0) write(0)

            val iprd = "Wav Album".toByteArray(StandardCharsets.UTF_8)
            write("IPRD".toByteArray(StandardCharsets.ISO_8859_1))
            write(intLe(iprd.size))
            write(iprd)
            if ((iprd.size and 1) != 0) write(0)
        }.toByteArray()
        baos.writeRiffSubChunk("LIST", infoList)

        val fullBytes = baos.toByteArray()
        val riffLen = fullBytes.size - 8
        fullBytes[riffLenPos] = (riffLen and 0xFF).toByte()
        fullBytes[riffLenPos + 1] = ((riffLen ushr 8) and 0xFF).toByte()
        fullBytes[riffLenPos + 2] = ((riffLen ushr 16) and 0xFF).toByte()
        fullBytes[riffLenPos + 3] = ((riffLen ushr 24) and 0xFF).toByte()

        val source = ByteArrayRangeByteSource(fullBytes)
        val result = AudioTagReader.parse(source)

        assertEquals("Wav Song Title", result.title)
        assertEquals("Wav Artist", result.artist)
        assertEquals("Wav Album", result.album)
        assertEquals(44100, result.sampleRateHz)
        assertEquals(16, result.bitDepth)
        assertEquals(2, result.channels)
    }

    @Test
    fun audioTagReader_parsesMp4AlacWithLargesizeMdatBeforeMoov() {
        val baos = ByteArrayOutputStream()

        // ftyp
        val ftypPayload = ByteArrayOutputStream().apply {
            write("M4A ".toByteArray(StandardCharsets.ISO_8859_1))
            write(intBe(0)) // minor version
            write("M4A mp42isom".toByteArray(StandardCharsets.ISO_8859_1))
        }.toByteArray()
        baos.write(intBe(8 + ftypPayload.size))
        baos.write("ftyp".toByteArray(StandardCharsets.ISO_8859_1))
        baos.write(ftypPayload)

        // mdat with 64-bit largesize (size = 1)
        val mdatPayloadLen = 64 * 1024L
        baos.write(intBe(1)) // 1 indicates 64-bit largesize
        baos.write("mdat".toByteArray(StandardCharsets.ISO_8859_1))
        val totalMdatBoxSize = 16L + mdatPayloadLen
        baos.write(longBe(totalMdatBoxSize))
        baos.write(ByteArray(mdatPayloadLen.toInt()))

        // ilst atom inside udta -> meta (with 4-byte version/flags) -> ilst
        fun writeIlstDataAtom(tag: String, text: String): ByteArray {
            val out = ByteArrayOutputStream()
            val textBytes = text.toByteArray(StandardCharsets.UTF_8)
            val dataAtomLen = 16 + textBytes.size
            out.write(intBe(dataAtomLen))
            out.write("data".toByteArray(StandardCharsets.ISO_8859_1))
            out.write(intBe(1)) // type flag: UTF-8
            out.write(intBe(0)) // locale
            out.write(textBytes)

            val tagBytes = out.toByteArray()
            val itemOut = ByteArrayOutputStream()
            itemOut.write(intBe(8 + tagBytes.size))
            itemOut.write(tag.toByteArray(StandardCharsets.ISO_8859_1))
            itemOut.write(tagBytes)
            return itemOut.toByteArray()
        }

        val ilstPayload = ByteArrayOutputStream().apply {
            write(writeIlstDataAtom("\u00A9nam", "Lossless Track"))
            write(writeIlstDataAtom("\u00A9ART", "Audiophile Artist"))
            write(writeIlstDataAtom("\u00A9alb", "Lossless Album"))
        }.toByteArray()

        val ilstAtom = ByteArrayOutputStream().apply {
            write(intBe(8 + ilstPayload.size))
            write("ilst".toByteArray(StandardCharsets.ISO_8859_1))
            write(ilstPayload)
        }.toByteArray()

        val metaAtom = ByteArrayOutputStream().apply {
            val metaPayloadLen = 4 + ilstAtom.size
            write(intBe(8 + metaPayloadLen))
            write("meta".toByteArray(StandardCharsets.ISO_8859_1))
            write(intBe(0)) // 4-byte version and flags
            write(ilstAtom)
        }.toByteArray()

        val udtaAtom = ByteArrayOutputStream().apply {
            write(intBe(8 + metaAtom.size))
            write("udta".toByteArray(StandardCharsets.ISO_8859_1))
            write(metaAtom)
        }.toByteArray()

        val moovAtom = ByteArrayOutputStream().apply {
            write(intBe(8 + udtaAtom.size))
            write("moov".toByteArray(StandardCharsets.ISO_8859_1))
            write(udtaAtom)
        }.toByteArray()

        baos.write(moovAtom)

        val source = ByteArrayRangeByteSource(baos.toByteArray())
        val result = AudioTagReader.parse(source)

        assertEquals("Lossless Track", result.title)
        assertEquals("Audiophile Artist", result.artist)
        assertEquals("Lossless Album", result.album)
    }

    @Test
    fun shouldBackfillCloudStream_invalidatesStaleParserVersionAndPlaceholder() {
        val now = 1_750_000_000_000L
        val verifiedV0 = AudioMetadataEntity(
            fileId = "f_stale",
            stableFileKey = "key_stale",
            uriOrRef = "stream_probed://-100/1",
            title = "Track01",
            artist = "Artist",
            extractionStatus = AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name,
            lastVerifiedMs = now,
            schemaVersion = AudioMetadataReader.META_SCHEMA_VERSION,
            parserVersion = 0
        )
        // Stale parser version MUST trigger backfill so WAV / ALAC tags are re-scanned
        assertTrue(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = verifiedV0,
                hasCachedEmbeddedArt = true,
                stableKey = "key_stale",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )

        val placeholderEntity = verifiedV0.copy(
            parserVersion = AudioMetadataReader.CURRENT_PARSER_VERSION,
            title = "Audio Track",
            artist = "Unknown Artist"
        )
        // Placeholder title/artist MUST trigger backfill
        assertTrue(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = placeholderEntity,
                hasCachedEmbeddedArt = true,
                stableKey = "key_stale",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )

        val freshEntity = placeholderEntity.copy(
            title = "Real Song",
            artist = "Real Artist"
        )
        // Up-to-date parser with real tags does not backfill needlessly
        assertFalse(
            AudioMetadataReader.shouldBackfillCloudStream(
                existing = freshEntity,
                hasCachedEmbeddedArt = true,
                stableKey = "key_stale",
                isStreamableAudio = true,
                forceRefresh = false,
                nowMs = now
            )
        )
    }
}
