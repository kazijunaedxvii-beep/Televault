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
import androidx.annotation.OptIn as AndroidxOptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import com.example.core.network.NetworkConnectivityMonitor
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TdLibFileTransferCoordinator
import com.example.telegram.TdNetworkType
import com.example.viewer.TdLibVideoDataSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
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

    private class FakeNetworkConnectivityMonitor(
        initialOnline: Boolean = true,
        initialUnmetered: Boolean = true,
        initialType: TdNetworkType = TdNetworkType.WIFI
    ) : NetworkConnectivityMonitor {
        @Volatile
        private var online: Boolean = initialOnline
        @Volatile
        private var unmetered: Boolean = initialUnmetered
        private val _networkTypeFlow = MutableStateFlow(initialType)
        override val networkTypeFlow: StateFlow<TdNetworkType> = _networkTypeFlow.asStateFlow()
        private val _isConnectedFlow = MutableStateFlow(initialOnline)
        override val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()
        private val _networkRegainEvents = MutableSharedFlow<TdNetworkType>(extraBufferCapacity = 16)
        override val networkRegainEvents: Flow<TdNetworkType> = _networkRegainEvents.asSharedFlow()

        fun setConnectivity(
            isOnline: Boolean,
            isUnmetered: Boolean = isOnline,
            type: TdNetworkType = if (isOnline) TdNetworkType.WIFI else TdNetworkType.NONE
        ) {
            val wasOnline = online
            online = isOnline
            unmetered = isUnmetered
            _isConnectedFlow.value = isOnline
            _networkTypeFlow.value = type
            if (!wasOnline && isOnline && type != TdNetworkType.NONE) {
                _networkRegainEvents.tryEmit(type)
            }
        }

        override fun currentTdNetworkType(): TdNetworkType = _networkTypeFlow.value

        override fun isOnline(wifiOnly: Boolean): Boolean = online && (!wifiOnly || unmetered)

        override fun isUnmetered(): Boolean = online && unmetered
    }

    private class FakeTransferTdLibGateway(
        private val downloadStageDir: File
    ) : TdLibGateway {
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

        private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 64)
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        private val msgIdCounter = AtomicLong(1000L)
        private val fileIdCounter = AtomicInteger(500)

        val uploadedRecords = CopyOnWriteArrayList<TelegramMessageRecord>()
        val expiredFileIds: MutableSet<Int> = ConcurrentHashMap.newKeySet()
        val downloadablePayloads = ConcurrentHashMap<Int, ByteArray>()
        val freshMessageOverrides = ConcurrentHashMap<Pair<Long, Long>, TelegramMessageRecord>()
        val fileStatuses = ConcurrentHashMap<Int, TdLibFileStatus>()
        val rangeRequests = CopyOnWriteArrayList<Triple<Int, Long, Long>>()
        val cancelledDownloadFileIds = CopyOnWriteArrayList<Int>()
        val deletedTdLibFileIds = CopyOnWriteArrayList<Int>()
        val cancelledUploadCalls = CopyOnWriteArrayList<Triple<Long, Long, Int?>>()
        val setNetworkTypes = CopyOnWriteArrayList<TdNetworkType>()
        @Volatile var autoRecoverWaitingOnSetNetworkType: Boolean = false
        @Volatile var customDownloadHandler: (suspend (Int, Int) -> Result<String>)? = null
        @Volatile var customUploadHandler: (suspend (Long, String, String?, String) -> Result<TelegramMessageRecord>)? = null
        @Volatile var failUploadsWith: Throwable? = null

        fun setConnectionStatus(status: ConnectionStatus) {
            _connectionStatus.value = status
        }

        suspend fun emitUpdate(event: TdLibUpdateEvent) {
            _updates.emit(event)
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
            customUploadHandler?.let { return it(chatId, localFilePath, thumbnailPath, caption) }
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
            customDownloadHandler?.let { return it(fileId, priority) }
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

        override suspend fun getFileStatus(fileId: Int): Result<TdLibFileStatus?> =
            Result.success(fileStatuses[fileId])

        override suspend fun downloadFileRange(
            fileId: Int,
            priority: Int,
            offset: Long,
            limit: Long
        ): Result<TdLibFileStatus?> {
            rangeRequests.add(Triple(fileId, offset, limit))
            return Result.success(fileStatuses[fileId])
        }

        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> {
            cancelledDownloadFileIds.add(fileId)
            return Result.success(Unit)
        }

        override suspend fun deleteTdLibFile(fileId: Int): Result<Unit> {
            deletedTdLibFileIds.add(fileId)
            return Result.success(Unit)
        }

        override suspend fun cancelUploadFile(chatId: Long, messageId: Long, fileId: Int?): Result<Unit> {
            cancelledUploadCalls.add(Triple(chatId, messageId, fileId))
            return Result.success(Unit)
        }

        override suspend fun setNetworkType(networkType: TdNetworkType): Result<Unit> {
            setNetworkTypes.add(networkType)
            if (autoRecoverWaitingOnSetNetworkType &&
                _connectionStatus.value == ConnectionStatus.WAITING_FOR_NETWORK &&
                networkType != TdNetworkType.NONE
            ) {
                _connectionStatus.value = ConnectionStatus.READY
            }
            return Result.success(Unit)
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

    private fun buildStorageRepo(
        gateway: TdLibGateway,
        networkMonitor: NetworkConnectivityMonitor = FakeNetworkConnectivityMonitor(initialOnline = true),
        transferCoordinator: TdLibFileTransferCoordinator = TdLibFileTransferCoordinator()
    ): StorageRepository = StorageRepository(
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
        tombstoneStore = tombstoneStore,
        networkMonitor = networkMonitor,
        transferCoordinator = transferCoordinator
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

        val fakeMonitor = FakeNetworkConnectivityMonitor(initialOnline = true)
        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway, networkMonitor = fakeMonitor)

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
        fakeMonitor.setConnectivity(isOnline = false)
        gateway.setConnectionStatus(ConnectionStatus.WAITING_FOR_NETWORK)
        storageRepo.processPendingUploads()
        storageRepo.processPendingDownloads()

        assertEquals(TransferStatus.WAITING_FOR_NETWORK.name, db.transferRecordDao().findById("up_$uploadId")?.status)
        assertEquals(TransferStatus.WAITING_FOR_NETWORK.name, db.transferRecordDao().findById("dl_dl_offline_1")?.status)

        // Restore connectivity -> resumeNetworkWaitingTransfers + drain should finish both
        fakeMonitor.setConnectivity(isOnline = true)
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

    @Test
    fun tdLibWaitingForNetwork_whenDeviceConnectivityHealthy_syncsNetworkTypeAndCompletesTransfer(): Unit = runBlocking {
        val channelId = -100777L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val fakeMonitor = FakeNetworkConnectivityMonitor(
            initialOnline = true,
            initialUnmetered = true,
            initialType = TdNetworkType.WIFI
        )
        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl")).apply {
            autoRecoverWaitingOnSetNetworkType = true
            setConnectionStatus(ConnectionStatus.WAITING_FOR_NETWORK)
        }
        val storageRepo = buildStorageRepo(gateway, networkMonitor = fakeMonitor)

        val payload = "Healthy device internet recovers stale TDLib state".toByteArray()
        gateway.downloadablePayloads[778] = payload
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "healthy_sync_dl",
                telegramChannelId = channelId,
                telegramMessageId = 701L,
                telegramFileId = 778,
                telegramRemoteFileId = "remote_778",
                originalFilename = "healthy.txt",
                mimeType = "text/plain",
                fileSize = payload.size.toLong(),
                sha256Hash = HashUtils.sha256(createSourceFile("healthy_ref.txt", payload)),
                uploadTimestamp = System.currentTimeMillis(),
                syncStatus = SyncStatus.SYNCED.name
            )
        )

        val res = storageRepo.downloadFile("healthy_sync_dl", pinOffline = true)
        assertTrue("Expected download to recover TDLib network state instead of false offline gating: ${res.exceptionOrNull()}", res.isSuccess)
        assertTrue(gateway.setNetworkTypes.contains(TdNetworkType.WIFI))
        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("dl_healthy_sync_dl")?.status)
    }

    @AndroidxOptIn(UnstableApi::class)
    @Test
    fun concurrentStreamClose_preservesActiveFullDownloadAndRestoresContinuousRange(): Unit = runBlocking {
        val channelId = -100888L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val coordinator = TdLibFileTransferCoordinator()
        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val fullPayload = ByteArray(8192) { idx -> ((idx * 17) and 0xFF).toByte() }
        val tdTempDir = File(tempDir, "td_stream_tmp").apply { mkdirs() }
        val partialFile = File(tdTempDir, "stream_900.mp4").apply { writeBytes(fullPayload) }

        gateway.downloadablePayloads[900] = fullPayload
        gateway.fileStatuses[900] = TdLibFileStatus(
            fileId = 900,
            localPath = partialFile.absolutePath,
            size = fullPayload.size.toLong(),
            expectedSize = fullPayload.size.toLong(),
            downloadOffset = 0L,
            downloadedPrefixSize = 4096L,
            downloadedSize = 4096L,
            isDownloadingActive = true,
            isDownloadingCompleted = false
        )

        val dlStarted = CompletableDeferred<Unit>()
        val allowDlFinish = CompletableDeferred<Unit>()
        gateway.customDownloadHandler = { fileId, _ ->
            if (fileId == 900) {
                dlStarted.complete(Unit)
                allowDlFinish.await()
            }
            val out = File(tempDir, "td_full_$fileId.bin").apply { writeBytes(fullPayload) }
            Result.success(out.absolutePath)
        }

        val storageRepo = buildStorageRepo(gateway, transferCoordinator = coordinator)
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "concurrent_video_1",
                telegramChannelId = channelId,
                telegramMessageId = 801L,
                telegramFileId = 900,
                telegramRemoteFileId = "remote_900",
                originalFilename = "concurrent.mp4",
                mimeType = "video/mp4",
                fileSize = fullPayload.size.toLong(),
                sha256Hash = HashUtils.sha256(createSourceFile("concurrent_ref.mp4", fullPayload)),
                uploadTimestamp = System.currentTimeMillis(),
                syncStatus = SyncStatus.SYNCED.name
            )
        )

        val fullDownloadJob = async {
            storageRepo.downloadFile("concurrent_video_1", pinOffline = true)
        }
        dlStarted.await()

        val ds = TdLibVideoDataSource(
            tdLibGateway = gateway,
            fileId = 900,
            knownSize = fullPayload.size.toLong(),
            deleteTdLibTempOnClose = true,
            transferCoordinator = coordinator
        )
        val uri = TdLibVideoDataSource.buildCloudStreamUri(900, "concurrent_video_1", fullPayload.size.toLong())
        ds.open(DataSpec(uri))
        val buf = ByteArray(1024)
        val readBytes = ds.read(buf, 0, buf.size)
        assertTrue(readBytes > 0)
        ds.close()

        // Closing the stream with deleteTdLibTempOnClose=true must NEVER cancel or delete the active full download,
        // and must restore limit=0 continuous full-file download.
        assertFalse(gateway.cancelledDownloadFileIds.contains(900))
        assertFalse(gateway.deletedTdLibFileIds.contains(900))
        assertTrue(
            "Expected continuous range (offset=0, limit=0) to be re-asserted after stream close",
            gateway.rangeRequests.any { it.first == 900 && it.second == 0L && it.third == 0L }
        )

        allowDlFinish.complete(Unit)
        val fullResult = fullDownloadJob.await()
        assertTrue("Full download must complete cleanly: ${fullResult.exceptionOrNull()}", fullResult.isSuccess)
        assertEquals(fullPayload.size.toLong(), fullResult.getOrThrow().length())
    }

    @Test
    fun stalledDownload_triggersWatchdogRetry_surfacesRetryingStatus_andCompletesOnRetry(): Unit = runBlocking {
        val channelId = -100999L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val coordinator = TdLibFileTransferCoordinator()
        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway, transferCoordinator = coordinator).apply {
            stallTimeoutMs = 140L
            stallCheckIntervalMs = 35L
            retryBackoffBaseMs = 150L
        }

        val payload = "Recovered bytes after zero-progress download stall".toByteArray()
        gateway.downloadablePayloads[902] = payload
        val attemptCount = AtomicInteger(0)
        gateway.customDownloadHandler = { fileId, _ ->
            val attempt = attemptCount.incrementAndGet()
            if (attempt == 1 && fileId == 901) {
                // Hung attempt: never delivers completion/progress -> cancelled by stall watchdog
                delay(10_000L)
                Result.failure(IOException("Should have been cancelled on stall"))
            } else {
                val out = File(tempDir, "td_dl_$fileId.bin").apply { writeBytes(payload) }
                Result.success(out.absolutePath)
            }
        }
        gateway.freshMessageOverrides[channelId to 901L] = TelegramMessageRecord(
            messageId = 901L,
            chatId = channelId,
            dateEpochSeconds = 1000L,
            caption = "",
            fileId = 902,
            remoteFileId = "remote_902",
            fileName = "stalled_movie.mp4",
            mimeType = "video/mp4",
            fileSize = payload.size.toLong(),
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "stall_dl_1",
                telegramChannelId = channelId,
                telegramMessageId = 901L,
                telegramFileId = 901,
                telegramRemoteFileId = "remote_901",
                originalFilename = "stalled_movie.mp4",
                mimeType = "video/mp4",
                fileSize = payload.size.toLong(),
                sha256Hash = HashUtils.sha256(createSourceFile("stalled_ref.mp4", payload)),
                uploadTimestamp = System.currentTimeMillis(),
                syncStatus = SyncStatus.SYNCED.name
            )
        )

        var sawRetryingAfterStall = false
        val observerJob = launch {
            db.transferRecordDao().observeAll().collect { rows ->
                if (rows.any {
                        it.transferId == "dl_stall_dl_1" &&
                            it.status == TransferStatus.RETRYING.name &&
                            it.errorMessage == "Retrying after stall"
                    }
                ) {
                    sawRetryingAfterStall = true
                }
            }
        }

        val dlRes = try {
            storageRepo.downloadFile("stall_dl_1", pinOffline = true)
        } finally {
            observerJob.cancel()
        }

        assertTrue("Expected stalled download to recover on retry: ${dlRes.exceptionOrNull()}", dlRes.isSuccess)
        assertTrue(gateway.cancelledDownloadFileIds.contains(901))
        assertTrue("Expected RETRYING('Retrying after stall') status to be persisted during backoff", sawRetryingAfterStall)
        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("dl_stall_dl_1")?.status)
    }

    @Test
    fun stalledUpload_triggersWatchdogRetry_cancelsHungHandle_andCompletesOnRetry(): Unit = runBlocking {
        val channelId = -100998L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway).apply {
            stallTimeoutMs = 140L
            stallCheckIntervalMs = 35L
            retryBackoffBaseMs = 150L
        }

        val src = createSourceFile("stalled_upload.pdf", "%PDF-1.7\nRecoverable hung upload".toByteArray())
        val uploadId = "stall_up_1"
        val uploadAttempt = AtomicInteger(0)
        gateway.customUploadHandler = { chatId, localFilePath, _, caption ->
            val attempt = uploadAttempt.incrementAndGet()
            val bytes = File(localFilePath).readBytes()
            if (attempt == 1) {
                // Attempt 1 hangs in isSending=true with 0 progress events
                Result.success(
                    TelegramMessageRecord(
                        messageId = 7001L,
                        chatId = chatId,
                        dateEpochSeconds = System.currentTimeMillis() / 1000L,
                        caption = caption,
                        fileId = 910,
                        remoteFileId = "remote_910",
                        fileName = "stalled_upload.pdf",
                        mimeType = "application/pdf",
                        fileSize = bytes.size.toLong(),
                        thumbnailFileId = null,
                        thumbnailRemoteFileId = null,
                        isSending = true
                    )
                )
            } else {
                // Attempt 2 completes cleanly
                val confirmed = TelegramMessageRecord(
                    messageId = 7002L,
                    chatId = chatId,
                    dateEpochSeconds = System.currentTimeMillis() / 1000L,
                    caption = caption,
                    fileId = 911,
                    remoteFileId = "remote_911",
                    fileName = "stalled_upload.pdf",
                    mimeType = "application/pdf",
                    fileSize = bytes.size.toLong(),
                    thumbnailFileId = null,
                    thumbnailRemoteFileId = null,
                    isSending = false
                )
                gateway.uploadedRecords.add(confirmed)
                Result.success(confirmed)
            }
        }

        db.pendingUploadDao().upsert(
            com.example.database.PendingUploadEntity(
                uploadId = uploadId,
                sourceUri = Uri.fromFile(src).toString(),
                stagedFilePath = src.absolutePath,
                originalFilename = "stalled_upload.pdf",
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
                fileName = "stalled_upload.pdf",
                mimeType = "application/pdf",
                direction = TransferDirection.UPLOAD.name,
                totalBytes = src.length(),
                status = TransferStatus.PENDING.name,
                source = TransferMetadataHelper.SOURCE_SHARE_SHEET
            )
        )

        var sawRetryingAfterStall = false
        val observerJob = launch {
            db.transferRecordDao().observeAll().collect { rows ->
                if (rows.any {
                        it.transferId == "up_$uploadId" &&
                            it.status == TransferStatus.RETRYING.name &&
                            it.errorMessage == "Retrying after stall"
                    }
                ) {
                    sawRetryingAfterStall = true
                }
            }
        }

        val drainRes = try {
            storageRepo.processPendingUploads()
        } finally {
            observerJob.cancel()
        }

        assertTrue(drainRes.isSuccess)
        assertEquals(1, drainRes.getOrThrow())
        assertTrue(gateway.cancelledUploadCalls.any { it.first == channelId && it.second == 7001L && it.third == 910 })
        assertTrue("Expected RETRYING('Retrying after stall') status to be recorded", sawRetryingAfterStall)
        assertEquals(TransferStatus.COMPLETED.name, db.transferRecordDao().findById("up_$uploadId")?.status)
        assertTrue(db.cloudFileDao().getFileById(uploadId)?.isCloudBackedUp == true)
    }

    @Test
    fun stalledDownload_exhaustsMaxRetries_transitionsToFailed(): Unit = runBlocking {
        val channelId = -100997L
        settingsRepo.setSelectedChannel(channelId, "Vault", verified = true)

        val gateway = FakeTransferTdLibGateway(File(tempDir, "td_dl"))
        val storageRepo = buildStorageRepo(gateway).apply {
            stallTimeoutMs = 90L
            stallCheckIntervalMs = 25L
            retryBackoffBaseMs = 15L
        }

        gateway.customDownloadHandler = { _, _ ->
            delay(10_000L)
            Result.failure(IOException("Unreachable"))
        }
        val expectedBytes = "Unrecoverable stalled file".toByteArray()
        db.cloudFileDao().upsert(
            CloudFileEntity(
                internalId = "stall_fail_1",
                telegramChannelId = channelId,
                telegramMessageId = 950L,
                telegramFileId = 950,
                telegramRemoteFileId = "remote_950",
                originalFilename = "stalled_forever.bin",
                mimeType = "application/octet-stream",
                fileSize = expectedBytes.size.toLong(),
                sha256Hash = HashUtils.sha256(createSourceFile("stalled_forever_ref.bin", expectedBytes)),
                uploadTimestamp = System.currentTimeMillis(),
                syncStatus = SyncStatus.SYNCED.name
            )
        )

        val res = storageRepo.downloadFile("stall_fail_1", pinOffline = true)
        assertTrue(res.isFailure)
        val rec = db.transferRecordDao().findById("dl_stall_fail_1")
        assertNotNull(rec)
        assertEquals(TransferStatus.FAILED.name, rec!!.status)
    }
}
