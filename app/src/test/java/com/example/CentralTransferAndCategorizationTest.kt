package com.example

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudFileCategory
import com.example.core.util.CloudFileClassifier
import com.example.core.util.CloudHiddenFilter
import com.example.database.CloudDatabase
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.TransferRowState
import com.example.gallery.TransfersQueueMapper
import com.example.gallery.TransfersQueueScreen
import com.example.search.ContentIndexer
import com.example.share.FileTypeDetector
import com.example.share.SharedFileCategory
import com.example.share.SharedMediaImportManager
import com.example.share.SharedMediaMetadataExtractor
import com.example.storage.TransferMetadataHelper
import com.example.storage.TransferMetricsFormatter
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CentralTransferAndCategorizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
        tempFiles.forEach { runCatching { it.delete() } }
        tempFiles.clear()
        File(context.filesDir, "shared_imports").deleteRecursively()
        File(context.filesDir, "vault_thumbs").deleteRecursively()
    }

    private fun createTempFileWithBytes(name: String, bytes: ByteArray): File {
        val dir = File(context.cacheDir, "transfer_test_src").apply { mkdirs() }
        return File(dir, name).apply {
            writeBytes(bytes)
            tempFiles.add(this)
        }
    }

    private suspend fun buildImportManager(selectedChannelId: Long?): SharedMediaImportManager {
        val settingsRepo = AppSettingsRepository(context)
        if (selectedChannelId != null) {
            settingsRepo.setSelectedChannel(selectedChannelId, "Test Vault", verified = true)
        } else {
            settingsRepo.clearSelectedChannel()
        }
        val metadataExtractor = SharedMediaMetadataExtractor(ContentIndexer())
        return SharedMediaImportManager(
            context = context,
            cloudFileDao = db.cloudFileDao(),
            pendingUploadDao = db.pendingUploadDao(),
            transferRecordDao = db.transferRecordDao(),
            settingsRepository = settingsRepo,
            metadataExtractor = metadataExtractor
        )
    }

    @Test
    fun fileTypeDetector_classifiesMagicBytesAndOverridesWrongMimeTypes(): Unit {
        val jpgHeader = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        val mp3Header = "ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val flacHeader = "fLaC\u0000\u0000\u0000".toByteArray(Charsets.ISO_8859_1)
        val pdfHeader = "%PDF-1.7\n".toByteArray(Charsets.ISO_8859_1)
        val zipHeader = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)
        val rarHeader = byteArrayOf(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07, 0x01, 0x00)
        val sevenZipHeader = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        val gzHeader = byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0x00)
        val mp4Header = byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        val tarHeader = ByteArray(300).also {
            "ustar".toByteArray(Charsets.US_ASCII).copyInto(it, destinationOffset = 257)
        }

        // Magic bytes override wrong/generic MIME types
        assertEquals(SharedFileCategory.PHOTO, FileTypeDetector.detect(jpgHeader, "application/octet-stream", "img").category)
        assertEquals(SharedFileCategory.PHOTO, FileTypeDetector.detect(pngHeader, "application/pdf", "shot.bin").category)
        assertEquals(SharedFileCategory.AUDIO, FileTypeDetector.detect(mp3Header, "application/pdf", "song.bin").category)
        assertEquals(SharedFileCategory.AUDIO, FileTypeDetector.detect(flacHeader, "application/octet-stream", "track").category)
        assertEquals(SharedFileCategory.DOCUMENT, FileTypeDetector.detect(pdfHeader, "image/jpeg", "report").category)
        assertEquals(SharedFileCategory.VIDEO, FileTypeDetector.detect(mp4Header, "image/png", "clip").category)

        // ZIP distinguishes OOXML documents from general ZIP archives
        assertEquals(SharedFileCategory.DOCUMENT, FileTypeDetector.detect(zipHeader, "application/octet-stream", "essay.docx").category)
        assertEquals(SharedFileCategory.DOCUMENT, FileTypeDetector.detect(zipHeader, "application/zip", "budget.xlsx").category)
        assertEquals(SharedFileCategory.DOCUMENT, FileTypeDetector.detect(zipHeader, "application/zip", "slides.pptx").category)
        assertEquals(SharedFileCategory.ARCHIVE, FileTypeDetector.detect(zipHeader, "application/octet-stream", "backup.zip").category)

        // Archive magic bytes
        assertEquals(SharedFileCategory.ARCHIVE, FileTypeDetector.detect(rarHeader, "application/octet-stream", "pack").category)
        assertEquals(SharedFileCategory.ARCHIVE, FileTypeDetector.detect(sevenZipHeader, "application/octet-stream", "pack").category)
        assertEquals(SharedFileCategory.ARCHIVE, FileTypeDetector.detect(gzHeader, "application/octet-stream", "logs.tar.gz").category)
        assertEquals(SharedFileCategory.ARCHIVE, FileTypeDetector.detect(tarHeader, "application/octet-stream", "archive.tar").category)

        // Unknown binary falls back to OTHER
        assertEquals(SharedFileCategory.OTHER, FileTypeDetector.detect(byteArrayOf(0x01, 0x02, 0x03, 0x04), "application/octet-stream", "mystery.dat").category)

        // Cross-check CloudFileClassifier + CloudHiddenFilter rules
        assertEquals(CloudFileCategory.ARCHIVE, CloudFileClassifier.classifyMeta("application/x-7z-compressed", "backup.7z"))
        assertEquals(CloudFileCategory.MUSIC, CloudFileClassifier.classifyMeta("application/pdf", "song.mp3"))
        assertFalse(CloudHiddenFilter.isDocumentMimeOrExtension("application/zip", "backup.zip"))
        assertTrue(CloudHiddenFilter.isArchiveMimeOrExtension("application/zip", "backup.zip"))
        assertFalse(CloudHiddenFilter.isArchiveMimeOrExtension("application/zip", "notes.docx"))
    }

    @Test
    fun transferMetadataHelper_resolvesDestinationsAndNetworkErrors(): Unit {
        assertEquals(
            "Offline & Music/TeleVault",
            TransferMetadataHelper.resolveDownloadDestination("audio/mpeg", "track.mp3", pinOffline = true, exportToGallery = false)
        )
        assertEquals(
            "Offline & Downloads/TeleVault",
            TransferMetadataHelper.resolveDownloadDestination("application/pdf", "invoice.pdf", pinOffline = true, exportToGallery = false)
        )
        assertEquals(
            "Offline & Downloads/TeleVault",
            TransferMetadataHelper.resolveDownloadDestination("application/zip", "archive.zip", pinOffline = true, exportToGallery = false)
        )
        assertEquals(
            "Offline Vault",
            TransferMetadataHelper.resolveDownloadDestination("image/jpeg", "photo.jpg", pinOffline = true, exportToGallery = false)
        )
        assertEquals(
            "Pictures/TeleVault",
            TransferMetadataHelper.resolveDownloadDestination("image/jpeg", "photo.jpg", pinOffline = false, exportToGallery = true)
        )
        assertEquals(
            "Movies/TeleVault",
            TransferMetadataHelper.resolveDownloadDestination("video/mp4", "video.mp4", pinOffline = false, exportToGallery = true)
        )
        assertEquals("Gallery", TransferMetadataHelper.resolveUploadDestination("image/png", "pic.png"))
        assertEquals("Documents", TransferMetadataHelper.resolveUploadDestination("application/pdf", "doc.pdf"))
        assertEquals("Music", TransferMetadataHelper.resolveUploadDestination("audio/flac", "song.flac"))
        assertEquals("Archives", TransferMetadataHelper.resolveUploadDestination("application/zip", "data.zip"))

        assertTrue(TransferMetadataHelper.isNetworkFailure(UnknownHostException("offline")))
        assertTrue(TransferMetadataHelper.isNetworkFailure(SocketTimeoutException("timeout")))
        assertTrue(TransferMetadataHelper.isNetworkFailure(IllegalStateException("No network connection")))
        assertFalse(TransferMetadataHelper.isNetworkFailure(IllegalArgumentException("File not found")))
    }

    @Test
    fun shareSheet_multiFileImportRegistersTransfersCategorizesAndDeduplicates(): Unit = runTest {
        val manager = buildImportManager(selectedChannelId = -100999888L)

        val pdfFiles = (1..5).map { idx ->
            createTempFileWithBytes(
                "doc_$idx.pdf",
                "%PDF-1.7\nDocument body #$idx".toByteArray(Charsets.US_ASCII)
            )
        }
        val photoFiles = (1..3).map { idx ->
            createTempFileWithBytes(
                "photo_$idx.jpg",
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), idx.toByte(), 10, 20, 30)
            )
        }
        val mp3File = createTempFileWithBytes(
            "song_mislabeled.mp3",
            "ID3\u0003\u0000\u0000\u0000\u0000\u0000\u0000AUDIO_DATA".toByteArray(Charsets.ISO_8859_1)
        )
        val zipFile = createTempFileWithBytes(
            "bundle.zip",
            byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00, 0x08, 0x00)
        )
        val allFiles = pdfFiles + photoFiles + mp3File + zipFile
        val uris = ArrayList(allFiles.map { Uri.fromFile(it) })

        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            clipData = ClipData.newUri(context.contentResolver, "batch", uris.first())
            uris.drop(1).forEach { clipData?.addItem(ClipData.Item(it)) }
        }

        val result = manager.importFromIntent(intent)
        assertEquals(10, result.importedCount)
        assertEquals(0, result.duplicateCount)
        assertEquals(0, result.failedCount)
        assertEquals(5, result.categoryCounts[SharedFileCategory.DOCUMENT])
        assertEquals(3, result.categoryCounts[SharedFileCategory.PHOTO])
        assertEquals(1, result.categoryCounts[SharedFileCategory.AUDIO])
        assertEquals(1, result.categoryCounts[SharedFileCategory.ARCHIVE])

        // Every imported file must have a persistent PendingUpload AND TransferRecordEntity
        val pending = db.pendingUploadDao().getActionableUploads()
        val transfers = db.transferRecordDao().getAllTransfers()
        assertEquals(10, pending.size)
        assertEquals(10, transfers.size)
        assertTrue(transfers.all { it.direction == TransferDirection.UPLOAD.name })
        assertTrue(transfers.all { it.source == TransferMetadataHelper.SOURCE_SHARE_SHEET })
        assertTrue(transfers.all { it.status == TransferStatus.PENDING.name })
        assertEquals(5, transfers.count { it.destination == "Documents" })
        assertEquals(3, transfers.count { it.destination == "Gallery" })
        assertEquals(1, transfers.count { it.destination == "Music" })
        assertEquals(1, transfers.count { it.destination == "Archives" })

        // Re-delivering the exact same intent must deduplicate cleanly with zero extra records
        val duplicateResult = manager.importFromIntent(intent)
        assertEquals(0, duplicateResult.importedCount)
        assertEquals(10, duplicateResult.duplicateCount)
        assertEquals(10, db.pendingUploadDao().getActionableUploads().size)
        assertEquals(10, db.transferRecordDao().getAllTransfers().size)
    }

    @Test
    fun shareSheet_noChannelQueuesLocallyAsPendingAndHandlesEmptyFile(): Unit = runTest {
        val manager = buildImportManager(selectedChannelId = null)
        val validPdf = createTempFileWithBytes("local_only.pdf", "%PDF-1.5\nContent".toByteArray())
        val emptyFile = createTempFileWithBytes("empty.pdf", ByteArray(0))

        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "application/pdf"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(Uri.fromFile(validPdf), Uri.fromFile(emptyFile)))
        }
        val result = manager.importFromIntent(intent)
        assertEquals(1, result.importedCount)
        assertEquals(1, result.queuedForUploadCount)
        assertEquals(false, result.hasConfiguredChannel)
        assertEquals(1, result.failedCount)

        val importedEntity = result.importedFiles.single()
        assertEquals(0L, importedEntity.telegramMessageId)
        assertEquals(SyncStatus.PENDING.name, importedEntity.syncStatus)

        val pendingUploads = db.pendingUploadDao().getActionableUploads()
        assertEquals(1, pendingUploads.size)
        assertEquals(SyncStatus.PENDING.name, pendingUploads.single().status)

        val transfers = db.transferRecordDao().getAllTransfers()
        assertEquals(2, transfers.size)
        val queued = transfers.firstOrNull { it.fileName == "local_only.pdf" }
        val failed = transfers.firstOrNull { it.fileName == "empty.pdf" }
        assertNotNull(queued)
        assertEquals(TransferStatus.PENDING.name, queued!!.status)
        assertEquals(0L, queued.transferredBytes)
        assertEquals("Documents", queued.destination)
        assertNotNull(failed)
        assertEquals(TransferStatus.FAILED.name, failed!!.status)
    }

    @Test
    fun transferDao_supportsOver200RecordsIdempotencyAndClearCompleted(): Unit = runTest {
        val now = System.currentTimeMillis()
        val states = TransferStatus.entries
        for (i in 1..350) {
            val status = states[i % states.size]
            db.transferRecordDao().upsert(
                TransferRecordEntity(
                    transferId = "tx_$i",
                    fileInternalId = "f_$i",
                    fileName = "file_$i.bin",
                    mimeType = "application/octet-stream",
                    direction = if (i % 2 == 0) TransferDirection.UPLOAD.name else TransferDirection.DOWNLOAD.name,
                    totalBytes = 1024L * i,
                    transferredBytes = if (status == TransferStatus.COMPLETED) 1024L * i else 0L,
                    status = status.name,
                    createdAt = now + i,
                    updatedAt = now + i,
                    source = "TeleVault Cloud",
                    destination = "Offline Vault",
                    idempotencyKey = "idem:$i"
                )
            )
        }

        val all = db.transferRecordDao().getAllTransfers()
        assertEquals(350, all.size)

        val found = db.transferRecordDao().findByIdempotencyKey("idem:250")
        assertNotNull(found)
        assertEquals("tx_250", found!!.transferId)

        val actionable = db.transferRecordDao().getActionableTransfers()
        val actionableStatuses = setOf(
            TransferStatus.PENDING.name,
            TransferStatus.INITIALIZING.name,
            TransferStatus.ACTIVE.name,
            TransferStatus.WAITING_FOR_NETWORK.name,
            TransferStatus.RETRYING.name
        )
        assertTrue(actionable.isNotEmpty())
        assertTrue(actionable.all { it.status in actionableStatuses })

        db.transferRecordDao().clearCompleted()
        val afterClear = db.transferRecordDao().getAllTransfers()
        assertTrue(afterClear.none { it.status == TransferStatus.COMPLETED.name || it.status == TransferStatus.CANCELLED.name })
        assertNull(db.transferRecordDao().findById(all.first { it.status == TransferStatus.COMPLETED.name }.transferId))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w412dp-h915dp")
    fun overallStatsAndTransfersScreen_renderAllNewStatesCompletedAndFailedTabs(): Unit {
        val mb = 1024L * 1024L
        val records = listOf(
            TransferRecordEntity(
                transferId = "dl_net",
                fileInternalId = "n1",
                fileName = "Podcast.mp3",
                mimeType = "audio/mpeg",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 20L * mb,
                transferredBytes = 5L * mb,
                status = TransferStatus.WAITING_FOR_NETWORK.name,
                source = "TeleVault Cloud",
                destination = "Offline & Music/TeleVault",
                category = "MUSIC",
                isKeepOffline = true,
                updatedAt = 500L
            ),
            TransferRecordEntity(
                transferId = "up_retry",
                fileInternalId = "r1",
                fileName = "Video.mp4",
                mimeType = "video/mp4",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 40L * mb,
                transferredBytes = 20L * mb,
                speedBytesPerSec = 2L * mb,
                status = TransferStatus.RETRYING.name,
                source = "Share Sheet",
                destination = "Videos",
                category = "VIDEO",
                updatedAt = 600L
            ),
            TransferRecordEntity(
                transferId = "dl_done",
                fileInternalId = "c1",
                fileName = "Album_Track.mp3",
                mimeType = "audio/mpeg",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = 10L * mb,
                transferredBytes = 10L * mb,
                status = TransferStatus.COMPLETED.name,
                source = "TeleVault Cloud",
                destination = "Offline & Music/TeleVault",
                category = "MUSIC",
                isKeepOffline = true,
                updatedAt = 700L
            ),
            TransferRecordEntity(
                transferId = "up_fail",
                fileInternalId = "f1",
                fileName = "Broken.pdf",
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = 4L * mb,
                status = TransferStatus.FAILED.name,
                errorMessage = "Size mismatch",
                source = "Share Sheet",
                destination = "Documents",
                category = "DOCUMENT",
                updatedAt = 400L
            )
        )

        val stats = TransferMetricsFormatter.computeOverallStats(emptyList(), records)
        assertEquals(1, stats.activeCount)
        assertEquals(1, stats.queuedCount)
        assertEquals(1, stats.completedCount)
        assertEquals(1, stats.failedCount)

        val queueItems = TransfersQueueMapper.buildItems(emptyList(), records)
        assertEquals(3, queueItems.size)
        assertTrue(queueItems.any { it.state == TransferRowState.RETRYING })
        assertTrue(queueItems.any { it.state == TransferRowState.WAITING_FOR_NETWORK })

        val completedItems = TransfersQueueMapper.buildCompletedItems(records)
        assertEquals(1, completedItems.size)
        assertEquals("Album_Track.mp3", completedItems.first().fileName)

        var clearClicks = 0
        composeRule.setContent {
            TransfersQueueScreen(
                pendingUploads = emptyList(),
                transferRecords = records,
                isDarkTheme = true,
                onBack = {},
                onPauseTransfer = {},
                onResumeTransfer = {},
                onCancelTransfer = {},
                onRetryTransfer = {},
                onPauseAll = {},
                onResumeAll = {},
                onClearCompleted = { clearClicks++ }
            )
        }
        composeRule.waitForIdle()

        // Navigate to Completed tab and verify destination + Clear history action
        composeRule.onNodeWithTag("transfers_lazy_list")
            .performScrollToNode(hasTestTag("transfers_tabs_row"))
        composeRule.onNodeWithTag("transfers_tab_completed").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Album_Track.mp3").assertIsDisplayed()
        composeRule.onNodeWithText("Completed · 10 MB · Offline & Music/TeleVault").assertIsDisplayed()
        composeRule.onNodeWithTag("transfers_clear_completed_button").performClick()
        assertEquals(1, clearClicks)

        // Navigate to Failed tab and verify failed item isolation
        composeRule.onNodeWithTag("transfers_tab_failed").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Broken.pdf").assertIsDisplayed()
    }
}
