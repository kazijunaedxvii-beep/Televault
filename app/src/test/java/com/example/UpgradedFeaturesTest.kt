package com.example

import com.example.core.prefs.AppSettings
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.database.VirtualFolderEntity
import com.example.gallery.collectDescendantFolderIds
import com.example.storage.TransferMetricsFormatter
import com.example.storage.TransferSpeedTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpgradedFeaturesTest {

    @Test
    fun `transfer speed tracker computes EWMA speed resets on retry and zeroes after stall`() {
        val tracker = TransferSpeedTracker()
        val key = "up_test_1"

        // Initial event sets baseline (0 B/s)
        assertEquals(0L, tracker.recordAndComputeBps(key, 0L, nowMs = 1_000L))

        // Sub-450ms event holds steady at last smoothed speed without jitter
        assertEquals(0L, tracker.recordAndComputeBps(key, 512_000L, nowMs = 1_200L))

        // Window >= 450ms calculates first instant speed: 2_000_000 bytes / 1.0s = 2_000_000 B/s
        val firstSpeed = tracker.recordAndComputeBps(key, 2_000_000L, nowMs = 2_000L)
        assertEquals(2_000_000L, firstSpeed)

        // Second 1s window moves 4_000_000 more bytes -> instant = 4_000_000 -> EWMA = 0.65*2M + 0.35*4M = 2_700_000
        val ewmaSpeed = tracker.recordAndComputeBps(key, 6_000_000L, nowMs = 3_000L)
        assertEquals(2_700_000L, ewmaSpeed)

        // Zero progress for >6s resets speed to 0 B/s
        val stalled = tracker.recordAndComputeBps(key, 6_000_000L, nowMs = 10_000L)
        assertEquals(0L, stalled)

        // Restart from fewer bytes resets baseline cleanly
        val resetSpeed = tracker.recordAndComputeBps(key, 100_000L, nowMs = 11_000L)
        assertEquals(0L, resetSpeed)
    }

    @Test
    fun `transfer metrics formatter renders MB GB speed and estimated remaining time`() {
        assertEquals("512 B", TransferMetricsFormatter.formatByteSize(512L))
        assertEquals("10 KB", TransferMetricsFormatter.formatByteSize(10L * 1024L))
        assertEquals("45.0 MB", TransferMetricsFormatter.formatByteSize(45L * 1024L * 1024L))
        assertEquals("1.50 GB", TransferMetricsFormatter.formatByteSize(1_610_612_736L))

        assertEquals("Calculating...", TransferMetricsFormatter.formatSpeed(0L))
        assertEquals("5.0 MB/s", TransferMetricsFormatter.formatSpeed(5L * 1024L * 1024L))
        assertEquals("512 KB/s", TransferMetricsFormatter.formatSpeed(512L * 1024L))

        assertEquals("Almost done", TransferMetricsFormatter.formatEstimatedRemaining(0L, 1_000L))
        assertEquals("Remaining time: Calculating...", TransferMetricsFormatter.formatEstimatedRemaining(10_000L, 0L))
        assertEquals(
            "Remaining time: Approximately 11 seconds",
            TransferMetricsFormatter.formatEstimatedRemaining(55L * 1024L * 1024L, 5L * 1024L * 1024L)
        )
        assertEquals(
            "Remaining time: Approximately 2 minutes",
            TransferMetricsFormatter.formatEstimatedRemaining(120L, 1L)
        )
        assertEquals(
            "Remaining time: Approximately 2h 1m",
            TransferMetricsFormatter.formatEstimatedRemaining(7_260L, 1L)
        )
    }

    @Test
    fun `computeOverallStats aggregates uploads and downloads without double counting up records`() {
        val pending = listOf(
            PendingUploadEntity(
                uploadId = "u1",
                sourceUri = "content://a",
                stagedFilePath = "/tmp/a.pdf",
                thumbnailPath = null,
                originalFilename = "a.pdf",
                mimeType = "application/pdf",
                fileSize = 100L,
                sha256Hash = "ha",
                bytesUploaded = 45L,
                status = SyncStatus.UPLOADING.name
            ),
            PendingUploadEntity(
                uploadId = "u2",
                sourceUri = "content://b",
                stagedFilePath = "/tmp/b.pdf",
                thumbnailPath = null,
                originalFilename = "b.pdf",
                mimeType = "application/pdf",
                fileSize = 200L,
                sha256Hash = "hb",
                bytesUploaded = 0L,
                status = SyncStatus.PENDING.name
            ),
            PendingUploadEntity(
                uploadId = "u3",
                sourceUri = "content://c",
                stagedFilePath = "/tmp/c.pdf",
                thumbnailPath = null,
                originalFilename = "c.pdf",
                mimeType = "application/pdf",
                fileSize = 300L,
                sha256Hash = "hc",
                bytesUploaded = 10L,
                status = SyncStatus.FAILED.name
            )
        )

        val records = listOf(
            // Should NOT double-count u1
            TransferRecordEntity(
                transferId = "up_u1",
                fileInternalId = "u1",
                fileName = "a.pdf",
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 100L,
                transferredBytes = 50L,
                speedBytesPerSec = 5_000_000L,
                status = TransferStatus.ACTIVE.name
            ),
            // Active download SHOULD be included
            TransferRecordEntity(
                transferId = "dl_f9",
                fileInternalId = "f9",
                fileName = "movie.mp4",
                mimeType = "video/mp4",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 100L,
                transferredBytes = 50L,
                speedBytesPerSec = 3_000_000L,
                status = TransferStatus.ACTIVE.name
            ),
            TransferRecordEntity(
                transferId = "up_done",
                fileInternalId = "f8",
                fileName = "done.jpg",
                mimeType = "image/jpeg",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 100L,
                transferredBytes = 100L,
                status = TransferStatus.COMPLETED.name
            ),
            TransferRecordEntity(
                transferId = "dl_cancel",
                fileInternalId = "f7",
                fileName = "cancel.zip",
                mimeType = "application/zip",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 100L,
                transferredBytes = 10L,
                status = TransferStatus.CANCELLED.name
            )
        )

        val overall = TransferMetricsFormatter.computeOverallStats(pending, records)
        assertEquals(2, overall.activeCount)
        assertEquals(1, overall.queuedCount)
        assertEquals(1, overall.completedCount)
        assertEquals(1, overall.failedCount)
        assertEquals(1, overall.cancelledCount)
        // Active + queued bytes: u1(100) + u2(200) + dl_f9(100) = 400
        assertEquals(400L, overall.totalActiveBytes)
        // Transferred bytes: max(45, 50) + 0 + 50 = 100
        assertEquals(100L, overall.transferredActiveBytes)
        assertEquals(25, overall.progressPercent)
        assertEquals(8_000_000L, overall.combinedSpeedBytesPerSec)
        assertTrue(overall.hasInFlightTransfers)
    }

    @Test
    fun `collectDescendantFolderIds prevents moving folders into self or nested descendants`() {
        val now = 1_700_000_000_000L
        val folders = listOf(
            VirtualFolderEntity("rootA", "Projects", null, now),
            VirtualFolderEntity("childA1", "2026", "rootA", now),
            VirtualFolderEntity("grandA1", "Invoices", "childA1", now),
            VirtualFolderEntity("rootB", "Archive", null, now),
            VirtualFolderEntity("childB1", "Photos", "rootB", now)
        )

        val excluded = collectDescendantFolderIds(folders, setOf("rootA"))
        assertEquals(setOf("rootA", "childA1", "grandA1"), excluded)
        assertFalse("rootB" in excluded)
        assertFalse("childB1" in excluded)
        assertTrue(collectDescendantFolderIds(folders, emptySet()).isEmpty())
    }

    @Test
    fun `app settings defaults support bounded concurrent uploads`() {
        val defaults = AppSettings()
        assertEquals(3, defaults.maxConcurrentTransfers)
        assertTrue(defaults.maxConcurrentTransfers in 1..5)
    }
}
