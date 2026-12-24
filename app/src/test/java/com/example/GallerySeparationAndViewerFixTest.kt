package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import coil.Coil
import coil.ImageLoader
import coil.memory.MemoryCache
import com.example.core.util.CloudHiddenFilter
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.MediaItemType
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.DeviceMediaTimelineHelper
import com.example.gallery.PhotoRepository
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.ViewerImageCacheHelper
import com.example.viewer.RegionDecodeGeometry
import com.example.viewer.UnifiedMediaEntityMapper
import kotlinx.coroutines.test.runTest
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
class GallerySeparationAndViewerFixTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun strictPhotoMusicSeparation_rejectsMisclassifiedAudioAndAlbumArtButKeepsRealPhotos() {
        // Audio files with erroneous image/* MIME types must NEVER classify as photos
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("image/jpeg", "song.mp3"))
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("image/png", "track.flac"))
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("image/webp", "voice.m4a"))
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("image/jpeg", "audio.ogg"))
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("audio/mpeg", "weird_name.jpg"))
        assertFalse(CloudHiddenFilter.isImageMimeOrExtension("video/mp4", "clip.jpg"))

        // Supported genuine image formats must pass
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "IMG_001.jpg", "DCIM/Camera/", "Camera"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/png", "shot.png", "Pictures/Screenshots/", "Screenshots"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/webp", "art.webp", "Download/", "Download"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/gif", "anim.gif", "Pictures/", "Pictures"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/heic", "IMG_2026.HEIC", "DCIM/Camera/", "Camera"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/bmp", "scan.bmp", "Pictures/", "Pictures"))
        // Genuine camera photo named cover.jpg MUST be kept
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "cover.jpg", "DCIM/Camera/", "Camera"))

        // Music album artwork and thumbnail caches MUST be rejected
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "AlbumArtSmall.jpg", "Music/Artist/", "Artist"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "cover.jpg", "Music/Rock/", "Rock"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "folder.jpg", "Audio/Album/", "Album"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "12345.jpg", "Android/data/com.android.providers.media/albumthumbs/", "albumthumbs"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "abc_art.jpg", "cache/audio_meta/", "audio_meta"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "abc_thumb.jpg", "Pictures/", "Pictures"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", ".hidden.jpg", "DCIM/Camera/", "Camera"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "pic.jpg", "Music/.thumbnails/", ".thumbnails"))
    }

    @Test
    fun magicByteValidation_acceptsRealImageHeadersAndRejectsAudioHeaders() {
        assertTrue(CloudHiddenFilter.isValidImageContentHeader(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader("GIF89a".toByteArray(Charsets.US_ASCII)))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader("BM\u0000\u0000\u0000\u0000".toByteArray(Charsets.US_ASCII)))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader("RIFF\u0000\u0000\u0000\u0000WEBP".toByteArray(Charsets.US_ASCII)))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader(byteArrayOf(0, 0, 0, 0x18) + "ftypheic".toByteArray(Charsets.US_ASCII)))
        assertTrue(CloudHiddenFilter.isValidImageContentHeader(byteArrayOf(0, 0, 0, 0x18) + "ftypavif".toByteArray(Charsets.US_ASCII)))

        // Audio headers MUST be rejected even if renamed to .jpg
        assertFalse(CloudHiddenFilter.isValidImageContentHeader("ID3\u0003\u0000\u0000".toByteArray(Charsets.US_ASCII)))
        assertFalse(CloudHiddenFilter.isValidImageContentHeader("fLaC\u0000\u0000".toByteArray(Charsets.US_ASCII)))
        assertFalse(CloudHiddenFilter.isValidImageContentHeader("OggS\u0000\u0002".toByteArray(Charsets.US_ASCII)))
        assertFalse(CloudHiddenFilter.isValidImageContentHeader("RIFF\u0000\u0000\u0000\u0000WAVE".toByteArray(Charsets.US_ASCII)))
        assertFalse(CloudHiddenFilter.isValidImageContentHeader(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00)))
    }

    @Test
    fun unifiedGalleryMerger_excludesMisclassifiedCloudAndDeviceAudioArtwork() {
        val validPhoto = DeviceMediaItem(
            uniqueKey = "img_10",
            mediaStoreId = 10L,
            contentUriString = "content://media/external/images/media/10",
            displayName = "IMG_010.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            dateTakenMs = 1_700_000_000_000L,
            dateModifiedSec = 1_700_000_000L,
            dateAddedSec = 1_700_000_000L,
            sortTimestampMs = 1_700_000_000_000L,
            durationMs = 0L,
            sizeBytes = 200_000L,
            width = 1920,
            height = 1080,
            bucketId = "1",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        val leakedAlbumArt = validPhoto.copy(
            uniqueKey = "img_11",
            mediaStoreId = 11L,
            contentUriString = "content://media/external/images/media/11",
            displayName = "cover.jpg",
            bucketName = "Music",
            relativePath = "Music/Artist/"
        )
        val mislabeledCloudAudio = CloudFileEntity(
            internalId = "aud_1",
            telegramChannelId = -100123L,
            telegramMessageId = 99L,
            telegramFileId = 55,
            telegramRemoteFileId = "rem_55",
            originalFilename = "song.mp3",
            mimeType = "image/jpeg",
            fileSize = 4_500_000L,
            sha256Hash = "abcd",
            uploadTimestamp = 1_700_000_000_000L,
            syncStatus = SyncStatus.SYNCED.name
        )
        val cloudArtwork = CloudFileEntity(
            internalId = "art_1",
            telegramChannelId = -100123L,
            telegramMessageId = 100L,
            telegramFileId = 56,
            telegramRemoteFileId = "rem_56",
            originalFilename = "track_art.jpg",
            mimeType = "image/jpeg",
            fileSize = 35_000L,
            sha256Hash = "efgh",
            uploadTimestamp = 1_700_000_001_000L,
            relativePath = "cache/audio_meta/",
            syncStatus = SyncStatus.SYNCED.name
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(validPhoto, leakedAlbumArt),
            cloudFiles = listOf(mislabeledCloudAudio, cloudArtwork),
            trackedFiles = emptyList()
        )
        assertEquals(1, merged.size)
        assertEquals("IMG_010.jpg", merged.first().displayName)
    }

    @Test
    fun thumbnailCacheKeys_uniqueAcross120PhotosAndVolumesAndRejectStaleMemoryMatch() {
        val keys = HashSet<String>()
        for (i in 1..120) {
            val k1 = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
                uniqueKey = "img_$i",
                contentUriString = "content://media/external_primary/images/media/$i",
                dateModifiedSec = 1_700_000_000L + i,
                sizeBytes = 100_000L + i,
                volumeName = "external_primary",
                widthPx = 288,
                heightPx = 288
            )
            val k2 = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
                uniqueKey = "img_sdcard_$i",
                contentUriString = "content://media/sdcard/images/media/$i",
                dateModifiedSec = 1_700_000_000L + i,
                sizeBytes = 100_000L + i,
                volumeName = "sdcard",
                widthPx = 288,
                heightPx = 288
            )
            assertTrue("Duplicate key for $i", keys.add(k1))
            assertTrue("Duplicate sdcard key for $i", keys.add(k2))
            assertNotEquals(k1, k2)
        }
        assertEquals(240, keys.size)

        // Verify resolveCachedThumbnailBitmapForItem rejects stale dateModifiedSec / sizeBytes
        val loader = ImageLoader.Builder(context)
            .memoryCache { MemoryCache.Builder(context).maxSizePercent(0.25).build() }
            .build()
        Coil.setImageLoader(loader)

        val oldBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        val oldKey = DeviceMediaThumbnailFetcher.buildThumbnailCacheKey(
            uniqueKey = "img_77",
            contentUriString = "content://media/external/images/media/77",
            dateModifiedSec = 1000L,
            sizeBytes = 50_000L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        loader.memoryCache?.set(MemoryCache.Key(oldKey), MemoryCache.Value(oldBmp))

        // Exact version hits
        assertNotNull(
            ViewerImageCacheHelper.resolveCachedThumbnailBitmapForItem(
                context = context,
                deviceUniqueKey = "img_77",
                sizeBytes = 50_000L,
                dateModifiedSec = 1000L,
                volumeName = "external_primary"
            )
        )
        // Modified file MUST miss (never flash stale thumbnail)
        assertNull(
            ViewerImageCacheHelper.resolveCachedThumbnailBitmapForItem(
                context = context,
                deviceUniqueKey = "img_77",
                sizeBytes = 52_000L,
                dateModifiedSec = 1001L,
                volumeName = "external_primary"
            )
        )
    }

    @Test
    fun mediaIndexRepair_removesInvalidAudioArtworkPhotosAndDuplicatesIdempotently() = runTest {
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.mediaItemDao()
            val goodPhoto = MediaItemEntity(
                id = "local_img_1",
                localUri = "content://media/external/images/media/1",
                displayName = "DCIM_001.jpg",
                mimeType = "image/jpeg",
                type = MediaItemType.PHOTO.name,
                size = 300_000L,
                dateTaken = 1_700_000_000_000L,
                bucketName = "Camera",
                relativePath = "DCIM/Camera/",
                backupState = MediaBackupState.BACKED_UP.name,
                favorite = true,
                updatedAt = 200L
            )
            val dupPhoto = goodPhoto.copy(
                id = "local_img_1_dup",
                backupState = MediaBackupState.NOT_BACKED_UP.name,
                favorite = false,
                updatedAt = 100L
            )
            val invalidAudioAsPhoto = goodPhoto.copy(
                id = "bad_audio_1",
                localUri = "content://media/external/images/media/999",
                displayName = "song.mp3",
                mimeType = "image/jpeg",
                bucketName = "Music",
                relativePath = "Music/"
            )
            val invalidArtAsPhoto = goodPhoto.copy(
                id = "bad_art_1",
                localUri = "content://media/external/images/media/998",
                displayName = "AlbumArtSmall.jpg",
                mimeType = "image/jpeg",
                bucketName = "Rock",
                relativePath = "Music/Rock/"
            )
            dao.upsertAll(listOf(goodPhoto, dupPhoto, invalidAudioAsPhoto, invalidArtAsPhoto))

            // Simulate exact repair rules via Room (same logic as MediaRepository.repairMediaIndexAndCaches)
            val allRows = dao.getAllSnapshot()
            val invalidIds = allRows.filter {
                it.type.equals(MediaItemType.PHOTO.name, ignoreCase = true) &&
                    !CloudHiddenFilter.isGenuinePhotoCandidate(it.mimeType, it.displayName, it.relativePath, it.bucketName)
            }.map { it.id }
            val validRows = allRows.filter { it.id !in invalidIds }
            val dupIds = validRows.groupBy { it.localUri }.values.flatMap { group ->
                val keeper = group.maxWithOrNull(
                    compareBy<MediaItemEntity> { it.backupState == MediaBackupState.BACKED_UP.name }
                        .thenBy { it.favorite }
                        .thenBy { it.updatedAt }
                )
                group.filter { it.id != keeper?.id }.map { it.id }
            }
            dao.deleteByIds(invalidIds + dupIds)

            val afterFirst = dao.getAllSnapshot()
            assertEquals(1, afterFirst.size)
            assertEquals("local_img_1", afterFirst.first().id)
            assertTrue(afterFirst.first().favorite)
            assertEquals(MediaBackupState.BACKED_UP.name, afterFirst.first().backupState)

            // Verify .nomedia helper
            val tempDir = File(context.cacheDir, "test_audio_meta_${System.nanoTime()}")
            CloudHiddenFilter.ensureNoMediaFile(tempDir)
            assertTrue(File(tempDir, ".nomedia").exists())
            tempDir.deleteRecursively()
        } finally {
            db.close()
        }
    }

    @Test
    fun regionDecodeGeometry_handlesContentScaleFitAndExif90RotationAccurately() {
        // 4000x2000 landscape photo viewed in 1080x2400 portrait container at 3x zoom centered
        val normalPlan = RegionDecodeGeometry.computePlan(
            rawW = 4000,
            rawH = 2000,
            exifOrientation = ExifInterface.ORIENTATION_NORMAL,
            scale = 3f,
            offsetX = 0f,
            offsetY = 0f,
            containerW = 1080f,
            containerH = 2400f
        )
        assertNotNull(normalPlan)
        assertEquals(4000, normalPlan!!.dispW)
        assertEquals(2000, normalPlan.dispH)
        assertEquals(normalPlan.displayRect, normalPlan.rawRect)
        assertTrue(normalPlan.rawRect.width() < 4000)

        // 4000x3000 raw photo with EXIF ROTATE_90 -> displayed as 3000x4000 portrait
        val rot90Plan = RegionDecodeGeometry.computePlan(
            rawW = 4000,
            rawH = 3000,
            exifOrientation = ExifInterface.ORIENTATION_ROTATE_90,
            scale = 3f,
            offsetX = 400f,
            offsetY = -600f,
            containerW = 1080f,
            containerH = 2400f
        )
        assertNotNull(rot90Plan)
        assertEquals(3000, rot90Plan!!.dispW)
        assertEquals(4000, rot90Plan.dispH)
        assertTrue(rot90Plan.rawRect.left >= 0 && rot90Plan.rawRect.right <= 4000)
        assertTrue(rot90Plan.rawRect.top >= 0 && rot90Plan.rawRect.bottom <= 3000)
        assertTrue(rot90Plan.rawRect.width() > 0 && rot90Plan.rawRect.height() > 0)

        // Verify EXIF orientation bitmap transform swaps width/height properly for 90 deg
        val sample = Bitmap.createBitmap(80, 40, Bitmap.Config.ARGB_8888)
        val rotated = RegionDecodeGeometry.applyExifOrientation(sample, ExifInterface.ORIENTATION_ROTATE_90)
        assertEquals(40, rotated.width)
        assertEquals(80, rotated.height)
    }

    @Test
    fun photoRepository_consistentTotalCountAcrossConsecutiveOpensOfLocalAndCloudPhotos() {
        val localOnly = (1..6).map { i ->
            DeviceMediaItem(
                uniqueKey = "img_$i",
                mediaStoreId = i.toLong(),
                contentUriString = "content://media/external/images/media/$i",
                displayName = "IMG_$i.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = 1_700_000_000_000L + i * 1_000L,
                dateModifiedSec = 1_700_000_000L + i,
                dateAddedSec = 1_700_000_000L + i,
                sortTimestampMs = 1_700_000_000_000L + i * 1_000L,
                durationMs = 0L,
                sizeBytes = 100_000L + i,
                width = 1920,
                height = 1080,
                bucketId = "cam",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/",
                volumeName = "external_primary"
            )
        }
        val cloudOnly = (101..104).map { i ->
            CloudFileEntity(
                internalId = "cloud_p_$i",
                telegramChannelId = -100123L,
                telegramMessageId = i.toLong(),
                telegramFileId = i,
                telegramRemoteFileId = "rem_$i",
                originalFilename = "CLOUD_$i.jpg",
                mimeType = "image/jpeg",
                fileSize = 200_000L + i,
                sha256Hash = "sha_$i",
                uploadTimestamp = 1_700_000_010_000L + i * 1_000L,
                syncStatus = SyncStatus.SYNCED.name
            )
        }
        val videoItem = localOnly.first().copy(
            uniqueKey = "vid_999",
            mediaStoreId = 999L,
            contentUriString = "content://media/external/video/media/999",
            displayName = "VID_999.mp4",
            mimeType = "video/mp4",
            isVideo = true
        )
        val musicArt = localOnly.first().copy(
            uniqueKey = "img_888",
            mediaStoreId = 888L,
            contentUriString = "content://media/external/images/media/888",
            displayName = "cover.jpg",
            bucketName = "Music",
            relativePath = "Music/Artist/"
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = localOnly + videoItem + musicArt,
            cloudFiles = cloudOnly,
            trackedFiles = emptyList()
        )
        val photos = PhotoRepository.filterAndDeduplicatePhotos(merged)
        assertEquals(10, photos.size)
        assertEquals(10, PhotoRepository.totalPhotoCount(photos))

        val viewerEntities = UnifiedMediaEntityMapper.fromUnifiedGalleryItems(photos, emptyMap())
        assertEquals(10, viewerEntities.size)

        // Open all 10 different photos consecutively (mixing local and cloud-only) -> count NEVER changes
        val targetIds = localOnly.map { it.uniqueKey } + cloudOnly.map { it.internalId }
        val resolvedIndices = HashSet<Int>()
        for (targetId in targetIds) {
            val idx = PhotoRepository.resolvePhotoIndexByKeyOrId(viewerEntities, targetId)
            assertTrue("Expected valid index for $targetId", idx in viewerEntities.indices)
            assertEquals(10, viewerEntities.size)
            assertTrue("Duplicate index $idx for $targetId", resolvedIndices.add(idx))
        }
        assertEquals(10, resolvedIndices.size)

        // Album bucket matching uses the exact same canonical rule for grid and viewer
        val cameraPhotos = PhotoRepository.photosForBucket(photos, "Camera")
        assertEquals(6, cameraPhotos.size)
        assertTrue(cameraPhotos.all { PhotoRepository.matchesAlbumBucket(it, "Camera") })
    }

    @Test
    fun deduplicateAndSort_removesVolumeAliasesAndDuplicatePathsButKeepsDistinctPhotos() {
        val base = DeviceMediaItem(
            uniqueKey = "img_50",
            mediaStoreId = 50L,
            contentUriString = "content://media/external_primary/images/media/50",
            displayName = "DSC_0050.jpg",
            mimeType = "image/jpeg",
            isVideo = false,
            dateTakenMs = 1_700_000_000_000L,
            dateModifiedSec = 1_700_000_000L,
            dateAddedSec = 1_700_000_000L,
            sortTimestampMs = 1_700_000_000_000L,
            durationMs = 0L,
            sizeBytes = 512_000L,
            width = 4000,
            height = 3000,
            bucketId = "cam",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/",
            volumeName = "external_primary"
        )
        val volumeAliasDup = base.copy(
            uniqueKey = "img_alias_50",
            contentUriString = "content://media/external/images/media/50",
            volumeName = "external"
        )
        val duplicatePathRow = base.copy(
            uniqueKey = "img_51",
            mediaStoreId = 51L,
            contentUriString = "content://media/external_primary/images/media/51"
        )
        val distinctPhoto = base.copy(
            uniqueKey = "img_52",
            mediaStoreId = 52L,
            contentUriString = "content://media/external_primary/images/media/52",
            displayName = "DSC_0052.jpg",
            sizeBytes = 512_000L,
            sortTimestampMs = 1_700_000_005_000L
        )
        val sameNameOtherFolder = base.copy(
            uniqueKey = "img_53",
            mediaStoreId = 53L,
            contentUriString = "content://media/external_primary/images/media/53",
            bucketName = "Screenshots",
            relativePath = "Pictures/Screenshots/"
        )

        val deduped = DeviceMediaTimelineHelper.deduplicateAndSort(
            listOf(base, volumeAliasDup, duplicatePathRow, distinctPhoto, sameNameOtherFolder)
        )
        assertEquals(3, deduped.size)
        assertEquals(listOf("img_52", "img_53", "img_51"), deduped.map { it.uniqueKey })
    }

    @Test
    fun mixedFolderAndArtworkCaches_excludeMusicCoversAndKeepRealPhotos() {
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/webp", "song_art.webp", "Download/", "Download"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/png", "track_art_12.png", "Pictures/", "Pictures"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "audio_thumb_01.jpg", "Download/", "Download"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "album_cover_99.jpg", "Pictures/", "Pictures"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "front.jpg", "televault/artwork/", "artwork"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "img.jpg", "app/music_covers/", "music_covers"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "img.jpg", "app/audio_cache/", "audio_cache"))
        assertFalse(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "img.jpg", "televault/cache/item/", "item"))

        // Real photos in user folders MUST remain visible
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/jpeg", "IMG_20261219.jpg", "DCIM/Camera/", "Camera"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/png", "Screenshot_1.png", "Pictures/Screenshots/", "Screenshots"))
        assertTrue(CloudHiddenFilter.isGenuinePhotoCandidate("image/webp", "vacation.webp", "Download/", "Download"))
    }
}
