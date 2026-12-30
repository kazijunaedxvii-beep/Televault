package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.database.CloudDatabase
import com.example.takeout.TakeoutEntryStatus
import com.example.takeout.TakeoutImportEntryEntity
import com.example.takeout.TakeoutImportJobEntity
import com.example.takeout.TakeoutImportSource
import com.example.takeout.TakeoutJobPhase
import com.example.takeout.TakeoutJobStatus
import com.example.takeout.TakeoutSidecarIndex
import com.example.takeout.TakeoutSidecarMatcher
import com.example.takeout.TakeoutSourceKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Phase 3 unit tests for Google Takeout Import:
 * - All sidecar variants (classic, supplemental-metadata, truncated, (1), -edited, split across ZIPs)
 * - Dates, GPS (ignoring 0,0 with geoDataExif fallback), descriptions, and album metadata.json
 * - Source list encode/decode round-trip
 * - MIGRATION_14_15 and TakeoutImportDao resumability & SHA-256 duplicate lookup
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TakeoutImportPhase3Test {

    @Test
    fun sidecarMatcher_matchesAllGoogleTakeoutVariantsIncludingSplitZips() {
        val index = TakeoutSidecarIndex()

        // 1. Classic
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Photos from 2023/IMG_1001.JPG.json",
                """{"title":"IMG_1001.JPG","photoTakenTime":{"timestamp":"1700000000"},"description":"Classic"}"""
            )
        )
        // 2. Supplemental metadata
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Dhaka Trip/IMG_1002.JPG.supplemental-metadata.json",
                """{"title":"IMG_1002.JPG","photoTakenTime":{"timestamp":"1700000100"},"description":"Supplemental"}"""
            )
        )
        // 3. Truncated supplemental marker
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Dhaka Trip/IMG_1003.JPG.supplemen.json",
                """{"title":"IMG_1003.JPG","photoTakenTime":{"timestamp":"1700000200"},"description":"TruncatedSup"}"""
            )
        )
        // 4. Truncated long filename (base truncated + `.json`)
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Dhaka Trip/this_is_a_very_long_camera_export_filename_2023.json",
                """{"title":"this_is_a_very_long_camera_export_filename_2023_extra_part.jpg","photoTakenTime":{"timestamp":"1700000300"},"description":"TruncatedBase"}"""
            )
        )
        // 5. Duplicate `(1)` sidecar variants
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Photos from 2024/IMG_1004.JPG.supplemental-metadata(1).json",
                """{"title":"IMG_1004(1).JPG","photoTakenTime":{"timestamp":"1700000400"},"description":"Dup1"}"""
            )
        )
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Photos from 2024/IMG_1005.JPG.json(1).json",
                """{"title":"IMG_1005.JPG","photoTakenTime":{"timestamp":"1700000500"},"description":"LegacyDup"}"""
            )
        )
        // 6. Sidecar living in a completely different ZIP/folder (split across ZIPs)
        assertTrue(
            index.registerSidecar(
                "TakeoutPart2/Google Photos/Photos from 2022/SPLIT_9999.HEIC.supplemental-metadata.json",
                """{"title":"SPLIT_9999.HEIC","photoTakenTime":{"timestamp":"1650000000"},"description":"SplitZip"}"""
            )
        )
        // 7. Album metadata.json title override
        index.registerAlbumMetadata(
            "Takeout/Google Photos/dhaka_2024_raw/metadata.json",
            """{"title":"Dhaka Winter 2024"}"""
        )

        assertEquals(
            "Classic",
            index.findForMedia("Takeout/Google Photos/Photos from 2023/IMG_1001.JPG")?.description
        )
        assertEquals(
            "Supplemental",
            index.findForMedia("Takeout/Google Photos/Dhaka Trip/IMG_1002.JPG")?.description
        )
        // `-edited` matches original unedited sidecar
        assertEquals(
            "Supplemental",
            index.findForMedia("Takeout/Google Photos/Dhaka Trip/IMG_1002-edited.JPG")?.description
        )
        assertEquals(
            "Supplemental",
            index.findForMedia("Takeout/Google Photos/Dhaka Trip/IMG_1002-modifié.JPG")?.description
        )
        assertEquals(
            "TruncatedSup",
            index.findForMedia("Takeout/Google Photos/Dhaka Trip/IMG_1003.JPG")?.description
        )
        assertEquals(
            "TruncatedBase",
            index.findForMedia("Takeout/Google Photos/Dhaka Trip/this_is_a_very_long_camera_export_filename_2023_extra_part.jpg")?.description
        )
        assertEquals(
            "Dup1",
            index.findForMedia("Takeout/Google Photos/Photos from 2024/IMG_1004(1).JPG")?.description
        )
        assertEquals(
            "LegacyDup",
            index.findForMedia("Takeout/Google Photos/Photos from 2024/IMG_1005(1).JPG")?.description
        )
        // Split across ZIPs lookup
        assertEquals(
            "SplitZip",
            index.findForMedia("TakeoutPart1/Google Photos/SomeAlbum/SPLIT_9999.HEIC")?.description
        )

        // Album resolution
        assertNull(index.resolveAlbumName("Takeout/Google Photos/Photos from 2023/IMG_1001.JPG"))
        assertNull(index.resolveAlbumName("Takeout/Google Photos/Trash/deleted.jpg"))
        assertEquals(
            "Dhaka Trip",
            index.resolveAlbumName("Takeout/Google Photos/Dhaka Trip/IMG_1002.JPG")
        )
        assertEquals(
            "Dhaka Winter 2024",
            index.resolveAlbumName("Takeout/Google Photos/dhaka_2024_raw/photo.jpg")
        )
    }

    @Test
    fun parseSidecarJson_restoresDateGpsFallbackAndDescription() {
        val meta = TakeoutSidecarMatcher.parseSidecarJson(
            "Takeout/a.jpg.json",
            """
            {
              "title": "a.jpg",
              "description": "Sunset at Cox's Bazar",
              "creationTime": { "timestamp": "1600000000" },
              "photoTakenTime": { "timestamp": "1710000000" },
              "geoData": { "latitude": 0.0, "longitude": 0.0, "altitude": 0.0 },
              "geoDataExif": { "latitude": 21.4272, "longitude": 92.0058, "altitude": 12.5 }
            }
            """.trimIndent()
        )
        assertNotNull(meta)
        assertEquals(1710000000_000L, meta!!.takenTimestampMs)
        assertTrue(meta.hasGps)
        assertEquals(21.4272, meta.latitude!!, 0.0001)
        assertEquals(92.0058, meta.longitude!!, 0.0001)
        assertEquals(12.5, meta.altitude!!, 0.0001)
        val summary = meta.toExifSummary()
        assertNotNull(summary)
        assertTrue(summary!!.contains("21.4272, 92.0058"))
        assertTrue(summary.contains("Sunset at Cox's Bazar"))
    }

    @Test
    fun sourceList_encodeDecodeRoundTrip() {
        val sources = listOf(
            TakeoutImportSource("content://doc/zip1", "takeout-001.zip", TakeoutSourceKind.ZIP),
            TakeoutImportSource("content://tree/dir1", "Google Photos", TakeoutSourceKind.FOLDER)
        )
        val encoded = TakeoutImportSource.encodeList(sources)
        val decoded = TakeoutImportSource.decodeList(encoded)
        assertEquals(sources, decoded)
    }

    @Test
    fun migration14To15_andDao_supportResumableStateAndDuplicateHashLookup() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_14_15_test.db"
        context.deleteDatabase(dbName)
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(14) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `search_index_meta` (`id` INTEGER NOT NULL PRIMARY KEY)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            CloudDatabase.MIGRATION_14_15.migrate(helper.writableDatabase)
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }

        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.takeoutImportDao()
            val job = TakeoutImportJobEntity(
                jobId = "job_1",
                status = TakeoutJobStatus.PAUSED,
                phase = TakeoutJobPhase.IMPORTING_MEDIA,
                sourcesJson = "[]",
                totalEntriesDiscovered = 3,
                importedCount = 1,
                duplicatesSkipped = 1,
                failedCount = 1,
                updatedAt = 100L
            )
            dao.upsertJob(job)
            dao.upsertEntry(
                TakeoutImportEntryEntity(
                    entryKey = "k1",
                    jobId = "job_1",
                    sourceUri = "u1",
                    entryPath = "a.jpg",
                    displayName = "a.jpg",
                    status = TakeoutEntryStatus.IMPORTED,
                    sha256Hash = "abc123hash",
                    albumName = "Trip",
                    sidecarMatched = true,
                    updatedAt = 101L
                )
            )
            dao.upsertEntry(
                TakeoutImportEntryEntity(
                    entryKey = "k2",
                    jobId = "job_1",
                    sourceUri = "u1",
                    entryPath = "dup.jpg",
                    displayName = "dup.jpg",
                    status = TakeoutEntryStatus.SKIPPED_DUPLICATE,
                    sha256Hash = "abc123hash",
                    updatedAt = 102L
                )
            )
            dao.upsertEntry(
                TakeoutImportEntryEntity(
                    entryKey = "k3",
                    jobId = "job_1",
                    sourceUri = "u1",
                    entryPath = "bad.jpg",
                    displayName = "bad.jpg",
                    status = TakeoutEntryStatus.FAILED,
                    errorMessage = "Corrupt ZIP entry",
                    updatedAt = 103L
                )
            )

            assertTrue(dao.hasImportedHash("abc123hash"))
            assertFalse(dao.hasImportedHash("missing_hash"))
            assertEquals(setOf("k1", "k2"), dao.getCompletedEntryKeys("job_1").toSet())
            assertEquals(1, dao.countByStatus("job_1", TakeoutEntryStatus.FAILED))

            dao.clearFailedEntries("job_1")
            assertEquals(0, dao.countByStatus("job_1", TakeoutEntryStatus.FAILED))
            assertEquals(setOf("k1", "k2"), dao.getCompletedEntryKeys("job_1").toSet())
        } finally {
            db.close()
        }
    }
}
