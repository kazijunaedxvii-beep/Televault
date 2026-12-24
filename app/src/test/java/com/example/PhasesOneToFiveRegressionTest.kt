package com.example

import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateLogic
import com.example.backup.DeviceDuplicateSourceType
import com.example.backup.DuplicateCategory
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.DeleteCopyScope
import com.example.gallery.MultiSelectLogic
import com.example.gallery.TransfersQueueMapper
import com.example.share.SharedFileCategory
import com.example.share.SharedMediaImportManager
import com.example.ui.theme.TeleVaultMotion
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhasesOneToFiveRegressionTest {

    @Test
    fun transfersQueueMapper_skipsSyncedAndCompletedUploads() {
        val syncedPending = PendingUploadEntity(
            uploadId = "u1",
            sourceUri = "content://media/1",
            stagedFilePath = "/tmp/1",
            originalFilename = "done.jpg",
            mimeType = "image/jpeg",
            fileSize = 1024L,
            sha256Hash = "a".repeat(64),
            status = SyncStatus.SYNCED.name
        )
        val racingPending = PendingUploadEntity(
            uploadId = "u2",
            sourceUri = "content://media/2",
            stagedFilePath = "/tmp/2",
            originalFilename = "raced.jpg",
            mimeType = "image/jpeg",
            fileSize = 2048L,
            sha256Hash = "b".repeat(64),
            status = SyncStatus.UPLOADING.name,
            bytesUploaded = 2048L
        )
        val activePending = PendingUploadEntity(
            uploadId = "u3",
            sourceUri = "content://media/3",
            stagedFilePath = "/tmp/3",
            originalFilename = "active.jpg",
            mimeType = "image/jpeg",
            fileSize = 4096L,
            sha256Hash = "c".repeat(64),
            status = SyncStatus.UPLOADING.name,
            bytesUploaded = 1024L
        )
        val records = listOf(
            TransferRecordEntity(
                transferId = "up_u2",
                fileInternalId = "u2",
                fileName = "raced.jpg",
                mimeType = "image/jpeg",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 2048L,
                transferredBytes = 2048L,
                status = TransferStatus.COMPLETED.name
            )
        )

        val rows = TransfersQueueMapper.buildItems(
            pendingUploads = listOf(syncedPending, racingPending, activePending),
            transferRecords = records
        )

        assertEquals(listOf("up_u3"), rows.map { it.id })
    }

    @Test
    fun shareSheet_autoCategorizesAllMimeBuckets() {
        assertEquals("Photos", SharedMediaImportManager.categoryFolderName(SharedFileCategory.PHOTO))
        assertEquals("Videos", SharedMediaImportManager.categoryFolderName(SharedFileCategory.VIDEO))
        assertEquals("Music", SharedMediaImportManager.categoryFolderName(SharedFileCategory.AUDIO))
        assertEquals("Documents", SharedMediaImportManager.categoryFolderName(SharedFileCategory.DOCUMENT))
        assertEquals("Others", SharedMediaImportManager.categoryFolderName(SharedFileCategory.OTHER))

        val summary = SharedMediaImportManager.formatCategorySummary(
            linkedMapOf(
                SharedFileCategory.PHOTO to 2,
                SharedFileCategory.DOCUMENT to 1,
                SharedFileCategory.OTHER to 0
            )
        )
        assertEquals("Photos: 2, Documents: 1", summary)
    }

    @Test
    fun multiSelectLogic_computesTotalsAndExplicitCopyScopeMessages() {
        data class Row(val id: String, val size: Long)
        val items = listOf(Row("a", 1000L), Row("b", 2500L), Row("c", 500L))

        val selected = MultiSelectLogic.toggleItem(emptySet(), "a")
        val summary = MultiSelectLogic.computeSummary(items, selected, Row::id, Row::size)
        assertEquals(1, summary.count)
        assertEquals(1000L, summary.totalBytes)
        assertFalse(summary.allSelected)

        val all = MultiSelectLogic.toggleSelectAll(items.map(Row::id), selected)
        val allSummary = MultiSelectLogic.computeSummary(items, all, Row::id, Row::size)
        assertEquals(3, allSummary.count)
        assertEquals(4000L, allSummary.totalBytes)
        assertTrue(allSummary.allSelected)

        val localCopy = MultiSelectLogic.buildDeleteConfirmation(2, 2048L, DeleteCopyScope.LOCAL_DEVICE)
        assertTrue(localCopy.message.contains("local device storage", ignoreCase = true))

        val vaultCopy = MultiSelectLogic.buildDeleteConfirmation(2, 2048L, DeleteCopyScope.VAULT_CLOUD, isTrash = true)
        assertTrue(vaultCopy.message.contains("vault/cloud", ignoreCase = true))
        assertTrue(vaultCopy.message.contains("Local device copies are not deleted", ignoreCase = true))
    }

    @Test
    fun duplicates_crossStorageMatchesAndPersistsVaultCopyByDefault() = runTest {
        val sha = "d".repeat(64)
        val phoneItem = DeviceDuplicateItem(
            key = "phone_1",
            uriString = "content://media/phone_1",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "photo.jpg",
            folderName = "Camera",
            dateModifiedMs = 1_000L,
            sizeBytes = 5000L,
            mimeType = "image/jpeg",
            width = 4000,
            height = 3000,
            sha256Hint = sha
        )
        val vaultItem = DeviceDuplicateItem(
            key = "cloud_1",
            uriString = "",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.CLOUD,
            displayName = "photo.jpg",
            folderName = "Cloud",
            dateModifiedMs = 2_000L,
            sizeBytes = 5000L,
            mimeType = "image/jpeg",
            width = 3000,
            height = 2000,
            isBackedUp = true,
            cloudInternalId = "cloud_1",
            sha256Hint = sha
        )

        val groups = DeviceDuplicateLogic.findExactDuplicatesFromCandidates(
            candidates = listOf(phoneItem, vaultItem),
            hashProvider = { it.sha256Hint }
        )

        assertEquals(1, groups.size)
        assertEquals("cloud_1", groups.first().items.first().key)
        assertEquals(setOf("phone_1"), DeviceDuplicateLogic.defaultKeepOneSelectedKeys(groups))
    }

    @Test
    fun duplicates_unhashedLegacyCloudFilesLabeledPossibleDuplicate() {
        val local = DeviceDuplicateItem(
            key = "phone_leg",
            uriString = "content://media/leg",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "legacy.jpg",
            folderName = "DCIM",
            dateModifiedMs = 1_000L,
            sizeBytes = 9999L,
            mimeType = "image/jpeg",
            sha256Hint = "e".repeat(64)
        )
        val unhashedCloud = DeviceDuplicateItem(
            key = "cloud_leg",
            uriString = "",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.CLOUD,
            displayName = "legacy.jpg",
            folderName = "Cloud",
            dateModifiedMs = 2_000L,
            sizeBytes = 9999L,
            mimeType = "image/jpeg",
            isBackedUp = true,
            cloudInternalId = "cloud_leg",
            sha256Hint = ""
        )

        val legacy = DeviceDuplicateLogic.findUnhashedLegacyPotentialGroups(listOf(local, unhashedCloud))
        assertEquals("Possible duplicate", DuplicateCategory.POTENTIAL.label)
        assertEquals(1, legacy.size)
        assertTrue(legacy.first().reason.contains("Possible duplicate", ignoreCase = true))
        assertEquals("cloud_leg", legacy.first().items.first().key)
    }

    @Test
    fun motion_respectsSystemAnimationScale() {
        assertFalse(TeleVaultMotion.isSystemAnimationEnabled(0f))
        assertTrue(TeleVaultMotion.isSystemAnimationEnabled(1f))
        assertTrue(TeleVaultMotion.isSystemAnimationEnabled(0.5f))
    }
}
