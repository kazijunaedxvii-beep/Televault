package com.example

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.CloudFileCategory
import com.example.core.util.CloudFileClassifier
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.gallery.HomeStorageCategory
import com.example.gallery.HomeStorageChartCalculator
import com.example.search.ContentIndexer
import com.example.share.SharedMediaImportManager
import com.example.share.SharedMediaMetadataExtractor
import com.example.storage.CloudOperationsRepository
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.StorageRepository
import com.example.storage.TransferMetadataHelper
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TransferPipelineIntegrityTest {

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var cryptoManager: KeystoreCryptoManager
    private lateinit var settingsRepo: AppSettingsRepository
    private lateinit var tombstoneStore: DeletedMediaTombstoneStore
    private lateinit var tempDir: File

    private class FakeTransferTdLibGateway(
        private val downloadStageDir: File
    ) : TdLibGateway {
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

        private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 16)
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        private val msgIdCounter = AtomicLong(1000L)
        private val fileIdCounter = AtomicInteger(500)

        val uploadedRecords = CopyOnWriteArrayList<TelegramMessageRecord>()
        val expiredFileIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        val downloadablePayloads = ConcurrentHashMap<Int, ByteArray>()
        val freshMessageOverrides = ConcurrentHashMap<Pair<Long, Long>, TelegramMessageRecord>()
        @Volatile var failUploadsWith: Throwable? = null

        fun setConnectionStatus(status: ConnectionStatus) {
            _connectionStatus.value = status
        }

        override fun initialize(credentials: TelegramApiCredentials) {}
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())

        override suspend fun uploadDocumentMessage(
            chatId: Long,
            localFilePath: String,
            thumbnailPath: String?,
            caption: String
        ): Result<TelegramMessageRecord> {
            failUploadsWith?.let { return Result.failure(it) }
            val localFile = File(localFilePath)
            val msgId = msgIdCounter.incrementAndGet()
            val fileId = fileIdCounter.incrementAndGet()
            val bytes = localFile.readBytes()
            downloadablePayloads[fileId] = bytes
            val record = TelegramMessageRecord(
                messageId = msgId,
                chatId = chatId,
                dateEpochSeconds = System.currentTimeMillis() / 1000L,
                caption = caption,
                fileId = fileId,
                remoteFileId = "remote_$fileId",
                fileName = localFile.name,
                mimeType = "application/octet-stream",
                fileSize = bytes.size.toLong(),
                thumbnailFileId = null,
                thumbnailRemoteFileId = null
            )
            uploadedRecords.add(record)
            return Result.success(record)
        }

        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> =
            Result.failure(UnsupportedOperationException())

        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> =
            Result.success(Unit)

        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> =
            Result.success(emptyList())

        override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
            return Result.success(freshMessageOverrides[chatId to messageId])
        }

        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> =
            Result.success("https://t.me/c/${kotlin.math.abs(chatId)}/$messageId")

        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
            if (fileId in expiredFileIds) {
                return Result.failure(IllegalStateException("File reference expired"))
            }
            val payload = downloadablePayloads[fileId]
                ?: return Result.failure(IOException("Missing remote payload for fileId=$fileId"))
            downloadStageDir.mkdirs()
            val outFile = File(downloadStageDir, "td_$fileId.bin")
            outFile.writeBytes(payload)
            return Result.success(outFile.absolutePath)
        }

        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> {
            val freshId = remoteFileId.removePrefix("remote_").toIntOrNull()
                ?: return Result.failure(IOException("Unknown remoteFileId=$remoteFileId"))
            return Result.success(freshId)
        }

        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val netCaps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(netCaps).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, netCaps)

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        Shadows.shadowOf(am).setMemoryInfo(
            android.app.ActivityManager.MemoryInfo().apply {
                lowMemory = false
                availMem = 512L * 1024L * 1024L
                totalMem = 2048L * 1024L * 1024L
            }
        )

        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cryptoManager = KeystoreCryptoManager(context)
        settingsRepo = AppSettingsRepository(context)
        tombstoneStore = DeletedMediaTombstoneStore(context)
        tempDir = Files.createTempDirectory("televault_pipeline_test").toFile()
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
        File(context.filesDir, "shared_imports").deleteRecursively()
        File(context.filesDir, "vault_thumbs").deleteRecursively()
        File(context.filesDir, "vault_offline").deleteRecursively()
        File(context.cacheDir, "vault_media_cache").deleteRecursively()
    }

    private fun buildStorageRepo(gateway: TdLibGateway): StorageRepository = StorageRepository(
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
        settingsRepository = settingsRepo,
        cryptoManager = cryptoManager,
        contentIndexer = ContentIndexer(),
        tombstoneStore = tombstoneStore
    )

    private fun buildCloudOpsRepo(gateway: TdLibGateway, storageRepo: StorageRepository): CloudOperationsRepository =
        CloudOperationsRepository(
            context = context,
            tdLibGateway = gateway,
            cloudFileDao = db.cloudFileDao(),
            fileVersionDao = db.fileVersionDao(),
            pendingUploadDao = db.pendingUploadDao(),
            transferRecordDao = db.transferRecordDao(),
            settingsRepository = settingsRepo,
            storageRepository = storageRepo,
            cryptoManager = cryptoManager,
            contentIndexer = ContentIndexer(),
            tombstoneStore = tombstoneStore
        )

    private fun createSourceFile(name: String, content: ByteArray): File {
        return File(tempDir, name).apply { writeBytes(content) }
    }

    private fun createValidJpegBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        return try {
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    bitmap.setPixel(x, y, if (x < 8) Color.rgb(220, 40, 40) else Color.rgb(40, 90, 220))
                }
            }
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)) { "Failed to encode test JPEG" }
                out.toByteArray()
            }
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun cloudFileEntity_isCloudBackedUp_enforcesVerifiedChannelMessageAndSyncedStatus() {
        val synced = CloudFileEntity(
            internalId = "id_synced",
            telegramChannelId = -100111L,
            telegramMessageId = 42L,
            telegramFileId = 7,
            originalFilename = "doc.pdf",
            mimeType = "application/pdf",
            fileSize = 512L,
            sha256Hash = "abc",
            uploadTimestamp = 1000L,
            syncStatus = SyncStatus.SYNCED.name
        )
        assertTrue(synced.isCloudBackedUp)
        assertFalse(synced.copy(telegramChannelId = 0L).isCloudBackedUp)
        assertFalse(synced.copy(telegramMessageId = 0L).isCloudBackedUp)
        assertFalse(synced.copy(syncStatus = SyncStatus.PENDING.name).isCloudBackedUp)
        assertFalse(synced.copy(syncStatus = SyncStatus.FAILED.name).isCloudBackedUp)
        assertFalse(synced.copy(isDeleted = true).isCloudBackedUp)
    }

    @Test
    fun findBackedUpBySha256_ignoresLocalPlaceholders_allowingRealCloudUpload() = runBlocking {
        val channelId = -100222L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)
        settingsRepo.setAutoBackupEnabled(false)

        val localFile = createSourceFile("notes.md", "# TeleVault Notes\nVerified upload".toByteArray())
        val sha = HashUtils.sha256(localFile)

        // Insert a stale local-only placeholder (no telegramMessageId, status PENDING)
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "local_placeholder",
                telegramChannelId = 0L,
                telegramMessageId = 0L,
                originalFilename = "notes.md",
                mimeType = "text/markdown",
                fileSize = localFile.length(),
                sha256Hash = sha,
                uploadTimestamp = System.currentTimeMillis(),
                localCachedPath = localFile.absolutePath,
                syncStatus = SyncStatus.PENDING.name
            )
        )

        // Strict backed-up lookup must ignore local-only placeholders
        assertNull(db.cloudFileDao().findBackedUpBySha256AnyChannel(sha))
        assertNull(db.cloudFileDao().findBackedUpBySha256(channelId, sha))

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway)
        val queueRes = storageRepo.enqueueLocalCloudFileForUpload("local_placeholder")
        assertTrue(queueRes.isSuccess)
        assertEquals(1, gateway.uploadedRecords.size)

        val updated = db.cloudFileDao().getFileById("local_placeholder")
        assertNotNull(updated)
        assertTrue(updated!!.isCloudBackedUp)
        assertEquals(channelId, updated.telegramChannelId)
        assertTrue(updated.telegramMessageId > 0L)
        assertNotNull(db.cloudFileDao().findBackedUpBySha256AnyChannel(sha))
    }

    @Test
    fun explicitShareWithAutoBackupOff_uploadsAndUpdatesOverviewAndAllFourCategories(): Unit = runBlocking {
        val channelId = -100333L
        settingsRepo.setSelectedChannel(channelId, "Cloud Channel", verified = true)
        settingsRepo.setAutoBackupEnabled(false)
        settingsRepo.setAutoVideoBackupEnabled(false)

        val photo = createSourceFile(
            "trip.jpg",
            createValidJpegBytes()
        )
        val video = createSourceFile(
            "clip.mp4",
            byteArrayOf(0, 0, 0, 0x18, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        )
        val markdown = createSourceFile("readme.md", "# Release Notes\nAll fixed".toByteArray())
        val jsonDoc = createSourceFile("config.json", """{"ok":true}""".toByteArray())
        val archive = createSourceFile(
            "bundle.zip",
            byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00, 0x00, 0x00)
        )

        val uris = arrayListOf(photo, video, markdown, jsonDoc, archive).map { Uri.fromFile(it) }
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            clipData = ClipData.newUri(context.contentResolver, "share", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
        }

        val importManager = SharedMediaImportManager(
            context = context,
            cloudFileDao = db.cloudFileDao(),
            pendingUploadDao = db.pendingUploadDao(),
            transferRecordDao = db.transferRecordDao(),
            settingsRepository = settingsRepo,
            metadataExtractor = SharedMediaMetadataExtractor(ContentIndexer())
        )
        val importRes = importManager.importFromIntent(intent)
        assertEquals(5, importRes.importedCount)
        assertEquals(5, importRes.queuedForUploadCount)

        // Before upload finishes, Overview & all 4 cloud-backed-up category lists must NOT include un-uploaded shares
        val preChart = HomeStorageChartCalculator.compute(db.cloudFileDao().getAllFilesForChannel(channelId))
        assertTrue(preChart.isEmpty)
        assertEquals(0, preChart.totalFiles)

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway)
        val drainRes = storageRepo.processPendingUploads()
        assertTrue(drainRes.isSuccess)
        assertEquals(5, drainRes.getOrThrow())
        assertEquals(5, gateway.uploadedRecords.size)
        assertTrue(db.pendingUploadDao().getActionableUploads().isEmpty())

        val transfers = db.transferRecordDao().getAllTransfers()
        assertEquals(5, transfers.size)
        assertTrue(transfers.all { it.direction == TransferDirection.UPLOAD.name && it.status == TransferStatus.COMPLETED.name })

        val channelFiles = db.cloudFileDao().getAllFilesForChannel(channelId)
        assertEquals(5, channelFiles.size)
        assertTrue(channelFiles.all { it.isCloudBackedUp })

        // Verify unified classification & immediate reactive update across Overview + all 4 category screens
        assertEquals(CloudFileCategory.DOCUMENT, CloudFileClassifier.classifyMeta("text/markdown", "readme.md"))
        assertEquals(CloudFileCategory.DOCUMENT, CloudFileClassifier.classifyMeta("application/json", "config.json"))
        assertEquals(CloudFileCategory.ARCHIVE, CloudFileClassifier.classifyMeta("application/zip", "bundle.zip"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension("text/markdown", "readme.md"))
        assertTrue(CloudHiddenFilter.isDocumentMimeOrExtension("application/json", "config.json"))

        val postChart = HomeStorageChartCalculator.compute(channelFiles)
        assertFalse(postChart.isEmpty)
        assertEquals(5, postChart.totalFiles)
        assertEquals(1, HomeStorageChartCalculator.filterCloudBackedUpCategory(channelFiles, HomeStorageCategory.PHOTOS).size)
        assertEquals(1, HomeStorageChartCalculator.filterCloudBackedUpCategory(channelFiles, HomeStorageCategory.VIDEOS).size)
        assertEquals(2, HomeStorageChartCalculator.filterCloudBackedUpCategory(channelFiles, HomeStorageCategory.DOCUMENTS).size)
        assertEquals(1, HomeStorageChartCalculator.filterCloudBackedUpCategory(channelFiles, HomeStorageCategory.OTHERS).size)
    }

    @Test
    fun offlineTransfers_transitionToWaitingForNetwork_andAutoResumeOnReconnect(): Unit = runBlocking {
        val channelId = -100444L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)
        settingsRepo.setAutoBackupEnabled(false)

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway)

        // Stage one upload and one backed-up file for offline download
        val src = createSourceFile("report.pdf", "%PDF-1.7\nQuarterly metrics".toByteArray())
        val uploadId = "up_offline_1"
        db.pendingUploadDao().upsert(
            com.example.database.PendingUploadEntity(
                uploadId = uploadId,
                sourceUri = Uri.fromFile(src).toString(),
                stagedFilePath = src.absolutePath,
                originalFilename = "report.pdf",
                mimeType = "application/pdf",
                fileSize = src.length(),
                sha256Hash = HashUtils.sha256(src),
                status = SyncStatus.PENDING.name
            )
        )
        db.transferRecordDao().upsert(
            TransferRecordEntity(
                transferId = "up_$uploadId",
                fileInternalId = uploadId,
                fileName = "report.pdf",
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = src.length(),
                status = TransferStatus.PENDING.name,
                source = TransferMetadataHelper.SOURCE_SHARE_SHEET
            )
        )

        val dlPayload = "Cloud download payload bytes".toByteArray()
        gateway.downloadablePayloads[777] = dlPayload
        val cloudEntity = CloudFileEntity(
            internalId = "dl_offline_1",
            telegramChannelId = channelId,
            telegramMessageId = 99L,
            telegramFileId = 777,
            telegramRemoteFileId = "remote_777",
            originalFilename = "manual.txt",
            mimeType = "text/plain",
            fileSize = dlPayload.size.toLong(),
            sha256Hash = HashUtils.sha256(createSourceFile("manual_expected.txt", dlPayload)),
            uploadTimestamp = System.currentTimeMillis(),
            syncStatus = SyncStatus.SYNCED.name
        )
        db.cloudFileDao().upsert(cloudEntity)
        db.transferRecordDao().upsert(
            TransferRecordEntity(
                transferId = "dl_dl_offline_1",
                fileInternalId = "dl_offline_1",
                fileName = "manual.txt",
                mimeType = "text/plain",
                direction = TransferDirection.DOWNLOAD.name,
                totalBytes = dlPayload.size.toLong(),
                status = TransferStatus.PENDING.name,
                source = TransferMetadataHelper.SOURCE_CLOUD,
                destination = "Offline & Downloads/TeleVault",
                category = "DOCUMENT",
                isKeepOffline = true
            )
        )

        // Go offline before draining queues
        gateway.setConnectionStatus(ConnectionStatus.WAITING_FOR_NETWORK)
        storageRepo.processPendingUploads()
        storageRepo.processPendingDownloads()

        assertEquals(TransferStatus.WAITING_FOR_NETWORK.name, db.transferRecordDao().findById("up_$uploadId")?.status)
        assertEquals(TransferStatus.WAITING_FOR_NETWORK.name, db.transferRecordDao().findById("dl_dl_offline_1")?.status)

        // Restore connectivity -> resumeNetworkWaitingTransfers + drain should finish both
        gateway.setConnectionStatus(ConnectionStatus.READY)
        val (hasUp, hasDown) = storageRepo.resumeNetworkWaitingTransfers()
        assertTrue(hasUp)
        assertTrue(hasDown)

        storageRepo.processPendingUploads()
        storageRepo.processPendingDownloads()

        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("up_$uploadId")?.status)
        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("dl_dl_offline_1")?.status)
        val uploadedCloud = db.cloudFileDao().getAllFilesForChannel(channelId).firstOrNull { it.originalFilename == "report.pdf" }
        assertNotNull(uploadedCloud)
        assertTrue(uploadedCloud!!.isCloudBackedUp)
    }

    @Test
    fun download_refreshesExpiringRemoteFileId_andBlocksUnBackedUpDownloads(): Unit = runBlocking {
        val channelId = -100555L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway)
        val opsRepo = buildCloudOpsRepo(gateway, storageRepo)

        // 1. Un-backed-up item cannot be downloaded, pinned, deleted locally, or linked
        val localFile = createSourceFile("draft.pdf", "%PDF-1.7\nLocal draft".toByteArray())
        val unbackedEntity = CloudFileEntity(
            internalId = "unbacked_1",
            telegramChannelId = 0L,
            telegramMessageId = 0L,
            originalFilename = "draft.pdf",
            mimeType = "application/pdf",
            fileSize = localFile.length(),
            sha256Hash = HashUtils.sha256(localFile),
            uploadTimestamp = System.currentTimeMillis(),
            localCachedPath = localFile.absolutePath,
            syncStatus = SyncStatus.PENDING.name
        )
        db.cloudFileDao().upsert(unbackedEntity)

        val dlBlocked = storageRepo.downloadFile("unbacked_1", pinOffline = true)
        assertTrue(dlBlocked.isFailure)
        val pinBlocked = storageRepo.toggleOfflinePin("unbacked_1")
        assertTrue(pinBlocked.isFailure)
        val removeBlocked = opsRepo.removeLocalCopyOnly("unbacked_1")
        assertTrue(removeBlocked.isFailure)
        assertTrue("Local file must stay intact when not backed up", localFile.exists())
        val linkBlocked = opsRepo.getTelegramShareLink("unbacked_1")
        assertTrue(linkBlocked.isFailure)

        // 2. Backed-up item with expired fileId=888 refreshes to fresh fileId=889 via getMessageFresh
        val freshBytes = "Verified refreshed bytes from Telegram".toByteArray()
        val expectedSha = HashUtils.sha256(createSourceFile("fresh_ref.txt", freshBytes))
        gateway.expiredFileIds.add(888)
        gateway.downloadablePayloads[889] = freshBytes
        gateway.freshMessageOverrides[channelId to 501L] = TelegramMessageRecord(
            messageId = 501L,
            chatId = channelId,
            dateEpochSeconds = 1000L,
            caption = "",
            fileId = 889,
            remoteFileId = "remote_889",
            fileName = "fresh.txt",
            mimeType = "text/plain",
            fileSize = freshBytes.size.toLong(),
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "backed_refresh",
                telegramChannelId = channelId,
                telegramMessageId = 501L,
                telegramFileId = 888,
                telegramRemoteFileId = "remote_888",
                originalFilename = "fresh.txt",
                mimeType = "text/plain",
                fileSize = freshBytes.size.toLong(),
                sha256Hash = expectedSha,
                uploadTimestamp = 1000L,
                syncStatus = SyncStatus.SYNCED.name
            )
        )

        val dlSuccess = storageRepo.downloadFile("backed_refresh", pinOffline = true)
        assertTrue("Expected download with fresh file ref to succeed: ${dlSuccess.exceptionOrNull()}", dlSuccess.isSuccess)
        val offlineFile = dlSuccess.getOrThrow()
        assertTrue(offlineFile.exists())
        assertEquals(freshBytes.size.toLong(), offlineFile.length())
        assertTrue(db.cloudFileDao().getFileById("backed_refresh")!!.isOfflinePinned)

        val rec = db.transferRecordDao().findById("dl_backed_refresh")
        assertNotNull(rec)
        assertEquals(TransferStatus.COMPLETED.name, rec!!.status)
        assertEquals(TransferMetadataHelper.SOURCE_CLOUD, rec.source)
        assertEquals("DOCUMENT", rec.category)
        assertTrue(rec.isKeepOffline)
    }

    @Test
    fun retryFailedUpload_reconstructsMissingPendingRow_andCompletesCloudUpload(): Unit = runBlocking {
        val channelId = -100666L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val src = createSourceFile("retry_doc.pdf", "%PDF-1.7\nRecoverable share".toByteArray())
        val uploadId = "retry_share_1"
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = uploadId,
                telegramChannelId = 0L,
                telegramMessageId = 0L,
                originalFilename = "retry_doc.pdf",
                mimeType = "application/pdf",
                fileSize = src.length(),
                sha256Hash = HashUtils.sha256(src),
                uploadTimestamp = System.currentTimeMillis(),
                localCachedPath = src.absolutePath,
                syncStatus = SyncStatus.FAILED.name
            )
        )
        db.transferRecordDao().upsert(
            TransferRecordEntity(
                transferId = "up_$uploadId",
                fileInternalId = uploadId,
                fileName = "retry_doc.pdf",
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = src.length(),
                status = TransferStatus.FAILED.name,
                errorMessage = "Temporary failure",
                source = TransferMetadataHelper.SOURCE_SHARE_SHEET,
                destination = "Documents",
                category = "DOCUMENT",
                sourceUri = Uri.fromFile(src).toString(),
                localOutputPath = src.absolutePath
            )
        )

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway)
        val retryRes = storageRepo.retryFailedUpload(uploadId)
        assertTrue(retryRes.isSuccess)
        assertEquals(1, gateway.uploadedRecords.size)

        val backedUp = db.cloudFileDao().getFileById(uploadId)
        assertNotNull(backedUp)
        assertTrue(backedUp!!.isCloudBackedUp)
        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("up_$uploadId")?.status)
    }
}
