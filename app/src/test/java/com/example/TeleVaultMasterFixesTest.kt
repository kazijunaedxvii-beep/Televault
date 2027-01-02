package com.example

import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudFileEntity
import com.example.gallery.BulkFolderExecutor
import com.example.gallery.BulkFolderProgress
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailFetcher
import com.example.gallery.FolderPickerDataBuilder
import com.example.gallery.FolderPickerMediaCategory
import com.example.gallery.FolderPickerSortOption
import com.example.gallery.FolderPickerSourceFilter
import com.example.gallery.MediaViewerRoute
import com.example.gallery.ViewerScope
import com.example.gallery.buildFolderDownloadSummaryMessage
import com.example.storage.ThumbnailCacheKeyBuilder
import com.example.telegram.TdLibException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class TeleVaultMasterFixesTest {

    private fun sampleCloudFile(
        id: String,
        messageId: Long,
        filename: String = "photo_$id.jpg",
        mimeType: String = "image/jpeg",
        folderId: String? = null,
        channelId: Long = -100123456789L,
        sha256: String = "sha_${id.padEnd(12, '0')}",
        relativePath: String? = null,
        isDeleted: Boolean = false
    ): CloudFileEntity {
        return CloudFileEntity(
            internalId = id,
            telegramChannelId = channelId,
            telegramMessageId = messageId,
            telegramFileId = messageId.toInt(),
            telegramRemoteFileId = "remote_$id",
            originalFilename = filename,
            mimeType = mimeType,
            fileSize = 1024L,
            sha256Hash = sha256,
            uploadTimestamp = 1_700_000_000_000L + messageId,
            folderId = folderId,
            relativePath = relativePath,
            isDeleted = isDeleted
        )
    }

    private fun sampleDeviceItem(
        key: String,
        name: String,
        mimeType: String = "image/jpeg",
        isVideo: Boolean = false
    ): DeviceMediaItem {
        return DeviceMediaItem(
            uniqueKey = key,
            mediaStoreId = key.hashCode().toLong().coerceAtLeast(1L),
            contentUriString = if (isVideo) {
                "content://media/external/video/media/${key.hashCode().coerceAtLeast(1)}"
            } else {
                "content://media/external/images/media/${key.hashCode().coerceAtLeast(1)}"
            },
            displayName = name,
            mimeType = mimeType,
            isVideo = isVideo,
            dateTakenMs = 1_700_000_000_000L,
            dateModifiedSec = 1_700_000_000L,
            dateAddedSec = 1_700_000_000L,
            sortTimestampMs = 1_700_000_000_000L,
            durationMs = if (isVideo) 15_000L else 0L,
            sizeBytes = 2048L,
            width = 1080,
            height = 1920,
            bucketId = "bucket_1",
            bucketName = "Camera"
        )
    }

    @Test
    fun bulkTransfer_120ItemsIsolatesFailureOnItem25AndIsIdempotentOnRerun() {
        runBlocking {
            val items = (1..120).map { idx ->
                sampleCloudFile(id = "f_$idx", messageId = idx.toLong())
            }
            val committedIds = LinkedHashSet<String>()
            val progressSnapshots = ArrayList<BulkFolderProgress>()

            val firstReport = BulkFolderExecutor.execute(
                items = items,
                targetFolderId = "folder_vacation",
                commitFolderBatch = { ids, folderId ->
                    assertEquals("folder_vacation", folderId)
                    committedIds.addAll(ids)
                },
                syncRemoteItem = { entity ->
                    if (entity.internalId == "f_25") {
                        Result.failure(IllegalStateException("Permanent edit failure on #25"))
                    } else {
                        Result.success(Unit)
                    }
                },
                onProgressDetail = { progressSnapshots.add(it) },
                delayFn = { _ -> }
            )

            assertEquals(119, firstReport.addedIds.size)
            assertEquals(listOf("f_25"), firstReport.failedIds)
            assertEquals(0, firstReport.skippedAlreadyInFolderIds.size)
            assertEquals(119, committedIds.size)
            assertFalse("f_25" in committedIds)
            assertTrue(progressSnapshots.isNotEmpty())
            assertEquals(120, progressSnapshots.last().processed)
            assertEquals(119, progressSnapshots.last().succeeded)
            assertEquals(1, progressSnapshots.last().failed)

            // Idempotent re-run with updated folderId on the 119 committed items
            val updatedItems = items.map { entity ->
                if (entity.internalId in committedIds) entity.copy(folderId = "folder_vacation") else entity
            }
            val secondReport = BulkFolderExecutor.execute(
                items = updatedItems,
                targetFolderId = "folder_vacation",
                commitFolderBatch = { ids, _ -> committedIds.addAll(ids) },
                syncRemoteItem = { Result.success(Unit) },
                delayFn = { _ -> }
            )

            assertEquals(1, secondReport.addedIds.size)
            assertEquals(listOf("f_25"), secondReport.addedIds)
            assertEquals(119, secondReport.skippedAlreadyInFolderIds.size)
            assertEquals(0, secondReport.failedIds.size)
            assertEquals(120, committedIds.size)
        }
    }

    @Test
    fun bulkTransfer_retriesFloodWaitAndSucceeds() {
        runBlocking {
            val attempts = AtomicInteger(0)
            val delays = ArrayList<Long>()
            val entity = sampleCloudFile(id = "flood_1", messageId = 10L)

            val report = BulkFolderExecutor.execute(
                items = listOf(entity),
                targetFolderId = "folder_a",
                commitFolderBatch = { _, _ -> },
                syncRemoteItem = {
                    if (attempts.incrementAndGet() == 1) {
                        Result.failure(TdLibException(429, "Too Many Requests: retry after 2"))
                    } else {
                        Result.success(Unit)
                    }
                },
                delayFn = { ms -> delays.add(ms) },
                maxRateLimitRetries = 2
            )

            assertEquals(2, attempts.get())
            assertEquals(listOf("flood_1"), report.addedIds)
            assertTrue(report.failedIds.isEmpty())
            assertTrue(delays.isNotEmpty())
        }
    }

    @Test
    fun cloudPicker_marksExistingMembersAndFiltersToCloudPhotosAndVideos() {
        val existingPhoto = sampleCloudFile(id = "p_in", messageId = 1L, folderId = "target_folder")
        val cloudPhoto = sampleCloudFile(id = "p_out", messageId = 2L, folderId = null)
        val cloudVideo = sampleCloudFile(id = "v_out", messageId = 3L, filename = "clip.mp4", mimeType = "video/mp4")
        val cloudDoc = sampleCloudFile(id = "d_out", messageId = 4L, filename = "report.pdf", mimeType = "application/pdf")
        val cloudAudio = sampleCloudFile(id = "a_out", messageId = 5L, filename = "song.mp3", mimeType = "audio/mpeg")
        val deletedPhoto = sampleCloudFile(id = "p_del", messageId = 6L, isDeleted = true)
        val deviceOnly = sampleDeviceItem(key = "dev_1", name = "local_only.jpg")

        val built = FolderPickerDataBuilder.buildItems(
            cloudFiles = listOf(existingPhoto, cloudPhoto, cloudVideo, cloudDoc, cloudAudio, deletedPhoto),
            deviceItems = listOf(deviceOnly),
            targetFolderId = "target_folder"
        )

        val existingItem = built.first { it.stableKey == "cloud_p_in" }
        assertTrue(existingItem.alreadyInFolder)
        assertTrue(built.none { it.stableKey == "cloud_p_del" })

        val cloudPhotosOnly = FolderPickerDataBuilder.filterAndSort(
            items = built,
            sourceFilter = FolderPickerSourceFilter.CLOUD,
            categoryFilter = FolderPickerMediaCategory.PHOTOS,
            query = "",
            sortOption = FolderPickerSortOption.NEWEST
        )
        assertEquals(setOf("cloud_p_in", "cloud_p_out"), cloudPhotosOnly.map { it.stableKey }.toSet())

        val cloudVideosOnly = FolderPickerDataBuilder.filterAndSort(
            items = built,
            sourceFilter = FolderPickerSourceFilter.CLOUD,
            categoryFilter = FolderPickerMediaCategory.VIDEOS,
            query = "",
            sortOption = FolderPickerSortOption.NEWEST
        )
        assertEquals(listOf("cloud_v_out"), cloudVideosOnly.map { it.stableKey })
    }

    @Test
    fun folderDownloadSummary_formatsExactCountsAndFolderName() {
        val exact = buildFolderDownloadSummaryMessage(
            folderName = "Trips",
            queuedCount = 5,
            alreadyOnDeviceCount = 2
        )
        assertEquals("Downloading 5 files from Trips (2 already on device)", exact)

        val single = buildFolderDownloadSummaryMessage(
            folderName = "Receipts",
            queuedCount = 1,
            alreadyOnDeviceCount = 0
        )
        assertEquals("Downloading 1 file from Receipts", single)

        val allLocal = buildFolderDownloadSummaryMessage(
            folderName = "Docs",
            queuedCount = 0,
            alreadyOnDeviceCount = 3
        )
        assertEquals("3 selected files are already on device", allLocal)
    }

    @Test
    fun viewerScopeFolder_routeRetainsFolderIdAndSortOption() {
        val route = MediaViewerRoute(
            internalId = "img_42",
            scope = ViewerScope.FOLDER.name,
            folderId = "folder_summer",
            sortOption = "DATE_DESC"
        )
        assertEquals(ViewerScope.FOLDER, ViewerScope.valueOf(route.scope))
        assertEquals("folder_summer", route.folderId)
        assertEquals("DATE_DESC", route.sortOption)
    }

    @Test
    fun thumbnailAndAudioArtworkKeys_areStrictlyIsolatedAndNamespaced() {
        val photo = sampleCloudFile(id = "shared_1", messageId = 10L, filename = "a.jpg", mimeType = "image/jpeg")
        val video = sampleCloudFile(id = "shared_1", messageId = 10L, filename = "a.mp4", mimeType = "video/mp4")
        val takeout = sampleCloudFile(
            id = "shared_1",
            messageId = 10L,
            filename = "a.jpg",
            mimeType = "image/jpeg",
            relativePath = "Takeout/Google Photos/a.jpg"
        )
        val audio = sampleCloudFile(id = "shared_1", messageId = 10L, filename = "a.mp3", mimeType = "audio/mpeg")

        val photoKey = MediaIdentityUtils.buildStableThumbnailCacheKey(photo, 240)
        val videoKey = MediaIdentityUtils.buildStableThumbnailCacheKey(video, 240)
        val takeoutKey = MediaIdentityUtils.buildStableThumbnailCacheKey(takeout, 240)
        val audioKey = MediaIdentityUtils.buildStableThumbnailCacheKey(audio, 240)

        assertTrue(photoKey.startsWith("media_thumb_v2_PHOTO_CLOUD_"))
        assertTrue(videoKey.startsWith("media_thumb_v2_VIDEO_CLOUD_"))
        assertTrue(takeoutKey.startsWith("media_thumb_v2_PHOTO_TAKEOUT_"))
        assertTrue(audioKey.startsWith("audio_art_v2_CLOUD_"))
        assertEquals(4, setOf(photoKey, videoKey, takeoutKey, audioKey).size)

        val localPhotoKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
            uniqueKey = "u1",
            contentUriString = "content://media/external/images/media/1",
            dateModifiedSec = 100L,
            sizeBytes = 200L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        val localVideoKey = DeviceMediaThumbnailFetcher.computeThumbnailCacheKeyPure(
            uniqueKey = "u1",
            contentUriString = "content://media/external/video/media/1",
            dateModifiedSec = 100L,
            sizeBytes = 200L,
            volumeName = "external_primary",
            widthPx = 288,
            heightPx = 288
        )
        assertTrue(localPhotoKey.startsWith("media_thumb_v2_PHOTO_LOCAL_"))
        assertTrue(localVideoKey.startsWith("media_thumb_v2_VIDEO_LOCAL_"))
        assertNotEquals(localPhotoKey, localVideoKey)

        val track = MusicTrack(
            id = "track_99",
            sourceType = MusicSourceType.VAULT_CLOUD,
            title = "Skyline",
            filename = "skyline.mp3",
            mimeType = "audio/mpeg",
            formatLabel = "MP3",
            fileSizeBytes = 4096L
        )
        assertTrue(track.stableArtworkCacheKey(256).startsWith("audio_art_v2_VAULT_CLOUD_track_99"))

        // Directory isolation check
        assertTrue(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/data/user/0/pkg/files/audio_thumbs/t1_art.jpg", requireAudioThumbsDir = true))
        assertTrue(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/tmp/local_music/cover.png", requireAudioThumbsDir = false))
        assertFalse(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/tmp/cloud_photo/thumb.png", requireAudioThumbsDir = true))
        assertFalse(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/data/user/0/pkg/files/vault_thumbs/p1_thumb.jpg"))
        assertFalse(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/storage/emulated/0/DCIM/Camera/IMG_1.jpg"))
        assertFalse(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath("/storage/emulated/0/Pictures/photo.png"))
        assertFalse(ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(null))
    }
}
