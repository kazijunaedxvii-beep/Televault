package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.audio.AudioPlaybackState
import com.example.audio.MusicLibraryScreen
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.backup.DeviceDuplicateGroup
import com.example.backup.DeviceDuplicateItem
import com.example.backup.DeviceDuplicateScanPhase
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.DeviceDuplicateSourceType
import com.example.core.prefs.AppSettings
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.gallery.DuplicatesScreen
import com.example.gallery.PrivateVaultScreen
import com.example.gallery.RecycleBinScreen
import com.example.search.ContentIndexer
import com.example.storage.CloudOperationsRepository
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
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultTheme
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FeatureImprovementsOptimizationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: CloudDatabase
    private lateinit var cryptoManager: KeystoreCryptoManager
    private lateinit var tempDir: File

    private class FakeTdLibGateway(
        var failDeleteMessages: Boolean = false
    ) : TdLibGateway {
        val deletedMessageIds = mutableListOf<Long>()
        private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
        override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
        private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
        override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
        private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
        override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

        override fun initialize(credentials: TelegramApiCredentials) {}
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())
        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)
        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> = Result.failure(UnsupportedOperationException())
        override suspend fun refreshRemoteFileId(remoteFileId: String): Result<Int> = Result.success(100)
        override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> = Result.success(null)
        override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> = Result.success(null)
        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> = Result.success(Unit)
        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> = Result.success(Unit)
        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
            if (failDeleteMessages) {
                return Result.failure(java.io.IOException("Network interruption: TDLib disconnected"))
            }
            deletedMessageIds.addAll(messageIds)
            return Result.success(Unit)
        }
        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> = Result.success(emptyList())
        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> = Result.failure(UnsupportedOperationException())
        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        cryptoManager = KeystoreCryptoManager(context)
        tempDir = Files.createTempDirectory("televault_feat_test").toFile()
    }

    @After
    fun tearDown() {
        db.close()
        tempDir.deleteRecursively()
    }

    // 1. Private Vault: Supports PIN/backup password (4-64 chars) and rejects invalid PINs
    @Test
    fun privateVault_supportsPinAndLongBackupPassword_andValidatesCorrectly() {
        val strongBackupPassword = "MyVaultBackupPassword#2026!"
        cryptoManager.setVaultPin(strongBackupPassword)
        assertTrue(cryptoManager.hasVaultPin())
        assertTrue(cryptoManager.verifyVaultPin(strongBackupPassword))
        assertFalse(cryptoManager.verifyVaultPin("WrongPassword123"))

        cryptoManager.setVaultPin("7890")
        assertTrue(cryptoManager.verifyVaultPin("7890"))
        assertFalse(cryptoManager.verifyVaultPin("7891"))

        var failedShort = false
        try {
            cryptoManager.setVaultPin("12")
        } catch (_: IllegalArgumentException) {
            failedShort = true
        }
        assertTrue(failedShort)
    }

    @Test
    fun privateVaultScreen_rendersCleanMinimalInterfaceWithoutInstructionalProse() {
        composeRule.setContent {
            TeleVaultTheme {
                PrivateVaultScreen(
                    settings = AppSettings(vaultBiometricEnabled = true),
                    vaultFiles = emptyList(),
                    hasVaultPin = true,
                    isUnlocked = false,
                    onBack = {},
                    onSetupPin = { Result.success(Unit) },
                    onVerifyPin = { it == "1234" },
                    onBiometricUnlocked = {},
                    onLockVault = {},
                    onSetBiometricEnabled = {},
                    onSetEncryptUploads = {},
                    onSetAutoLockSeconds = {},
                    onExportRecoveryKey = { "abcdef123456" },
                    onImportRecoveryKey = {},
                    onUploadToVault = {},
                    onRemoveFromVault = {},
                    onMoveToRecycleBin = {},
                    onOpenViewer = {}
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Private Vault").fetchSemanticsNodes().isNotEmpty())
        composeRule.onNodeWithTag("vault_pin_input").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_unlock_button").assertIsDisplayed()
        composeRule.onNodeWithText("Encryption & Key Recovery on Reinstall").assertDoesNotExist()
    }

    // 2. Music Player: Display music details & tap track opens Now Playing immediately
    @Test
    fun musicLibraryScreen_displaysSongArtistAlbumDurationAndPlaysDirectly() {
        val testTrack = MusicTrack(
            id = "track_101",
            sourceType = MusicSourceType.VAULT_CLOUD,
            title = "Midnight Horizon",
            artist = "Solar Drift",
            album = "Starlight Echoes",
            durationMs = 214_000L,
            filename = "midnight_horizon.mp3",
            mimeType = "audio/mpeg",
            formatLabel = "MP3",
            fileSizeBytes = 4_500_000L
        )
        val playbackState = AudioPlaybackState(
            musicQueue = listOf(testTrack),
            activeMusicTrack = testTrack,
            isPlaying = false
        )

        var playedTrackId: String? = null
        var openedNowPlaying = false

        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme {
                    MusicLibraryScreen(
                        playbackState = playbackState,
                        onBackToNowPlaying = {},
                        onOpenNowPlaying = { openedNowPlaying = true },
                        onPlayTrackFromList = { _, startId ->
                            playedTrackId = startId
                            openedNowPlaying = true
                        },
                        onTogglePlayPause = {},
                        onToggleFavorite = {},
                        onSelectSortMode = {},
                        onToggleFavoritesOnly = {},
                        onAddSongs = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithText("Midnight Horizon").fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("Solar Drift", substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithText("MP3 · 3:34", substring = true).fetchSemanticsNodes().isNotEmpty())

        // Tapping the track row plays it directly and opens Now Playing with zero intermediate menus
        composeRule.onNodeWithTag("library_song_card_track_101").performClick()
        composeRule.waitForIdle()
        assertEquals("track_101", playedTrackId)
        assertTrue(openedNowPlaying)
    }

    // 3. Duplicate Detection & Backup Status: Scans both backed up & unbacked items and displays badges
    @Test
    fun duplicatesScreen_displaysBackedUpAndNotBackedUpBadgesAccurately() {
        val backedUpItem = DeviceDuplicateItem(
            key = "dup_backed_1",
            uriString = "content://media/1",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "PhotoBacked.jpg",
            folderName = "Camera",
            dateModifiedMs = 1700000000000L,
            sizeBytes = 2_500_000L,
            mimeType = "image/jpeg",
            isBackedUp = true
        )
        val unbackedItem = DeviceDuplicateItem(
            key = "dup_unbacked_2",
            uriString = "content://media/2",
            safTreeUri = null,
            sourceType = DeviceDuplicateSourceType.MEDIASTORE,
            displayName = "PhotoUnbacked.jpg",
            folderName = "Downloads",
            dateModifiedMs = 1700000050000L,
            sizeBytes = 2_500_000L,
            mimeType = "image/jpeg",
            isBackedUp = false
        )

        val state = DeviceDuplicateScanState(
            phase = DeviceDuplicateScanPhase.COMPLETED,
            hasSelectedFolders = true,
            groups = listOf(
                DeviceDuplicateGroup(
                    sha256Hash = "sha_match_backed_unbacked",
                    fileSize = 2_500_000L,
                    items = listOf(backedUpItem, unbackedItem)
                )
            ),
            selectedKeys = setOf(unbackedItem.key)
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalAnimationsEnabled provides false) {
                TeleVaultTheme {
                    DuplicatesScreen(
                        scanState = state,
                        onBack = {},
                        onStartScan = {},
                        onCancelScan = {},
                        onToggleSelect = {},
                        onSelectExtras = {},
                        onClearSelection = {},
                        onDeleteSafItems = {},
                        onMediaStoreDeleted = {},
                        onNotifyUser = {}
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue(composeRule.onAllNodesWithTag("duplicate_backup_status_PhotoBacked.jpg", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(composeRule.onAllNodesWithTag("duplicate_backup_status_PhotoUnbacked.jpg", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }

    // 4. Trash Gallery Interface & Preview: Grid layout with photo/video preview dialog
    @Test
    fun recycleBinScreen_rendersGalleryGrid_andOpensMediaPreviewOnTap() {
        val trashedPhoto = CloudFileEntity(
            internalId = "trash_file_1",
            telegramChannelId = -100123L,
            telegramMessageId = 55L,
            originalFilename = "SunsetBeach.jpg",
            mimeType = "image/jpeg",
            fileSize = 3_200_000L,
            sha256Hash = "hash_sunset",
            uploadTimestamp = System.currentTimeMillis() - 100000L,
            isDeleted = true,
            deletedAt = System.currentTimeMillis() - 50000L,
            mediaWidth = 3840,
            mediaHeight = 2160
        )

        var restoredId: String? = null
        var permanentlyDeletedId: String? = null

        composeRule.setContent {
            TeleVaultTheme {
                RecycleBinScreen(
                    deletedFiles = listOf(trashedPhoto),
                    onBack = {},
                    onRestoreFiles = { restoredId = it.firstOrNull() },
                    onPermanentDelete = { permanentlyDeletedId = it.firstOrNull() },
                    onEmptyBin = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("recycle_bin_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("trash_tile_SunsetBeach.jpg").assertIsDisplayed()

        composeRule.onNodeWithTag("trash_tile_SunsetBeach.jpg").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Trash Preview").assertIsDisplayed()
        composeRule.onNodeWithTag("trash_preview_restore_button").assertIsDisplayed()
        composeRule.onNodeWithTag("trash_preview_delete_button").assertIsDisplayed()

        composeRule.onNodeWithTag("trash_preview_restore_button").performClick()
        composeRule.waitForIdle()
        assertEquals("trash_file_1", restoredId)
    }

    // 5 & 6. Batch Deletion & Network Safety: Never marks deleted if network delete fails
    @Test
    fun batchDeletion_safeSyncRollbackOnNetworkFailure_preservesFiles() = runBlocking {
        val fakeTdLib = FakeTdLibGateway(failDeleteMessages = true)
        val tombstoneStore = DeletedMediaTombstoneStore(context)
        val cloudFileDao = db.cloudFileDao()
        val fileVersionDao = db.fileVersionDao()
        val settingsRepo = AppSettingsRepository(context)
        settingsRepo.setSelectedChannel(-100123L, "Test Channel", true)

        val storageRepo = StorageRepository(
            context = context,
            tdLibGateway = fakeTdLib,
            cloudFileDao = cloudFileDao,
            virtualFolderDao = db.virtualFolderDao(),
            photoAlbumDao = db.photoAlbumDao(),
            pendingUploadDao = db.pendingUploadDao(),
            fileVersionDao = fileVersionDao,
            transferRecordDao = db.transferRecordDao(),
            backupFolderDao = db.backupFolderDao(),
            backupTrackedFileDao = db.backupTrackedFileDao(),
            backupHistoryDao = db.backupHistoryDao(),
            settingsRepository = settingsRepo,
            cryptoManager = cryptoManager,
            contentIndexer = ContentIndexer(),
            tombstoneStore = tombstoneStore
        )

        val opsRepo = CloudOperationsRepository(
            context = context,
            tdLibGateway = fakeTdLib,
            cloudFileDao = cloudFileDao,
            fileVersionDao = fileVersionDao,
            pendingUploadDao = db.pendingUploadDao(),
            transferRecordDao = db.transferRecordDao(),
            settingsRepository = settingsRepo,
            storageRepository = storageRepo,
            cryptoManager = cryptoManager,
            contentIndexer = ContentIndexer(),
            tombstoneStore = tombstoneStore
        )

        val files = (1..3).map { i ->
            CloudFileEntity(
                internalId = "batch_del_$i",
                telegramChannelId = -100123L,
                telegramMessageId = 200L + i,
                originalFilename = "file_$i.jpg",
                mimeType = "image/jpeg",
                fileSize = 1000L * i,
                sha256Hash = "hash_$i",
                uploadTimestamp = System.currentTimeMillis(),
                isDeleted = false
            )
        }
        cloudFileDao.upsertAll(files)

        // 1. Move to Recycle Bin (soft delete batch)
        val moveResult = opsRepo.moveToRecycleBin(files.map { it.internalId })
        assertTrue(moveResult.isSuccess)
        assertEquals(3, moveResult.getOrNull())

        val trashedInDb = cloudFileDao.getFilesByIds(files.map { it.internalId })
        assertTrue(trashedInDb.all { it.isDeleted })

        // 2. Permanent Delete with network failure:
        val permDeleteResult = opsRepo.permanentlyDeleteFromRecycleBin(files.map { it.internalId })
        assertTrue("Permanent delete must return failure on network error", permDeleteResult.isFailure)

        // The files must still be safely in Room database! No file loss!
        val remainingInDb = cloudFileDao.getFilesByIds(files.map { it.internalId })
        assertEquals(3, remainingInDb.size)
        assertFalse(tombstoneStore.isCloudDeleted("batch_del_1", -100123L, 201L))

        // 3. Network restored: permanent delete succeeds
        fakeTdLib.failDeleteMessages = false
        val successResult = opsRepo.permanentlyDeleteFromRecycleBin(files.map { it.internalId })
        assertTrue(successResult.isSuccess)

        val deletedFromDb = cloudFileDao.getFilesByIds(files.map { it.internalId })
        assertTrue("Files should be deleted only after network operation succeeds", deletedFromDb.isEmpty())
        assertEquals(3, fakeTdLib.deletedMessageIds.size)
    }

    @Test
    fun deleteFoldersBulk_movesContainedFilesToTrashAndDeletesFolder() = runBlocking {
        val fakeTdLib = FakeTdLibGateway()
        val tombstoneStore = DeletedMediaTombstoneStore(context)
        val cloudFileDao = db.cloudFileDao()
        val virtualFolderDao = db.virtualFolderDao()
        val settingsRepo = AppSettingsRepository(context)
        settingsRepo.setSelectedChannel(-100123L, "Test Channel", true)

        val storageRepo = StorageRepository(
            context = context,
            tdLibGateway = fakeTdLib,
            cloudFileDao = cloudFileDao,
            virtualFolderDao = virtualFolderDao,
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

        val folder = com.example.database.VirtualFolderEntity(
            folderId = "folder_del_1",
            name = "To Delete",
            parentFolderId = null,
            createdAt = 1L
        )
        virtualFolderDao.upsert(folder)

        val insideFile = CloudFileEntity(
            internalId = "inside_file_1",
            telegramChannelId = -100123L,
            telegramMessageId = 301L,
            originalFilename = "report.pdf",
            mimeType = "application/pdf",
            fileSize = 4096L,
            sha256Hash = "hash_inside",
            uploadTimestamp = System.currentTimeMillis(),
            folderId = "folder_del_1",
            isDeleted = false
        )
        cloudFileDao.upsert(insideFile)

        val result = storageRepo.deleteFoldersBulk(listOf("folder_del_1"))
        assertTrue(result.isSuccess)

        val updatedFile = cloudFileDao.getFileById("inside_file_1")
        assertTrue("Contained file should be moved to Trash", updatedFile?.isDeleted == true)
        assertEquals(null, updatedFile?.folderId)
        assertTrue("Folder should be deleted", virtualFolderDao.getAllFolders().none { it.folderId == "folder_del_1" })
    }
}
