package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.network.NetworkConnectivityMonitor
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.gallery.AddToFolderHelper
import com.example.gallery.AddToFolderResult
import com.example.gallery.DeviceMediaAlbum
import com.example.gallery.DeviceMediaItem
import com.example.gallery.GalleryPermissionState
import com.example.gallery.GooglePhotosGalleryScreen
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.search.ContentIndexer
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.StorageRepository
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TdNetworkType
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AddToFolderFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var settingsRepo: AppSettingsRepository
    private lateinit var cryptoManager: KeystoreCryptoManager

    private class FakeNetworkMonitor(
        var online: Boolean = true
    ) : NetworkConnectivityMonitor {
        private val _type = MutableStateFlow(TdNetworkType.WIFI)
        override val networkTypeFlow: StateFlow<TdNetworkType> = _type.asStateFlow()
        private val _connected = MutableStateFlow(online)
        override val isConnectedFlow: StateFlow<Boolean> = _connected.asStateFlow()
        private val _regain = MutableSharedFlow<TdNetworkType>(extraBufferCapacity = 4)
        override val networkRegainEvents: Flow<TdNetworkType> = _regain.asSharedFlow()

        override fun currentTdNetworkType(): TdNetworkType =
            if (online) TdNetworkType.WIFI else TdNetworkType.NONE

        override fun isOnline(wifiOnly: Boolean): Boolean = online
        override fun isUnmetered(): Boolean = online
    }

    private class FakeTdLibGateway : TdLibGateway {
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
        private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        val editedCaptions = mutableListOf<Pair<Long, String>>()
        val uploadedTextMessages = mutableListOf<String>()
        val editedTextMessages = mutableListOf<Pair<Long, String>>()
        var uploadDocumentCalls = 0
        var deleteMessageCalls = 0
        var failEditCaption = false
        var failUploadText = false
        var nextMessageId = 9001L

        override fun initialize(credentials: TelegramApiCredentials) {}
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
            Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> =
            Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
            Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun uploadDocumentMessage(
            chatId: Long,
            localFilePath: String,
            thumbnailPath: String?,
            caption: String
        ): Result<TelegramMessageRecord> {
            uploadDocumentCalls++
            return Result.failure(AssertionError("Add to folder must not re-upload files"))
        }

        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> {
            if (failUploadText) return Result.failure(IllegalStateException("Telegram index upload failed"))
            uploadedTextMessages += text
            val msgId = nextMessageId++
            return Result.success(
                TelegramMessageRecord(
                    messageId = msgId,
                    chatId = chatId,
                    dateEpochSeconds = 1_760_000_000L,
                    caption = text,
                    fileId = null,
                    remoteFileId = null,
                    fileName = null,
                    mimeType = null,
                    fileSize = 0L,
                    thumbnailFileId = null,
                    thumbnailRemoteFileId = null
                )
            )
        }

        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> {
            if (failEditCaption) return Result.failure(IllegalStateException("Telegram caption edit failed"))
            editedCaptions += messageId to newCaption
            return Result.success(Unit)
        }

        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> {
            if (failUploadText) return Result.failure(IllegalStateException("Telegram index edit failed"))
            editedTextMessages += messageId to newText
            return Result.success(Unit)
        }

        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
            deleteMessageCalls++
            return Result.failure(AssertionError("Add to folder must not delete originals"))
        }

        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> =
            Result.success(emptyList())

        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> =
            Result.failure(UnsupportedOperationException())

        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> =
            Result.failure(UnsupportedOperationException())

        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
            Result.failure(UnsupportedOperationException())

        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        settingsRepo = AppSettingsRepository(context)
        cryptoManager = KeystoreCryptoManager(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun buildStorageRepository(
        database: CloudDatabase = db,
        tdLibGateway: TdLibGateway = FakeTdLibGateway(),
        networkMonitor: NetworkConnectivityMonitor = FakeNetworkMonitor(online = true)
    ): StorageRepository = StorageRepository(
        context = context,
        tdLibGateway = tdLibGateway,
        cloudFileDao = database.cloudFileDao(),
        virtualFolderDao = database.virtualFolderDao(),
        photoAlbumDao = database.photoAlbumDao(),
        pendingUploadDao = database.pendingUploadDao(),
        fileVersionDao = database.fileVersionDao(),
        transferRecordDao = database.transferRecordDao(),
        backupFolderDao = database.backupFolderDao(),
        backupTrackedFileDao = database.backupTrackedFileDao(),
        backupHistoryDao = database.backupHistoryDao(),
        settingsRepository = settingsRepo,
        cryptoManager = cryptoManager,
        contentIndexer = ContentIndexer(),
        tombstoneStore = DeletedMediaTombstoneStore(context),
        networkMonitor = networkMonitor
    )

    private fun sampleFolder(
        id: String,
        name: String,
        parentId: String? = null,
        indexMsgId: Long? = null
    ) = VirtualFolderEntity(
        folderId = id,
        name = name,
        parentFolderId = parentId,
        createdAt = 1_760_000_000_000L,
        colorHex = "#4D95E8",
        telegramIndexMessageId = indexMsgId
    )

    private fun sampleCloudFile(
        id: String,
        messageId: Long = 100L + kotlin.math.abs(id.hashCode() % 10000),
        folderId: String? = null,
        isVideo: Boolean = false
    ) = CloudFileEntity(
        internalId = id,
        telegramChannelId = -100777888L,
        telegramMessageId = messageId,
        telegramFileId = (messageId + 5000L).toInt(),
        originalFilename = if (isVideo) "$id.mp4" else "$id.jpg",
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        fileSize = 4096L,
        sha256Hash = "sha_$id",
        uploadTimestamp = 1_760_000_000_000L,
        folderId = folderId,
        syncStatus = SyncStatus.SYNCED.name,
        isDeleted = false
    )

    private fun sampleDeviceMediaItem(
        id: Long,
        name: String = "IMG_$id.jpg",
        isVideo: Boolean = false
    ) = DeviceMediaItem(
        uniqueKey = "dev_$id",
        mediaStoreId = id,
        contentUriString = "content://media/external/images/media/$id",
        displayName = name,
        mimeType = if (isVideo) "video/mp4" else "image/jpeg",
        isVideo = isVideo,
        dateTakenMs = 1_760_000_000_000L - id * 1000L,
        dateModifiedSec = 1_760_000_000L,
        dateAddedSec = 1_760_000_000L,
        sortTimestampMs = 1_760_000_000_000L - id * 1000L,
        durationMs = if (isVideo) 12_000L else 0L,
        sizeBytes = 2048L,
        width = 1080,
        height = 1920,
        bucketId = "camera",
        bucketName = "Camera",
        relativePath = "DCIM/Camera/"
    )

    @Test
    fun addToFolderHelper_validation_recursiveCounts_partition_andMessageFormatting() {
        val root = sampleFolder("f_root", "Family")
        val child = sampleFolder("f_child", "2026", parentId = "f_root")
        val work = sampleFolder("f_work", "Work")
        val folders = listOf(work, child, root)

        // Empty and duplicate validation
        assertEquals("Folder name can't be empty", AddToFolderHelper.validateNewFolderName("   ", folders))
        assertEquals(
            "A folder named \"family\" already exists",
            AddToFolderHelper.validateNewFolderName("  family ", folders, parentFolderId = null)
        )
        assertNull(AddToFolderHelper.validateNewFolderName("2026", folders, parentFolderId = null))

        // Recursive counts match FilesScreen (direct + child items)
        val files = listOf(
            sampleCloudFile("c1", folderId = "f_root"),
            sampleCloudFile("c2", folderId = "f_child"),
            sampleCloudFile("c3", folderId = "f_child"),
            sampleCloudFile("c4", folderId = null)
        )
        val counts = AddToFolderHelper.computeFolderItemCounts(folders, files)
        assertEquals(3, counts["f_root"])
        assertEquals(2, counts["f_child"])
        assertEquals(0, counts["f_work"])

        // Picker sort: roots alphabetically first, then nested folders
        val sorted = AddToFolderHelper.sortFoldersForPicker(folders)
        assertEquals(listOf("f_root", "f_work", "f_child"), sorted.map { it.folderId })

        // Partition backed-up vs unbacked items
        val items = listOf(
            UnifiedGalleryItem(
                stableKey = "dev_1",
                deviceItem = sampleDeviceMediaItem(1L),
                cloudFile = files[0],
                isBackedUp = true,
                isCloudOnly = false,
                displayName = "c1.jpg",
                isVideo = false,
                sortTimestampMs = 1L,
                durationMs = 0L,
                sizeBytes = 100L,
                bucketName = "Camera",
                mimeType = "image/jpeg"
            ),
            UnifiedGalleryItem(
                stableKey = "dev_2",
                deviceItem = sampleDeviceMediaItem(2L),
                cloudFile = null,
                isBackedUp = false,
                isCloudOnly = false,
                displayName = "local.jpg",
                isVideo = false,
                sortTimestampMs = 2L,
                durationMs = 0L,
                sizeBytes = 100L,
                bucketName = "Camera",
                mimeType = "image/jpeg"
            )
        )
        val partition = AddToFolderHelper.partitionSelectedItems(items)
        assertEquals(listOf("c1"), partition.cloudIds)
        assertEquals(1, partition.unbackedCount)

        // Messages
        assertEquals("Added to Family", AddToFolderHelper.buildAddedMessage("Family", addedCount = 2))
        assertEquals(
            "Already in Family",
            AddToFolderHelper.buildAddedMessage("Family", addedCount = 0, skippedAlreadyInFolder = 2)
        )
        assertEquals(
            "Added to Family (1 already in folder, 2 not backed up skipped)",
            AddToFolderHelper.buildAddedMessage(
                folderName = "Family",
                addedCount = 3,
                skippedAlreadyInFolder = 1,
                skippedUnbacked = 2
            )
        )
    }

    @Test
    fun storageRepository_addCloudItemsToFolder_updatesExistingFolder_syncsTelegram_withoutReuploadOrDelete() = runBlocking {
        settingsRepo.setSelectedChannel(-100777888L, "Vault Channel", true)
        val fakeTdLib = FakeTdLibGateway()
        val repo = buildStorageRepository(tdLibGateway = fakeTdLib)

        val folder = sampleFolder("f_family", "Family")
        val f1 = sampleCloudFile("photo_1", messageId = 101L, folderId = null)
        val f2 = sampleCloudFile("video_2", messageId = 102L, folderId = "f_other", isVideo = true)
        db.virtualFolderDao().upsert(folder)
        db.cloudFileDao().upsertAll(listOf(f1, f2))

        val res = repo.addCloudItemsToFolder(listOf("photo_1", "video_2"), folder.folderId)
        assertTrue(res.isSuccess)
        val value = res.getOrThrow()
        assertEquals(2, value.addedCount)
        assertEquals(0, value.skippedAlreadyInFolderCount)

        assertEquals(2, fakeTdLib.editedCaptions.size)
        assertTrue(fakeTdLib.editedCaptions.any { it.first == 101L && it.second.contains("f_family") })
        assertTrue(fakeTdLib.editedCaptions.any { it.first == 102L && it.second.contains("f_family") })
        assertEquals(0, fakeTdLib.uploadDocumentCalls)
        assertEquals(0, fakeTdLib.deleteMessageCalls)

        val updated1 = db.cloudFileDao().getFileById("photo_1")!!
        val updated2 = db.cloudFileDao().getFileById("video_2")!!
        assertEquals("f_family", updated1.folderId)
        assertEquals("f_family", updated2.folderId)
        assertEquals("sha_photo_1", updated1.sha256Hash)
        assertEquals(4096L, updated2.fileSize)
    }

    @Test
    fun storageRepository_addCloudItemsToFolder_skipsItemsAlreadyInFolder() = runBlocking {
        settingsRepo.setSelectedChannel(-100777888L, "Vault Channel", true)
        val fakeTdLib = FakeTdLibGateway()
        val repo = buildStorageRepository(tdLibGateway = fakeTdLib)

        val folder = sampleFolder("f_trips", "Trips")
        val already = sampleCloudFile("p_already", messageId = 201L, folderId = "f_trips")
        val fresh = sampleCloudFile("p_new", messageId = 202L, folderId = null)
        db.virtualFolderDao().upsert(folder)
        db.cloudFileDao().upsertAll(listOf(already, fresh))

        val firstRes = repo.addCloudItemsToFolder(listOf("p_already", "p_new"), "f_trips").getOrThrow()
        assertEquals(1, firstRes.addedCount)
        assertEquals(1, firstRes.skippedAlreadyInFolderCount)
        assertEquals(listOf(202L), fakeTdLib.editedCaptions.map { it.first })

        fakeTdLib.editedCaptions.clear()
        val secondRes = repo.addCloudItemsToFolder(listOf("p_already", "p_new"), "f_trips").getOrThrow()
        assertEquals(0, secondRes.addedCount)
        assertEquals(2, secondRes.skippedAlreadyInFolderCount)
        assertTrue(fakeTdLib.editedCaptions.isEmpty())
    }

    @Test
    fun storageRepository_createFolderStrict_createsAndSyncs_andBlocksDuplicateOrEmptyNames() = runBlocking {
        settingsRepo.setSelectedChannel(-100777888L, "Vault Channel", true)
        val fakeTdLib = FakeTdLibGateway()
        val repo = buildStorageRepository(tdLibGateway = fakeTdLib)

        val emptyRes = repo.createFolderStrict("   ")
        assertTrue(emptyRes.isFailure)

        val created = repo.createFolderStrict("Receipts").getOrThrow()
        assertEquals("Receipts", created.name)
        assertEquals(1, fakeTdLib.uploadedTextMessages.size)
        assertTrue(fakeTdLib.uploadedTextMessages.single().contains("Receipts"))

        val duplicateRes = repo.createFolderStrict("  RECEIPTS ")
        assertTrue(duplicateRes.isFailure)
        assertEquals(1, db.virtualFolderDao().getAllFolders().size)
    }

    @Test
    fun storageRepository_addManyItems_reportsProgress_andSurvivesAppRestart() = runBlocking {
        settingsRepo.setSelectedChannel(-100777888L, "Vault Channel", true)
        val dbFile = File.createTempFile("televault_add_folder_restart_", ".db", context.cacheDir)
        val diskDb1 = Room.databaseBuilder(context, CloudDatabase::class.java, dbFile.absolutePath)
            .allowMainThreadQueries()
            .build()
        try {
            val fakeTdLib = FakeTdLibGateway()
            val repo1 = buildStorageRepository(database = diskDb1, tdLibGateway = fakeTdLib)
            val createdFolder = repo1.createFolderStrict("Batch 30").getOrThrow()

            val thirtyFiles = (1..30).map { i ->
                sampleCloudFile(
                    id = "batch_$i",
                    messageId = 1000L + i,
                    folderId = null,
                    isVideo = i % 5 == 0
                )
            }
            diskDb1.cloudFileDao().upsertAll(thirtyFiles)

            val progressEvents = mutableListOf<Pair<Int, Int>>()
            val addResult = repo1.addCloudItemsToFolder(
                ids = thirtyFiles.map { it.internalId },
                folderId = createdFolder.folderId,
                onProgress = { done, total -> progressEvents += done to total }
            ).getOrThrow()

            assertEquals(30, addResult.addedCount)
            assertEquals(0 to 30, progressEvents.first())
            assertEquals(30 to 30, progressEvents.last())
            assertEquals(30, fakeTdLib.editedCaptions.size)
            diskDb1.close()

            // Re-open fresh Room instance on the same DB file to verify persistence after app restart
            val diskDb2 = Room.databaseBuilder(context, CloudDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            try {
                val persistedFolders = diskDb2.virtualFolderDao().getAllFolders()
                assertEquals(1, persistedFolders.size)
                assertEquals("Batch 30", persistedFolders.single().name)

                val persistedFiles = diskDb2.cloudFileDao().getAllFilesForChannel(-100777888L)
                assertEquals(30, persistedFiles.count { it.folderId == createdFolder.folderId })

                val countsAfterRestart = AddToFolderHelper.computeFolderItemCounts(persistedFolders, persistedFiles)
                assertEquals(30, countsAfterRestart[createdFolder.folderId])
            } finally {
                diskDb2.close()
            }
        } finally {
            diskDb1.close()
            dbFile.delete()
            File("${dbFile.absolutePath}-wal").delete()
            File("${dbFile.absolutePath}-shm").delete()
        }
    }

    @Test
    fun storageRepository_offlineOrTelegramFailure_keepsOriginalFolderAndRollsBackNewFolder() = runBlocking {
        settingsRepo.setSelectedChannel(-100777888L, "Vault Channel", true)
        val fakeTdLib = FakeTdLibGateway()
        val offlineMonitor = FakeNetworkMonitor(online = false)
        val repo = buildStorageRepository(tdLibGateway = fakeTdLib, networkMonitor = offlineMonitor)

        val folder = sampleFolder("f_safe", "Safe")
        val file = sampleCloudFile("p_keep", messageId = 500L, folderId = "f_orig")
        db.virtualFolderDao().upsert(folder)
        db.cloudFileDao().upsert(file)

        // 1. Offline guard blocks both adding and creating without mutating DB or Telegram
        assertTrue(repo.addCloudItemsToFolder(listOf("p_keep"), "f_safe").isFailure)
        assertEquals("f_orig", db.cloudFileDao().getFileById("p_keep")!!.folderId)
        assertTrue(fakeTdLib.editedCaptions.isEmpty())

        assertTrue(repo.createFolderStrict("Offline Folder").isFailure)
        assertEquals(1, db.virtualFolderDao().getAllFolders().size)

        // 2. Online, but Telegram fails caption edit -> DB must retain original folder
        offlineMonitor.online = true
        fakeTdLib.failEditCaption = true
        assertTrue(repo.addCloudItemsToFolder(listOf("p_keep"), "f_safe").isFailure)
        assertEquals("f_orig", db.cloudFileDao().getFileById("p_keep")!!.folderId)

        // 3. Online, but Telegram index publish fails -> new folder rolled back cleanly
        fakeTdLib.failUploadText = true
        assertTrue(repo.createFolderStrict("Broken Cloud Folder").isFailure)
        assertNull(db.virtualFolderDao().findByNameAndParent("Broken Cloud Folder", null))
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h640dp")
    fun galleryBottomBar_smallScreenAndLargeFont_displaysAllFiveActionsIncludingAddToFolder() {
        val sampleItems = List(4) { idx -> sampleDeviceMediaItem(100L + idx) }
        val unified = UnifiedGalleryMerger.merge(sampleItems, emptyList(), emptyList())
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 1.35f)
            ) {
                TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                    GooglePhotosGalleryScreen(
                        deviceMediaItems = sampleItems,
                        deviceAlbums = listOf(DeviceMediaAlbum("camera", "Camera", sampleItems.size, sampleItems.first())),
                        permissionState = GalleryPermissionState.FULL_GRANTED,
                        isLoadingMedia = false,
                        unifiedGalleryItems = unified,
                        unifiedGalleryTimeline = timeline,
                        onRefreshGallery = {},
                        onOpenDeviceViewer = { _, _ -> },
                        onUploadSelectedUris = {},
                        onShareDeviceItems = {}
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val firstKey = unified.first().stableKey
        composeRule.onNodeWithTag("gallery_tile_$firstKey").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_download_selected", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_upload_selected", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_add_to_folder_selected", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_share_selected", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_delete_selected", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun galleryAddToFolderUi_existingFolder_addsClosesClearsSelectionAndNotifies() {
        val sampleItems = List(3) { idx -> sampleDeviceMediaItem(200L + idx) }
        val cloudFiles = sampleItems.mapIndexed { idx, dev ->
            sampleCloudFile("cloud_${dev.mediaStoreId}", messageId = 700L + idx).copy(
                originalFilename = dev.displayName,
                fileSize = dev.sizeBytes,
                uploadTimestamp = dev.sortTimestampMs
            )
        }
        val unified = UnifiedGalleryMerger.merge(
            deviceItems = sampleItems,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList(),
            localSha256ByKey = sampleItems.zip(cloudFiles).associate { (d, c) -> d.uniqueKey to c.sha256Hash }
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        val familyFolder = sampleFolder("f_family", "Family")
        val workFolder = sampleFolder("f_work", "Work")

        val addedCalls = mutableListOf<Pair<List<String>, String>>()
        val notifications = mutableListOf<String>()

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
                GooglePhotosGalleryScreen(
                    deviceMediaItems = sampleItems,
                    deviceAlbums = listOf(DeviceMediaAlbum("camera", "Camera", sampleItems.size, sampleItems.first())),
                    permissionState = GalleryPermissionState.FULL_GRANTED,
                    isLoadingMedia = false,
                    cloudFiles = cloudFiles,
                    unifiedGalleryItems = unified,
                    unifiedGalleryTimeline = timeline,
                    folders = listOf(workFolder, familyFolder),
                    folderItemCounts = mapOf("f_family" to 12, "f_work" to 1),
                    onAddItemsToFolder = { ids, folderId, _ ->
                        addedCalls += ids to folderId
                        Result.success(AddToFolderResult(folder = familyFolder, addedCount = ids.size))
                    },
                    onRefreshGallery = {},
                    onOpenDeviceViewer = { _, _ -> },
                    onUploadSelectedUris = {},
                    onShareDeviceItems = {},
                    onNotifyUser = { notifications += it }
                )
            }
        }
        composeRule.waitForIdle()

        val firstKey = unified.first().stableKey
        composeRule.onNodeWithTag("gallery_tile_$firstKey").performTouchInput { longClick() }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gallery_add_to_folder_selected", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_to_folder_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Add 1 to folder").assertIsDisplayed()
        composeRule.onNodeWithTag("add_to_folder_new_folder_row").assertIsDisplayed()
        composeRule.onNodeWithText("12 items").assertIsDisplayed()
        composeRule.onNodeWithText("1 item").assertIsDisplayed()

        composeRule.onNodeWithTag("add_to_folder_row_f_family").performClick()
        composeRule.waitForIdle()

        assertEquals(1, addedCalls.size)
        assertEquals("f_family", addedCalls.single().second)
        composeRule.onNodeWithTag("add_to_folder_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertDoesNotExist()
        assertEquals(listOf("Added to Family"), notifications)
    }

    @Test
    fun galleryAddToFolderUi_newFolder_blocksDuplicate_andCreatesOnValidName() {
        val sampleItems = List(2) { idx -> sampleDeviceMediaItem(300L + idx) }
        val cloudFiles = sampleItems.mapIndexed { idx, dev ->
            sampleCloudFile("cloud_${dev.mediaStoreId}", messageId = 800L + idx).copy(
                originalFilename = dev.displayName,
                fileSize = dev.sizeBytes,
                uploadTimestamp = dev.sortTimestampMs
            )
        }
        val unified = UnifiedGalleryMerger.merge(
            deviceItems = sampleItems,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList(),
            localSha256ByKey = sampleItems.zip(cloudFiles).associate { (d, c) -> d.uniqueKey to c.sha256Hash }
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        val existing = sampleFolder("f_existing", "Family")
        val createdCalls = mutableListOf<Pair<String, List<String>>>()
        val notifications = mutableListOf<String>()

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                GooglePhotosGalleryScreen(
                    deviceMediaItems = sampleItems,
                    deviceAlbums = listOf(DeviceMediaAlbum("camera", "Camera", sampleItems.size, sampleItems.first())),
                    permissionState = GalleryPermissionState.FULL_GRANTED,
                    isLoadingMedia = false,
                    cloudFiles = cloudFiles,
                    unifiedGalleryItems = unified,
                    unifiedGalleryTimeline = timeline,
                    folders = listOf(existing),
                    folderItemCounts = mapOf("f_existing" to 4),
                    onCreateFolderAndAddItems = { name, ids, _ ->
                        createdCalls += name to ids
                        Result.success(
                            AddToFolderResult(
                                folder = sampleFolder("f_summer", name),
                                addedCount = ids.size
                            )
                        )
                    },
                    onRefreshGallery = {},
                    onOpenDeviceViewer = { _, _ -> },
                    onUploadSelectedUris = {},
                    onShareDeviceItems = {},
                    onNotifyUser = { notifications += it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gallery_tile_${unified.first().stableKey}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_add_to_folder_selected", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_to_folder_new_folder_row").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_folder_dialog").assertIsDisplayed()
        val nameInput = hasSetTextAction() and hasAnyAncestor(hasTestTag("new_folder_name_input"))
        composeRule.onNode(nameInput).performTextInput("family")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_folder_error_text").assertIsDisplayed()
        composeRule.onNodeWithTag("new_folder_confirm_button").assertIsNotEnabled()

        composeRule.onNode(nameInput).performTextClearance()
        composeRule.onNode(nameInput).performTextInput("Summer Trips")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("new_folder_confirm_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, createdCalls.size)
        assertEquals("Summer Trips", createdCalls.single().first)
        composeRule.onNodeWithTag("add_to_folder_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertDoesNotExist()
        assertEquals(listOf("Added to Summer Trips"), notifications)
    }

    @Test
    fun galleryAddToFolderUi_failure_keepsSelectionIntact_andRetrySucceeds() {
        val sampleItems = List(2) { idx -> sampleDeviceMediaItem(400L + idx) }
        val cloudFiles = sampleItems.mapIndexed { idx, dev ->
            sampleCloudFile("cloud_${dev.mediaStoreId}", messageId = 900L + idx).copy(
                originalFilename = dev.displayName,
                fileSize = dev.sizeBytes,
                uploadTimestamp = dev.sortTimestampMs
            )
        }
        val unified = UnifiedGalleryMerger.merge(
            deviceItems = sampleItems,
            cloudFiles = cloudFiles,
            trackedFiles = emptyList(),
            localSha256ByKey = sampleItems.zip(cloudFiles).associate { (d, c) -> d.uniqueKey to c.sha256Hash }
        )
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        val familyFolder = sampleFolder("f_family", "Family")
        var shouldFail = true
        val notifications = mutableListOf<String>()

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                GooglePhotosGalleryScreen(
                    deviceMediaItems = sampleItems,
                    deviceAlbums = listOf(DeviceMediaAlbum("camera", "Camera", sampleItems.size, sampleItems.first())),
                    permissionState = GalleryPermissionState.FULL_GRANTED,
                    isLoadingMedia = false,
                    cloudFiles = cloudFiles,
                    unifiedGalleryItems = unified,
                    unifiedGalleryTimeline = timeline,
                    folders = listOf(familyFolder),
                    folderItemCounts = mapOf("f_family" to 2),
                    onAddItemsToFolder = { ids, _, _ ->
                        if (shouldFail) {
                            Result.failure(IllegalStateException("Network timeout"))
                        } else {
                            Result.success(AddToFolderResult(folder = familyFolder, addedCount = ids.size))
                        }
                    },
                    onRefreshGallery = {},
                    onOpenDeviceViewer = { _, _ -> },
                    onUploadSelectedUris = {},
                    onShareDeviceItems = {},
                    onNotifyUser = { notifications += it }
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gallery_tile_${unified.first().stableKey}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_add_to_folder_selected", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_to_folder_row_f_family").performClick()
        composeRule.waitForIdle()

        // Failure leaves sheet open with Retry AND keeps gallery selection active underneath
        composeRule.onNodeWithTag("add_to_folder_error_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("add_to_folder_retry_button").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertExists()
        assertTrue(notifications.isEmpty())

        shouldFail = false
        composeRule.onNodeWithTag("add_to_folder_retry_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_to_folder_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertDoesNotExist()
        assertEquals(listOf("Added to Family"), notifications)
    }

    @Test
    fun galleryAddToFolderUi_allUnbackedItems_showsBackupNoticeAndTriggersBackup() {
        val sampleItems = listOf(sampleDeviceMediaItem(501L))
        val unified = UnifiedGalleryMerger.merge(sampleItems, emptyList(), emptyList())
        val timeline = UnifiedGalleryMerger.buildTimelineData(unified)
        val uploadedUris = mutableListOf<String>()

        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                GooglePhotosGalleryScreen(
                    deviceMediaItems = sampleItems,
                    deviceAlbums = listOf(DeviceMediaAlbum("camera", "Camera", 1, sampleItems.first())),
                    permissionState = GalleryPermissionState.FULL_GRANTED,
                    isLoadingMedia = false,
                    unifiedGalleryItems = unified,
                    unifiedGalleryTimeline = timeline,
                    folders = listOf(sampleFolder("f1", "Family")),
                    folderItemCounts = mapOf("f1" to 0),
                    onRefreshGallery = {},
                    onOpenDeviceViewer = { _, _ -> },
                    onUploadSelectedUris = { uris -> uploadedUris.addAll(uris.map { it.toString() }) },
                    onShareDeviceItems = {}
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("gallery_tile_${unified.first().stableKey}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_add_to_folder_selected", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("add_to_folder_unbacked_notice").assertIsDisplayed()
        composeRule.onNodeWithTag("add_to_folder_backup_first").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("content://media/external/images/media/501"), uploadedUris)
        composeRule.onNodeWithTag("add_to_folder_sheet").assertDoesNotExist()
        composeRule.onNodeWithTag("gallery_selection_bottom_bar").assertDoesNotExist()
    }
}
