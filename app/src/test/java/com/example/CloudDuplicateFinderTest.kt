package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CloudDuplicateDeleteSummary
import com.example.backup.CloudDuplicateEngine
import com.example.backup.CloudDuplicateEntry
import com.example.backup.CloudDuplicateGroup
import com.example.backup.CloudDuplicateLogic
import com.example.backup.CloudDuplicateMatchKind
import com.example.backup.CloudDuplicateMediaFilter
import com.example.backup.CloudDuplicateScanPhase
import com.example.backup.CloudDuplicateScanState
import com.example.backup.MediaContentFingerprinter
import com.example.backup.PerceptualImageHasher
import com.example.backup.SplitFileHashHelper
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.HashUtils
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.CloudFileFingerprintEntity
import com.example.database.FingerprintStatus
import com.example.gallery.CloudDuplicatesScreen
import com.example.search.ContentIndexer
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.StorageRepository
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudDuplicateFinderTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val channelId = -100777888L

    private fun cloudFile(
        id: String,
        name: String,
        size: Long,
        sha: String = "",
        mime: String = "image/jpeg",
        msgId: Long = id.hashCode().toLong().let { if (it <= 0L) -it + 100L else it + 100L },
        chanId: Long = channelId,
        width: Int = 0,
        height: Int = 0,
        duration: Int = 0,
        uploadTs: Long = 1_760_000_000_000L,
        relativePath: String? = null
    ) = CloudFileEntity(
        internalId = id,
        telegramChannelId = chanId,
        telegramMessageId = msgId,
        originalFilename = name,
        mimeType = mime,
        fileSize = size,
        sha256Hash = sha,
        uploadTimestamp = uploadTs,
        mediaWidth = width,
        mediaHeight = height,
        durationSeconds = duration,
        relativePath = relativePath
    )

    @Test
    fun exactDuplicates_identicalContentDifferentNames_matchesAndExcludesDeviceOnly() {
        val sharedSha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val files = listOf(
            cloudFile(id = "c1", name = "IMG_001.jpg", size = 50_000L, sha = sharedSha, msgId = 10L, uploadTs = 1000L, width = 1200, height = 900),
            cloudFile(id = "c2", name = "Vacation_copy.jpg", size = 50_000L, sha = sharedSha, msgId = 11L, uploadTs = 2000L, width = 1200, height = 900),
            // Device-only entry (telegramChannelId == 0) MUST NEVER be included
            cloudFile(id = "local_only", name = "IMG_LOCAL.jpg", size = 50_000L, sha = sharedSha, chanId = 0L, msgId = 0L)
        )

        val groups = CloudDuplicateLogic.buildExactGroups(files, emptyMap(), channelId)
        assertEquals(1, groups.size)
        val group = groups.single()
        assertEquals(CloudDuplicateMatchKind.EXACT, group.matchKind)
        assertEquals(100, group.similarityPercent)
        assertEquals(listOf("c1", "c2"), group.items.map { it.internalId })
        assertEquals(50_000L, group.reclaimableBytes)
    }

    @Test
    fun exactDuplicates_sameSizeDifferentHash_doesNotMatch() {
        val files = listOf(
            cloudFile(id = "a", name = "file_a.bin", size = 65_536L, sha = "1111111111111111111111111111111111111111111111111111111111111111", msgId = 1L, mime = "application/octet-stream"),
            cloudFile(id = "b", name = "file_b.bin", size = 65_536L, sha = "2222222222222222222222222222222222222222222222222222222222222222", msgId = 2L, mime = "application/octet-stream")
        )
        val groups = CloudDuplicateLogic.buildExactGroups(files, emptyMap(), channelId)
        assertTrue(groups.isEmpty())
    }

    @Test
    fun similarPhotos_resizedScene_matchesSeparatelyFromExact() {
        fun renderGradientScene(w: Int, h: Int): IntArray {
            val out = IntArray(w * h)
            for (y in 0 until h) {
                for (x in 0 until w) {
                    val nx = x.toFloat() / w
                    val ny = y.toFloat() / h
                    val r = (40 + 180 * nx).toInt().coerceIn(0, 255)
                    val g = (30 + 150 * ny + (if (nx in 0.35f..0.65f && ny in 0.25f..0.6f) 60 else 0)).toInt().coerceIn(0, 255)
                    val b = (120 + 100 * (1f - nx)).toInt().coerceIn(0, 255)
                    out[y * w + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            return out
        }

        val bigFp = PerceptualImageHasher.computeFingerprintFromPixels(renderGradientScene(160, 120), 160, 120)!!
        val smallFp = PerceptualImageHasher.computeFingerprintFromPixels(renderGradientScene(80, 60), 80, 60)!!

        val f1 = cloudFile(id = "p_big", name = "sunset_hi.jpg", size = 400_000L, sha = "aaa1", msgId = 1L, width = 160, height = 120)
        val f2 = cloudFile(id = "p_small", name = "sunset_resized.jpg", size = 90_000L, sha = "bbb2", msgId = 2L, width = 80, height = 60)

        val fpMap = mapOf(
            f1.internalId to CloudFileFingerprintEntity(
                internalId = f1.internalId,
                telegramChannelId = channelId,
                fileSize = f1.fileSize,
                sha256Hash = f1.sha256Hash,
                photoPHash = bigFp.pHash,
                photoDHash = bigFp.dHash,
                photoNormHash = bigFp.normHash,
                photoAspectRatio = bigFp.aspectRatio,
                photoWidth = bigFp.widthPx,
                photoHeight = bigFp.heightPx,
                status = FingerprintStatus.OK.name
            ),
            f2.internalId to CloudFileFingerprintEntity(
                internalId = f2.internalId,
                telegramChannelId = channelId,
                fileSize = f2.fileSize,
                sha256Hash = f2.sha256Hash,
                photoPHash = smallFp.pHash,
                photoDHash = smallFp.dHash,
                photoNormHash = smallFp.normHash,
                photoAspectRatio = smallFp.aspectRatio,
                photoWidth = smallFp.widthPx,
                photoHeight = smallFp.heightPx,
                status = FingerprintStatus.OK.name
            )
        )

        val exact = CloudDuplicateLogic.buildExactGroups(listOf(f1, f2), fpMap, channelId)
        val similar = CloudDuplicateLogic.buildSimilarGroups(listOf(f1, f2), fpMap, exact, channelId)

        assertTrue(exact.isEmpty())
        assertEquals(1, similar.size)
        assertEquals(CloudDuplicateMatchKind.SIMILAR, similar.single().matchKind)
        assertEquals(CloudDuplicateMediaFilter.PHOTOS, similar.single().mediaFilter)
        // Best copy ranked first = higher resolution
        assertEquals("p_big", similar.single().items.first().internalId)
    }

    @Test
    fun similarVideos_reEncodedDurationAndFrames_matchesSimilarOnly() {
        val framesOrig = listOf(0x123456789ABCDEF0L, -0x0FEDCBA987654322L, 0x0102030405060708L, 0x55AA55AA55AA55AAL, 0x3333CCCC3333CCCCL)
        // Flip 2-3 bits per frame to simulate re-encoding compression artifacts
        val framesReenc = framesOrig.map { it xor 0x0000000000000007L }

        val sim = MediaContentFingerprinter.compareVideoFingerprints(
            durationASec = 120,
            frameHashesA = framesOrig,
            durationBSec = 121,
            frameHashesB = framesReenc
        )
        assertNotNull(sim)
        assertTrue(sim!! >= 85)

        // Wildly different duration must NOT match
        assertNull(MediaContentFingerprinter.compareVideoFingerprints(120, framesOrig, 240, framesReenc))
        // Completely unrelated frames must NOT match
        val otherFrames = framesOrig.map { it.inv() }
        assertNull(MediaContentFingerprinter.compareVideoFingerprints(120, framesOrig, 120, otherFrames))
    }

    @Test
    fun similarAudio_chromaFingerprint_matchesReEncodedAndRejectsDifferentMelody() {
        val sampleRate = 11025
        val durationSec = 4
        val totalSamples = sampleRate * durationSec

        fun synthesizeMelody(freqs: DoubleArray, gain: Double = 0.6, noise: Double = 0.0): ShortArray {
            val out = ShortArray(totalSamples)
            var seed = 42L
            for (i in 0 until totalSamples) {
                val seg = (i * freqs.size) / totalSamples
                val f = freqs[seg.coerceIn(0, freqs.lastIndex)]
                val t = i.toDouble() / sampleRate
                seed = (seed * 6364136223846793005L + 1442695040888963407L)
                val nVal = (((seed ushr 33).toDouble() / Int.MAX_VALUE.toDouble()) - 0.5) * noise
                val sample = (sin(2.0 * PI * f * t) * gain + sin(4.0 * PI * f * t) * (gain * 0.25) + nVal)
                    .coerceIn(-1.0, 1.0)
                out[i] = (sample * Short.MAX_VALUE).toInt().toShort()
            }
            return out
        }

        val melodyA = doubleArrayOf(261.63, 329.63, 392.00, 523.25) // C-E-G-C
        val melodyDifferent = doubleArrayOf(466.16, 293.66, 369.99, 246.94) // unrelated

        val fpOrig = MediaContentFingerprinter.computeChromaFingerprintFromPcm(synthesizeMelody(melodyA, gain = 0.65), sampleRate, 1)
        val fpReenc = MediaContentFingerprinter.computeChromaFingerprintFromPcm(synthesizeMelody(melodyA, gain = 0.45, noise = 0.02), sampleRate, 1)
        val fpOther = MediaContentFingerprinter.computeChromaFingerprintFromPcm(synthesizeMelody(melodyDifferent, gain = 0.65), sampleRate, 1)

        assertNotNull(fpOrig)
        assertNotNull(fpReenc)
        assertNotNull(fpOther)

        val matchPct = MediaContentFingerprinter.compareAudioFingerprints(fpOrig, durationSec, fpReenc, durationSec)
        assertNotNull("Expected chroma match for gain-scaled/noisy re-encoded audio", matchPct)
        assertTrue(matchPct!! >= 82)

        val nonMatch = MediaContentFingerprinter.compareAudioFingerprints(fpOrig, durationSec, fpOther, durationSec)
        assertNull("Unrelated melody must not match", nonMatch)
    }

    @Test
    fun similarDocuments_plainTextDocxAndPdf_extractsNormalizesAndCompares() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(context.cacheDir, "doc_fp_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val baseText = "TeleVault Quarterly Architecture Review. This document outlines the cloud backup pipeline, " +
                "end to end encryption verification, deduplication strategies, and storage retention policies for mobile clients. " +
                "All photos, videos, audio tracks, and PDF reports are synchronized safely."
            val reformattedText = "TELEVAULT   quarterly architecture review!!  This document outlines: the cloud backup pipeline, " +
                "end-to-end encryption verification, deduplication strategies, and storage retention policies for mobile clients. " +
                "All photos, videos, audio tracks, and PDF reports are synchronized safely."
            val unrelatedText = "Banana blueberry smoothie recipe with almond milk, rolled oats, cinnamon powder, " +
                "fresh spinach leaves, chia seeds, vanilla extract, and crushed ice blended for sixty seconds."

            // 1. Plain text normalized similarity
            val txtA = MediaContentFingerprinter.computeDocumentFingerprintFromText(baseText)!!
            val txtB = MediaContentFingerprinter.computeDocumentFingerprintFromText(reformattedText)!!
            val txtOther = MediaContentFingerprinter.computeDocumentFingerprintFromText(unrelatedText)!!

            val simPlain = MediaContentFingerprinter.compareDocumentFingerprints(
                txtA.simHash, txtA.tokenSignature, txtA.charCount,
                txtB.simHash, txtB.tokenSignature, txtB.charCount
            )
            assertNotNull(simPlain)
            assertTrue(simPlain!! >= 80)

            assertNull(
                MediaContentFingerprinter.compareDocumentFingerprints(
                    txtA.simHash, txtA.tokenSignature, txtA.charCount,
                    txtOther.simHash, txtOther.tokenSignature, txtOther.charCount
                )
            )

            // 2. DOCX zip XML extraction
            val docxFile = File(tempDir, "review.docx")
            ZipOutputStream(FileOutputStream(docxFile)).use { zos ->
                zos.putNextEntry(ZipEntry("word/document.xml"))
                zos.write("<w:document><w:body><w:p><w:r><w:t>$reformattedText</w:t></w:r></w:p></w:body></w:document>".toByteArray())
                zos.closeEntry()
            }
            val extractedDocx = MediaContentFingerprinter.extractDocumentText(docxFile, "review.docx")
            assertNotNull(extractedDocx)
            val docxFp = MediaContentFingerprinter.computeDocumentFingerprintFromText(extractedDocx!!)!!
            assertNotNull(
                MediaContentFingerprinter.compareDocumentFingerprints(
                    txtA.simHash, txtA.tokenSignature, txtA.charCount,
                    docxFp.simHash, docxFp.tokenSignature, docxFp.charCount
                )
            )

            // 3. PDF uncompressed text operator extraction
            val pdfFile = File(tempDir, "review.pdf")
            val pdfRaw = "%PDF-1.4\n1 0 obj << /Length 300 >> stream\nBT ($baseText) Tj ET\nendstream\nendobj\n%%EOF"
            pdfFile.writeText(pdfRaw, Charsets.ISO_8859_1)
            val extractedPdf = MediaContentFingerprinter.extractDocumentText(pdfFile, "review.pdf", "application/pdf")
            assertNotNull(extractedPdf)
            val pdfFp = MediaContentFingerprinter.computeDocumentFingerprintFromText(extractedPdf!!)!!
            assertNotNull(
                MediaContentFingerprinter.compareDocumentFingerprints(
                    txtA.simHash, txtA.tokenSignature, txtA.charCount,
                    pdfFp.simHash, pdfFp.tokenSignature, pdfFp.charCount
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun splitFiles_rejoinsSequentiallyAndMatchesSingleArchiveSha256() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(context.cacheDir, "split_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val fullPayload = ByteArray(100_000) { idx -> ((idx * 31) % 251).toByte() }
            val fullFile = File(tempDir, "archive.zip").apply { writeBytes(fullPayload) }
            val part1 = File(tempDir, "archive.zip.001").apply { writeBytes(fullPayload.copyOfRange(0, 60_000)) }
            val part2 = File(tempDir, "archive.zip.002").apply { writeBytes(fullPayload.copyOfRange(60_000, 100_000)) }

            val fullSha = HashUtils.sha256(fullFile)
            val combinedSha = SplitFileHashHelper.computeCombinedSha256(listOf(part1, part2))
            assertEquals(fullSha, combinedSha)

            val splitPart1 = cloudFile(id = "sp1", name = "archive.zip.001", size = 60_000L, msgId = 20L, mime = "application/zip", relativePath = "Archives")
            val splitPart2 = cloudFile(id = "sp2", name = "archive.zip.002", size = 40_000L, msgId = 21L, mime = "application/zip", relativePath = "Archives")
            val wholeCopy = cloudFile(id = "whole", name = "archive_copy.zip", size = 100_000L, sha = fullSha, msgId = 22L, mime = "application/zip")

            val fpMap = mapOf(
                "sp1" to CloudFileFingerprintEntity(
                    internalId = "sp1",
                    telegramChannelId = channelId,
                    fileSize = 100_000L,
                    sha256Hash = combinedSha,
                    status = FingerprintStatus.OK.name
                )
            )
            val groups = CloudDuplicateLogic.buildExactGroups(listOf(splitPart1, splitPart2, wholeCopy), fpMap, channelId)
            assertEquals(1, groups.size)
            assertEquals(2, groups.single().items.size)
            assertTrue(groups.single().items.any { it.isSplitArchive && it.splitPartCount == 2 })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun incrementalRescan_skipsFreshCachedAndDetectsChangedMetadata() {
        val file = cloudFile(id = "f1", name = "song.mp3", size = 4_000_000L, sha = "hash_v1", mime = "audio/mpeg", msgId = 1L)
        val cached = CloudFileFingerprintEntity(
            internalId = "f1",
            telegramChannelId = channelId,
            fileSize = 4_000_000L,
            versionNumber = 1,
            sha256Hash = "hash_v1",
            fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
            status = FingerprintStatus.OK.name
        )
        assertTrue(CloudDuplicateLogic.isFingerprintFresh(file, cached))
        assertFalse(CloudDuplicateLogic.isFingerprintFresh(file.copy(fileSize = 4_000_001L), cached))
        assertFalse(CloudDuplicateLogic.isFingerprintFresh(file.copy(versionNumber = 2), cached))
        assertFalse(CloudDuplicateLogic.isFingerprintFresh(file.copy(sha256Hash = "hash_v2"), cached))
        assertFalse(CloudDuplicateLogic.isFingerprintFresh(file, cached.copy(status = FingerprintStatus.FAILED.name)))
    }

    @Test
    fun safeDeletion_neverPreSelectsSimilar_protectsLastCopy_andGuardsSharedMessageId() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val fKeep = cloudFile(id = "keep", name = "dup_keep.jpg", size = 1000L, sha = "same", msgId = 100L, uploadTs = 100L)
            val fShared = cloudFile(id = "shared", name = "dup_shared_msg.jpg", size = 1000L, sha = "same", msgId = 100L, uploadTs = 200L) // shares msgId 100L!
            val fFail = cloudFile(id = "fail", name = "dup_fail.jpg", size = 1000L, sha = "same", msgId = 200L, uploadTs = 300L)
            val fOk = cloudFile(id = "ok", name = "dup_ok.jpg", size = 1000L, sha = "same", msgId = 300L, uploadTs = 400L)
            db.cloudFileDao().upsertAll(listOf(fKeep, fShared, fFail, fOk))

            val exactGroups = CloudDuplicateLogic.buildExactGroups(listOf(fKeep, fShared, fFail, fOk), emptyMap(), channelId)
            val simGroup = CloudDuplicateGroup(
                groupId = "sim_1",
                matchKind = CloudDuplicateMatchKind.SIMILAR,
                mediaFilter = CloudDuplicateMediaFilter.PHOTOS,
                reason = "Similar photo",
                similarityPercent = 91,
                items = listOf(
                    CloudDuplicateEntry("s1", "s1", "a.jpg", "image/jpeg", 500L, 1L, channelId, 501L, mediaFilter = CloudDuplicateMediaFilter.PHOTOS),
                    CloudDuplicateEntry("s2", "s2", "b.jpg", "image/jpeg", 400L, 2L, channelId, 502L, mediaFilter = CloudDuplicateMediaFilter.PHOTOS)
                )
            )

            // 1. selectExactExtrasKeepBest never touches Similar
            val exactExtras = CloudDuplicateLogic.selectExactExtrasKeepBest(exactGroups)
            assertFalse("s1" in exactExtras)
            assertFalse("s2" in exactExtras)
            assertFalse("keep" in exactExtras) // best copy kept

            // 2. Passing EVERY id in exact group still protects the last remaining copy ("keep")
            val plan = CloudDuplicateLogic.planSafeDeletion(
                selectedEntryIds = setOf("keep", "shared", "fail", "ok"),
                allGroups = exactGroups + simGroup,
                allActiveChannelFiles = listOf(fKeep, fShared, fFail, fOk)
            )
            assertEquals(listOf("keep"), plan.protectedLastCopyIds)
            assertEquals(listOf("shared"), plan.skippedSharedMessageIds)
            assertFalse("msgId 100L is shared by kept copy and MUST NOT be deleted!", 100L in plan.unsharedMessageIdsToDelete)
            assertTrue(200L in plan.unsharedMessageIdsToDelete)
            assertTrue(300L in plan.unsharedMessageIdsToDelete)

            // 3. Partial Telegram failure: only msgId 300L succeeds; 200L fails; 100L is never sent
            val fakeGateway = FakeDeleteTdLibGateway(failingMessageIds = setOf(200L))
            val repo = StorageRepository(
                context = context,
                tdLibGateway = fakeGateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                pendingUploadDao = db.pendingUploadDao(),
                fileVersionDao = db.fileVersionDao(),
                transferRecordDao = db.transferRecordDao(),
                backupFolderDao = db.backupFolderDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                backupHistoryDao = db.backupHistoryDao(),
                settingsRepository = AppSettingsRepository(context),
                cryptoManager = KeystoreCryptoManager(context),
                contentIndexer = ContentIndexer(),
                tombstoneStore = DeletedMediaTombstoneStore(context)
            ).also { it.attachedFingerprintDao = db.cloudFileFingerprintDao() }

            val summary = repo.deleteCloudDuplicatesConfirmed(channelId, plan)

            // Verify msgId 100L was NEVER passed to deleteMessages
            assertFalse(fakeGateway.deletedMessageIds.contains(100L))
            // Only "ok" (msgId 300L) was removed after Telegram confirmation
            assertEquals(listOf("ok"), summary.deletedIds)
            assertTrue(summary.failedItems.containsKey("fail"))
            assertEquals(listOf("shared"), summary.skippedSharedMessageIds)
            assertEquals(listOf("keep"), summary.protectedLastCopyIds)

            // Confirm DB state: "ok" removed; "keep", "shared", and "fail" still exist!
            val remainingIds = db.cloudFileDao().getBackedUpFilesForChannel(channelId).map { it.internalId }.toSet()
            assertEquals(setOf("keep", "shared", "fail"), remainingIds)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration_7_8_createsCloudFileFingerprintsTable() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_7_8_test_${System.nanoTime()}.db"
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(7) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS `media_items` (`id` TEXT NOT NULL PRIMARY KEY, `thumbnailLocalPath` TEXT)")
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqlDb = helper.writableDatabase
            CloudDatabase.MIGRATION_7_8.migrate(sqlDb)
            sqlDb.query("SELECT * FROM cloud_file_fingerprints").use { cursor ->
                assertTrue(cursor.getColumnIndex("sha256Hash") >= 0)
                assertTrue(cursor.getColumnIndex("photoPHash") >= 0)
                assertTrue(cursor.getColumnIndex("videoFrameHashes") >= 0)
                assertTrue(cursor.getColumnIndex("audioChromaprint") >= 0)
                assertTrue(cursor.getColumnIndex("docSimHash") >= 0)
                assertTrue(cursor.getColumnIndex("status") >= 0)
            }
            // Also verify direct SQLite insert works
            sqlDb.execSQL("INSERT INTO cloud_file_fingerprints (internalId, telegramChannelId, fileSize) VALUES ('x1', -1001, 42)")
            sqlDb.query("SELECT COUNT(*) FROM cloud_file_fingerprints").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(0))
            }
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
    fun cloudDuplicatesScreen_displaysTabsFiltersControlsAndConfirmDialog() {
        val exactGroup = CloudDuplicateGroup(
            groupId = "exact_1",
            matchKind = CloudDuplicateMatchKind.EXACT,
            mediaFilter = CloudDuplicateMediaFilter.PHOTOS,
            reason = "Exact SHA-256 match",
            similarityPercent = 100,
            sha256Hash = "abc",
            items = listOf(
                CloudDuplicateEntry("p1", "p1", "photo_best.jpg", "image/jpeg", 2_000_000L, 1000L, channelId, 10L, width = 4000, height = 3000, mediaFilter = CloudDuplicateMediaFilter.PHOTOS),
                CloudDuplicateEntry("p2", "p2", "photo_copy.jpg", "image/jpeg", 2_000_000L, 2000L, channelId, 11L, width = 4000, height = 3000, mediaFilter = CloudDuplicateMediaFilter.PHOTOS)
            )
        )
        val simGroup = CloudDuplicateGroup(
            groupId = "sim_doc_1",
            matchKind = CloudDuplicateMatchKind.SIMILAR,
            mediaFilter = CloudDuplicateMediaFilter.DOCUMENTS,
            reason = "Similar document (normalized text)",
            similarityPercent = 89,
            items = listOf(
                CloudDuplicateEntry("d1", "d1", "report_v1.pdf", "application/pdf", 500_000L, 1000L, channelId, 20L, mediaFilter = CloudDuplicateMediaFilter.DOCUMENTS),
                CloudDuplicateEntry("d2", "d2", "report_v2.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", 450_000L, 2000L, channelId, 21L, mediaFilter = CloudDuplicateMediaFilter.DOCUMENTS)
            )
        )
        var confirmClicked = false

        composeTestRule.setContent {
            TeleVaultTheme {
                CloudDuplicatesScreen(
                    scanState = CloudDuplicateScanState(
                        phase = CloudDuplicateScanPhase.COMPLETED,
                        scannedCount = 4,
                        totalCount = 4,
                        wifiOnly = true,
                        exactGroups = listOf(exactGroup),
                        similarGroups = listOf(simGroup),
                        selectedIds = setOf("p2")
                    ),
                    cloudFiles = emptyList(),
                    onBack = {},
                    onStartScan = {},
                    onPauseScan = {},
                    onResumeScan = {},
                    onCancelScan = {},
                    onToggleWifiOnly = {},
                    onToggleSelect = {},
                    onSelectExactExtras = {},
                    onClearSelection = {},
                    onConfirmDelete = { confirmClicked = true },
                    onDismissDeleteSummary = {},
                    onOpenCloudFile = {}
                )
            }
        }

        // Exact & Similar tabs, media filter dropdown, Wi-Fi checkbox, and selection bar
        composeTestRule.onNodeWithTag("tab_exact_duplicates").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_similar_duplicates").assertIsDisplayed()
        composeTestRule.onNodeWithTag("wifi_only_scan_switch").assertIsDisplayed()
        composeTestRule.onNodeWithTag("duplicate_selection_bar").assertIsDisplayed()

        composeTestRule.onNodeWithTag("duplicate_media_filters").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("filter_photos").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_videos").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_audio").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_documents").assertIsDisplayed()
        composeTestRule.onNodeWithTag("filter_all").performClick()
        composeTestRule.waitForIdle()

        // Open delete confirmation dialog and verify count & confirm action
        composeTestRule.onNodeWithTag("delete_cloud_duplicates_button").performClick()
        composeTestRule.onNodeWithTag("confirm_delete_cloud_duplicates_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("confirm_delete_cloud_dialog_button").performClick()
        composeTestRule.waitForIdle()
        assertTrue(confirmClicked)

        // Switch to Similar tab and verify safety message
        composeTestRule.onNodeWithTag("tab_similar_duplicates").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Similar files are never auto-selected.", substring = true).assertIsDisplayed()
    }

    private class FakeDeleteTdLibGateway(
        private val failingMessageIds: Set<Long>
    ) : TdLibGateway {
        val deletedMessageIds = mutableListOf<Long>()
        override val authState: StateFlow<TelegramAuthState> = MutableStateFlow(TelegramAuthState.Ready(null))
        override val connectionStatus: StateFlow<ConnectionStatus> = MutableStateFlow(ConnectionStatus.READY)
        override val updates: Flow<TdLibUpdateEvent> = MutableSharedFlow()
        override fun initialize(credentials: TelegramApiCredentials) = Unit
        override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
        override suspend fun submitAuthCode(code: String) = Result.success(Unit)
        override suspend fun resendAuthCode() = Result.success(Unit)
        override suspend fun submitPassword(password: String) = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> = Result.success(Unit)
        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
            deletedMessageIds.addAll(messageIds)
            return if (messageIds.any { it in failingMessageIds }) {
                Result.failure(IllegalStateException("Simulated Telegram delete rejection"))
            } else {
                Result.success(Unit)
            }
        }
        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> = Result.success(emptyList())
        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> = Result.success("")
        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)
        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> = Result.failure(UnsupportedOperationException())
        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }
}
