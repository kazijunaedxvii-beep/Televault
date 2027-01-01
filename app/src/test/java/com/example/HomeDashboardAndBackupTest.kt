package com.example

import com.example.backup.AutoBackupFolderItem
import com.example.backup.BackupEngine
import com.example.backup.FreeSpaceCalculator
import com.example.backup.FreeSpaceCandidate
import com.example.backup.PresetBackupFolderId
import com.example.backup.PresetBackupFolderMatcher
import com.example.database.BackupFileStatus
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.gallery.DeviceMediaItem
import com.example.gallery.HomeStorageCategory
import com.example.gallery.HomeStorageChartCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HomeDashboardAndBackupTest {

    private fun cloudFile(
        id: String,
        name: String,
        mime: String,
        size: Long,
        hash: String = "hash_$id",
        msgId: Long = 100L,
        isDeleted: Boolean = false,
        isVaultLocked: Boolean = false
    ) = CloudFileEntity(
        internalId = id,
        telegramChannelId = -1001L,
        telegramMessageId = msgId,
        telegramFileId = 1,
        thumbnailFileId = null,
        originalFilename = name,
        mimeType = mime,
        fileSize = size,
        sha256Hash = hash,
        uploadTimestamp = 1_700_000_000_000L,
        isDeleted = isDeleted,
        isVaultLocked = isVaultLocked
    )

    @Test
    fun chartCalculator_handlesEmptyStateCleanly() {
        val data = HomeStorageChartCalculator.compute(emptyList())
        assertTrue(data.isEmpty)
        assertEquals(0L, data.totalBytes)
        assertEquals(0, data.totalFiles)
        assertTrue(data.slices.all { it.percentage == 0 })
    }

    @Test
    fun chartCalculator_handlesSingleCategory100Percent() {
        val files = listOf(
            cloudFile("1", "photo1.jpg", "image/jpeg", 2_000_000L),
            cloudFile("2", "photo2.png", "image/png", 3_000_000L)
        )
        val data = HomeStorageChartCalculator.compute(files)
        assertFalse(data.isEmpty)
        assertEquals(5_000_000L, data.totalBytes)
        assertEquals(2, data.totalFiles)
        val photos = data.slices.first { it.category == HomeStorageCategory.PHOTOS }
        assertEquals(100, photos.percentage)
        assertEquals(100, data.slices.sumOf { it.percentage })
        assertTrue(data.slices.filter { it.category != HomeStorageCategory.PHOTOS }.all { it.percentage == 0 })
    }

    @Test
    fun chartCalculator_totals100AcrossAllCategoriesAndExcludesVaultAndDeleted() {
        val files = listOf(
            cloudFile("p1", "pic.jpg", "image/jpeg", 550L),
            cloudFile("v1", "clip.mp4", "video/mp4", 300L),
            cloudFile("d1", "notes.pdf", "application/pdf", 145L),
            cloudFile("o1", "archive.zip", "application/zip", 5L),
            // Excluded items:
            cloudFile("vault", "secret.jpg", "image/jpeg", 9_999L, isVaultLocked = true),
            cloudFile("trash", "old.mp4", "video/mp4", 8_888L, isDeleted = true)
        )
        val data = HomeStorageChartCalculator.compute(files)
        assertFalse(data.isEmpty)
        assertEquals(1_000L, data.totalBytes)
        assertEquals(4, data.totalFiles)
        assertEquals(100, data.slices.sumOf { it.percentage })
        // Small non-zero category ("Others" = 0.5%) must still appear as >= 1%
        val others = data.slices.first { it.category == HomeStorageCategory.OTHERS }
        assertTrue(others.percentage >= 1)
    }

    @Test
    fun backupEngine_blocksRestrictedAndroidDirectories() {
        assertNotNull(BackupEngine.checkRestrictedSafDocumentId("primary:"))
        assertNotNull(BackupEngine.checkRestrictedSafDocumentId("primary:Android/data"))
        assertNotNull(BackupEngine.checkRestrictedSafDocumentId("primary:Android/obb/com.game"))
        assertNull(BackupEngine.checkRestrictedSafDocumentId("primary:Pictures/Camera"))
        assertNull(BackupEngine.checkRestrictedSafDocumentId("primary:Documents/Work"))
    }

    @Test
    fun freeSpaceCalculator_selectsOnlyVerifiedUnchangedLocalBackups() {
        val verifiedPhoto = cloudFile(
            id = "cloud_p1",
            name = "IMG_1001.jpg",
            mime = "image/jpeg",
            size = 4_096L,
            hash = "abc123",
            msgId = 501L
        )
        val pendingPhoto = cloudFile(
            id = "cloud_p2",
            name = "IMG_1002.jpg",
            mime = "image/jpeg",
            size = 2_048L,
            hash = "def456",
            msgId = 0L // Not yet confirmed on Telegram!
        )
        val deviceItems = listOf(
            DeviceMediaItem(
                uniqueKey = "k1",
                mediaStoreId = 1L,
                contentUriString = "content://media/external/images/media/1",
                displayName = "IMG_1001.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = 1_700_000_000_000L,
                dateModifiedSec = 1_700_000_000L,
                dateAddedSec = 1_700_000_000L,
                sortTimestampMs = 1_700_000_000_000L,
                durationMs = 0L,
                sizeBytes = 4_096L,
                width = 1000,
                height = 1000,
                bucketId = "camera",
                bucketName = "Camera"
            ),
            DeviceMediaItem(
                uniqueKey = "k2",
                mediaStoreId = 2L,
                contentUriString = "content://media/external/images/media/2",
                displayName = "IMG_1002.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = 1_700_000_001_000L,
                dateModifiedSec = 1_700_000_001L,
                dateAddedSec = 1_700_000_001L,
                sortTimestampMs = 1_700_000_001_000L,
                durationMs = 0L,
                sizeBytes = 2_048L,
                width = 1000,
                height = 1000,
                bucketId = "camera",
                bucketName = "Camera"
            )
        )
        val trackedDoc = cloudFile(
            id = "cloud_doc1",
            name = "Tax.pdf",
            mime = "application/pdf",
            size = 8_192L,
            hash = "pdfhash",
            msgId = 777L
        )
        val trackedFiles = listOf(
            BackupTrackedFileEntity(
                sourceUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments/document/Tax.pdf",
                treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments",
                relativePath = "Documents/Tax.pdf",
                fileName = "Tax.pdf",
                mimeType = "application/pdf",
                fileSize = 8_192L,
                lastModified = 1_700_000_000_000L,
                sha256Hash = "pdfhash",
                cloudFileInternalId = "cloud_doc1",
                status = BackupFileStatus.BACKED_UP.name
            )
        )

        val summary = FreeSpaceCalculator.computeCandidates(
            deviceItems = deviceItems,
            cloudFiles = listOf(verifiedPhoto, pendingPhoto, trackedDoc),
            trackedFiles = trackedFiles,
            localSha256ByKey = mapOf("k1" to "abc123", "k2" to "def456"),
            safFileStateCheck = { true }
        )

        assertEquals(2, summary.fileCount)
        assertEquals(4_096L + 8_192L, summary.totalBytes)
        assertEquals(1, summary.mediaStoreCount)
        assertEquals(1, summary.safCount)
        assertTrue(summary.candidates.any { it is FreeSpaceCandidate.MediaStoreItem && it.uniqueKey == "k1" })
        assertTrue(summary.candidates.any { it is FreeSpaceCandidate.SafDocument && it.displayName == "Tax.pdf" })
    }

    @Test
    fun presetFolderMatcher_handlesOemAndAndroidVersionPaths() {
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.CAMERA,
                "/storage/emulated/0/DCIM/Camera/Subfolder/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.CAMERA,
                "DCIM/100MEDIA/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.SCREENSHOTS,
                "DCIM/Screenshots/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.SCREENSHOTS,
                "Pictures/Screenshots/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.WHATSAPP_IMAGES,
                "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/Sent/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.WHATSAPP_IMAGES,
                "WhatsApp/Media/WhatsApp Images/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.RECORDINGS,
                "Music/Recordings/Voice/"
            )
        )
        assertFalse(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.MUSIC,
                "Music/Recordings/Voice/"
            )
        )
        assertTrue(
            PresetBackupFolderMatcher.matchesRelativePath(
                PresetBackupFolderId.MUSIC,
                "Music/Albums/"
            )
        )
    }

    @Test
    fun presetFolderMatcher_mapsSafDocIdsAndLegacyBuckets() {
        assertEquals(
            PresetBackupFolderId.DOCUMENTS,
            PresetBackupFolderMatcher.matchSafDocIdToPreset("primary:Documents")
        )
        assertEquals(
            PresetBackupFolderId.CAMERA,
            PresetBackupFolderMatcher.matchSafDocIdToPreset("primary:DCIM/Camera")
        )
        assertNull(
            PresetBackupFolderMatcher.matchSafDocIdToPreset("primary:Documents/Taxes")
        )
        assertEquals(
            PresetBackupFolderId.WHATSAPP_IMAGES,
            PresetBackupFolderMatcher.matchLegacyBucketNameToPreset("WhatsApp Images")
        )
    }

    @Test
    fun autoBackupFolderItem_formatsCountLabelsCorrectly() {
        val emptyItem = AutoBackupFolderItem(
            id = "preset://pictures",
            displayName = "Pictures",
            fileCount = 0,
            isEnabled = false,
            isPreset = true,
            presetId = PresetBackupFolderId.PICTURES
        )
        val singleItem = emptyItem.copy(fileCount = 1)
        val multiItem = emptyItem.copy(fileCount = 120)
        val revokedItem = emptyItem.copy(isPermissionRevoked = true)

        assertEquals("Empty", emptyItem.countLabel)
        assertEquals("1 file", singleItem.countLabel)
        assertEquals("120 files", multiItem.countLabel)
        assertEquals("Permission needed", revokedItem.countLabel)
    }
}
