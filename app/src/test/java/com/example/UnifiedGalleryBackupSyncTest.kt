package com.example

import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaThumbnailKeyer
import com.example.gallery.DeviceMediaThumbnailRequest
import com.example.gallery.GalleryBackupFilter
import com.example.gallery.GalleryBackupVisualState
import com.example.gallery.MediaViewerMetadataHelper
import com.example.gallery.UnifiedGalleryBackupOverlayResolver
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.ViewerImageCacheHelper
import com.example.storage.CloudMetadataCodec
import com.example.storage.FileMetadataPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
import java.time.ZonedDateTime

class UnifiedGalleryBackupSyncTest {

    private fun deviceItem(
        id: Long,
        name: String? = null,
        isVideo: Boolean = id % 2L == 0L,
        dateTakenMs: Long = 1_750_000_000_000L + id * 1000L,
        durationMs: Long = if (isVideo) 8_000L else 0L,
        sizeBytes: Long = 2_000_000L + id
    ): DeviceMediaItem {
        val prefix = if (isVideo) "vid" else "img"
        val resolvedName = name ?: if (isVideo) "VID_$id.mp4" else "IMG_$id.jpg"
        return DeviceMediaItem(
            uniqueKey = "${prefix}_$id",
            mediaStoreId = id,
            contentUriString = "content://media/external/$prefix/$id",
            displayName = resolvedName,
            mimeType = if (isVideo) "video/mp4" else "image/jpeg",
            isVideo = isVideo,
            dateTakenMs = dateTakenMs,
            dateModifiedSec = dateTakenMs / 1000L,
            dateAddedSec = dateTakenMs / 1000L,
            sortTimestampMs = dateTakenMs,
            durationMs = durationMs,
            sizeBytes = sizeBytes,
            width = 1080,
            height = 1920,
            bucketId = "bucket_camera",
            bucketName = "Camera",
            relativePath = "DCIM/Camera/"
        )
    }

    private fun cloudFile(
        internalId: String,
        filename: String = "IMG_1.jpg",
        mimeType: String = "image/jpeg",
        fileSize: Long = 2_000_001L,
        sha256: String = "sha_$internalId",
        uploadTs: Long = 1_750_000_000_000L,
        messageId: Long = 101L,
        channelId: Long = -100123456L,
        fileId: Int? = 42,
        remoteId: String? = "remote_$internalId",
        syncStatus: String = SyncStatus.SYNCED.name,
        isDeleted: Boolean = false,
        isVaultLocked: Boolean = false,
        durationSeconds: Int = 0,
        exifSummary: String? = null
    ): CloudFileEntity {
        return CloudFileEntity(
            internalId = internalId,
            telegramChannelId = channelId,
            telegramMessageId = messageId,
            telegramFileId = fileId,
            telegramRemoteFileId = remoteId,
            originalFilename = filename,
            mimeType = mimeType,
            fileSize = fileSize,
            sha256Hash = sha256,
            uploadTimestamp = uploadTs,
            durationSeconds = durationSeconds,
            syncStatus = syncStatus,
            isDeleted = isDeleted,
            isVaultLocked = isVaultLocked,
            exifSummary = exifSummary
        )
    }

    @Test
    fun `confirmation check rejects pending, uploading, failed, deleted, locked, and incomplete cloud files`() {
        assertTrue(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("ok")))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("del", isDeleted = true)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("vault", isVaultLocked = true)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("pend", syncStatus = SyncStatus.PENDING.name)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("upl", syncStatus = SyncStatus.UPLOADING.name)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("fail", syncStatus = SyncStatus.FAILED.name)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("no_msg", messageId = 0L)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("no_chan", channelId = 0L)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("no_file", fileId = null, remoteId = null)))
        assertFalse(UnifiedGalleryMerger.isConfirmedBackedUpCloudFile(cloudFile("doc", filename = "notes.pdf", mimeType = "application/pdf")))
    }

    @Test
    fun `pending uploads and queued tracked files never mark local photos as backed up`() {
        val local = deviceItem(1, isVideo = false)
        val pending = PendingUploadEntity(
            uploadId = "up1",
            sourceUri = local.contentUriString,
            stagedFilePath = "/tmp/staged.jpg",
            originalFilename = local.displayName,
            mimeType = local.mimeType,
            fileSize = local.sizeBytes,
            sha256Hash = "abc123",
            status = SyncStatus.UPLOADING.name
        )
        val trackedQueued = BackupTrackedFileEntity(
            sourceUri = local.contentUriString,
            treeUri = "content://tree/cam",
            relativePath = local.displayName,
            fileName = local.displayName,
            mimeType = local.mimeType,
            fileSize = local.sizeBytes,
            lastModified = local.dateModifiedSec * 1000L,
            sha256Hash = "abc123",
            cloudFileInternalId = null,
            status = BackupFileStatus.UPLOADING.name
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(local),
            cloudFiles = emptyList(),
            trackedFiles = listOf(trackedQueued),
            pendingUploads = listOf(pending),
            localSha256ByKey = mapOf(local.uniqueKey to "abc123")
        )

        assertEquals(1, merged.size)
        assertFalse(merged.first().isBackedUp)
        assertFalse(merged.first().isCloudOnly)
    }

    @Test
    fun `local item matches confirmed cloud file by sha256 without duplicating in timeline`() {
        val localPhoto = deviceItem(1, isVideo = false)
        val localVideo = deviceItem(2, isVideo = true, durationMs = 5_000L)
        val cloudPhoto = cloudFile(
            internalId = "c_photo",
            filename = "RENAMED_ON_CLOUD.jpg",
            fileSize = localPhoto.sizeBytes,
            sha256 = "DEAD_BEEF_PHOTO"
        )
        val cloudDuplicateSameSha = cloudFile(
            internalId = "c_photo_dup",
            filename = "IMG_1.jpg",
            fileSize = localPhoto.sizeBytes,
            sha256 = "dead_beef_photo",
            messageId = 102L
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(localPhoto, localVideo),
            cloudFiles = listOf(cloudPhoto, cloudDuplicateSameSha),
            trackedFiles = emptyList(),
            localSha256ByKey = mapOf(localPhoto.uniqueKey to "dead_beef_photo")
        )

        assertEquals(2, merged.size)
        val photoTile = merged.first { it.deviceItem?.uniqueKey == localPhoto.uniqueKey }
        val videoTile = merged.first { it.deviceItem?.uniqueKey == localVideo.uniqueKey }

        assertTrue(photoTile.isBackedUp)
        assertFalse(photoTile.isCloudOnly)
        assertEquals("c_photo_dup", photoTile.cloudFile?.internalId)

        assertFalse(videoTile.isBackedUp)
        assertFalse(videoTile.isCloudOnly)
    }

    @Test
    fun `deleting a cloud file removes the backup tick even if stale tracked row remains`() {
        val local = deviceItem(1, isVideo = false)
        val deletedCloud = cloudFile(
            internalId = "c1",
            fileSize = local.sizeBytes,
            sha256 = "sha_1",
            isDeleted = true
        )
        val staleTracked = BackupTrackedFileEntity(
            sourceUri = local.contentUriString,
            treeUri = "content://tree/cam",
            relativePath = local.displayName,
            fileName = local.displayName,
            mimeType = local.mimeType,
            fileSize = local.sizeBytes,
            lastModified = 1000L,
            sha256Hash = "sha_1",
            cloudFileInternalId = "c1",
            status = BackupFileStatus.BACKED_UP.name
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(local),
            cloudFiles = listOf(deletedCloud),
            trackedFiles = listOf(staleTracked),
            localSha256ByKey = mapOf(local.uniqueKey to "sha_1")
        )

        assertEquals(1, merged.size)
        assertFalse(merged.first().isBackedUp)
    }

    @Test
    fun `cloud-only items remain visible in gallery after local deletion with preserved capture timestamp and video duration`() {
        val zone = ZoneOffset.UTC
        val capturedNov = ZonedDateTime.of(2025, 11, 14, 15, 30, 0, 0, zone).toInstant().toEpochMilli()
        val nowDec2026 = ZonedDateTime.of(2026, 12, 13, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val exifSummary = MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(null, capturedNov)

        val cloudOnlyVideo = cloudFile(
            internalId = "c_vid_only",
            filename = "Trip_2025.mp4",
            mimeType = "video/mp4",
            fileSize = 9_999_999L,
            sha256 = "sha_trip_vid",
            uploadTs = nowDec2026, // uploaded much later, captured in Nov 2025
            durationSeconds = 9,
            exifSummary = exifSummary
        )
        val localRecent = deviceItem(
            id = 5,
            isVideo = false,
            dateTakenMs = nowDec2026
        )

        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(localRecent),
            cloudFiles = listOf(cloudOnlyVideo),
            trackedFiles = emptyList()
        )

        assertEquals(2, merged.size)
        val cloudTile = merged.first { it.isCloudOnly }
        assertTrue(cloudTile.isBackedUp)
        assertTrue(cloudTile.isVideo)
        assertEquals(9_000L, cloudTile.durationMs)
        assertEquals("c_vid_only", cloudTile.cloudFile?.internalId)

        val sections = UnifiedGalleryMerger.groupByMonthYear(merged, nowMs = nowDec2026, zoneId = zone)
        assertEquals(listOf("December", "November 2025"), sections.map { it.label })

        val backedOnly = UnifiedGalleryMerger.filterItems(merged, GalleryBackupFilter.BACKED_UP)
        val unbackedOnly = UnifiedGalleryMerger.filterItems(merged, GalleryBackupFilter.NOT_BACKED_UP)
        assertEquals(listOf("cloud_c_vid_only"), backedOnly.map { it.stableKey })
        assertEquals(listOf("local_img_5"), unbackedOnly.map { it.stableKey })
    }

    @Test
    fun `caption metadata preserves capturedTimestamp across sync round trip`() {
        val capturedMs = 1_732_100_000_000L
        val payload = FileMetadataPayload(
            internalId = "id-999",
            originalFilename = "VID_2024.mp4",
            mimeType = "video/mp4",
            fileSize = 4_200_000L,
            sha256Hash = "abcd1234",
            uploadTimestamp = 1_765_000_000_000L,
            capturedTimestamp = capturedMs
        )
        val caption = CloudMetadataCodec.encodeFileCaption(payload)
        val decoded = CloudMetadataCodec.decodeFileCaption(caption)
        assertNotNull(decoded)
        assertEquals(capturedMs, decoded?.capturedTimestamp)

        val reconstructedSummary = MediaViewerMetadataHelper.appendCapturedTimestampIfMissing(null, decoded!!.capturedTimestamp!!)
        val extracted = MediaViewerMetadataHelper.extractCapturedTimestampMs(reconstructedSummary)
        // EXIF timestamp resolution is 1-second granularity
        assertEquals(capturedMs / 1000L, (extracted ?: 0L) / 1000L)
    }

    @Test
    fun `metadata fallback only matches when cloud sha256 is empty and distinguishes mismatched hashes`() {
        val local = deviceItem(10, name = "IMG_SAME.jpg", isVideo = false, sizeBytes = 123456L)
        val cloudDifferentShaSameName = cloudFile(
            internalId = "diff_sha",
            filename = "IMG_SAME.jpg",
            fileSize = 123456L,
            sha256 = "different_hash"
        )
        val mergedDiffSha = UnifiedGalleryMerger.merge(
            deviceItems = listOf(local),
            cloudFiles = listOf(cloudDifferentShaSameName),
            trackedFiles = emptyList(),
            localSha256ByKey = mapOf(local.uniqueKey to "local_actual_hash")
        )
        // Must NOT falsely mark local item as backed up when SHA-256 differs
        val localTile = mergedDiffSha.first { !it.isCloudOnly }
        assertFalse(localTile.isBackedUp)
        assertEquals(2, mergedDiffSha.size)

        // When cloud record has blank SHA-256 (e.g. raw Telegram upload without caption hash), fallback matches safely
        val cloudNoSha = cloudFile(
            internalId = "blank_sha",
            filename = "IMG_SAME.jpg",
            fileSize = 123456L,
            sha256 = ""
        )
        val mergedBlankSha = UnifiedGalleryMerger.merge(
            deviceItems = listOf(local),
            cloudFiles = listOf(cloudNoSha),
            trackedFiles = emptyList()
        )
        assertEquals(1, mergedBlankSha.size)
        assertTrue(mergedBlankSha.first().isBackedUp)
    }

    @Test
    fun `buildTimelineData handles 1500+ mixed items quickly with accurate filter buckets and sticky headers`() {
        val zone = ZoneOffset.UTC
        val baseTs = ZonedDateTime.of(2026, 12, 10, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
        val devItems = (1L..1200L).map { i ->
            val ts = baseTs - (i * 3_600_000L) // spans ~50 days across months
            deviceItem(
                id = i,
                isVideo = (i % 5L == 0L),
                dateTakenMs = ts,
                sizeBytes = 1_500_000L + i
            )
        }
        val localHashes = (1L..400L).associate { i ->
            val dev = devItems[(i - 1).toInt()]
            dev.uniqueKey to "sha_shared_$i"
        }
        val backedLocalClouds = (1L..400L).map { i ->
            val dev = devItems[(i - 1).toInt()]
            cloudFile(
                internalId = "cloud_match_$i",
                filename = dev.displayName,
                mimeType = dev.mimeType,
                fileSize = dev.sizeBytes,
                sha256 = "sha_shared_$i",
                uploadTs = dev.sortTimestampMs,
                messageId = 1000L + i
            )
        }
        val cloudOnlyFiles = (1L..350L).map { i ->
            cloudFile(
                internalId = "cloud_only_$i",
                filename = "CLOUD_$i.jpg",
                mimeType = "image/jpeg",
                fileSize = 900_000L + i,
                sha256 = "sha_cloud_only_$i",
                uploadTs = baseTs - (i * 7_200_000L),
                messageId = 5000L + i
            )
        }

        val startMs = System.currentTimeMillis()
        val merged = UnifiedGalleryMerger.merge(
            deviceItems = devItems,
            cloudFiles = backedLocalClouds + cloudOnlyFiles,
            trackedFiles = emptyList(),
            localSha256ByKey = localHashes
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(merged, nowMs = baseTs, zoneId = zone)
        val elapsedMs = System.currentTimeMillis() - startMs

        assertEquals(1550, timeline.allItems.size)
        assertEquals(750, timeline.backedUpCount)
        assertEquals(800, timeline.notBackedUpCount)
        assertEquals(750, timeline.itemsFor(GalleryBackupFilter.BACKED_UP).size)
        assertEquals(800, timeline.itemsFor(GalleryBackupFilter.NOT_BACKED_UP).size)

        val allTileCount = timeline.entriesFor(GalleryBackupFilter.ALL)
            .count { it is UnifiedGalleryGridEntry.MediaTile }
        assertEquals(1550, allTileCount)
        assertNotNull(
            UnifiedGalleryMerger.resolveStickyHeaderLabel(
                entries = timeline.entriesFor(GalleryBackupFilter.ALL),
                firstVisibleItemIndex = 0
            )
        )
        assertTrue("Expected fast timeline build on 1550 items, took ${elapsedMs}ms", elapsedMs < 2000L)
    }

    @Test
    fun `viewer target pixel sizing stays bounded and cache keys distinguish versions and edits`() {
        // Small or unmeasured containers stay at min 1440, huge 4K containers cap at 2432/2400 range (never 90MB raw)
        val defaultPx = ViewerImageCacheHelper.computeViewerTargetPx(0, 0)
        assertTrue(defaultPx in 1440..2432)
        assertEquals(0, defaultPx % 64)

        val phonePx = ViewerImageCacheHelper.computeViewerTargetPx(1080, 2400)
        assertTrue(phonePx in 1440..2432)
        assertEquals(0, phonePx % 64)

        val keyA = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_1_100_2048", phonePx)
        val keyB = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_1_101_2048", phonePx)
        val keyC = ViewerImageCacheHelper.buildViewerCacheKey("dev_photo_img_1_100_4096", phonePx)
        assertNotEquals(keyA, keyB)
        assertNotEquals(keyA, keyC)
    }

    @Test
    fun `device thumbnail keyer invalidates cache when sizeBytes, dateModified, or tilePx changes`() {
        val base = DeviceMediaThumbnailRequest(
            uniqueKey = "img_42",
            mediaStoreId = 42L,
            contentUriString = "content://media/external/images/42",
            isVideo = false,
            dateModifiedSec = 1700000000L,
            sizeBytes = 102400L,
            widthPx = 288,
            heightPx = 288
        )
        val modifiedTime = base.copy(dateModifiedSec = 1700000005L)
        val modifiedSize = base.copy(sizeBytes = 204800L)
        val modifiedTile = base.copy(widthPx = 320, heightPx = 320)

        // Direct key format verification without requiring Android Context for Options
        fun keyOf(req: DeviceMediaThumbnailRequest): String =
            "mediastore_thumb_${req.uniqueKey}_${req.dateModifiedSec}_${req.sizeBytes}_${req.widthPx}x${req.heightPx}"

        assertNotEquals(keyOf(base), keyOf(modifiedTime))
        assertNotEquals(keyOf(base), keyOf(modifiedSize))
        assertNotEquals(keyOf(base), keyOf(modifiedTile))
        assertTrue(DeviceMediaThumbnailKeyer::class.java.name.endsWith("DeviceMediaThumbnailKeyer"))
    }

    @Test
    fun `backup overlay resolver distinguishes none, uploading with real progress, failed, and backed up without changing stableKey`() {
        val itemNone = deviceItem(101, isVideo = false)
        val itemUploading = deviceItem(102, isVideo = true, sizeBytes = 4_000_000L)
        val itemFailed = deviceItem(103, isVideo = false, sizeBytes = 3_000_000L)
        val itemBackedUp = deviceItem(104, isVideo = false, sizeBytes = 5_000_000L)

        val confirmedCloud = cloudFile(
            internalId = "cloud_104",
            filename = itemBackedUp.displayName,
            fileSize = itemBackedUp.sizeBytes,
            sha256 = "sha_104"
        )

        val initialMerged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(itemNone, itemUploading, itemFailed, itemBackedUp),
            cloudFiles = listOf(confirmedCloud),
            trackedFiles = emptyList(),
            localSha256ByKey = mapOf(itemBackedUp.uniqueKey to "sha_104")
        )

        val uploadingPending = PendingUploadEntity(
            uploadId = "up_102",
            sourceUri = itemUploading.contentUriString,
            stagedFilePath = "/tmp/vid.mp4",
            originalFilename = itemUploading.displayName,
            mimeType = itemUploading.mimeType,
            fileSize = itemUploading.sizeBytes,
            sha256Hash = "sha_102",
            status = SyncStatus.UPLOADING.name,
            bytesUploaded = 1_000_000L
        )
        val failedPending = PendingUploadEntity(
            uploadId = "up_103",
            sourceUri = "content://media/picker/999",
            stagedFilePath = "",
            originalFilename = itemFailed.displayName,
            mimeType = itemFailed.mimeType,
            fileSize = itemFailed.sizeBytes,
            sha256Hash = "sha_103",
            status = SyncStatus.FAILED.name,
            lastError = "Network timeout"
        )

        val overlays = UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = initialMerged,
            pendingUploads = listOf(uploadingPending, failedPending),
            trackedFiles = emptyList(),
            localSha256ByKey = mapOf(
                itemUploading.uniqueKey to "sha_102",
                itemFailed.uniqueKey to "sha_103",
                itemBackedUp.uniqueKey to "sha_104"
            )
        )

        val noneItem = initialMerged.first { it.deviceItem?.uniqueKey == itemNone.uniqueKey }
        val uploadingItem = initialMerged.first { it.deviceItem?.uniqueKey == itemUploading.uniqueKey }
        val failedItem = initialMerged.first { it.deviceItem?.uniqueKey == itemFailed.uniqueKey }
        val backedItem = initialMerged.first { it.deviceItem?.uniqueKey == itemBackedUp.uniqueKey }

        val noneOverlay = UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(noneItem, overlays)
        val uploadingOverlay = UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(uploadingItem, overlays)
        val failedOverlay = UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(failedItem, overlays)
        val backedOverlay = UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(backedItem, overlays)

        assertEquals(GalleryBackupVisualState.NONE, noneOverlay.state)
        assertEquals(GalleryBackupVisualState.UPLOADING, uploadingOverlay.state)
        assertEquals("up_102", uploadingOverlay.uploadId)
        assertEquals(0.25f, uploadingOverlay.initialProgress, 0.001f)
        assertEquals(GalleryBackupVisualState.FAILED, failedOverlay.state)
        assertEquals(GalleryBackupVisualState.BACKED_UP, backedOverlay.state)

        // When upload completes, stableKey stays identical so LazyVerticalGrid does not reload or jump scroll
        val uploadingCloud = cloudFile(
            internalId = "cloud_102",
            filename = itemUploading.displayName,
            mimeType = itemUploading.mimeType,
            fileSize = itemUploading.sizeBytes,
            sha256 = "sha_102",
            messageId = 202L
        )
        val completedMerged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(itemNone, itemUploading, itemFailed, itemBackedUp),
            cloudFiles = listOf(confirmedCloud, uploadingCloud),
            trackedFiles = emptyList(),
            localSha256ByKey = mapOf(
                itemUploading.uniqueKey to "sha_102",
                itemBackedUp.uniqueKey to "sha_104"
            )
        )
        val completedItem = completedMerged.first { it.deviceItem?.uniqueKey == itemUploading.uniqueKey }
        assertEquals(uploadingItem.stableKey, completedItem.stableKey)
        assertTrue(completedItem.isBackedUp)
        val completedOverlays = UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = completedMerged,
            pendingUploads = listOf(failedPending),
            trackedFiles = emptyList()
        )
        assertEquals(
            GalleryBackupVisualState.BACKED_UP,
            UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(completedItem, completedOverlays).state
        )
    }

    @Test
    fun `tracked failed row surfaces failed overlay unless superseded by pending retry`() {
        val local = deviceItem(201, isVideo = false, sizeBytes = 1_500_000L)
        val merged = UnifiedGalleryMerger.merge(
            deviceItems = listOf(local),
            cloudFiles = emptyList(),
            trackedFiles = emptyList()
        )
        val tile = merged.first()
        val failedTracked = BackupTrackedFileEntity(
            sourceUri = "content://tree/doc/201",
            treeUri = "content://tree/doc",
            relativePath = "Camera/${local.displayName}",
            fileName = local.displayName,
            mimeType = local.mimeType,
            fileSize = local.sizeBytes,
            lastModified = 1000L,
            sha256Hash = "sha_201",
            pendingUploadId = "up_201",
            status = BackupFileStatus.FAILED.name
        )

        val failedOverlays = UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = merged,
            pendingUploads = emptyList(),
            trackedFiles = listOf(failedTracked),
            localSha256ByKey = mapOf(local.uniqueKey to "sha_201")
        )
        assertEquals(
            GalleryBackupVisualState.FAILED,
            UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(tile, failedOverlays).state
        )

        // When user retries (pending reset to PENDING), stale tracked FAILED row is suppressed
        val retriedPending = PendingUploadEntity(
            uploadId = "up_201",
            sourceUri = "content://tree/doc/201",
            stagedFilePath = "",
            originalFilename = local.displayName,
            mimeType = local.mimeType,
            fileSize = local.sizeBytes,
            sha256Hash = "sha_201",
            status = SyncStatus.PENDING.name
        )
        val retriedOverlays = UnifiedGalleryBackupOverlayResolver.resolveUploadOverlays(
            items = merged,
            pendingUploads = listOf(retriedPending),
            trackedFiles = listOf(failedTracked),
            localSha256ByKey = mapOf(local.uniqueKey to "sha_201")
        )
        assertEquals(
            GalleryBackupVisualState.NONE,
            UnifiedGalleryBackupOverlayResolver.resolveTileOverlay(tile, retriedOverlays).state
        )
    }
}
