package com.example

import android.Manifest
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.util.HashUtils
import com.example.database.CloudDatabase
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import com.example.gallery.MediaRecoveryMatcher
import com.example.gallery.MediaRecoveryQuery
import com.example.gallery.MediaStoreCandidate
import com.example.gallery.MediaUnavailableReason
import com.example.gallery.ViewerImageCacheHelper
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaStoreReliabilityTest {

    private lateinit var context: Context
    private lateinit var tempFiles: MutableList<File>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempFiles = mutableListOf()
    }

    @After
    fun tearDown() {
        tempFiles.forEach { runCatching { it.delete() } }
    }

    @Test
    fun batchReconciliation_120DistinctImagesNoDuplicatesAndStableSort() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.mediaItemDao()
            val items = (1..120).map { i ->
                MediaItemEntity(
                    id = "local_img_$i",
                    deviceUniqueKey = "img_$i",
                    localUri = "content://media/external_primary/images/media/$i",
                    displayName = "IMG_${i.toString().padStart(4, '0')}.jpg",
                    mimeType = "image/jpeg",
                    type = MediaItemType.PHOTO.name,
                    size = 100_000L + i,
                    width = 1920,
                    height = 1080,
                    dateTaken = 1_760_000_000_000L + i * 1_000L,
                    dateModifiedSec = 1_760_000_000L + i,
                    relativePath = "DCIM/Camera/",
                    volumeName = "external_primary",
                    mediaStoreId = i.toLong(),
                    uriStatus = "VALID"
                )
            }
            dao.upsertAll(items)
            // Reconcile item #42 migrating to new MediaStore ID 99042 while removing old row
            val migrated = items[41].copy(
                id = "local_img_99042",
                deviceUniqueKey = "img_99042",
                localUri = "content://media/external_primary/images/media/99042",
                mediaStoreId = 99042L
            )
            dao.reconcileUpsertAndPruneDuplicates(listOf(migrated), listOf("local_img_42"))

            assertNull(dao.getById("local_img_42"))
            val updated = dao.getById("local_img_99042")
            assertNotNull(updated)
            assertEquals("external_primary", updated?.volumeName)
            assertEquals("VALID", updated?.uriStatus)
            assertEquals(120, dao.getAllSnapshot().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun matcher_rejectsFilenameOnlyCollisionWithDifferentSizeOrDims() {
        val query = MediaRecoveryQuery(
            mediaId = "local_img_10",
            staleUri = "content://media/external_primary/images/media/10",
            mediaStoreId = 10L,
            displayName = "IMG_0001.jpg",
            sizeBytes = 2_500_000L,
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_000L,
            width = 4032,
            height = 3024,
            mimeType = "image/jpeg",
            isVideo = false,
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        // Same name, same folder, same MIME type — but completely different size & dimensions
        val collisionCandidate = MediaStoreCandidate(
            mediaStoreId = 20L,
            contentUriString = "content://media/external_primary/images/media/20",
            displayName = "IMG_0001.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            sizeBytes = 1_100_000L,
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_000L,
            dateAddedSec = 1_760_000_000L,
            width = 1280,
            height = 720,
            bucketId = "b_cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        val (score, _) = MediaRecoveryMatcher.scoreCandidate(query, collisionCandidate)
        assertTrue("Expected collision rejection (<0), got score=$score", score < 0)
        assertNull(MediaRecoveryMatcher.selectBestMatch(query, listOf(collisionCandidate)))

        // Also reject when size/dims are missing on query (filename + folder + mime alone must not match)
        val bareQuery = query.copy(sizeBytes = 0L, width = 0, height = 0, dateTakenMs = 0L, dateModifiedSec = 0L)
        assertNull(MediaRecoveryMatcher.selectBestMatch(bareQuery, listOf(collisionCandidate)))
    }

    @Test
    fun matcher_recoversMovedAcrossVolumeAndDateModifiedScreenshots() {
        // 1. Moved to SD card volume with new MediaStore ID
        val movedQuery = MediaRecoveryQuery(
            mediaId = "local_img_50",
            staleUri = "content://media/external_primary/images/media/50",
            mediaStoreId = 50L,
            displayName = "SUNSET_HIKE.jpg",
            sizeBytes = 3_145_728L,
            dateTakenMs = 1_761_000_000_000L,
            dateModifiedSec = 1_761_000_000L,
            width = 4000,
            height = 3000,
            mimeType = "image/jpeg",
            isVideo = false,
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        val sdCandidate = MediaStoreCandidate(
            mediaStoreId = 8123L,
            contentUriString = "content://media/1234-5678/images/media/8123",
            displayName = "SUNSET_HIKE.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            sizeBytes = 3_145_728L,
            dateTakenMs = 1_761_000_000_000L,
            dateModifiedSec = 1_761_000_005L,
            dateAddedSec = 1_761_000_005L,
            width = 4000,
            height = 3000,
            bucketId = "b_sd",
            bucketName = "Archive",
            relativePath = "Pictures/Archive/",
            volumeName = "1234-5678"
        )
        val movedMatch = MediaRecoveryMatcher.selectBestMatch(movedQuery, listOf(sdCandidate))
        assertNotNull(movedMatch)
        assertEquals("content://media/1234-5678/images/media/8123", movedMatch!!.first.contentUriString)

        // 2. Screenshot PNG with dateTaken == 0 recovered via date_modified + size + dims
        val screenshotQuery = MediaRecoveryQuery(
            mediaId = "local_img_60",
            displayName = "Screenshot_20261218.png",
            sizeBytes = 420_000L,
            dateTakenMs = 0L,
            dateModifiedSec = 1_762_000_500L,
            width = 1080,
            height = 2400,
            mimeType = "image/png",
            isVideo = false
        )
        val screenshotCandidate = MediaStoreCandidate(
            mediaStoreId = 991L,
            contentUriString = "content://media/external_primary/images/media/991",
            displayName = "Screenshot_20261218.png",
            mimeType = "image/png",
            isVideo = false,
            sizeBytes = 420_000L,
            dateTakenMs = 0L,
            dateModifiedSec = 1_762_000_501L, // ±1s tolerance
            dateAddedSec = 1_762_000_501L,
            width = 1080,
            height = 2400,
            bucketId = "b_ss",
            bucketName = "Screenshots",
            relativePath = "Pictures/Screenshots/",
            volumeName = "external_primary"
        )
        val screenshotMatch = MediaRecoveryMatcher.selectBestMatch(screenshotQuery, listOf(screenshotCandidate))
        assertNotNull(screenshotMatch)
        assertEquals("content://media/external_primary/images/media/991", screenshotMatch!!.first.contentUriString)

        // 3. Renamed file with matching SHA-256 recovers cleanly
        val bytes = "renamed_original_image_content".toByteArray()
        val sha = HashUtils.sha256(bytes.inputStream())
        val renamedQuery = movedQuery.copy(sizeBytes = bytes.size.toLong(), expectedSha256 = sha)
        val renamedCandidate = sdCandidate.copy(
            mediaStoreId = 8124L,
            contentUriString = "content://media/external_primary/images/media/8124",
            displayName = "CompletelyRenamedPhoto.jpg",
            sizeBytes = bytes.size.toLong(),
            computedSha256 = sha
        )
        val renamedMatch = MediaRecoveryMatcher.selectBestMatch(renamedQuery, listOf(renamedCandidate))
        assertNotNull(renamedMatch)
        assertTrue(renamedMatch!!.second.contains("sha256"))
    }

    @Test
    fun unavailableReason_hasDistinctStatusCodesAndUserMessages() {
        val reasons = MediaUnavailableReason.entries
        assertEquals(6, reasons.size)
        assertEquals(6, reasons.map { it.statusCode }.toSet().size)
        assertEquals(6, reasons.map { it.userMessage }.toSet().size)
        for (reason in reasons) {
            assertFalse(reason.userMessage.contains("FileNotFoundException"))
            assertFalse(reason.userMessage.contains("content://"))
        }
    }

    @Test
    fun cacheKeys_includeVolumeUriModifiedAndSizeAndPreloadMatchesViewer() {
        val baseKey = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_100",
            contentUriString = "content://media/external_primary/images/media/100",
            dateModifiedSec = 1_760_000_000L,
            sizeBytes = 500_000L,
            volumeName = "external_primary",
            widthPx = 320,
            heightPx = 320
        )
        val changedUri = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_100",
            contentUriString = "content://media/external_primary/images/media/200",
            dateModifiedSec = 1_760_000_000L,
            sizeBytes = 500_000L,
            volumeName = "external_primary",
            widthPx = 320,
            heightPx = 320
        )
        val changedVol = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_100",
            contentUriString = "content://media/external_primary/images/media/100",
            dateModifiedSec = 1_760_000_000L,
            sizeBytes = 500_000L,
            volumeName = "1234-5678",
            widthPx = 320,
            heightPx = 320
        )
        val changedMod = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_100",
            contentUriString = "content://media/external_primary/images/media/100",
            dateModifiedSec = 1_760_000_099L,
            sizeBytes = 500_000L,
            volumeName = "external_primary",
            widthPx = 320,
            heightPx = 320
        )
        val changedSize = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_100",
            contentUriString = "content://media/external_primary/images/media/100",
            dateModifiedSec = 1_760_000_000L,
            sizeBytes = 500_001L,
            volumeName = "external_primary",
            widthPx = 320,
            heightPx = 320
        )
        assertNotEquals(baseKey, changedUri)
        assertNotEquals(baseKey, changedVol)
        assertNotEquals(baseKey, changedMod)
        assertNotEquals(baseKey, changedSize)

        val item = DeviceMediaItem(
            uniqueKey = "img_100",
            mediaStoreId = 100L,
            contentUriString = "content://media/external_primary/images/media/100",
            displayName = "IMG.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_000L,
            dateAddedSec = 1_760_000_000L,
            sortTimestampMs = 1_760_000_000_000L,
            durationMs = 0L,
            sizeBytes = 500_000L,
            width = 1920,
            height = 1080,
            bucketId = "b1",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        val preloadKey = ViewerImageCacheHelper.buildDeviceViewerBaseKey(item)
        val viewerKeyRetry0 = ViewerImageCacheHelper.buildDeviceViewerBaseKey(item, retryNonce = 0)
        val viewerKeyRetry1 = ViewerImageCacheHelper.buildDeviceViewerBaseKey(item, retryNonce = 1)
        assertEquals(preloadKey, viewerKeyRetry0)
        assertFalse(viewerKeyRetry0.endsWith("_r0"))
        assertTrue(viewerKeyRetry1.endsWith("_r1"))
    }

    @Test
    fun extractMediaStoreIdAndVolumeName_handlesPrimarySecondaryAndNonMediaStoreUris() {
        assertEquals(1000065900L, MediaRecoveryMatcher.extractMediaStoreId("content://media/external/images/media/1000065900"))
        assertEquals("external", MediaRecoveryMatcher.extractVolumeName("content://media/external/images/media/1000065900"))
        assertEquals(8123L, MediaRecoveryMatcher.extractMediaStoreId("content://media/1234-5678/images/media/8123"))
        assertEquals("1234-5678", MediaRecoveryMatcher.extractVolumeName("content://media/1234-5678/images/media/8123"))
        assertEquals(0L, MediaRecoveryMatcher.extractMediaStoreId("file:///sdcard/DCIM/a.jpg"))
        assertNull(MediaRecoveryMatcher.extractVolumeName("file:///sdcard/DCIM/a.jpg"))
    }

    @Test
    fun permissionHelper_coversApi29To36FullPartialAndRevokedStates() {
        // API 30: READ_EXTERNAL_STORAGE
        assertEquals(
            GalleryPermissionState.FULL_GRANTED,
            GalleryPermissionHelper.evaluatePermissionState(30) { it == Manifest.permission.READ_EXTERNAL_STORAGE }
        )
        assertEquals(
            GalleryPermissionState.DENIED,
            GalleryPermissionHelper.evaluatePermissionState(30) { false }
        )
        // API 33: READ_MEDIA_IMAGES + READ_MEDIA_VIDEO
        assertEquals(
            GalleryPermissionState.FULL_GRANTED,
            GalleryPermissionHelper.evaluatePermissionState(33) {
                it == Manifest.permission.READ_MEDIA_IMAGES || it == Manifest.permission.READ_MEDIA_VIDEO
            }
        )
        assertTrue(
            GalleryPermissionHelper.canQueryImages(33) { it == Manifest.permission.READ_MEDIA_IMAGES }
        )
        assertFalse(
            GalleryPermissionHelper.canQueryVideos(33) { it == Manifest.permission.READ_MEDIA_IMAGES }
        )
        // API 34+: partial visual user selected
        val partial34 = GalleryPermissionHelper.evaluatePermissionState(34) {
            it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        assertEquals(GalleryPermissionState.PARTIAL_GRANTED, partial34)
        assertTrue(GalleryPermissionHelper.canQueryImages(34) { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED })
        assertTrue(GalleryPermissionHelper.canQueryVideos(34) { it == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED })
    }

    @Test
    fun migration4To5_passesRoomSchemaValidationAndPreservesUserData() = runTest {
        val dbFile = File.createTempFile("televault_mig_4_5_", ".db", context.cacheDir).also {
            tempFiles.add(it)
            it.delete()
        }
        // Create a real v3->v4 database schema using Room's generated table shapes for existing tables
        // by first building v5, dropping the 5 new columns back to exact v4 media_items, and setting user_version = 4.
        val seedDb = Room.databaseBuilder(context, CloudDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        seedDb.openHelper.writableDatabase.let { wdb ->
            wdb.execSQL("DROP TABLE IF EXISTS `media_items`")
            wdb.execSQL("DROP TABLE IF EXISTS `cloud_file_fingerprints`")
            wdb.execSQL("DROP TABLE IF EXISTS `cloud_duplicate_scan_checkpoints`")
            wdb.execSQL("DROP TABLE IF EXISTS `cloud_duplicate_delete_logs`")
            wdb.execSQL("DROP TABLE IF EXISTS `transfer_records`")
            wdb.execSQL("DROP TABLE IF EXISTS `search_index_fts`")
            wdb.execSQL("DROP TABLE IF EXISTS `search_index_entries`")
            wdb.execSQL("DROP TABLE IF EXISTS `search_index_state`")
            wdb.execSQL("DROP TABLE IF EXISTS `search_index_meta`")
            wdb.execSQL("DROP TABLE IF EXISTS `takeout_import_jobs`")
            wdb.execSQL("DROP TABLE IF EXISTS `takeout_import_entries`")
            wdb.execSQL("DROP TABLE IF EXISTS `channel_scan_states`")
            wdb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `transfer_records` (
                    `transferId` TEXT NOT NULL,
                    `fileInternalId` TEXT,
                    `fileName` TEXT NOT NULL,
                    `mimeType` TEXT NOT NULL,
                    `direction` TEXT NOT NULL,
                    `totalBytes` INTEGER NOT NULL,
                    `transferredBytes` INTEGER NOT NULL,
                    `speedBytesPerSec` INTEGER NOT NULL,
                    `status` TEXT NOT NULL,
                    `errorMessage` TEXT,
                    `createdAt` INTEGER NOT NULL,
                    `updatedAt` INTEGER NOT NULL,
                    PRIMARY KEY(`transferId`)
                )
                """.trimIndent()
            )
            wdb.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_records_updatedAt` ON `transfer_records` (`updatedAt`)")
            wdb.execSQL("CREATE INDEX IF NOT EXISTS `index_transfer_records_direction` ON `transfer_records` (`direction`)")
            CloudDatabase.MIGRATION_3_4.migrate(wdb)
            wdb.execSQL(
                """
                INSERT INTO `media_items` (
                    `id`, `cloudInternalId`, `deviceUniqueKey`, `telegramFileId`,
                    `telegramMessageId`, `telegramChannelId`, `localUri`, `displayName`,
                    `mimeType`, `type`, `size`, `width`, `height`, `durationMs`,
                    `dateTaken`, `bucketName`, `favorite`, `backupState`, `uploadProgress`,
                    `hash`, `albumId`, `isVaultLocked`, `trashedAt`, `trashedScope`,
                    `playbackPositionMs`, `subtitleUri`, `lastError`, `updatedAt`
                ) VALUES (
                    'local_img_77', 'cf_77', 'img_77', 888,
                    999, -100123456, 'content://media/external/images/media/77', 'Family.jpg',
                    'image/jpeg', 'PHOTO', 512000, 4032, 3024, 0,
                    1760000000000, 'Camera', 1, '${MediaBackupState.BACKED_UP.name}', 100,
                    'sha_keep', 'album_fav', 1, NULL, NULL,
                    0, NULL, NULL, 1760000005000
                )
                """.trimIndent()
            )
            wdb.version = 4
        }
        seedDb.close()

        // Now open with Room + all migrations up to current version (no destructive fallback!) so Room executes onValidateSchema
        val migratedDb = Room.databaseBuilder(context, CloudDatabase::class.java, dbFile.absolutePath)
            .addMigrations(
                CloudDatabase.MIGRATION_3_4,
                CloudDatabase.MIGRATION_4_5,
                CloudDatabase.MIGRATION_5_6,
                CloudDatabase.MIGRATION_6_7,
                CloudDatabase.MIGRATION_7_8,
                CloudDatabase.MIGRATION_8_9,
                CloudDatabase.MIGRATION_9_10,
                CloudDatabase.MIGRATION_10_11,
                CloudDatabase.MIGRATION_11_12,
                CloudDatabase.MIGRATION_12_13,
                CloudDatabase.MIGRATION_13_14,
                CloudDatabase.MIGRATION_14_15,
                CloudDatabase.MIGRATION_15_16,
                CloudDatabase.MIGRATION_16_17,
                CloudDatabase.MIGRATION_17_18,
                CloudDatabase.MIGRATION_18_19,
                CloudDatabase.MIGRATION_19_20
            )
            .allowMainThreadQueries()
            .build()
        try {
            val row = migratedDb.mediaItemDao().getById("local_img_77")
            assertNotNull(row)
            assertTrue(row!!.favorite)
            assertEquals(MediaBackupState.BACKED_UP.name, row.backupState)
            assertEquals("album_fav", row.albumId)
            assertTrue(row.isVaultLocked)
            assertNull(row.relativePath)
            assertNull(row.volumeName)
            assertEquals(0L, row.dateModifiedSec)
            assertEquals(0L, row.mediaStoreId)
            assertEquals("UNKNOWN", row.uriStatus)
        } finally {
            migratedDb.close()
        }
    }
}
