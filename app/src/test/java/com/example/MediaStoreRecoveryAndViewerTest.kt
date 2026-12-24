package com.example

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.util.HashUtils
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemDao
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.gallery.DeviceMediaItem
import com.example.gallery.GalleryPermissionHelper
import com.example.gallery.GalleryPermissionState
import com.example.gallery.MediaRecoveryMatcher
import com.example.gallery.MediaRecoveryQuery
import com.example.gallery.MediaStoreCandidate
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UriRecoveryResult
import com.example.viewer.UnifiedMediaEntityMapper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MediaStoreRecoveryAndViewerTest {

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var mediaDao: MediaItemDao
    private lateinit var resolver: MediaStoreUriResolver
    private lateinit var tempFiles: MutableList<File>

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        mediaDao = db.mediaItemDao()
        resolver = MediaStoreUriResolver(context)
        tempFiles = mutableListOf()
    }

    @After
    fun tearDown() {
        db.close()
        tempFiles.forEach { runCatching { it.delete() } }
    }

    @Test
    fun mediaRecoveryMatcher_handlesMovedRenamedAndRestoredFilesWithHighConfidence() {
        val originalBytes = "televault_sample_image_payload_2026".toByteArray()
        val sha = HashUtils.sha256(originalBytes.inputStream())

        val query = MediaRecoveryQuery(
            mediaId = "local_img_42",
            staleUri = "content://media/external/images/media/42",
            mediaStoreId = 42L,
            displayName = "IMG_20260410_120000.jpg",
            sizeBytes = originalBytes.size.toLong(),
            dateTakenMs = 1_760_000_000_000L,
            width = 4032,
            height = 3024,
            mimeType = "image/jpeg",
            isVideo = false,
            bucketName = "Camera",
            expectedSha256 = sha
        )

        // 1. Moved to another folder + new MediaStore ID
        val movedCandidate = MediaStoreCandidate(
            mediaStoreId = 901L,
            contentUriString = "content://media/external/images/media/901",
            displayName = "IMG_20260410_120000.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            sizeBytes = originalBytes.size.toLong(),
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_100L,
            dateAddedSec = 1_760_000_100L,
            width = 4032,
            height = 3024,
            bucketId = "b_pictures",
            bucketName = "Pictures",
            relativePath = "Pictures/Archive/"
        )
        val movedMatch = MediaRecoveryMatcher.selectBestMatch(query, listOf(movedCandidate))
        assertNotNull(movedMatch)
        assertEquals("content://media/external/images/media/901", movedMatch!!.first.contentUriString)

        // 2. Renamed file (same size + date_taken + SHA-256)
        val renamedCandidate = movedCandidate.copy(
            mediaStoreId = 902L,
            contentUriString = "content://media/external/images/media/902",
            displayName = "Family_Picnic_EditedName.jpg",
            computedSha256 = sha
        )
        val renamedMatch = MediaRecoveryMatcher.selectBestMatch(query, listOf(renamedCandidate))
        assertNotNull(renamedMatch)
        assertTrue(renamedMatch!!.second.contains("sha256"))
        assertEquals("content://media/external/images/media/902", renamedMatch.first.contentUriString)

        // 3. Wrong file with different SHA-256 must never match
        val wrongHashCandidate = movedCandidate.copy(
            mediaStoreId = 903L,
            contentUriString = "content://media/external/images/media/903",
            computedSha256 = "0000000000000000000000000000000000000000000000000000000000000000"
        )
        assertNull(MediaRecoveryMatcher.selectBestMatch(query, listOf(wrongHashCandidate)))

        // 4. Ambiguous single-signal match (same size only, different date/name/dimensions/bucket) is rejected
        val weakCandidate = MediaStoreCandidate(
            mediaStoreId = 904L,
            contentUriString = "content://media/external/images/media/904",
            displayName = "CompletelyDifferent.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            sizeBytes = originalBytes.size.toLong(),
            dateTakenMs = 1_700_000_000_000L,
            dateModifiedSec = 1_700_000_000L,
            dateAddedSec = 1_700_000_000L,
            width = 800,
            height = 600,
            bucketId = "b_other",
            bucketName = "Downloads",
            relativePath = "Download/"
        )
        assertNull(MediaRecoveryMatcher.selectBestMatch(query.copy(expectedSha256 = ""), listOf(weakCandidate)))
    }

    @Test
    fun verifyUriExistsSync_rejectsStaleMediaStoreAndMissingFileUrisAndValidatesRealFiles() {
        assertFalse(resolver.verifyUriExistsSync(null))
        assertFalse(resolver.verifyUriExistsSync(""))
        assertFalse(resolver.verifyUriExistsSync("content://media/external/images/media/999999"))
        assertFalse(resolver.verifyUriExistsSync("content://media/internal/images/media/888888"))

        val missingFile = File(context.cacheDir, "nonexistent_photo_12345.jpg")
        assertFalse(resolver.verifyUriExistsSync(Uri.fromFile(missingFile).toString()))

        val emptyFile = File.createTempFile("empty_img_", ".jpg", context.cacheDir).also { tempFiles.add(it) }
        assertFalse(resolver.verifyUriExistsSync(Uri.fromFile(emptyFile).toString()))

        val validFile = File.createTempFile("valid_img_", ".jpg", context.cacheDir).also {
            tempFiles.add(it)
            it.writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()))
        }
        assertTrue(resolver.verifyUriExistsSync(Uri.fromFile(validFile).toString()))
    }

    @Test
    fun resolveOrRecover_recoversMovedMediaStoreItemAcrossVolumesAndCachesUnavailability() = runTest {
        val app = context as android.app.Application
        org.robolectric.Shadows.shadowOf(app).grantPermissions(Manifest.permission.READ_MEDIA_IMAGES)
        val samplePayload = "moved_original_jpeg_bytes_v2".toByteArray()
        val backedFile = File.createTempFile("ms_recovered_", ".jpg", context.cacheDir).also {
            tempFiles.add(it)
            it.writeBytes(samplePayload)
        }
        FakeMediaProvider.backingFile = backedFile
        FakeMediaProvider.queryRows = listOf(
            FakeMediaRow(
                id = 777L,
                displayName = "VACATION_IMG.jpg",
                mimeType = "image/jpeg",
                size = samplePayload.size.toLong(),
                dateTakenMs = 1_760_500_000_000L,
                dateModifiedSec = 1_760_500_010L,
                dateAddedSec = 1_760_500_010L,
                width = 3000,
                height = 4000,
                bucketId = "b_dcim",
                bucketName = "Camera",
                relativePath = "DCIM/Restored/"
            )
        )
        Robolectric.buildContentProvider(FakeMediaProvider::class.java).create(MediaStore.AUTHORITY)

        // Confirm collections include both external and internal volumes
        val imageCollections = resolver.getSearchCollectionUris(isVideo = false)
        assertTrue(imageCollections.contains(MediaStore.Images.Media.EXTERNAL_CONTENT_URI))
        assertTrue(imageCollections.contains(MediaStore.Images.Media.INTERNAL_CONTENT_URI))

        // Recover stale ID 42 -> active MediaStore ID 777
        val staleEntity = MediaItemEntity(
            id = "local_img_42",
            deviceUniqueKey = "img_42",
            localUri = "content://media/external/images/media/42",
            displayName = "VACATION_IMG.jpg",
            mimeType = "image/jpeg",
            type = MediaItemType.PHOTO.name,
            size = samplePayload.size.toLong(),
            width = 3000,
            height = 4000,
            dateTaken = 1_760_500_000_000L,
            bucketName = "Camera",
            hash = HashUtils.sha256(samplePayload.inputStream())
        )
        val recovery = resolver.resolveOrRecover(staleEntity, forceRetry = false)
        assertTrue("Expected Recovered, got $recovery", recovery is UriRecoveryResult.Recovered)
        val recovered = recovery as UriRecoveryResult.Recovered
        assertTrue(recovered.uriString.endsWith("/777"))

        // Now verify permanently deleted item hits negative cache and clears on forceRetry
        FakeMediaProvider.queryRows = emptyList()
        val genuinelyMissing = staleEntity.copy(
            id = "local_img_9999",
            localUri = "content://media/external/images/media/9999",
            displayName = "DELETED_FOREVER.jpg",
            size = 123_456L
        )
        val firstFail = resolver.resolveOrRecover(genuinelyMissing, forceRetry = false)
        assertTrue(firstFail is UriRecoveryResult.Unavailable)
        assertTrue(resolver.isRecentlyUnavailable(genuinelyMissing.id, genuinelyMissing.localUri))

        // Reset negative cache cleanly via forceRetry or clearNegativeCacheFor
        resolver.clearNegativeCacheFor(genuinelyMissing.id)
        assertFalse(resolver.isRecentlyUnavailable(genuinelyMissing.id, genuinelyMissing.localUri))
    }

    @Test
    fun unifiedMapper_prioritizesFreshDeviceUriOverStaleRoomUri() {
        val dev = DeviceMediaItem(
            uniqueKey = "img_500",
            mediaStoreId = 500L,
            contentUriString = "content://media/external/images/media/500",
            displayName = "IMG_500.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            dateTakenMs = 1_760_000_000_000L,
            dateModifiedSec = 1_760_000_000L,
            dateAddedSec = 1_760_000_000L,
            sortTimestampMs = 1_760_000_000_000L,
            durationMs = 0L,
            sizeBytes = 2048L,
            width = 1200,
            height = 1600,
            bucketId = "b_cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/"
        )
        val cloud = CloudFileEntity(
            internalId = "cf_500",
            telegramChannelId = 1L,
            telegramMessageId = 2L,
            telegramFileId = 3,
            originalFilename = "IMG_500.jpg",
            mimeType = "image/jpeg",
            fileSize = 2048L,
            uploadTimestamp = 1_760_000_001_000L,
            sha256Hash = "deadbeef",
            syncStatus = "SYNCED"
        )
        val unified = UnifiedGalleryItem(
            stableKey = "unified_img_500",
            deviceItem = dev,
            cloudFile = cloud,
            displayName = dev.displayName,
            mimeType = dev.mimeType,
            isVideo = false,
            sortTimestampMs = dev.sortTimestampMs,
            sizeBytes = dev.sizeBytes,
            durationMs = 0L,
            bucketName = dev.bucketName,
            isBackedUp = true,
            isCloudOnly = false
        )
        val staleRoom = MediaItemEntity(
            id = "unified_img_500",
            localUri = "content://media/external/images/media/111", // stale old ID
            displayName = "IMG_500.jpg",
            mimeType = "image/jpeg",
            favorite = true,
            backupState = MediaBackupState.BACKED_UP.name
        )

        val mapped = UnifiedMediaEntityMapper.fromUnifiedGalleryItems(
            unifiedItems = listOf(unified),
            roomItemsById = mapOf("unified_img_500" to staleRoom)
        )
        assertEquals(1, mapped.size)
        assertEquals("content://media/external/images/media/500", mapped.first().localUri)
        assertTrue(mapped.first().favorite)
        assertEquals(MediaBackupState.BACKED_UP.name, mapped.first().backupState)
    }

    @Test
    fun roomMediaItemDao_clearsUnavailableLocalUriWhilePreservingBackupStateAndMetadata() = runTest {
        val original = MediaItemEntity(
            id = "local_img_77",
            cloudInternalId = "cf_77",
            telegramFileId = 888,
            localUri = "content://media/external/images/media/77",
            displayName = "Receipt.jpg",
            mimeType = "image/jpeg",
            type = MediaItemType.PHOTO.name,
            size = 900_000L,
            favorite = true,
            backupState = MediaBackupState.BACKED_UP.name,
            uploadProgress = 100,
            hash = "abc123",
            albumId = "album_docs"
        )
        mediaDao.upsert(original)

        // When original vanishes, Room localUri is cleared while backup status & metadata stay intact
        mediaDao.upsert(original.copy(localUri = null, updatedAt = System.currentTimeMillis()))
        val afterClear = mediaDao.getById("local_img_77")!!
        assertNull(afterClear.localUri)
        assertEquals(MediaBackupState.BACKED_UP.name, afterClear.backupState)
        assertTrue(afterClear.favorite)
        assertEquals("cf_77", afterClear.cloudInternalId)
        assertEquals("album_docs", afterClear.albumId)

        // Active media still retains backed-up cloud entry
        val active = mediaDao.observeActiveMedia().first()
        assertTrue(active.any { it.id == "local_img_77" })
    }

    @Test
    fun permissionHelper_handlesAndroid14PlusSelectedAccessAndRevocationAcrossApis() {
        // Android 15 / SDK 35 with only READ_MEDIA_VISUAL_USER_SELECTED
        val partial35 = GalleryPermissionHelper.evaluatePermissionState(35) { perm ->
            perm == Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
        }
        assertEquals(GalleryPermissionState.PARTIAL_GRANTED, partial35)
        assertTrue(GalleryPermissionHelper.hasAnyMediaAccess(partial35))

        // Revoked on SDK 36
        val revoked36 = GalleryPermissionHelper.evaluatePermissionState(36) { false }
        assertEquals(GalleryPermissionState.DENIED, revoked36)
        assertFalse(GalleryPermissionHelper.hasAnyMediaAccess(revoked36))
    }

    data class FakeMediaRow(
        val id: Long,
        val displayName: String,
        val mimeType: String,
        val size: Long,
        val dateTakenMs: Long,
        val dateModifiedSec: Long,
        val dateAddedSec: Long,
        val width: Int,
        val height: Int,
        val bucketId: String,
        val bucketName: String,
        val relativePath: String
    )

    class FakeMediaProvider : ContentProvider() {
        companion object {
            var backingFile: File? = null
            var queryRows: List<FakeMediaRow> = emptyList()
        }

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            val cols = projection ?: arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.MIME_TYPE,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_TAKEN,
                MediaStore.MediaColumns.DATE_MODIFIED,
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.WIDTH,
                MediaStore.MediaColumns.HEIGHT,
                MediaStore.MediaColumns.BUCKET_ID,
                MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                MediaStore.MediaColumns.RELATIVE_PATH
            )
            val cursor = MatrixCursor(cols)
            val requestedId = uri.lastPathSegment?.toLongOrNull()
            val matching = if (requestedId != null) {
                queryRows.filter { it.id == requestedId }
            } else {
                queryRows
            }
            for (row in matching) {
                val values = cols.map<String, Any?> { col ->
                    when (col) {
                        MediaStore.MediaColumns._ID -> row.id
                        MediaStore.MediaColumns.DISPLAY_NAME -> row.displayName
                        MediaStore.MediaColumns.MIME_TYPE -> row.mimeType
                        MediaStore.MediaColumns.SIZE -> row.size
                        MediaStore.MediaColumns.DATE_TAKEN -> row.dateTakenMs
                        MediaStore.MediaColumns.DATE_MODIFIED -> row.dateModifiedSec
                        MediaStore.MediaColumns.DATE_ADDED -> row.dateAddedSec
                        MediaStore.MediaColumns.WIDTH -> row.width
                        MediaStore.MediaColumns.HEIGHT -> row.height
                        MediaStore.MediaColumns.BUCKET_ID -> row.bucketId
                        MediaStore.MediaColumns.BUCKET_DISPLAY_NAME -> row.bucketName
                        MediaStore.MediaColumns.RELATIVE_PATH -> row.relativePath
                        MediaStore.MediaColumns.IS_PENDING -> 0
                        else -> null
                    }
                }.toTypedArray()
                cursor.addRow(values)
            }
            return cursor
        }

        override fun openAssetFile(uri: Uri, mode: String): android.content.res.AssetFileDescriptor? {
            val pfd = openFile(uri, mode) ?: return null
            return android.content.res.AssetFileDescriptor(pfd, 0L, pfd.statSize)
        }

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            val requestedId = uri.lastPathSegment?.toLongOrNull() ?: return null
            if (queryRows.none { it.id == requestedId }) {
                throw java.io.FileNotFoundException("No item at $uri")
            }
            val f = backingFile ?: throw java.io.FileNotFoundException("No item at $uri")
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String = "image/jpeg"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
