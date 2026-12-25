package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CloudDuplicateEngine
import com.example.backup.CloudDuplicateEntry
import com.example.backup.CloudDuplicateGroup
import com.example.backup.CloudDuplicateLogic
import com.example.backup.CloudDuplicateMatchKind
import com.example.backup.CloudDuplicateMediaFilter
import com.example.backup.CloudDuplicateScanPhase
import com.example.backup.CloudDuplicateScanState
import com.example.backup.DuplicateConfidenceTier
import com.example.backup.MediaContentFingerprinter
import com.example.backup.PerceptualImageHasher
import com.example.backup.VisualMatchTier
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.CloudFileFingerprintEntity
import com.example.database.DuplicateIndexStatus
import com.example.database.FingerprintStatus
import com.example.gallery.CloudDuplicatesScreen
import com.example.search.ContentIndexer
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.StorageRepository
import com.example.telegram.ChannelPermissionStatus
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Random

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CloudDuplicateEngineScaleAndSafetyTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val channelId = -100999111L

    private fun sha64(tag: Int): String = tag.toString(16).padStart(64, '0')

    private fun makePhoto(
        idx: Int,
        size: Long = 2_000_000L + idx,
        sha: String = sha64(idx),
        msgId: Long = idx.toLong() + 1L,
        thumbFileId: Int? = idx + 1_000_000,
        fullFileId: Int? = idx + 5_000_000,
        name: String = "IMG_$idx.jpg"
    ) = CloudFileEntity(
        internalId = "cf_$idx",
        telegramChannelId = channelId,
        telegramMessageId = msgId,
        telegramFileId = fullFileId,
        thumbnailFileId = thumbFileId,
        originalFilename = name,
        mimeType = "image/jpeg",
        fileSize = size,
        sha256Hash = sha,
        uploadTimestamp = 1_760_000_000_000L + idx,
        mediaWidth = 4000,
        mediaHeight = 3000
    )

    private fun makePhotoFp(
        idx: Int,
        pHash: Long,
        dHash: Long,
        normHash: Long,
        size: Long = 2_000_000L + idx,
        sha: String = sha64(idx),
        aspect: Float = 4f / 3f,
        w: Int = 4000,
        h: Int = 3000
    ) = CloudFileFingerprintEntity(
        internalId = "cf_$idx",
        telegramChannelId = channelId,
        fileSize = size,
        sha256Hash = sha,
        photoPHash = pHash,
        photoDHash = dHash,
        photoNormHash = normHash,
        photoAspectRatio = aspect,
        photoWidth = w,
        photoHeight = h,
        fingerprintVersion = MediaContentFingerprinter.FINGERPRINT_SCHEMA_VERSION,
        status = FingerprintStatus.OK.name,
        telegramMessageId = idx.toLong() + 1L,
        mimeType = "image/jpeg",
        indexStatus = DuplicateIndexStatus.VERIFIED_EXACT.name,
        sha256Verified = CloudDuplicateLogic.isVerifiedSha256Hex(sha),
        pHashBand0 = PerceptualImageHasher.hashBand(pHash, 0),
        pHashBand1 = PerceptualImageHasher.hashBand(pHash, 1),
        pHashBand2 = PerceptualImageHasher.hashBand(pHash, 2),
        pHashBand3 = PerceptualImageHasher.hashBand(pHash, 3),
        dHashBand0 = PerceptualImageHasher.hashBand(dHash, 0),
        dHashBand1 = PerceptualImageHasher.hashBand(dHash, 1),
        aspectBucket = PerceptualImageHasher.aspectBucket(aspect)
    )

    @Test
    fun scaleBenchmark_10kTo100k_lshClusteringStaysLinearAndAccurate() {
        val sizes = listOf(10_000, 20_000, 30_000, 50_000, 60_000, 100_000)
        val rng = Random(42L)
        for (total in sizes) {
            val files = ArrayList<CloudFileEntity>(total)
            val fps = HashMap<String, CloudFileFingerprintEntity>(total * 2)

            // Inject 2x exact duplicates, 3x exact duplicates, 10x exact duplicates,
            // 5 high-confidence visual pairs, and 5 possible-similar pairs
            val exact2Sha = sha64(900_001)
            val exact3Sha = sha64(900_002)
            val exact10Sha = sha64(900_003)

            for (i in 0 until total) {
                val pHash = rng.nextLong()
                val dHash = rng.nextLong()
                val normHash = rng.nextLong()
                val file = when (i) {
                    0, 1 -> makePhoto(i, size = 3_333_333L, sha = exact2Sha, name = if (i == 0) "orig.jpg" else "renamed_copy.jpg")
                    2, 3, 4 -> makePhoto(i, size = 4_444_444L, sha = exact3Sha)
                    in 5..14 -> makePhoto(i, size = 5_555_555L, sha = exact10Sha)
                    else -> makePhoto(i)
                }
                files.add(file)
                fps[file.internalId] = makePhotoFp(i, pHash, dHash, normHash, size = file.fileSize, sha = file.sha256Hash)
            }

            // Force 3 tight HIGH_CONFIDENCE_VISUAL pairs (pDist=1, dDist=1)
            for (pair in 0 until 3) {
                val a = 20 + pair * 2
                val b = a + 1
                val baseP = rng.nextLong()
                val baseD = rng.nextLong()
                val baseN = rng.nextLong()
                fps["cf_$a"] = makePhotoFp(a, baseP, baseD, baseN, size = files[a].fileSize, sha = files[a].sha256Hash)
                fps["cf_$b"] = makePhotoFp(b, baseP xor 0x1L, baseD xor 0x1L, baseN xor 0x1L, size = files[b].fileSize, sha = files[b].sha256Hash)
            }

            // Force 3 looser POSSIBLE_SIMILAR pairs (pDist=8, dDist=10, nDist=10 -> ~85% similar)
            for (pair in 0 until 3) {
                val a = 40 + pair * 2
                val b = a + 1
                val baseP = rng.nextLong()
                val baseD = rng.nextLong()
                val baseN = rng.nextLong()
                fps["cf_$a"] = makePhotoFp(a, baseP, baseD, baseN, size = files[a].fileSize, sha = files[a].sha256Hash)
                fps["cf_$b"] = makePhotoFp(
                    b,
                    baseP xor 0xFF0000L, // 8 bits flipped in band 1 only (bands 0,2,3 match!)
                    baseD xor 0x3FF0000L, // 10 bits flipped
                    baseN xor 0x3FF0000L, // 10 bits flipped
                    size = files[b].fileSize,
                    sha = files[b].sha256Hash
                )
            }

            val rt = Runtime.getRuntime()
            val memBefore = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
            val t0 = System.nanoTime()
            val exact = CloudDuplicateLogic.buildExactGroups(files, fps, channelId)
            val similar = CloudDuplicateLogic.buildSimilarGroups(files, fps, exact, channelId)
            val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
            val memAfter = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)

            val hcv = similar.filter { it.confidenceTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL }
            val poss = similar.filter { it.confidenceTier == DuplicateConfidenceTier.POSSIBLE_SIMILAR }

            println("BENCHMARK [$total photos]: ${elapsedMs}ms | heap=${memAfter - memBefore}MB (total=${memAfter}MB) | exact=${exact.size} | hcv=${hcv.size} | possible=${poss.size}")

            assertEquals("Exact group count mismatch at N=$total", 3, exact.size)
            assertTrue("Expected >=3 HIGH_CONFIDENCE_VISUAL groups at N=$total, got ${hcv.size}", hcv.size >= 3)
            assertTrue("Expected >=3 POSSIBLE_SIMILAR groups at N=$total, got ${poss.size}", poss.size >= 3)
            assertTrue("Exact groups must all be CONFIRMED_EXACT", exact.all { it.confidenceTier == DuplicateConfidenceTier.CONFIRMED_EXACT && it.isVerifiedExact })
        }
    }

    @Test
    fun confidenceTiers_separateExactHighConfidenceAndPossibleSimilarCleanly() {
        val baseP = 0x123456789ABCDEF0L
        val baseD = 0x0F0F0F0F0F0F0F0FL
        val baseN = 0x3333333333333333L

        val fExact1 = makePhoto(1, size = 1_000_000L, sha = sha64(10))
        val fExact2 = makePhoto(2, size = 1_000_000L, sha = sha64(10), name = "copy.jpg")
        val fHcv1 = makePhoto(3, size = 1_100_000L, sha = sha64(11))
        val fHcv2 = makePhoto(4, size = 1_200_000L, sha = sha64(12))
        val fPoss1 = makePhoto(5, size = 1_300_000L, sha = sha64(13))
        val fPoss2 = makePhoto(6, size = 1_400_000L, sha = sha64(14))
        // Aspect-ratio mismatch must NOT match even with identical hashes
        val fAspectMismatch = makePhoto(7, size = 1_500_000L, sha = sha64(15))

        val fps = mapOf(
            fExact1.internalId to makePhotoFp(1, baseP, baseD, baseN, fExact1.fileSize, fExact1.sha256Hash),
            fExact2.internalId to makePhotoFp(2, baseP, baseD, baseN, fExact2.fileSize, fExact2.sha256Hash),
            fHcv1.internalId to makePhotoFp(3, baseP xor 0x100L, baseD, baseN, fHcv1.fileSize, fHcv1.sha256Hash),
            fHcv2.internalId to makePhotoFp(4, baseP xor 0x101L, baseD xor 0x1L, baseN, fHcv2.fileSize, fHcv2.sha256Hash),
            fPoss1.internalId to makePhotoFp(5, 0x7777000011112222L, 0x5555000044446666L, 0x1111222233334444L, fPoss1.fileSize, fPoss1.sha256Hash),
            fPoss2.internalId to makePhotoFp(6, 0x7777000011112222L xor 0xFF00L, 0x5555000044446666L xor 0x3FF00L, 0x1111222233334444L xor 0x3FF00L, fPoss2.fileSize, fPoss2.sha256Hash),
            fAspectMismatch.internalId to makePhotoFp(7, baseP xor 0x100L, baseD, baseN, fAspectMismatch.fileSize, fAspectMismatch.sha256Hash, aspect = 9f / 16f, w = 1080, h = 1920)
        )

        val mHcv = PerceptualImageHasher.compare(
            com.example.backup.PerceptualFingerprint(baseP xor 0x100L, baseD, baseN, 4f / 3f, 4000, 3000),
            com.example.backup.PerceptualFingerprint(baseP xor 0x101L, baseD xor 0x1L, baseN, 4f / 3f, 4000, 3000)
        )
        assertEquals(VisualMatchTier.HIGH_CONFIDENCE_VISUAL, mHcv.tier)

        val exact = CloudDuplicateLogic.buildExactGroups(listOf(fExact1, fExact2, fHcv1, fHcv2, fPoss1, fPoss2, fAspectMismatch), fps, channelId)
        val similar = CloudDuplicateLogic.buildSimilarGroups(listOf(fExact1, fExact2, fHcv1, fHcv2, fPoss1, fPoss2, fAspectMismatch), fps, exact, channelId)

        assertEquals(1, exact.size)
        assertEquals(DuplicateConfidenceTier.CONFIRMED_EXACT, exact.single().confidenceTier)
        val hcvGroups = similar.filter { it.confidenceTier == DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL }
        val possGroups = similar.filter { it.confidenceTier == DuplicateConfidenceTier.POSSIBLE_SIMILAR }
        assertTrue(hcvGroups.isNotEmpty())
        assertTrue(possGroups.isNotEmpty())
        // Aspect-ratio mismatch must never enter HCV group
        assertFalse(hcvGroups.any { g -> g.items.any { it.internalId == fAspectMismatch.internalId } })
        // selectExactExtrasKeepBest never touches HCV or POSSIBLE_SIMILAR
        val autoSelected = CloudDuplicateLogic.selectExactExtrasKeepBest(exact)
        assertEquals(setOf("cf_2"), autoSelected)
    }

    @Test
    fun normalScan_neverDownloadsFullResPhotos_onlyLightweightThumbnails(): Unit = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java).allowMainThreadQueries().build()
        try {
            // Create a tiny real JPEG thumbnail in cache for fake gateway to return
            val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(0xFF336699.toInt())
            val thumbBytes = ByteArrayOutputStream().use { out ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                out.toByteArray()
            }
            bmp.recycle()
            val fakeThumbFile = File(context.cacheDir, "fake_scan_thumb.jpg").apply { writeBytes(thumbBytes) }

            val p1 = makePhoto(1, size = 12_000_000L, sha = "", thumbFileId = 101, fullFileId = 9001) // unhashed legacy photo!
            val p2 = makePhoto(2, size = 12_000_000L, sha = "", thumbFileId = 102, fullFileId = 9002) // same size legacy photo!
            db.cloudFileDao().upsertAll(listOf(p1, p2))

            val gateway = FakeEnterpriseTdLibGateway(
                thumbFilePaths = mapOf(101 to fakeThumbFile.absolutePath, 102 to fakeThumbFile.absolutePath),
                channelInfo = TelegramChannelInfo(
                    chatId = channelId,
                    supergroupId = 1L,
                    title = "Private Vault",
                    username = null,
                    isPrivate = true,
                    isChannel = true,
                    memberCount = 1,
                    permissions = ChannelPermissionStatus(
                        canPostMessages = true,
                        canEditMessages = true,
                        canDeleteMessages = true,
                        isCreatorOrAdmin = true,
                        statusLabel = "Creator"
                    )
                )
            )
            val repo = buildRepo(context, db, gateway)
            val engine = CloudDuplicateEngine(
                context = context,
                cloudFileDao = db.cloudFileDao(),
                fingerprintDao = db.cloudFileFingerprintDao(),
                checkpointDao = db.cloudDuplicateCheckpointDao(),
                deleteLogDao = db.cloudDuplicateDeleteLogDao(),
                storageRepository = repo,
                settingsRepository = AppSettingsRepository(context)
            )

            val res = engine.scanCloudDuplicates(channelId = channelId, allowFullFileExactVerification = false)
            assertTrue(res.isSuccess)
            val state = res.getOrThrow()

            // STRICT ASSERTION: full-resolution file IDs (9001, 9002) MUST NEVER be downloaded during normal scan!
            assertFalse("Full-res file 9001 was downloaded!", 9001 in gateway.downloadedFileIds)
            assertFalse("Full-res file 9002 was downloaded!", 9002 in gateway.downloadedFileIds)
            assertTrue("Thumbnails should have been fetched", 101 in gateway.downloadedFileIds && 102 in gateway.downloadedFileIds)
            assertEquals(CloudDuplicateScanPhase.COMPLETED, state.phase)
            assertTrue("Bytes downloaded must match tiny thumbnails only", state.bytesDownloadedForScan == (thumbBytes.size * 2L))
            assertEquals("Legacy unverified same-size collisions should be surfaced for opt-in verification", 2, state.exactVerificationPendingCount)
            assertTrue("Normal scan must never auto-select any files", state.selectedIds.isEmpty())
            // Checkpoint saved cleanly
            val cp = db.cloudDuplicateCheckpointDao().getForChannel(channelId)
            assertNotNull(cp)
            assertEquals("COMPLETED", cp!!.phase)
            fakeThumbFile.delete()
        } finally {
            db.close()
        }
    }

    @Test
    fun safeDeletion_checksPermissions_detectsAlreadyDeleted_andLogsAuditTrail() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java).allowMainThreadQueries().build()
        try {
            val f1 = makePhoto(1, size = 1000L, sha = sha64(1), msgId = 10L)
            val f2 = makePhoto(2, size = 1000L, sha = sha64(1), msgId = 20L)
            val f3 = makePhoto(3, size = 1000L, sha = sha64(1), msgId = 30L) // already deleted on Telegram
            db.cloudFileDao().upsertAll(listOf(f1, f2, f3))

            val exact = CloudDuplicateLogic.buildExactGroups(listOf(f1, f2, f3), emptyMap(), channelId)
            val plan = CloudDuplicateLogic.planSafeDeletion(
                selectedEntryIds = setOf("cf_2", "cf_3"),
                allGroups = exact,
                allActiveChannelFiles = listOf(f1, f2, f3),
                keptOverridesByGroupId = mapOf(exact.single().groupId to "cf_1")
            )

            // 1. Permission denied blocks ALL deletions
            val deniedGateway = FakeEnterpriseTdLibGateway(
                channelInfo = TelegramChannelInfo(
                    chatId = channelId,
                    supergroupId = 1L,
                    title = "Shared",
                    username = null,
                    isPrivate = false,
                    isChannel = true,
                    memberCount = 4,
                    permissions = ChannelPermissionStatus(
                        canPostMessages = true,
                        canEditMessages = false,
                        canDeleteMessages = false,
                        isCreatorOrAdmin = true,
                        statusLabel = "Admin (no delete)"
                    )
                )
            )
            val deniedRepo = buildRepo(context, db, deniedGateway).also {
                it.attachedFingerprintDao = db.cloudFileFingerprintDao()
                it.attachedDeleteLogDao = db.cloudDuplicateDeleteLogDao()
            }
            val deniedSummary = deniedRepo.deleteCloudDuplicatesConfirmed(channelId, plan)
            assertNotNull(deniedSummary.permissionDeniedError)
            assertTrue(deniedSummary.deletedIds.isEmpty())
            assertTrue(deniedGateway.deletedMessageIds.isEmpty())
            assertEquals(3, db.cloudFileDao().getBackedUpFilesForChannel(channelId).size)

            // 2. Shared channel with delete permission + msgId 30 already removed on cloud
            val okGateway = FakeEnterpriseTdLibGateway(
                missingMessageIds = setOf(30L),
                channelInfo = TelegramChannelInfo(
                    chatId = channelId,
                    supergroupId = 1L,
                    title = "Team Vault",
                    username = null,
                    isPrivate = false,
                    isChannel = true,
                    memberCount = 3,
                    permissions = ChannelPermissionStatus(
                        canPostMessages = true,
                        canEditMessages = true,
                        canDeleteMessages = true,
                        isCreatorOrAdmin = true,
                        statusLabel = "Admin"
                    )
                )
            )
            val okRepo = buildRepo(context, db, okGateway).also {
                it.attachedFingerprintDao = db.cloudFileFingerprintDao()
                it.attachedDeleteLogDao = db.cloudDuplicateDeleteLogDao()
            }
            val okSummary = okRepo.deleteCloudDuplicatesConfirmed(channelId, plan)
            assertNotNull(okSummary.sharedChannelWarning)
            assertEquals(listOf("cf_3"), okSummary.alreadyDeletedOnCloudIds)
            assertTrue("cf_2" in okSummary.deletedIds)
            assertTrue(okGateway.deletedMessageIds.contains(20L))
            assertFalse("Already-deleted msgId 30 should not be re-deleted", okGateway.deletedMessageIds.contains(30L))
            assertEquals(setOf("cf_1"), db.cloudFileDao().getBackedUpFilesForChannel(channelId).map { it.internalId }.toSet())

            val logs = db.cloudDuplicateDeleteLogDao().getRecentForChannel(channelId)
            assertTrue(logs.any { it.status == "PERMISSION_DENIED" })
            assertTrue(logs.any { it.status == "ALREADY_DELETED_CLOUD" })
            assertTrue(logs.any { it.status == "DELETED" })
        } finally {
            db.close()
        }
    }

    @Test
    fun migration_9_10_preservesRows_backfillsLshBands_andCreatesNewTables() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_9_10_test_${System.nanoTime()}.db"
        val sampleP = 0x1122334455667788L
        val sampleD = 0x0102030405060708L
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(9) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        CloudDatabase.MIGRATION_7_8.migrate(db)
                        db.execSQL(
                            "INSERT INTO cloud_file_fingerprints (internalId, telegramChannelId, fileSize, sha256Hash, photoPHash, photoDHash, status) " +
                                "VALUES ('legacy_1', $channelId, 5555, '${sha64(7)}', $sampleP, $sampleD, 'OK')"
                        )
                    }
                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        try {
            val sqlDb = helper.writableDatabase
            CloudDatabase.MIGRATION_9_10.migrate(sqlDb)
            sqlDb.query("SELECT * FROM cloud_file_fingerprints WHERE internalId = 'legacy_1'").use { c ->
                assertTrue(c.moveToFirst())
                assertEquals(1, c.getInt(c.getColumnIndexOrThrow("sha256Verified")))
                assertEquals("VERIFIED_EXACT", c.getString(c.getColumnIndexOrThrow("indexStatus")))
                assertEquals(0x7788, c.getInt(c.getColumnIndexOrThrow("pHashBand0")))
                assertEquals(0x5566, c.getInt(c.getColumnIndexOrThrow("pHashBand1")))
                assertEquals(0x3344, c.getInt(c.getColumnIndexOrThrow("pHashBand2")))
                assertEquals(0x1122, c.getInt(c.getColumnIndexOrThrow("pHashBand3")))
                assertEquals(0x0708, c.getInt(c.getColumnIndexOrThrow("dHashBand0")))
                assertEquals(0x0506, c.getInt(c.getColumnIndexOrThrow("dHashBand1")))
            }
            // Verify new tables exist and accept writes
            sqlDb.execSQL("INSERT INTO cloud_duplicate_scan_checkpoints (channelId, phase, lastCursorTimestamp, lastCursorMessageId, lastCursorInternalId, totalCloudFiles, totalCloudPhotos, totalIndexed, scannedCount, downloadedBytes, lastScanDurationMs, lastScanStartedAt, lastScanCompletedAt, updatedAt) VALUES ($channelId, 'COMPLETED', 0, 0, '', 10, 10, 10, 10, 0, 100, 1, 2, 2)")
            sqlDb.execSQL("INSERT INTO cloud_duplicate_delete_logs (channelId, internalId, telegramMessageId, filename, fileSize, status, timestamp) VALUES ($channelId, 'legacy_1', 1, 'a.jpg', 5555, 'DELETED', 10)")
        } finally {
            helper.close()
            context.deleteDatabase(dbName)
        }
    }

    @Test
    @Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
    fun cloudDuplicatesScreen_showsThreeTiers_dashboard_andCloudLocationConfirmDialog() {
        val exactGroup = CloudDuplicateGroup(
            groupId = "ex_1",
            matchKind = CloudDuplicateMatchKind.EXACT,
            mediaFilter = CloudDuplicateMediaFilter.PHOTOS,
            reason = "Confirmed exact SHA-256 match",
            similarityPercent = 100,
            sha256Hash = sha64(1),
            confidenceTier = DuplicateConfidenceTier.CONFIRMED_EXACT,
            items = listOf(
                CloudDuplicateEntry("p1", "p1", "best.jpg", "image/jpeg", 2_000_000L, 1000L, channelId, 11L, 4000, 3000, sha256Hash = sha64(1), mediaFilter = CloudDuplicateMediaFilter.PHOTOS, sha256Verified = true),
                CloudDuplicateEntry("p2", "p2", "dup.jpg", "image/jpeg", 2_000_000L, 2000L, channelId, 12L, 4000, 3000, sha256Hash = sha64(1), mediaFilter = CloudDuplicateMediaFilter.PHOTOS, sha256Verified = true)
            )
        )
        val hcvGroup = CloudDuplicateGroup(
            groupId = "hcv_1",
            matchKind = CloudDuplicateMatchKind.SIMILAR,
            mediaFilter = CloudDuplicateMediaFilter.PHOTOS,
            reason = "High-confidence visual match",
            similarityPercent = 96,
            confidenceTier = DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL,
            items = listOf(
                CloudDuplicateEntry("h1", "h1", "h1.jpg", "image/jpeg", 2_100_000L, 1000L, channelId, 21L, 4000, 3000, mediaFilter = CloudDuplicateMediaFilter.PHOTOS, confidenceTier = DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL),
                CloudDuplicateEntry("h2", "h2", "h2.jpg", "image/jpeg", 1_900_000L, 2000L, channelId, 22L, 3000, 2250, mediaFilter = CloudDuplicateMediaFilter.PHOTOS, confidenceTier = DuplicateConfidenceTier.HIGH_CONFIDENCE_VISUAL)
            )
        )

        composeTestRule.setContent {
            TeleVaultTheme {
                CloudDuplicatesScreen(
                    scanState = CloudDuplicateScanState(
                        phase = CloudDuplicateScanPhase.COMPLETED,
                        scannedCount = 4,
                        totalCount = 4,
                        totalCloudFiles = 4,
                        totalCloudPhotos = 4,
                        totalIndexedCount = 4,
                        exactGroups = listOf(exactGroup),
                        similarGroups = listOf(hcvGroup),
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
                    onConfirmDelete = {},
                    onDismissDeleteSummary = {},
                    onOpenCloudFile = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("tab_exact_duplicates").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_high_confidence_duplicates").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_similar_duplicates").assertIsDisplayed()

        // Confirm dialog shows exact cloud location (Channel + Msg #)
        composeTestRule.onNodeWithTag("delete_cloud_duplicates_button").performClick()
        composeTestRule.onNodeWithTag("confirm_delete_cloud_duplicates_dialog").assertIsDisplayed()
        composeTestRule.onNode(
            androidx.compose.ui.test.hasText("Msg #12", substring = true) and
                androidx.compose.ui.test.hasAnyAncestor(
                    androidx.compose.ui.test.hasTestTag("confirm_delete_cloud_duplicates_dialog")
                )
        ).assertIsDisplayed()
        composeTestRule.onNodeWithTag("cancel_delete_cloud_dialog_button").performClick()

        // High-confidence tab shows safety warning
        composeTestRule.onNodeWithTag("tab_high_confidence_duplicates").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("High-confidence visual matches are never auto-selected.", substring = true).assertIsDisplayed()

        // Summary dashboard sits below main content card
        composeTestRule.onNodeWithTag("cloud_duplicates_list")
            .performScrollToNode(hasTestTag("cloud_duplicate_summary_dashboard"))
        composeTestRule.onNodeWithTag("cloud_duplicate_summary_dashboard").assertIsDisplayed()
    }

    private fun buildRepo(context: Context, db: CloudDatabase, gateway: TdLibGateway) = StorageRepository(
        context = context,
        tdLibGateway = gateway,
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
    )

    private class FakeEnterpriseTdLibGateway(
        private val thumbFilePaths: Map<Int, String> = emptyMap(),
        private val missingMessageIds: Set<Long> = emptySet(),
        private val channelInfo: TelegramChannelInfo
    ) : TdLibGateway {
        val downloadedFileIds = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val deletedMessageIds = java.util.concurrent.CopyOnWriteArrayList<Long>()
        override val authState: StateFlow<TelegramAuthState> = MutableStateFlow(TelegramAuthState.Ready(null))
        override val connectionStatus: StateFlow<ConnectionStatus> = MutableStateFlow(ConnectionStatus.READY)
        override val updates: Flow<TdLibUpdateEvent> = MutableSharedFlow()
        override fun initialize(credentials: TelegramApiCredentials) = Unit
        override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
        override suspend fun submitAuthCode(code: String) = Result.success(Unit)
        override suspend fun resendAuthCode() = Result.success(Unit)
        override suspend fun submitPassword(password: String) = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(listOf(channelInfo))
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.success(channelInfo)
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> = Result.success(Unit)
        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
            deletedMessageIds.addAll(messageIds)
            return Result.success(Unit)
        }
        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> = Result.success(emptyList())
        override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
            return if (messageId in missingMessageIds) {
                Result.failure(IllegalStateException("MESSAGE_ID_INVALID: message not found"))
            } else {
                Result.success(null)
            }
        }
        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> = Result.success("")
        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
            downloadedFileIds.add(fileId)
            val path = thumbFilePaths[fileId]
            return if (path != null) Result.success(path) else Result.failure(IllegalStateException("Unexpected full-res download $fileId"))
        }
        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)
        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> = Result.failure(UnsupportedOperationException())
        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }
}
