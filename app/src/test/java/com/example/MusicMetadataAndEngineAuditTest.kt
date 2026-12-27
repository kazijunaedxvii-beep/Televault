package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.media3.common.PlaybackException
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioMetadataNormalizer
import com.example.audio.AudioMetadataReader
import com.example.audio.AudioPlaybackErrorHandler
import com.example.audio.AudioTagParser
import com.example.audio.AudioTrackMeta
import com.example.audio.LibrarySortMode
import com.example.audio.MusicQueueEngine
import com.example.database.AudioMetadataEntity
import com.example.database.AudioMetadataExtractionStatus
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
class MusicMetadataAndEngineAuditTest {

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

    @Test
    fun id3v23AndV24_extractExtendedFieldsSeparatingArtistAndAlbumArtist() {
        val framesV23 = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", textPayloadUtf8("Wherever You Will Go", 3), v24 = false))
            write(id3v2Frame("TPE1", textPayloadUtf8("The Calling", 3), v24 = false))
            write(id3v2Frame("TPE2", textPayloadUtf8("Various Artists", 3), v24 = false))
            write(id3v2Frame("TALB", textPayloadUtf8("Camino Palmero", 3), v24 = false))
            write(id3v2Frame("TRCK", textPayloadUtf8("3/12", 3), v24 = false))
            write(id3v2Frame("TPOS", textPayloadUtf8("2/2", 3), v24 = false))
            write(id3v2Frame("TYER", textPayloadUtf8("2001", 3), v24 = false))
            write(id3v2Frame("TCON", textPayloadUtf8("(17)", 3), v24 = false))
            write(id3v2Frame("APIC", apicPayload("image/jpeg", 3, sampleJpeg), v24 = false))
        }.toByteArray()

        val parsedV23 = AudioTagParser.parseFromStream(ByteArrayInputStream(buildId3v2(3, framesV23)))
        assertEquals("Wherever You Will Go", parsedV23.title)
        assertEquals("The Calling", parsedV23.artist)
        assertEquals("Various Artists", parsedV23.albumArtist)
        assertEquals("Camino Palmero", parsedV23.album)
        assertEquals(3, parsedV23.trackNumber)
        assertEquals(2, parsedV23.discNumber)
        assertEquals(2001, parsedV23.year)
        assertEquals("Rock", parsedV23.genre)
        assertArrayEquals(sampleJpeg, parsedV23.artworkBytes)

        val framesV24 = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", textPayloadUtf8("Panther", 3), v24 = true))
            write(id3v2Frame("TPE1", textPayloadUtf8("Yeh Baatein", 3), v24 = true))
            write(id3v2Frame("TDRC", textPayloadUtf8("2024-06-15", 3), v24 = true))
            write(id3v2Frame("TCON", textPayloadUtf8("(17)Rock", 3), v24 = true))
        }.toByteArray()

        val parsedV24 = AudioTagParser.parseFromStream(ByteArrayInputStream(buildId3v2(4, framesV24)))
        assertEquals("Panther", parsedV24.title)
        assertEquals("Yeh Baatein", parsedV24.artist)
        assertEquals(2024, parsedV24.year)
        assertEquals("Rock", parsedV24.genre)
    }

    @Test
    fun id3v2_doesNotOverwriteMissingArtistWithAlbumArtist() {
        val frames = ByteArrayOutputStream().apply {
            write(id3v2Frame("TIT2", textPayloadUtf8("Solo Track", 3), v24 = false))
            write(id3v2Frame("TPE2", textPayloadUtf8("Compilation Host", 3), v24 = false))
        }.toByteArray()

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(buildId3v2(3, frames)))
        assertEquals("Solo Track", parsed.title)
        assertNull("artist must remain distinct from albumArtist in raw parsed tags", parsed.artist)
        assertEquals("Compilation Host", parsed.albumArtist)
    }

    @Test
    fun mp3Id3v1FooterFallback_recoversTagsFromTempFile() {
        val tempFile = kotlin.io.path.createTempFile("televault_id3v1_", ".mp3").toFile()
        try {
            val dummyAudio = ByteArray(256)
            val id3v1 = ByteArray(128).apply {
                "TAG".toByteArray(StandardCharsets.ISO_8859_1).copyInto(this, 0)
                "Classic Melody".toByteArray(StandardCharsets.ISO_8859_1).copyInto(this, 3)
                "Legacy Singer".toByteArray(StandardCharsets.ISO_8859_1).copyInto(this, 33)
                "Old Archive".toByteArray(StandardCharsets.ISO_8859_1).copyInto(this, 63)
                "1999".toByteArray(StandardCharsets.ISO_8859_1).copyInto(this, 93)
                this[125] = 0 // ID3v1.1 marker
                this[126] = 7 // track 7
                this[127] = 17 // Rock
            }
            tempFile.writeBytes(dummyAudio + id3v1)

            val parsed = AudioTagParser.parseFromFile(tempFile)
            assertEquals("Classic Melody", parsed.title)
            assertEquals("Legacy Singer", parsed.artist)
            assertEquals("Old Archive", parsed.album)
            assertEquals(1999, parsed.year)
            assertEquals(7, parsed.trackNumber)
            assertEquals("Rock", parsed.genre)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun flacVorbisComments_extractAllExtendedFieldsAndPicture() {
        val flac = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(StandardCharsets.US_ASCII))
            val comments = buildVorbisComments(
                listOf(
                    "TITLE=Audiophile Horizon",
                    "ARTIST=Lead Vocalist",
                    "ALBUMARTIST=Ensemble Collective",
                    "ALBUM=Studio Masters",
                    "TRACKNUMBER=5/10",
                    "DISCNUMBER=1/2",
                    "DATE=2023-11-04",
                    "GENRE=Jazz"
                )
            )
            write(flacBlockHeader(isLast = false, type = 4, length = comments.size))
            write(comments)
            val pic = buildFlacPicture(type = 3, mime = "image/png", bytes = samplePng)
            write(flacBlockHeader(isLast = true, type = 6, length = pic.size))
            write(pic)
        }.toByteArray()

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(flac))
        assertEquals("Audiophile Horizon", parsed.title)
        assertEquals("Lead Vocalist", parsed.artist)
        assertEquals("Ensemble Collective", parsed.albumArtist)
        assertEquals("Studio Masters", parsed.album)
        assertEquals(5, parsed.trackNumber)
        assertEquals(1, parsed.discNumber)
        assertEquals(2023, parsed.year)
        assertEquals("Jazz", parsed.genre)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun mp4M4aIlst_extractsBinaryTrackDiscYearGenreAlbumArtistAndCover() {
        val trknPayload = byteArrayOf(0, 0, 0, 4, 0, 11, 0, 0) // track 4 of 11
        val diskPayload = byteArrayOf(0, 0, 0, 2, 0, 2) // disc 2 of 2
        val ilstBody = ByteArrayOutputStream().apply {
            write(mp4IlstTextAtom("\u00A9nam", "Sunset Echoes"))
            write(mp4IlstTextAtom("\u00A9ART", "Aria Khan"))
            write(mp4IlstTextAtom("aART", "Soundscape Records"))
            write(mp4IlstTextAtom("\u00A9alb", "Evening Light"))
            write(mp4IlstDataAtom("trkn", typeIndicator = 0, payload = trknPayload))
            write(mp4IlstDataAtom("disk", typeIndicator = 0, payload = diskPayload))
            write(mp4IlstTextAtom("\u00A9day", "2022"))
            write(mp4IlstTextAtom("\u00A9gen", "Ambient"))
            write(mp4IlstDataAtom("covr", typeIndicator = 14, payload = samplePng))
        }.toByteArray()
        val metaBody = ByteArrayOutputStream().apply {
            write(ByteArray(4))
            write(mp4Box("ilst", ilstBody))
        }.toByteArray()
        val ftyp = mp4Box("ftyp", "M4A \u0000\u0000\u0000\u0000M4A mp42".toByteArray(StandardCharsets.ISO_8859_1))
        val moov = mp4Box("moov", mp4Box("udta", mp4Box("meta", metaBody)))

        val parsed = AudioTagParser.parseFromStream(ByteArrayInputStream(ftyp + moov))
        assertEquals("Sunset Echoes", parsed.title)
        assertEquals("Aria Khan", parsed.artist)
        assertEquals("Soundscape Records", parsed.albumArtist)
        assertEquals("Evening Light", parsed.album)
        assertEquals(4, parsed.trackNumber)
        assertEquals(2, parsed.discNumber)
        assertEquals(2022, parsed.year)
        assertEquals("Ambient", parsed.genre)
        assertArrayEquals(samplePng, parsed.artworkBytes)
    }

    @Test
    fun missingArtistAndAudioTrackPlaceholder_normalizeWithoutSwapping() {
        val metaMissingArtist = AudioTrackMeta(
            internalId = "t1",
            title = "Ocean Eyes",
            artist = null
        )
        assertEquals("Ocean Eyes", metaMissingArtist.displayTitle)
        assertEquals("Unknown Artist", metaMissingArtist.displayArtist)

        assertEquals(
            "My Real Song",
            AudioMetadataNormalizer.cleanDisplayTitle("Audio Track", "My_Real_Song.mp3")
        )

        val panther = AudioTrackMeta(
            internalId = "t2",
            title = "Panther",
            artist = "Yeh Baatein"
        )
        assertEquals("Panther", panther.displayTitle)
        assertEquals("Yeh Baatein", panther.displayArtist)
    }

    @Test
    fun roomMigration5To6_preservesCloudFilesAndPersistsAudioMetadataCache() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = context.getDatabasePath("migration_5_6_audit_test.db")
        if (dbFile.exists()) dbFile.delete()

        val rawDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            // Create v5 tables that migration touches or must preserve
            rawDb.execSQL(
                """
                CREATE TABLE `cloud_files` (
                    `internalId` TEXT NOT NULL,
                    `telegramChannelId` INTEGER NOT NULL,
                    `telegramMessageId` INTEGER NOT NULL,
                    `telegramFileId` INTEGER,
                    `originalFilename` TEXT NOT NULL,
                    `mimeType` TEXT NOT NULL,
                    `fileSize` INTEGER NOT NULL,
                    `sha256Hash` TEXT NOT NULL,
                    `uploadTimestamp` INTEGER NOT NULL,
                    `virtualFolderId` TEXT,
                    `albumId` TEXT,
                    `thumbnailLocalPath` TEXT,
                    `localCachedPath` TEXT,
                    `isStarred` INTEGER NOT NULL DEFAULT 0,
                    `isVaultLocked` INTEGER NOT NULL DEFAULT 0,
                    `isTrashed` INTEGER NOT NULL DEFAULT 0,
                    `trashedTimestamp` INTEGER,
                    `isClientEncrypted` INTEGER NOT NULL DEFAULT 0,
                    `encryptionVersion` INTEGER NOT NULL DEFAULT 0,
                    `category` TEXT NOT NULL DEFAULT 'OTHER',
                    `syncState` TEXT NOT NULL DEFAULT 'SYNCED',
                    `durationSeconds` INTEGER,
                    `width` INTEGER,
                    `height` INTEGER,
                    `deviceUniqueKey` TEXT,
                    PRIMARY KEY(`internalId`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO `cloud_files`
                (`internalId`,`telegramChannelId`,`telegramMessageId`,`originalFilename`,`mimeType`,`fileSize`,`sha256Hash`,`uploadTimestamp`)
                VALUES ('cf_existing', 100, 200, 'Existing Song.mp3', 'audio/mpeg', 5120000, 'deadbeef', 1700000000)
                """.trimIndent()
            )
            rawDb.version = 5
        } finally {
            rawDb.close()
        }

        // Verify MIGRATION_5_6 directly via public SupportSQLiteOpenHelper API
        val helperConfig = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(dbFile.absolutePath)
            .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                override fun onCreate(db: SupportSQLiteDatabase) {}
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
            })
            .build()
        val helper = FrameworkSQLiteOpenHelperFactory().create(helperConfig)
        try {
            val supportDb = helper.writableDatabase
            CloudDatabase.MIGRATION_5_6.migrate(supportDb)

            supportDb.query("SELECT internalId, originalFilename FROM cloud_files").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("cf_existing", cursor.getString(0))
                assertEquals("Existing Song.mp3", cursor.getString(1))
            }
            supportDb.query("SELECT name FROM sqlite_master WHERE type='table' AND name='audio_metadata_cache'").use { cursor ->
                assertTrue("audio_metadata_cache table must exist after MIGRATION_5_6", cursor.moveToFirst())
            }
        } finally {
            helper.close()
        }

        // Verify Room DAO CRUD against in-memory CloudDatabase
        val roomDb = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = roomDb.audioMetadataDao()
            val row = AudioMetadataEntity(
                fileId = "f1",
                stableFileKey = "key_f1",
                uriOrRef = "content://media/external/audio/media/1",
                fileName = "song.mp3",
                fileSize = 4_200_000L,
                lastModifiedMs = 1_700_000_123L,
                format = "MP3",
                title = "Wherever You Will Go",
                artist = "The Calling",
                album = "Camino Palmero",
                albumArtist = "The Calling",
                trackNumber = 3,
                discNumber = 1,
                year = 2001,
                genre = "Rock",
                durationMs = 208_000L,
                extractionStatus = AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name,
                lastVerifiedMs = 1_700_000_500L,
                schemaVersion = AudioMetadataReader.META_SCHEMA_VERSION
            )
            dao.upsert(row)
            dao.upsert(row.copy(year = 2002))

            val all = dao.getAll()
            assertEquals("Upsert must update without duplicates", 1, all.size)
            val fetched = dao.getByFileId("f1")
            assertNotNull(fetched)
            assertEquals("Wherever You Will Go", fetched?.title)
            assertEquals("The Calling", fetched?.artist)
            assertEquals(2002, fetched?.year)
            assertEquals(row.stableFileKey, dao.getByStableKey("key_f1")?.stableFileKey)
        } finally {
            roomDb.close()
            if (dbFile.exists()) dbFile.delete()
        }
    }

    @Test
    fun needsReextraction_skipsUnchangedVerifiedRowsAndDetectsChanges() {
        val verified = AudioMetadataEntity(
            fileId = "f1",
            stableFileKey = "stable_1",
            uriOrRef = "/cache/song.flac",
            fileName = "song.flac",
            fileSize = 10_000_000L,
            lastModifiedMs = 1_700_000_000L,
            title = "Real Song",
            artist = "Real Artist",
            extractionStatus = AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name,
            schemaVersion = AudioMetadataReader.META_SCHEMA_VERSION,
            parserVersion = AudioMetadataReader.CURRENT_PARSER_VERSION
        )

        assertFalse(
            AudioMetadataReader.needsReextraction(
                existing = verified,
                stableKey = "stable_1",
                fileSize = 10_000_000L,
                lastModifiedMs = 1_700_000_000L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = true,
                forceVerify = false
            )
        )
        assertTrue(
            AudioMetadataReader.needsReextraction(
                existing = verified,
                stableKey = "stable_1",
                fileSize = 10_000_500L,
                lastModifiedMs = 1_700_000_000L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = true,
                forceVerify = false
            )
        )
        assertTrue(
            AudioMetadataReader.needsReextraction(
                existing = verified,
                stableKey = "stable_1",
                fileSize = 10_000_000L,
                lastModifiedMs = 1_700_000_999L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = true,
                forceVerify = false
            )
        )
        assertTrue(
            AudioMetadataReader.needsReextraction(
                existing = verified.copy(schemaVersion = AudioMetadataReader.META_SCHEMA_VERSION - 1),
                stableKey = "stable_1",
                fileSize = 10_000_000L,
                lastModifiedMs = 1_700_000_000L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = true,
                forceVerify = false
            )
        )
        assertTrue(
            AudioMetadataReader.needsReextraction(
                existing = verified.copy(extractionStatus = AudioMetadataExtractionStatus.ERROR.name),
                stableKey = "stable_1",
                fileSize = 10_000_000L,
                lastModifiedMs = 1_700_000_000L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = true,
                forceVerify = false
            )
        )
        assertFalse(
            AudioMetadataReader.needsReextraction(
                existing = verified.copy(extractionStatus = AudioMetadataExtractionStatus.MISSING_SOURCE.name),
                stableKey = "stable_1",
                fileSize = 10_000_000L,
                lastModifiedMs = 1_700_000_000L,
                uriOrRef = "/cache/song.flac",
                hasLocalSourceNow = false,
                forceVerify = false
            )
        )
    }

    @Test
    fun largeLibrarySearchAndTitleSort_preserveOrderAndSearchAllFields() {
        val cloudTracks = ArrayList<CloudFileEntity>(1200)
        val metaMap = LinkedHashMap<String, AudioTrackMeta>(1200)
        for (i in 0 until 1200) {
            val id = "track_$i"
            cloudTracks += CloudFileEntity(
                internalId = id,
                telegramChannelId = 1L,
                telegramMessageId = i.toLong(),
                originalFilename = "file_$i.mp3",
                mimeType = "audio/mpeg",
                fileSize = 5_000_000L + i,
                sha256Hash = "hash_$i",
                uploadTimestamp = 1_700_000_000L + i
            )
            metaMap[id] = AudioTrackMeta(
                internalId = id,
                title = if (i == 555) "Alpha Echo" else "Song ${1200 - i}",
                artist = if (i == 555) "Lead Performer" else "Singer ${i % 20}",
                albumArtist = if (i == 555) "Festival Orchestra" else null,
                album = if (i == 555) "Grand Hall" else "Album ${i % 10}",
                genre = if (i == 555) "Synthpop" else "Pop"
            )
        }

        val merged = MusicQueueEngine.mergeAndOrderTracks(
            cloudTracks = cloudTracks,
            localTracks = emptyList(),
            excludedCloudIds = emptySet(),
            queueOrder = emptyList(),
            metadataMap = metaMap
        )
        assertEquals(1200, merged.size)

        val sorted = MusicQueueEngine.filterAndSortLibrary(
            tracks = merged,
            query = "",
            sortMode = LibrarySortMode.TITLE,
            favoritesOnly = false
        )
        assertEquals("Alpha Echo", sorted.first().displayTitle)
        assertEquals("Lead Performer", sorted.first().displayArtist)

        assertEquals(1, MusicQueueEngine.filterAndSortLibrary(merged, "Festival Orchestra", LibrarySortMode.TITLE, false).size)
        assertEquals(1, MusicQueueEngine.filterAndSortLibrary(merged, "Synthpop", LibrarySortMode.TITLE, false).size)
        assertEquals(1, MusicQueueEngine.filterAndSortLibrary(merged, "Grand Hall", LibrarySortMode.TITLE, false).size)
        assertEquals(1, MusicQueueEngine.filterAndSortLibrary(merged, "file_555", LibrarySortMode.TITLE, false).size)
    }

    @Test
    fun playbackErrorHandler_retriesTransientNetworkOnceAndNeverLoopsOnTerminalErrors() {
        val firstNet = AudioPlaybackErrorHandler.classify(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            formatLabel = "FLAC",
            fallbackMessage = "offline",
            alreadyRetried = false,
            wantsPlayback = true
        )
        assertTrue(firstNet.shouldRetryOnce)
        assertTrue(firstNet.retryDelayMs > 0L)

        val secondNet = AudioPlaybackErrorHandler.classify(
            errorCode = PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            formatLabel = "FLAC",
            fallbackMessage = "offline",
            alreadyRetried = true,
            wantsPlayback = true
        )
        assertFalse(secondNet.shouldRetryOnce)

        val terminalCodes = listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        )
        for (code in terminalCodes) {
            val decision = AudioPlaybackErrorHandler.classify(
                errorCode = code,
                formatLabel = "WMA",
                fallbackMessage = "err",
                alreadyRetried = false,
                wantsPlayback = true
            )
            assertFalse("Terminal error $code must not retry", decision.shouldRetryOnce)
            assertTrue("Terminal error $code must return a non-blank message", decision.userMessage.isNotBlank())
        }
    }

    // --- Minimal binary helpers ---

    private fun buildId3v2(majorVersion: Int, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write("ID3".toByteArray(StandardCharsets.US_ASCII))
        write(majorVersion)
        write(0)
        write(0)
        write(encodeSynchsafe(body.size))
        write(body)
    }.toByteArray()

    private fun id3v2Frame(id: String, payload: ByteArray, v24: Boolean): ByteArray = ByteArrayOutputStream().apply {
        write(id.toByteArray(StandardCharsets.US_ASCII))
        write(if (v24) encodeSynchsafe(payload.size) else encodeBigEndian(payload.size))
        write(byteArrayOf(0, 0))
        write(payload)
    }.toByteArray()

    private fun textPayloadUtf8(text: String, encoding: Int): ByteArray = ByteArrayOutputStream().apply {
        write(encoding)
        write(text.toByteArray(StandardCharsets.UTF_8))
    }.toByteArray()

    private fun apicPayload(mime: String, picType: Int, imageBytes: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(0)
        write(mime.toByteArray(StandardCharsets.ISO_8859_1))
        write(0)
        write(picType)
        write(0)
        write(imageBytes)
    }.toByteArray()

    private fun flacBlockHeader(isLast: Boolean, type: Int, length: Int): ByteArray = byteArrayOf(
        ((if (isLast) 0x80 else 0) or (type and 0x7F)).toByte(),
        ((length ushr 16) and 0xFF).toByte(),
        ((length ushr 8) and 0xFF).toByte(),
        (length and 0xFF).toByte()
    )

    private fun buildVorbisComments(entries: List<String>): ByteArray {
        val vendor = "TeleVaultAudit".toByteArray(StandardCharsets.UTF_8)
        return ByteArrayOutputStream().apply {
            write(encodeLittleEndian(vendor.size))
            write(vendor)
            write(encodeLittleEndian(entries.size))
            for (entry in entries) {
                val b = entry.toByteArray(StandardCharsets.UTF_8)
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
            write(encodeBigEndian(0))
            write(encodeBigEndian(100))
            write(encodeBigEndian(100))
            write(encodeBigEndian(24))
            write(encodeBigEndian(0))
            write(encodeBigEndian(bytes.size))
            write(bytes)
        }.toByteArray()
    }

    private fun mp4Box(type: String, body: ByteArray): ByteArray = ByteArrayOutputStream().apply {
        write(encodeBigEndian(body.size + 8))
        write(type.toByteArray(StandardCharsets.ISO_8859_1))
        write(body)
    }.toByteArray()

    private fun mp4IlstDataAtom(atomType: String, typeIndicator: Int, payload: ByteArray): ByteArray {
        val dataBody = ByteArrayOutputStream().apply {
            write(encodeBigEndian(typeIndicator))
            write(encodeBigEndian(0))
            write(payload)
        }.toByteArray()
        return mp4Box(atomType, mp4Box("data", dataBody))
    }

    private fun mp4IlstTextAtom(atomType: String, text: String): ByteArray =
        mp4IlstDataAtom(atomType, typeIndicator = 1, payload = text.toByteArray(StandardCharsets.UTF_8))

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
}
