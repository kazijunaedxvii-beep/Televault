package com.example

import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioTagParser
import com.example.audio.AudioTrackMeta
import com.example.audio.MusicQueueEngine
import com.example.audio.PersistedLocalTrack
import com.example.database.CloudFileEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

class MusicPlayerRepairTest {

    private val sampleJpeg = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(),
        'I'.code.toByte(), 'F'.code.toByte(), 0x00, 0x01,
        0x01, 0x00, 0x00, 0x01
    )

    private val samplePng = byteArrayOf(
        0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(),
        0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 'I'.code.toByte(), 'H'.code.toByte(), 'D'.code.toByte(), 'R'.code.toByte()
    )

    private val altJpeg = sampleJpeg.copyOf().apply { this[15] = 0x77 }

    @Test
    fun id3v23Parser_extractsTitleArtistAlbumAndPrefersFrontCoverArt() {
        val frames = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", textPayloadUtf8("Starlight", encoding = 3), v24 = false))
            write(id3v2Frame("TPE1", textPayloadUtf8("Muse", encoding = 3), v24 = false))
            write(id3v2Frame("TALB", textPayloadUtf8("Black Holes", encoding = 3), v24 = false))
            // Back cover first (type 4) — parser must prefer front cover (type 3) when it appears next!
            write(id3v2Frame("APIC", apicPayload("image/jpeg", 4, altJpeg), v24 = false))
            write(id3v2Frame("APIC", apicPayload("image/jpeg", 3, sampleJpeg), v24 = false))
        }.toByteArray()

        val tag = buildId3v2(majorVersion = 3, body = frames)
        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(tag))

        assertEquals("Starlight", parsed.title)
        assertEquals("Muse", parsed.artist)
        assertEquals("Black Holes", parsed.album)
        assertEquals("image/jpeg", parsed.artworkMimeType)
        assertNotNull(parsed.artworkBytes)
        assertArrayEquals(sampleJpeg, parsed.artworkBytes)
    }

    @Test
    fun id3v24Parser_extractsSynchsafeFramesUtf16AndDuration() {
        val titleUtf16 = ByteArrayOutputStream().apply {
            write(1) // UTF-16 with BOM
            write(byteArrayOf(0xFF.toByte(), 0xFE.toByte())) // LE BOM
            write("Night Drive".toByteArray(StandardCharsets.UTF_16LE))
        }.toByteArray()

        val frames = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", titleUtf16, v24 = true))
            write(id3v2Frame("TPE1", textPayloadUtf8("Synthwave Duo", encoding = 3), v24 = true))
            write(id3v2Frame("TLEN", textPayloadUtf8("214500", encoding = 3), v24 = true))
            write(id3v2Frame("APIC", apicPayload("image/png", 3, samplePng), v24 = true))
        }.toByteArray()

        val tag = buildId3v2(majorVersion = 4, body = frames)
        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(tag))

        assertEquals("Night Drive", parsed.title)
        assertEquals("Synthwave Duo", parsed.artist)
        assertEquals(214_500L, parsed.durationMs)
        assertEquals("image/png", parsed.artworkMimeType)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun flacParser_extractsHiResStreamInfoVorbisCommentsAndEmbeddedPicture() {
        val flac = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(StandardCharsets.US_ASCII))
            // Block 0: STREAMINFO (96 kHz, 2 channels, 24-bit, 960_000 * 10 = 10s duration)
            val streamInfo = buildFlacStreamInfo(
                sampleRateHz = 96_000,
                channels = 2,
                bitDepth = 24,
                totalSamples = 960_000L
            )
            write(flacBlockHeader(isLast = false, type = 0, length = streamInfo.size))
            write(streamInfo)

            // Block 4: VORBIS_COMMENT
            val comments = buildVorbisComments(
                listOf(
                    "TITLE=Audiophile Symphony",
                    "ARTIST=London Studio",
                    "ALBUM=Master Recordings"
                )
            )
            write(flacBlockHeader(isLast = false, type = 4, length = comments.size))
            write(comments)

            // Block 6: PICTURE (Front Cover PNG)
            val picture = buildFlacPicture(type = 3, mime = "image/png", bytes = samplePng)
            write(flacBlockHeader(isLast = true, type = 6, length = picture.size))
            write(picture)
        }.toByteArray()

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(flac))

        assertEquals("Audiophile Symphony", parsed.title)
        assertEquals("London Studio", parsed.artist)
        assertEquals("Master Recordings", parsed.album)
        assertEquals(96_000, parsed.sampleRateHz)
        assertEquals(2, parsed.channels)
        assertEquals(24, parsed.bitDepth)
        assertEquals(10_000L, parsed.durationMs)
        assertEquals("image/png", parsed.artworkMimeType)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun metadataNormalizer_stripsExtensionsAndRejectsInternalCodes() {
        assertEquals("Get Lucky", AudioMetadataNormalizer.cleanDisplayTitle(null, "01 - Daft Punk - Get Lucky.flac"))
        assertEquals("Daft Punk", AudioMetadataNormalizer.cleanDisplayArtist(null, "01 - Daft Punk - Get Lucky.flac"))
        assertEquals("Midnight City Remaster", AudioMetadataNormalizer.cleanDisplayTitle(null, "Midnight_City_Remaster.mp3"))
        assertEquals("Audio Track", AudioMetadataNormalizer.cleanDisplayTitle("550e8400-e29b-41d4-a716-446655440000", "local_abcdef123456.mp3"))
        assertEquals("Audio Track", AudioMetadataNormalizer.cleanDisplayTitle("content://media/external/audio/media/99112233", "1000065900.wav"))
        assertEquals("Unknown Artist", AudioMetadataNormalizer.displayArtistOrDefault(null))
        assertEquals("Unknown Artist", AudioMetadataNormalizer.displayArtistOrDefault("<unknown>"))
        assertEquals("Unknown Artist", AudioMetadataNormalizer.displayArtistOrDefault("TeleVault Music"))
        assertEquals("Unknown Artist", AudioMetadataNormalizer.displayArtistOrDefault("550e8400-e29b-41d4-a716-446655440000"))
        assertEquals("Arijit Singh", AudioMetadataNormalizer.displayArtistOrDefault("Arijit Singh"))
        assertNull(AudioMetadataNormalizer.cleanDisplayArtist("local_99887766aabb", "Just Song.mp3"))
    }

    @Test
    fun imageValidationAndQualityBadge_workAccurately() {
        assertTrue(AudioMetadataNormalizer.isValidImageBytes(sampleJpeg))
        assertTrue(AudioMetadataNormalizer.isValidImageBytes(samplePng))
        assertFalse(AudioMetadataNormalizer.isValidImageBytes("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u000012345".toByteArray()))
        assertFalse(AudioMetadataNormalizer.isValidImageBytes("fLaC\u0000\u0000\u0000\u002212345678".toByteArray()))
        assertEquals("png", AudioMetadataNormalizer.extensionForImage("image/jpeg", samplePng))
        assertEquals("jpg", AudioMetadataNormalizer.extensionForImage("image/png", sampleJpeg))

        assertEquals(
            "FLAC • 96 kHz / 24-bit",
            AudioMetadataNormalizer.formatAudioQualityLine("FLAC", sampleRateHz = 96_000, bitDepth = 24)
        )
        assertEquals(
            "MP3 • 320 kbps",
            AudioMetadataNormalizer.formatAudioQualityLine("MP3", bitrateKbps = 320)
        )
        assertEquals(
            "WAV",
            AudioMetadataNormalizer.formatAudioQualityLine("wav")
        )
    }

    @Test
    fun mergeAndOrderTracks_healsPersistedTitlesRejectsCorruptArtworkAndNeverShowsFormatAsArtist() {
        val tempDir = kotlin.io.path.createTempDirectory("music_repair_test").toFile()
        try {
            val validArt = File(tempDir, "valid_cover.png").apply { writeBytes(samplePng) }
            val corruptArt = File(tempDir, "corrupt_cover.jpg").apply {
                writeBytes("ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000NOT_AN_IMAGE".toByteArray())
            }

            val cloud = CloudFileEntity(
                internalId = "c_flac",
                telegramChannelId = 10L,
                telegramMessageId = 20L,
                originalFilename = "02 - HiRes Track.flac",
                mimeType = "audio/flac",
                fileSize = 48_000_000L,
                sha256Hash = "abc",
                uploadTimestamp = 1_700_000_000L,
                thumbnailLocalPath = corruptArt.absolutePath
            )
            val local = PersistedLocalTrack(
                id = "l_mp3",
                uriString = "content://media/external/audio/media/42",
                displayFilename = "Morning_Coffee.mp3",
                title = "Morning_Coffee.mp3", // legacy unnormalized persisted title
                artist = "<unknown>",
                mimeType = "audio/mpeg",
                fileSizeBytes = 9_000_000L,
                durationMs = 195_000L,
                artworkPath = validArt.absolutePath
            )

            val merged = MusicQueueEngine.mergeAndOrderTracks(
                cloudTracks = listOf(cloud),
                localTracks = listOf(local),
                excludedCloudIds = emptySet(),
                queueOrder = listOf("c_flac", "l_mp3"),
                metadataMap = mapOf(
                    "c_flac" to AudioTrackMeta(
                        internalId = "c_flac",
                        title = "HiRes Track",
                        artist = null,
                        sampleRateHz = 96_000,
                        bitDepth = 24
                    )
                )
            )

            val flacTrack = merged[0]
            assertEquals("HiRes Track", flacTrack.displayTitle)
            assertEquals("Unknown Artist", flacTrack.displayArtist)
            assertEquals("Unknown Artist", flacTrack.artistAndAlbumLabel)
            assertNull("Corrupt audio-header cover must be rejected", flacTrack.artworkPath)
            assertEquals("FLAC • 96 kHz / 24-bit", flacTrack.qualityBadge)

            val mp3Track = merged[1]
            assertEquals("Morning Coffee", mp3Track.displayTitle)
            assertEquals("Unknown Artist", mp3Track.displayArtist)
            assertEquals(validArt.absolutePath, mp3Track.artworkPath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun flacParser_prefersFrontCoverOverBackAndOtherAndPreservesExactBytes() {
        val otherJpeg = sampleJpeg.copyOf().apply { this[14] = 0x55 }
        val flac = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(StandardCharsets.US_ASCII))
            val comments = buildVorbisComments(
                listOf(
                    "TITLE=Thodi Si Daaru",
                    "ARTIST=AP Dhillon, Shreya Ghoshal"
                )
            )
            write(flacBlockHeader(isLast = false, type = 4, length = comments.size))
            write(comments)

            val backPic = buildFlacPicture(type = 4, mime = "image/jpeg", bytes = altJpeg)
            write(flacBlockHeader(isLast = false, type = 6, length = backPic.size))
            write(backPic)

            val otherPic = buildFlacPicture(type = 0, mime = "image/jpeg", bytes = otherJpeg)
            write(flacBlockHeader(isLast = false, type = 6, length = otherPic.size))
            write(otherPic)

            val frontPic = buildFlacPicture(type = 3, mime = "image/png", bytes = samplePng)
            write(flacBlockHeader(isLast = true, type = 6, length = frontPic.size))
            write(frontPic)
        }.toByteArray()

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(flac))
        assertEquals("Thodi Si Daaru", parsed.title)
        assertEquals("AP Dhillon, Shreya Ghoshal", parsed.artist)
        assertEquals("image/png", parsed.artworkMimeType)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun mp4M4aParser_extractsTitleArtistAlbumDurationAndVerbatimCovrArtwork() {
        val mvhd = ByteArray(100).apply {
            // version 0, timescale = 1000 at offset 12, duration = 185000 at offset 16
            System.arraycopy(encodeBigEndian(1000), 0, this, 12, 4)
            System.arraycopy(encodeBigEndian(185_000), 0, this, 16, 4)
        }
        val ilstBody = ByteArrayOutputStream().apply {
            write(mp4IlstTextAtom("\u00A9nam", "Thodi Si Daaru"))
            write(mp4IlstTextAtom("\u00A9ART", "AP Dhillon, Shreya Ghoshal"))
            write(mp4IlstTextAtom("\u00A9alb", "Single"))
            write(mp4IlstDataAtom("covr", typeIndicator = 14, payload = samplePng))
        }.toByteArray()
        val metaBody = ByteArrayOutputStream().apply {
            write(ByteArray(4)) // version/flags
            write(mp4Box("ilst", ilstBody))
        }.toByteArray()
        val udta = mp4Box("udta", mp4Box("meta", metaBody))
        val moov = mp4Box("moov", mp4Box("mvhd", mvhd) + udta)
        val ftyp = mp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A mp42".toByteArray(StandardCharsets.ISO_8859_1))

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(ftyp + moov))
        assertEquals("Thodi Si Daaru", parsed.title)
        assertEquals("AP Dhillon, Shreya Ghoshal", parsed.artist)
        assertEquals("Single", parsed.album)
        assertEquals(185_000L, parsed.durationMs)
        assertEquals("image/png", parsed.artworkMimeType)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun wavParser_extractsEmbeddedId3ArtworkAndListInfoFallback() {
        val id3Body = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", textPayloadUtf8("Uncompressed Master", encoding = 3), v24 = false))
            write(id3v2Frame("TPE1", textPayloadUtf8("Studio Quartet", encoding = 3), v24 = false))
            write(id3v2Frame("APIC", apicPayload("image/jpeg", 3, sampleJpeg), v24 = false))
        }.toByteArray()
        val id3Tag = buildId3v2(majorVersion = 3, body = id3Body)

        val fmtChunk = ByteArray(16).apply {
            this[0] = 1; this[1] = 0 // PCM
            this[2] = 2; this[3] = 0 // 2 channels
            System.arraycopy(encodeLittleEndian(48_000), 0, this, 4, 4) // sample rate
            System.arraycopy(encodeLittleEndian(48_000 * 2 * 3), 0, this, 8, 4) // byte rate (24-bit stereo)
            this[12] = 6; this[13] = 0 // block align
            this[14] = 24; this[15] = 0 // bit depth
        }
        val wavBody = ByteArrayOutputStream().apply {
            write("WAVE".toByteArray(StandardCharsets.ISO_8859_1))
            write(riffChunk("fmt ", fmtChunk))
            write(riffChunk("data", ByteArray(48_000 * 2 * 3 * 2))) // 2 seconds PCM
            write(riffChunk("id3 ", id3Tag))
        }.toByteArray()
        val wav = riffChunk("RIFF", wavBody)

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(wav))
        assertEquals("Uncompressed Master", parsed.title)
        assertEquals("Studio Quartet", parsed.artist)
        assertEquals(48_000, parsed.sampleRateHz)
        assertEquals(24, parsed.bitDepth)
        assertEquals(2, parsed.channels)
        assertEquals(2_000L, parsed.durationMs)
        assertEquals("image/jpeg", parsed.artworkMimeType)
        assertArrayEquals(sampleJpeg, parsed.artworkBytes)

        // Also confirm LIST/INFO fallback when no id3 chunk exists
        val infoBody = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(StandardCharsets.ISO_8859_1))
            write(riffChunk("INAM", "Field Recording\u0000".toByteArray(StandardCharsets.UTF_8)))
            write(riffChunk("IART", "Sound Designer\u0000".toByteArray(StandardCharsets.UTF_8)))
        }.toByteArray()
        val wavInfoOnly = riffChunk(
            "RIFF",
            "WAVE".toByteArray(StandardCharsets.ISO_8859_1) + riffChunk("LIST", infoBody)
        )
        val parsedInfo = AudioTagParser.parseFromStream(ByteArrayInputStream(wavInfoOnly))
        assertEquals("Field Recording", parsedInfo.title)
        assertEquals("Sound Designer", parsedInfo.artist)
        assertNull(parsedInfo.artworkBytes)
    }

    @Test
    fun multipleSongs_preserveDistinctCoversNoMixingAndStableMappingAfterSorting() {
        val tempDir = kotlin.io.path.createTempDirectory("music_mapping_test").toFile()
        try {
            val coverA = File(tempDir, "cover_a.png").apply { writeBytes(samplePng) }
            val coverB = File(tempDir, "cover_b.jpg").apply { writeBytes(sampleJpeg) }

            val trackA = CloudFileEntity(
                internalId = "id_a",
                telegramChannelId = 1L,
                telegramMessageId = 101L,
                originalFilename = "Thodi Si Daaru.flac",
                mimeType = "audio/flac",
                fileSize = 32_000_000L,
                sha256Hash = "aaa",
                uploadTimestamp = 100L
            )
            val trackB = CloudFileEntity(
                internalId = "id_b",
                telegramChannelId = 1L,
                telegramMessageId = 102L,
                originalFilename = "Zebra Song.mp3",
                mimeType = "audio/mpeg",
                fileSize = 8_000_000L,
                sha256Hash = "bbb",
                uploadTimestamp = 200L
            )
            val trackNoArt = CloudFileEntity(
                internalId = "id_c",
                telegramChannelId = 1L,
                telegramMessageId = 103L,
                originalFilename = "Acoustic Demo.m4a",
                mimeType = "audio/mp4",
                fileSize = 4_000_000L,
                sha256Hash = "ccc",
                uploadTimestamp = 300L
            )

            val metaMap = mapOf(
                "id_a" to AudioTrackMeta(
                    internalId = "id_a",
                    title = "Thodi Si Daaru",
                    artist = "AP Dhillon, Shreya Ghoshal",
                    artworkPath = coverA.absolutePath
                ),
                "id_b" to AudioTrackMeta(
                    internalId = "id_b",
                    title = "Alpha Song",
                    artist = "Artist B",
                    artworkPath = coverB.absolutePath
                ),
                "id_c" to AudioTrackMeta(
                    internalId = "id_c",
                    title = "Acoustic Demo",
                    artist = "Artist C",
                    artworkPath = null
                )
            )

            val merged = MusicQueueEngine.mergeAndOrderTracks(
                cloudTracks = listOf(trackA, trackB, trackNoArt),
                localTracks = emptyList(),
                excludedCloudIds = emptySet(),
                queueOrder = listOf("id_a", "id_b", "id_c"),
                metadataMap = metaMap
            )
            val sortedByTitle = MusicQueueEngine.filterAndSortLibrary(
                tracks = merged,
                query = "",
                sortMode = com.example.audio.LibrarySortMode.TITLE,
                favoritesOnly = false
            )

            val byId = sortedByTitle.associateBy { it.id }
            assertEquals("Thodi Si Daaru", byId["id_a"]?.displayTitle)
            assertEquals("AP Dhillon, Shreya Ghoshal", byId["id_a"]?.displayArtist)
            assertEquals("FLAC", byId["id_a"]?.formatLabel)
            assertEquals(coverA.absolutePath, byId["id_a"]?.artworkPath)

            assertEquals("Alpha Song", byId["id_b"]?.displayTitle)
            assertEquals("Artist B", byId["id_b"]?.displayArtist)
            assertEquals("MP3", byId["id_b"]?.formatLabel)
            assertEquals(coverB.absolutePath, byId["id_b"]?.artworkPath)

            assertEquals("Acoustic Demo", byId["id_c"]?.displayTitle)
            assertEquals("Artist C", byId["id_c"]?.displayArtist)
            assertEquals("M4A", byId["id_c"]?.formatLabel)
            assertNull("Song without embedded artwork must never borrow another song's cover", byId["id_c"]?.artworkPath)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun oggOpusParser_extractsTitleArtistSampleRateAndBase64Picture() {
        val opusHead = ByteArray(19).apply {
            System.arraycopy("OpusHead".toByteArray(StandardCharsets.US_ASCII), 0, this, 0, 8)
            this[8] = 1 // version
            this[9] = 2 // stereo
            System.arraycopy(encodeLittleEndian(48_000), 0, this, 12, 4)
        }
        val picBlock = buildFlacPicture(type = 3, mime = "image/png", bytes = samplePng)
        val b64Pic = java.util.Base64.getEncoder().encodeToString(picBlock)
        val comments = buildVorbisComments(
            listOf(
                "\uFEFFTITLE=Night Breeze",
                "PERFORMER=Anya Sharma",
                "ALBUM=Acoustic Sessions",
                "METADATA_BLOCK_PICTURE=$b64Pic"
            )
        )
        val opusTags = "OpusTags".toByteArray(StandardCharsets.US_ASCII) + comments

        val oggStream = ByteArrayOutputStream().apply {
            write(buildOggPage(pageSeq = 0, packet = opusHead))
            write(buildOggPage(pageSeq = 1, packet = opusTags))
        }.toByteArray()

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(oggStream))
        assertEquals("Night Breeze", parsed.title)
        assertEquals("Anya Sharma", parsed.artist)
        assertEquals("Acoustic Sessions", parsed.album)
        assertEquals(48_000, parsed.sampleRateHz)
        assertEquals(2, parsed.channels)
        assertEquals("image/png", parsed.artworkMimeType)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun metadataNormalizer_filtersSafDocPrefixesWhatsAppCodesAndBom() {
        assertTrue(AudioMetadataNormalizer.isInternalOrTechnicalCode("msf:10000123"))
        assertTrue(AudioMetadataNormalizer.isInternalOrTechnicalCode("document:981234.mp3"))
        assertTrue(AudioMetadataNormalizer.isInternalOrTechnicalCode("PTT-20240501-WA0003.opus"))
        assertTrue(AudioMetadataNormalizer.isInternalOrTechnicalCode("AUD-20240101-WA0004.m4a"))
        assertEquals("Audio Track", AudioMetadataNormalizer.cleanDisplayTitle("msf:445566", "PTT-20240501-WA0003.opus"))
        assertEquals("Midnight Song", AudioMetadataNormalizer.cleanDisplayTitle("\uFEFFMidnight Song\uFEFF", "raw.mp3"))
        assertEquals("Unknown Artist", AudioMetadataNormalizer.displayArtistOrDefault("AUD-20240101-WA0004"))
    }

    // --- Binary test fixture builders ---

    private fun buildOggPage(pageSeq: Int, packet: ByteArray): ByteArray {
        val segments = mutableListOf<Int>()
        var rem = packet.size
        while (rem >= 255) {
            segments += 255
            rem -= 255
        }
        segments += rem
        return ByteArrayOutputStream().apply {
            write("OggS".toByteArray(StandardCharsets.US_ASCII))
            write(0) // version
            write(0) // header_type
            write(ByteArray(8)) // granule_position
            write(encodeLittleEndian(1)) // bitstream serial
            write(encodeLittleEndian(pageSeq))
            write(ByteArray(4)) // checksum (not checked by parser)
            write(segments.size)
            for (s in segments) write(s)
            write(packet)
        }.toByteArray()
    }

    private fun buildId3v2(majorVersion: Int, body: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(StandardCharsets.US_ASCII))
            write(majorVersion)
            write(0) // minor version
            write(0) // flags
            write(encodeSynchsafe(body.size))
            write(body)
        }.toByteArray()
    }

    private fun id3v2Frame(id: String, payload: ByteArray, v24: Boolean): ByteArray {
        return ByteArrayOutputStream().apply {
            write(id.toByteArray(StandardCharsets.US_ASCII))
            write(if (v24) encodeSynchsafe(payload.size) else encodeBigEndian(payload.size))
            write(byteArrayOf(0, 0)) // flags
            write(payload)
        }.toByteArray()
    }

    private fun textPayloadUtf8(text: String, encoding: Int): ByteArray {
        return ByteArrayOutputStream().apply {
            write(encoding)
            write(text.toByteArray(StandardCharsets.UTF_8))
        }.toByteArray()
    }

    private fun apicPayload(mime: String, picType: Int, imageBytes: ByteArray): ByteArray {
        return ByteArrayOutputStream().apply {
            write(0) // ISO-8859-1 description
            write(mime.toByteArray(StandardCharsets.ISO_8859_1))
            write(0) // mime terminator
            write(picType)
            write(0) // empty description terminator
            write(imageBytes)
        }.toByteArray()
    }

    private fun flacBlockHeader(isLast: Boolean, type: Int, length: Int): ByteArray {
        return byteArrayOf(
            ((if (isLast) 0x80 else 0) or (type and 0x7F)).toByte(),
            ((length ushr 16) and 0xFF).toByte(),
            ((length ushr 8) and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )
    }

    private fun buildFlacStreamInfo(sampleRateHz: Int, channels: Int, bitDepth: Int, totalSamples: Long): ByteArray {
        val out = ByteArray(34)
        val chMinus1 = channels - 1
        val bpsMinus1 = bitDepth - 1
        out[10] = ((sampleRateHz ushr 12) and 0xFF).toByte()
        out[11] = ((sampleRateHz ushr 4) and 0xFF).toByte()
        out[12] = (((sampleRateHz and 0x0F) shl 4) or ((chMinus1 and 0x07) shl 1) or ((bpsMinus1 ushr 4) and 0x01)).toByte()
        out[13] = (((bpsMinus1 and 0x0F) shl 4) or (((totalSamples ushr 32) and 0x0F).toInt())).toByte()
        out[14] = ((totalSamples ushr 24) and 0xFF).toByte()
        out[15] = ((totalSamples ushr 16) and 0xFF).toByte()
        out[16] = ((totalSamples ushr 8) and 0xFF).toByte()
        out[17] = (totalSamples and 0xFF).toByte()
        return out
    }

    private fun buildVorbisComments(entries: List<String>): ByteArray {
        val vendor = "TeleVaultTest".toByteArray(StandardCharsets.UTF_8)
        return ByteArrayOutputStream().apply {
            write(encodeLittleEndian(vendor.size))
            write(vendor)
            write(encodeLittleEndian(entries.size))
            for (e in entries) {
                val b = e.toByteArray(StandardCharsets.UTF_8)
                write(encodeLittleEndian(b.size))
                write(b)
            }
        }.toByteArray()
    }

    private fun buildFlacPicture(type: Int, mime: String, bytes: ByteArray): ByteArray {
        val mimeBytes = mime.toByteArray(StandardCharsets.US_ASCII)
        return ByteArrayOutputStream().apply {
            write(encodeBigEndian(type))
            write(encodeBigEndian(mimeBytes.size))
            write(mimeBytes)
            write(encodeBigEndian(0)) // desc length
            write(encodeBigEndian(100)) // width
            write(encodeBigEndian(100)) // height
            write(encodeBigEndian(24)) // depth
            write(encodeBigEndian(0)) // indexed
            write(encodeBigEndian(bytes.size))
            write(bytes)
        }.toByteArray()
    }

    private fun encodeSynchsafe(v: Int): ByteArray = byteArrayOf(
        ((v ushr 21) and 0x7F).toByte(),
        ((v ushr 14) and 0x7F).toByte(),
        ((v ushr 7) and 0x7F).toByte(),
        (v and 0x7F).toByte()
    )

    private fun encodeBigEndian(v: Int): ByteArray = byteArrayOf(
        ((v ushr 24) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        (v and 0xFF).toByte()
    )

    private fun encodeLittleEndian(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 24) and 0xFF).toByte()
    )

    private fun mp4Box(type: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(encodeBigEndian(body.size + 8))
        write(type.toByteArray(StandardCharsets.ISO_8859_1))
        write(body)
    }.toByteArray()

    private fun mp4IlstDataAtom(atomType: String, typeIndicator: Int, payload: ByteArray): ByteArray {
        val dataBody = ByteArrayOutputStream().apply {
            write(encodeBigEndian(typeIndicator))
            write(encodeBigEndian(0)) // locale
            write(payload)
        }.toByteArray()
        return mp4Box(atomType, mp4Box("data", dataBody))
    }

    private fun mp4IlstTextAtom(atomType: String, text: String): ByteArray =
        mp4IlstDataAtom(atomType, typeIndicator = 1, payload = text.toByteArray(StandardCharsets.UTF_8))

    private fun riffChunk(id: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(id.toByteArray(StandardCharsets.ISO_8859_1))
        write(encodeLittleEndian(body.size))
        write(body)
        if ((body.size and 1) != 0) write(0)
    }.toByteArray()
}
