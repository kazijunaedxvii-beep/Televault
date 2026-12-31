package com.example

import com.example.core.security.KeystoreCryptoManager
import com.example.database.CloudFileEntity
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.database.VirtualFolderEntity
import com.example.search.SearchCategory
import com.example.search.SearchFilterQuery
import com.example.search.SmartSearchEngine
import com.example.sharing.QrCodeEncoder
import com.example.storage.CloudMetadataCodec
import com.example.storage.DuplicateDetector
import com.example.storage.FileMetadataPayload
import com.example.storage.StorageAnalyticsCalculator
import com.example.sync.SyncConflictResolver
import com.example.gallery.formatHomeMosaicDateLabel
import com.example.telegram.TdLibRateLimitParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec

class TeleVaultFeaturesTest {

    @Test
    fun `chunked AES-256-GCM vault stream encrypts multi-chunk payloads and detects tampering`() {
        val rawKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val key = SecretKeySpec(rawKey, "AES")

        // 150 KB crosses three 64 KB TVE1 frames
        val plain = ByteArray(150 * 1024) { idx -> (idx % 251).toByte() }
        val encryptedOut = ByteArrayOutputStream()
        val digestHex = KeystoreCryptoManager.encryptVaultStreamWithKey(
            input = ByteArrayInputStream(plain),
            output = encryptedOut,
            secretKey = key
        )
        assertEquals(64, digestHex.length)

        val cipherBytes = encryptedOut.toByteArray()
        assertEquals('T'.code.toByte(), cipherBytes[0])
        assertEquals('V'.code.toByte(), cipherBytes[1])
        assertEquals('E'.code.toByte(), cipherBytes[2])
        assertEquals('1'.code.toByte(), cipherBytes[3])

        val decryptedOut = ByteArrayOutputStream()
        KeystoreCryptoManager.decryptVaultStreamWithKey(
            input = ByteArrayInputStream(cipherBytes),
            output = decryptedOut,
            secretKey = key
        )
        assertTrue(plain.contentEquals(decryptedOut.toByteArray()))

        // Flip one ciphertext byte inside first chunk -> GCM tag validation must fail
        val tampered = cipherBytes.copyOf()
        tampered[25] = (tampered[25].toInt() xor 0x5A).toByte()
        var threwTagError = false
        try {
            KeystoreCryptoManager.decryptVaultStreamWithKey(
                input = ByteArrayInputStream(tampered),
                output = ByteArrayOutputStream(),
                secretKey = key
            )
        } catch (_: AEADBadTagException) {
            threwTagError = true
        }
        assertTrue("Expected AEADBadTagException on tampered ciphertext", threwTagError)
    }

    @Test
    fun `duplicate detector and storage analytics compute accurate breakdown`() {
        val now = 1_700_000_000_000L
        val files = listOf(
            CloudFileEntity("f1", -1L, 1L, 1, null, "photo_a.jpg", "image/jpeg", 2_000L, "hash_dup", now - 200),
            CloudFileEntity("f2", -1L, 2L, 2, null, "photo_a_copy.jpg", "image/jpeg", 2_000L, "hash_dup", now - 100),
            CloudFileEntity("f3", -1L, 3L, 3, null, "clip.mp4", "video/mp4", 10_000L, "hash_vid", now, isOfflinePinned = true),
            CloudFileEntity("f4", -1L, 4L, 4, null, "secret.pdf", "application/pdf", 5_000L, "hash_sec", now, isVaultLocked = true),
            CloudFileEntity("f5", -1L, 5L, 5, null, "trashed.txt", "text/plain", 500L, "hash_trash", now, isDeleted = true)
        )
        val transfers = listOf(
            TransferRecordEntity(
                transferId = "t1",
                fileInternalId = "f1",
                fileName = "photo_a.jpg",
                mimeType = "image/jpeg",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 2_000L,
                transferredBytes = 2_000L,
                status = TransferStatus.COMPLETED.name
            ),
            TransferRecordEntity(
                transferId = "t2",
                fileInternalId = "f3",
                fileName = "clip.mp4",
                mimeType = "video/mp4",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 10_000L,
                transferredBytes = 10_000L,
                status = TransferStatus.COMPLETED.name
            )
        )

        val dupes = DuplicateDetector.findDuplicateGroups(files)
        assertEquals(1, dupes.size)
        assertEquals(2, dupes.first().files.size)
        assertEquals(2_000L, dupes.first().reclaimableBytes)

        val summary = StorageAnalyticsCalculator.compute(
            allChannelFiles = files,
            transfers = transfers,
            localCacheBytes = 4_096L
        )
        assertEquals(4, summary.totalIndexedFiles)
        assertEquals(19_000L, summary.totalIndexedBytes)
        assertEquals(2, summary.photoCount)
        assertEquals(1, summary.videoCount)
        assertEquals(1, summary.documentCount)
        assertEquals(1, summary.vaultCount)
        assertEquals(1, summary.recycleBinCount)
        assertEquals(1, summary.offlinePinnedCount)
        assertEquals(1, summary.completedUploadsCount)
        assertEquals(1, summary.completedDownloadsCount)
        assertEquals(1, summary.duplicateGroupsCount)
        assertEquals(2_000L, summary.duplicateReclaimableBytes)
    }

    @Test
    fun `smart search filters across filename exif folders dates favorites music metadata and excludes ocr ai vault or deleted`() {
        val folders = listOf(VirtualFolderEntity("fld_tax", "Taxes", null, 100L))
        val files = listOf(
            CloudFileEntity(
                "1", -1L, 1L, 1, null, "Alps_Hike.jpg", "image/jpeg", 4_000L, "h1", 5_000L,
                isFavorite = true, exifSummary = "Camera: Pixel 9 Pro", aiLabels = "mountain, snow"
            ),
            CloudFileEntity(
                "2", -1L, 2L, 2, null, "Screenshot_20260401.png", "image/png", 1_200L, "h2", 6_000L,
                folderId = "fld_tax", ocrText = "Invoice total $420"
            ),
            CloudFileEntity(
                "3", -1L, 3L, 3, null, "Vault_Hidden_Passport.pdf", "application/pdf", 900L, "h3", 7_000L,
                isVaultLocked = true
            ),
            CloudFileEntity(
                "4", -1L, 4L, 4, null, "Deleted_Mountain.jpg", "image/jpeg", 900L, "h4", 8_000L,
                isDeleted = true
            ),
            CloudFileEntity(
                "5", -1L, 5L, 5, null, "track_01.flac", "audio/flac", 24_000L, "h5", 9_000L
            )
        )

        val favResults = SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(category = SearchCategory.FAVORITES))
        assertEquals(listOf("1"), favResults.map { it.internalId })

        val screenshotResults = SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(category = SearchCategory.SCREENSHOTS))
        assertEquals(listOf("2"), screenshotResults.map { it.internalId })

        val filenameAndFolder = SmartSearchEngine.filterFiles(
            files,
            folders,
            SearchFilterQuery(text = "screenshot taxes", folderId = "fld_tax")
        )
        assertEquals(listOf("2"), filenameAndFolder.map { it.internalId })

        val exifAndName = SmartSearchEngine.filterFiles(
            files,
            folders,
            SearchFilterQuery(text = "pixel alps", dateFromMillis = 4_500L)
        )
        assertEquals(listOf("1"), exifAndName.map { it.internalId })

        // Removed OCR / AI object label columns must no longer influence search matches
        val removedOcr = SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "invoice"))
        assertTrue(removedOcr.isEmpty())
        val removedAi = SmartSearchEngine.filterFiles(files, folders, SearchFilterQuery(text = "mountain"))
        assertTrue(removedAi.isEmpty())

        // Music metadata search via extraTextById continues to match song title/artist/album
        val musicMatch = SmartSearchEngine.filterFiles(
            files = files,
            folders = folders,
            query = SearchFilterQuery(text = "midnight synth", category = SearchCategory.AUDIO),
            extraTextById = { f -> if (f.internalId == "5") "Midnight Drive Synthwave" else null }
        )
        assertEquals(listOf("5"), musicMatch.map { it.internalId })
    }

    @Test
    fun `multi-device conflict resolver annotates differing hashes at same cloud path without deletion`() {
        val deviceA = CloudFileEntity(
            "id_a", -1L, 101L, 10, null, "Notes.md", "text/markdown", 120L, "hash_a", 1_000L,
            relativePath = "Docs/Notes.md"
        )
        val deviceB = CloudFileEntity(
            "id_b", -1L, 102L, 11, null, "Notes.md", "text/markdown", 140L, "hash_b", 2_000L,
            relativePath = "Docs/Notes.md"
        )
        val sameHashCopy = CloudFileEntity(
            "id_c", -1L, 103L, 12, null, "Notes2.md", "text/markdown", 140L, "hash_b", 3_000L,
            relativePath = "Docs/Notes2.md"
        )

        val resolved = SyncConflictResolver.resolvePathConflicts(listOf(deviceA, deviceB, sameHashCopy))
        assertEquals(3, resolved.size)
        assertNotNull(resolved[0].conflictNote)
        assertNotNull(resolved[1].conflictNote)
        assertNull(resolved[2].conflictNote)
    }

    @Test
    fun `metadata codec roundtrip preserves v3 vault favorite recycle and version flags within 1024 chars`() {
        val payload = FileMetadataPayload(
            internalId = "uuid-v3-1",
            originalFilename = "TaxReturn_2026_Final.pdf",
            mimeType = "application/pdf",
            fileSize = 2_048_000L,
            sha256Hash = "deadbeef".repeat(8),
            uploadTimestamp = 1_700_000_000L,
            folderId = "f1",
            folderName = "Finance",
            relativePath = "Finance/TaxReturn_2026_Final.pdf",
            albumId = null,
            isFavorite = true,
            isDeleted = true,
            deletedAt = 1_700_000_999L,
            isVaultLocked = true,
            isClientEncrypted = true,
            versionNumber = 3,
            aiLabels = "tax, pdf, finance"
        )
        val caption = CloudMetadataCodec.encodeFileCaption(payload)
        assertTrue(caption.length <= 1024)
        val decoded = CloudMetadataCodec.decodeFileCaption(caption)
        assertNotNull(decoded)
        assertEquals(true, decoded?.isFavorite)
        assertEquals(true, decoded?.isDeleted)
        assertEquals(1_700_000_999L, decoded?.deletedAt)
        assertEquals(true, decoded?.isVaultLocked)
        assertEquals(true, decoded?.isClientEncrypted)
        assertEquals(3, decoded?.versionNumber)
        assertEquals("tax, pdf, finance", decoded?.aiLabels)
    }

    @Test
    fun `rate limit parser and pure kotlin qr encoder behave deterministically`() {
        assertEquals(42L, TdLibRateLimitParser.parseRetryAfterSeconds(429, "Too Many Requests: retry after 42"))
        assertEquals(15L, TdLibRateLimitParser.parseRetryAfterSeconds(420, "FLOOD_WAIT retry after 15"))
        assertNull(TdLibRateLimitParser.parseRetryAfterSeconds(404, "Not Found"))

        val qr = QrCodeEncoder.encode("https://t.me/c/123456789/42")
        assertNotNull(qr)
        assertTrue(qr!!.size >= 21)
        assertFalse(qr.modules.isEmpty())
        assertNull(QrCodeEncoder.encode("x".repeat(250)))
    }

    @Test
    fun `home mosaic date label formats today yesterday and day month cleanly`() {
        val baseCal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 10, 14, 30, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }
        val nowMs = baseCal.timeInMillis
        val todayEarlierMs = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 10, 8, 15, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yesterdayMs = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 9, 19, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val olderMs = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 8, 11, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals("Today", formatHomeMosaicDateLabel(todayEarlierMs, nowMs))
        assertEquals("Yesterday", formatHomeMosaicDateLabel(yesterdayMs, nowMs))
        val expectedOlder = java.text.SimpleDateFormat("d MMMM", java.util.Locale.getDefault())
            .format(java.util.Date(olderMs))
        assertEquals(expectedOlder, formatHomeMosaicDateLabel(olderMs, nowMs))
    }
}
