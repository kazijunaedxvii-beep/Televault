package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaAlbumLinkEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.gallery.BulkFolderExecutor
import com.example.gallery.DeviceMediaItem
import com.example.gallery.FolderPickerDataBuilder
import com.example.gallery.FolderPickerMediaCategory
import com.example.gallery.FolderPickerSortOption
import com.example.gallery.FolderPickerSourceFilter
import com.example.takeout.TakeoutImportSource
import com.example.takeout.TakeoutSidecarIndex
import com.example.takeout.TakeoutSidecarMatcher
import com.example.takeout.TakeoutSourceKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
import java.io.File
import java.util.Collections

/**
 * CI-safe Robolectric & JUnit4 tests covering:
 * 1. Unlimited bulk folder transfers (50, 200, 1,000+ items) with no cap/stall at 20.
 * 2. Fault isolation when item #20 throws, fails, or times out.
 * 3. Idempotency when items are already in the target folder.
 * 4. In-folder picker source combining, dedup, filtering, sorting, and zero downloads.
 * 5. Takeout sidecar matching (legacy, supplemental, truncated, (1), -edited, Live Photo, orphan title, cross-ZIP).
 * 6. Takeout metadata parser priority (photoTakenTime > creationTime, 0 fallback, geoDataExif > geoData, (0,0) -> null, favorited, people).
 * 7. SHA-256 deduplication + multi-album preservation via media_album_links (and separate -edited with distinct hash).
 * 8. Zip Slip path traversal rejection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BulkFolderAndTakeoutTest {

    private fun makeCloudFile(
        id: String,
        name: String = "$id.jpg",
        mime: String = "image/jpeg",
        size: Long = 1024L,
        sha: String = "sha_$id",
        ts: Long = 1_700_000_000_000L,
        channelId: Long = -100123456L,
        messageId: Long = 100L,
        folderId: String? = null,
        albumId: String? = null,
        localCachedPath: String? = null,
        syncStatus: String = SyncStatus.SYNCED.name
    ): CloudFileEntity = CloudFileEntity(
        internalId = id,
        telegramChannelId = channelId,
        telegramMessageId = messageId,
        originalFilename = name,
        mimeType = mime,
        fileSize = size,
        sha256Hash = sha,
        uploadTimestamp = ts,
        folderId = folderId,
        albumId = albumId,
        localCachedPath = localCachedPath,
        syncStatus = syncStatus
    )

    private fun makeDeviceItem(
        id: Long,
        name: String,
        mime: String = "image/jpeg",
        size: Long = 2048L,
        ts: Long = 1_700_000_000_000L,
        isVideo: Boolean = false
    ): DeviceMediaItem = DeviceMediaItem(
        uniqueKey = "dev_$id",
        mediaStoreId = id,
        contentUriString = "content://media/external/images/media/$id",
        displayName = name,
        mimeType = mime,
        isVideo = isVideo,
        dateTakenMs = ts,
        dateModifiedSec = ts / 1000L,
        dateAddedSec = ts / 1000L,
        sortTimestampMs = ts,
        durationMs = if (isVideo) 12_000L else 0L,
        sizeBytes = size,
        width = 1080,
        height = 1920,
        bucketId = "1",
        bucketName = "Camera"
    )

    @Test
    fun bulkFolderExecutor_handles50_200_and_1050_itemsWithoutStallingAt20() {
        runBlocking {
            for (count in listOf(50, 200, 1050)) {
                val items = (1..count).map { i ->
                    val isRemote = i % 2 == 0
                    makeCloudFile(
                        id = "item_$i",
                        channelId = if (isRemote) -1001L else 0L,
                        messageId = if (isRemote) i.toLong() else 0L
                    )
                }
                val committed = Collections.synchronizedList(ArrayList<String>())
                val chunkSizes = Collections.synchronizedList(ArrayList<Int>())
                val synced = Collections.synchronizedList(ArrayList<String>())

                val report = BulkFolderExecutor.execute(
                    items = items,
                    targetFolderId = "folder_target",
                    commitFolderBatch = { ids, folderId ->
                        assertEquals("folder_target", folderId)
                        chunkSizes.add(ids.size)
                        committed.addAll(ids)
                    },
                    syncRemoteItem = { entity ->
                        synced.add(entity.internalId)
                        Result.success(Unit)
                    },
                    delayFn = {}
                )

                assertEquals("All $count items should succeed", count, report.addedIds.size)
                assertTrue(report.failedIds.isEmpty())
                assertTrue(report.skippedAlreadyInFolderIds.isEmpty())
                assertFalse(report.cancelled)
                assertEquals(count, committed.size)
                assertTrue("DB chunk sizes must stay SQLite-safe (<= 500)", chunkSizes.all { it <= 500 })
                assertEquals(items.count { it.telegramChannelId != 0L }, synced.size)
            }
        }
    }

    @Test
    fun bulkFolderExecutor_isolatesFailuresAndTimeoutsAtItem20() {
        runBlocking {
            val items = (1..100).map { i ->
                makeCloudFile(
                    id = "r_$i",
                    channelId = -1001L,
                    messageId = i.toLong()
                )
            }
            val committed = Collections.synchronizedList(ArrayList<String>())

            val report = BulkFolderExecutor.execute(
                items = items,
                targetFolderId = "f_dest",
                commitFolderBatch = { ids, _ -> committed.addAll(ids) },
                syncRemoteItem = { entity ->
                    when (entity.internalId) {
                        "r_20" -> throw IllegalStateException("Simulated RPC failure at #20")
                        "r_42" -> Result.failure(RuntimeException("Simulated failure at #42"))
                        "r_65" -> {
                            delay(400L)
                            Result.success(Unit)
                        }
                        else -> Result.success(Unit)
                    }
                },
                perItemTimeoutMs = 60L,
                delayFn = {}
            )

            assertEquals(97, report.addedIds.size)
            assertEquals(setOf("r_20", "r_42", "r_65"), report.failedIds.toSet())
            assertNotNull(report.firstError)
            assertEquals(97, committed.size)
            assertTrue("r_21" in report.addedIds)
            assertTrue("r_100" in report.addedIds)
        }
    }

    @Test
    fun bulkFolderExecutor_skipsDuplicatesAlreadyInTargetFolder() {
        runBlocking {
            val items = listOf(
                makeCloudFile(id = "a", folderId = "f_target"),
                makeCloudFile(id = "b", folderId = "f_other"),
                makeCloudFile(id = "c", folderId = "f_target"),
                makeCloudFile(id = "d", folderId = null, channelId = 0L, messageId = 0L),
                makeCloudFile(id = "b", folderId = "f_other") // duplicate in input list
            )
            val committed = ArrayList<String>()

            val report = BulkFolderExecutor.execute(
                items = items,
                targetFolderId = "f_target",
                commitFolderBatch = { ids, _ -> committed.addAll(ids) },
                syncRemoteItem = { Result.success(Unit) },
                delayFn = {}
            )

            assertEquals(setOf("a", "c"), report.skippedAlreadyInFolderIds.toSet())
            assertEquals(setOf("b", "d"), report.addedIds.toSet())
            assertEquals(setOf("b", "d"), committed.toSet())
            assertTrue(report.failedIds.isEmpty())
        }
    }

    @Test
    fun folderPickerDataBuilder_combinesCloudAndLocalFiltersAndSortsWithoutDownloads() {
        val cloudOnly = makeCloudFile(
            id = "c1",
            name = "zebra_cloud.jpg",
            mime = "image/jpeg",
            size = 5000L,
            ts = 100L,
            folderId = "other",
            localCachedPath = null
        )
        val cloudInTarget = makeCloudFile(
            id = "c2",
            name = "alpha_in_folder.mp4",
            mime = "video/mp4",
            size = 9000L,
            ts = 300L,
            folderId = "target",
            localCachedPath = "/data/local/alpha.mp4"
        )
        val cloudDoc = makeCloudFile(
            id = "c3",
            name = "report.pdf",
            mime = "application/pdf",
            size = 2000L,
            ts = 200L,
            localCachedPath = null
        )
        val devDuplicateOfCloud = makeDeviceItem(
            id = 1L,
            name = "alpha_in_folder.mp4",
            mime = "video/mp4",
            size = 9000L,
            ts = 300L,
            isVideo = true
        )
        val devOnly = makeDeviceItem(
            id = 2L,
            name = "beta_device.jpg",
            mime = "image/jpeg",
            size = 4000L,
            ts = 400L,
            isVideo = false
        )

        val built = FolderPickerDataBuilder.buildItems(
            cloudFiles = listOf(cloudOnly, cloudInTarget, cloudDoc),
            deviceItems = listOf(devDuplicateOfCloud, devOnly),
            targetFolderId = "target"
        )

        // Duplicate matching name+size must collapse into one entry
        assertEquals(4, built.size)
        assertTrue(built.first { it.stableKey == "cloud_c2" }.alreadyInFolder)
        assertFalse(built.first { it.stableKey == "cloud_c1" }.alreadyInFolder)

        val onlyCloud = FolderPickerDataBuilder.filterAndSort(
            built,
            FolderPickerSourceFilter.CLOUD,
            FolderPickerMediaCategory.ALL,
            "",
            FolderPickerSortOption.NEWEST
        )
        assertEquals(listOf("cloud_c2", "cloud_c3", "cloud_c1"), onlyCloud.map { it.stableKey })

        val onlyDevice = FolderPickerDataBuilder.filterAndSort(
            built,
            FolderPickerSourceFilter.ON_DEVICE,
            FolderPickerMediaCategory.PHOTOS,
            "",
            FolderPickerSortOption.OLDEST
        )
        assertEquals(listOf("device_dev_2"), onlyDevice.map { it.stableKey })

        val docsByName = FolderPickerDataBuilder.filterAndSort(
            built,
            FolderPickerSourceFilter.ALL,
            FolderPickerMediaCategory.DOCUMENTS,
            "rep",
            FolderPickerSortOption.NAME_ASC
        )
        assertEquals(listOf("cloud_c3"), docsByName.map { it.stableKey })

        val bySize = FolderPickerDataBuilder.filterAndSort(
            built,
            FolderPickerSourceFilter.ALL,
            FolderPickerMediaCategory.ALL,
            "",
            FolderPickerSortOption.SIZE_DESC
        )
        assertEquals(listOf(9000L, 5000L, 4000L, 2000L), bySize.map { it.fileSize })
    }

    @Test
    fun sidecarMatcher_supportsLivePhotoOrphanTitleTruncationDupAndCrossZip() {
        val index = TakeoutSidecarIndex()

        // Classic legacy .json
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Photos from 2024/IMG_5001.JPG.json",
                """{"title":"IMG_5001.JPG","photoTakenTime":{"timestamp":"1710000001"},"description":"LivePhoto"}"""
            )
        )
        // Supplemental metadata
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Vacation/SUNSET.PNG.supplemental-metadata.json",
                """{"title":"SUNSET.PNG","photoTakenTime":{"timestamp":"1710000002"},"description":"Supplemental"}"""
            )
        )
        // 46-char truncated sidecar filename
        val longTitle = "this_is_an_extremely_long_camera_roll_filename_2024_vacation_beach.jpg"
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Vacation/this_is_an_extremely_long_camera_roll_filename.json",
                """{"title":"$longTitle","photoTakenTime":{"timestamp":"1710000003"},"description":"Truncated46"}"""
            )
        )
        // Duplicate (1) swap
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Photos from 2024/DUP_PIC.JPG.supplemental-metadata(1).json",
                """{"title":"DUP_PIC(1).JPG","photoTakenTime":{"timestamp":"1710000004"},"description":"DupSwap"}"""
            )
        )
        // Cross-ZIP sidecar
        assertTrue(
            index.registerSidecar(
                "Part2/Google Photos/Photos from 2021/CROSS.HEIC.json",
                """{"title":"CROSS.HEIC","photoTakenTime":{"timestamp":"1620000000"},"description":"CrossZip"}"""
            )
        )
        // Orphan JSON with mismatched filename whose `title` matches the media file
        assertTrue(
            index.registerSidecar(
                "Takeout/Google Photos/Family/weird_orphan_name_999.json",
                """{"title":"REUNION_SHOT.JPG","photoTakenTime":{"timestamp":"1710000005"},"description":"OrphanTitle"}"""
            )
        )

        assertEquals(
            "LivePhoto",
            index.findForMedia("Takeout/Google Photos/Photos from 2024/IMG_5001.JPG")?.description
        )
        // Live Photo companion video fallback
        assertEquals(
            "LivePhoto",
            index.findForMedia("Takeout/Google Photos/Photos from 2024/IMG_5001.MOV")?.description
        )
        assertEquals(
            "Supplemental",
            index.findForMedia("Takeout/Google Photos/Vacation/SUNSET.PNG")?.description
        )
        // `-edited` matches original sidecar
        assertEquals(
            "Supplemental",
            index.findForMedia("Takeout/Google Photos/Vacation/SUNSET-edited.PNG")?.description
        )
        assertEquals(
            "Truncated46",
            index.findForMedia("Takeout/Google Photos/Vacation/$longTitle")?.description
        )
        assertEquals(
            "DupSwap",
            index.findForMedia("Takeout/Google Photos/Photos from 2024/DUP_PIC(1).JPG")?.description
        )
        assertEquals(
            "CrossZip",
            index.findForMedia("Part1/Google Photos/Roadtrip/CROSS.HEIC")?.description
        )
        assertEquals(
            "OrphanTitle",
            index.findForMedia("Takeout/Google Photos/Family/REUNION_SHOT.JPG")?.description
        )
    }

    @Test
    fun parseSidecarJson_enforcesTimestampGpsFavoritedAndPeopleRules() {
        // Case 1: photoTakenTime == "0" must fall back to creationTime; (0.0, 0.0) GPS -> null
        val fallbackMeta = TakeoutSidecarMatcher.parseSidecarJson(
            "a.jpg.json",
            """
            {
              "title": "a.jpg",
              "description": "Picnic",
              "photoTakenTime": { "timestamp": "0" },
              "creationTime": { "timestamp": "1690000000" },
              "geoDataExif": { "latitude": 0.0, "longitude": 0.0, "altitude": 0.0 },
              "geoData": { "latitude": 0.0, "longitude": 0.0, "altitude": 0.0 },
              "favorited": true,
              "people": [ { "name": "Amina" }, { "name": "Tariq" }, { "name": "Amina" } ]
            }
            """.trimIndent()
        )
        assertNotNull(fallbackMeta)
        assertEquals(1690000000_000L, fallbackMeta!!.takenTimestampMs)
        assertNull(fallbackMeta.latitude)
        assertNull(fallbackMeta.longitude)
        assertFalse(fallbackMeta.hasGps)
        assertTrue(fallbackMeta.favorited)
        assertEquals(listOf("Amina", "Tariq"), fallbackMeta.people)
        assertTrue(fallbackMeta.toExifSummary().orEmpty().contains("People: Amina, Tariq"))

        // Case 2: geoDataExif beats geoData; photoTakenTime beats creationTime
        val primaryMeta = TakeoutSidecarMatcher.parseSidecarJson(
            "b.jpg.json",
            """
            {
              "title": "b.jpg",
              "photoTakenTime": { "timestamp": "1720000000" },
              "creationTime": { "timestamp": "1600000000" },
              "geoDataExif": { "latitude": 35.6762, "longitude": 139.6503, "altitude": 40.0 },
              "geoData": { "latitude": 10.0, "longitude": 20.0, "altitude": 5.0 }
            }
            """.trimIndent()
        )
        assertNotNull(primaryMeta)
        assertEquals(1720000000_000L, primaryMeta!!.takenTimestampMs)
        assertEquals(35.6762, primaryMeta.latitude!!, 0.0001)
        assertEquals(139.6503, primaryMeta.longitude!!, 0.0001)
        assertFalse(primaryMeta.favorited)

        // Source sizeBytes round-trip compatibility
        val sources = listOf(
            TakeoutImportSource("content://zip/1", "takeout-001.zip", TakeoutSourceKind.ZIP, 42_000L),
            TakeoutImportSource("content://tree/1", "Google Photos", TakeoutSourceKind.FOLDER)
        )
        val decoded = TakeoutImportSource.decodeList(TakeoutImportSource.encodeList(sources))
        assertEquals(sources, decoded)
    }

    @Test
    fun deduplicationAndMultiAlbumLink_preservesAlbumOnDuplicateAndKeepsEditedSeparate() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val fileDao = db.cloudFileDao()
                val albumDao = db.photoAlbumDao()
                val linkDao = db.mediaAlbumLinkDao()

                // First copy discovered in Photos from 2024/ (no custom album)
                val baseHash = "deadbeef0123456789"
                val original = makeCloudFile(
                    id = "takeout_${baseHash.take(24)}",
                    name = "BEACH.JPG",
                    sha = baseHash,
                    channelId = 0L,
                    messageId = 0L,
                    albumId = null,
                    syncStatus = SyncStatus.PENDING.name
                )
                fileDao.upsert(original)

                // Second copy with identical SHA-256 discovered in Vacation/ -> reuse record, link album
                val vacationAlbum = PhotoAlbumEntity(
                    albumId = "takeout_album_vacation",
                    name = "Vacation",
                    coverFileId = null,
                    createdAt = 1_700_000_000_000L
                )
                albumDao.upsert(vacationAlbum)
                val existing = fileDao.findBySha256AnyChannel(baseHash)
                assertNotNull(existing)
                linkDao.insertIgnore(
                    MediaAlbumLinkEntity(
                        albumId = vacationAlbum.albumId,
                        cloudFileInternalId = existing!!.internalId,
                        albumName = vacationAlbum.name
                    )
                )

                // `-edited` version with a DIFFERENT SHA-256 stays a separate media record
                val editedHash = "cafebabe9876543210"
                val edited = makeCloudFile(
                    id = "takeout_${editedHash.take(24)}",
                    name = "BEACH-edited.JPG",
                    sha = editedHash,
                    channelId = 0L,
                    messageId = 0L,
                    albumId = vacationAlbum.albumId,
                    syncStatus = SyncStatus.PENDING.name
                )
                fileDao.upsert(edited)
                linkDao.insertIgnore(
                    MediaAlbumLinkEntity(
                        albumId = vacationAlbum.albumId,
                        cloudFileInternalId = edited.internalId,
                        albumName = vacationAlbum.name
                    )
                )

                // observeFilesByAlbum must include BOTH the deduplicated original (via media_album_links)
                // and the separate edited file even when channelId == 0L.
                val albumFiles = fileDao.observeFilesByAlbum(0L, vacationAlbum.albumId).first()
                assertEquals(2, albumFiles.size)
                assertEquals(setOf(original.internalId, edited.internalId), albumFiles.map { it.internalId }.toSet())

                // Links for original must preserve Vacation even if it wasn't on albumId column
                assertEquals(
                    listOf(vacationAlbum.albumId),
                    linkDao.getLinksForFile(original.internalId).map { it.albumId }
                )
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun zipSlipGuard_rejectsTraversalPathsAndAllowsSafeNestedPaths() {
        val baseDir = File("/tmp/televault_zip_slip_test")
        val unsafeEntries = listOf(
            "../evil.jpg",
            "../../etc/passwd",
            "Takeout/../../../evil.jpg",
            "/etc/shadow",
            "C:\\Windows\\System32\\cmd.exe",
            "Takeout/null\u0000byte.jpg",
            ""
        )
        for (bad in unsafeEntries) {
            val result = runCatching { TakeoutSidecarMatcher.resolveSafeZipDestination(baseDir, bad) }
            assertTrue("Expected SecurityException for '$bad'", result.exceptionOrNull() is SecurityException)
        }

        val safe = TakeoutSidecarMatcher.resolveSafeZipDestination(
            baseDir,
            "Takeout/Google Photos/Vacation/IMG_0001.JPG"
        )
        assertTrue(safe.canonicalPath.startsWith(baseDir.canonicalPath + File.separator))
    }
}
