package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import coil.request.CachePolicy
import coil.size.Dimension
import coil.size.Precision
import coil.size.Size
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.gallery.FilesScreen
import com.example.gallery.ViewerImageCacheHelper
import com.example.gallery.ViewerPaginationHelper
import com.example.storage.CloudMetadataCodec
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.FileMetadataPayload
import com.example.sync.ChannelSyncEngine
import com.example.sync.GallerySyncPhase
import com.example.sync.SyncProgressHelper
import com.example.sync.SyncProgressState
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.SyncProgressBanner
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class SyncProgressAndSwipeViewerTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun syncProgressHelper_computesDeltaCutoffOverlapProgressAndLabelsCorrectly() {
        // Channel cursor matches target channel -> uses max of DB max & persisted cursor
        assertEquals(
            850L,
            SyncProgressHelper.computeDeltaCutoffMessageId(
                dbMaxMessageId = 720L,
                persistedChannelId = 42L,
                persistedMessageId = 850L,
                targetChannelId = 42L
            )
        )
        // Channel mismatch ignores stale persisted cursor from other channel
        assertEquals(
            720L,
            SyncProgressHelper.computeDeltaCutoffMessageId(
                dbMaxMessageId = 720L,
                persistedChannelId = 99L,
                persistedMessageId = 950L,
                targetChannelId = 42L
            )
        )

        // Overlap detection short-circuits cleanly on delta cutoff
        assertTrue(
            SyncProgressHelper.hasReachedIncrementalOverlap(
                records = emptyList(),
                oldestRawMessageId = 800L,
                deltaCutoffMessageId = 850L,
                newRecordsInPage = 0,
                pageIndex = 0
            )
        )
        assertFalse(
            SyncProgressHelper.hasReachedIncrementalOverlap(
                records = emptyList(),
                oldestRawMessageId = 900L,
                deltaCutoffMessageId = 850L,
                newRecordsInPage = 2,
                pageIndex = 0
            )
        )

        // Unknown total stays indeterminate (total = 0)
        assertEquals(
            12 to 0,
            SyncProgressHelper.computeProgressCounts(
                processed = 12,
                reportedTotal = null,
                existingCount = 0,
                isIncremental = false,
                overlapReached = false
            )
        )
        // Known total transitions cleanly to determinate processed/total
        assertEquals(
            120 to 450,
            SyncProgressHelper.computeProgressCounts(
                processed = 120,
                reportedTotal = 450,
                existingCount = 0,
                isIncremental = false,
                overlapReached = false
            )
        )

        // Status label formatting
        assertEquals(
            "Checking for new files",
            SyncProgressHelper.formatSyncLabel(
                SyncProgressState(isSyncing = true, phase = GallerySyncPhase.CHECKING, processedCount = 0, totalCount = 0)
            )
        )
        assertEquals(
            "Syncing 120 / 450...",
            SyncProgressHelper.formatSyncLabel(
                SyncProgressState(isSyncing = true, phase = GallerySyncPhase.CHECKING, processedCount = 120, totalCount = 450)
            )
        )
    }

    @Test
    fun channelSyncEngine_emitsProgressiveBatchesDuringHistorySyncAndStopsAtCursorOnIncremental() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            settings.setSelectedChannel(channelId = 555L, title = "TeleVault Batch Test", verified = true)
            val tombstones = DeletedMediaTombstoneStore(context)
            val page2Gate = CompletableDeferred<Unit>()
            val gateway = PagedSyncFakeGateway(page2Gate = page2Gate).apply {
                pagesByCursor[0L] = ChannelHistoryPage(
                    records = listOf(
                        makeFileMessage(chatId = 555L, msgId = 200L, id = "cf_200"),
                        makeFileMessage(chatId = 555L, msgId = 190L, id = "cf_190")
                    ),
                    rawCount = 2,
                    oldestRawMessageId = 190L,
                    totalCount = 4
                )
                pagesByCursor[190L] = ChannelHistoryPage(
                    records = listOf(
                        makeFileMessage(chatId = 555L, msgId = 180L, id = "cf_180"),
                        makeFileMessage(chatId = 555L, msgId = 170L, id = "cf_170")
                    ),
                    rawCount = 2,
                    oldestRawMessageId = 170L,
                    totalCount = 4
                )
            }
            val engine = ChannelSyncEngine(
                tdLibGateway = gateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                settingsRepository = settings,
                tombstoneStore = tombstones,
                channelScanStateDao = db.channelScanStateDao()
            )

            // Launch full history reconstruction asynchronously while page 2 is gated
            val syncDeferred = async(Dispatchers.IO) {
                engine.reconstructFromChannelHistory(555L)
            }

            // Wait briefly for page 1 batch upsert while page 2 is still blocked
            var observedAfterPage1 = emptyList<CloudFileEntity>()
            repeat(50) {
                observedAfterPage1 = db.cloudFileDao().observeFilesForChannelOrLocal(555L).first()
                if (observedAfterPage1.size >= 2) return@repeat
                delay(20L)
            }
            assertEquals(2, observedAfterPage1.size)
            assertTrue(engine.syncState.value.isSyncing)

            // Release page 2 and complete reconstruction
            page2Gate.complete(Unit)
            val result = syncDeferred.await()
            assertTrue(result.isSuccess)
            assertFalse(engine.syncState.value.isSyncing)

            val allAfterHistory = db.cloudFileDao().getAllFilesForChannel(555L)
            assertEquals(4, allAfterHistory.size)
            assertEquals(200L, settings.getSnapshot().lastSyncedMessageId)
            assertEquals(555L, settings.getSnapshot().lastSyncedChannelId)
            assertTrue(engine.hasCachedSyncState(555L))

            // Incremental reopen: new message 210 arrives, page 1 hits cutoff 200 -> stops without fetching older pages
            gateway.requestedCursors.clear()
            gateway.page2Gate = null
            gateway.pagesByCursor[0L] = ChannelHistoryPage(
                records = listOf(
                    makeFileMessage(chatId = 555L, msgId = 210L, id = "cf_210"),
                    makeFileMessage(chatId = 555L, msgId = 200L, id = "cf_200")
                ),
                rawCount = 2,
                oldestRawMessageId = 200L,
                totalCount = 5
            )
            val inc = engine.syncIncremental()
            assertTrue(inc.isSuccess)
            assertEquals(listOf(0L), gateway.requestedCursors)
            assertEquals(5, db.cloudFileDao().getAllFilesForChannel(555L).size)
            assertEquals(210L, settings.getSnapshot().lastSyncedMessageId)
        } finally {
            db.close()
        }
    }

    @Test
    fun syncProgressBanner_switchesIndeterminateToDeterminateAndHidesWhenComplete() {
        val stateHolder = mutableStateOf(
            SyncProgressState(
                isSyncing = true,
                phase = GallerySyncPhase.CHECKING,
                processedCount = 0,
                totalCount = 0
            )
        )

        composeRule.setContent {
            TeleVaultTheme {
                SyncProgressBanner(
                    syncState = stateHolder.value,
                    onRetrySync = {},
                    tagPrefix = "gallery_sync",
                    showUpToDateConfirmation = false
                )
            }
        }

        composeRule.onNodeWithTag("gallery_sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Checking for new files").assertIsDisplayed()

        // Total count discovered -> switches to determinate label & animated progress bar
        composeRule.runOnIdle {
            stateHolder.value = SyncProgressState(
                isSyncing = true,
                phase = GallerySyncPhase.CHECKING,
                processedCount = 120,
                totalCount = 450
            )
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Syncing 120 / 450...").assertIsDisplayed()

        // Sync completes -> progress bar hides automatically
        composeRule.runOnIdle {
            stateHolder.value = SyncProgressState(
                isSyncing = false,
                phase = GallerySyncPhase.IDLE,
                processedCount = 450,
                totalCount = 450
            )
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_sync_progress_bar").assertDoesNotExist()
    }

    @Test
    fun filesScreen_rendersDeterminateSyncProgressBannerWhileSyncing() {
        composeRule.setContent {
            TeleVaultTheme {
                FilesScreen(
                    allFiles = emptyList(),
                    folders = emptyList(),
                    pendingUploads = emptyList(),
                    syncState = SyncProgressState(
                        isSyncing = true,
                        phase = GallerySyncPhase.CHECKING,
                        processedCount = 3,
                        totalCount = 10
                    ),
                    onSwitchToPhotos = {},
                    onOpenAlbums = {},
                    onOpenVideos = {},
                    onOpenSettings = {},
                    onOpenUploadSheet = {},
                    onUploadDocuments = { _, _ -> },
                    onCreateFolder = { _, _ -> },
                    onDeleteFolder = {},
                    onOpenViewer = {},
                    onDownloadOffline = {},
                    onShareFile = {},
                    onRenameFile = { _, _ -> },
                    onMoveFiles = { _, _ -> },
                    onDeleteFiles = {}
                )
            }
        }

        composeRule.onNodeWithTag("files_sync_status_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("files_sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Syncing 3 / 10...").assertIsDisplayed()
    }

    @Test
    fun viewerPaginationHelper_deduplicatesAndComputesPlusMinusTwoPreloadOrderAndCacheParity() {
        val sampleIds = listOf("p1", "p2", "p1", "p3", "p4", "p5", "p2")
        val deduped = ViewerPaginationHelper.deduplicateById(sampleIds) { it }
        assertEquals(listOf("p1", "p2", "p3", "p4", "p5"), deduped)

        // Middle index -> [+1, -1, +2, -2]
        assertEquals(listOf(3, 1, 4, 0), ViewerPaginationHelper.computePreloadIndices(currentPage = 2, totalCount = 5, radius = 2))
        // Start boundary -> [1, 2]
        assertEquals(listOf(1, 2), ViewerPaginationHelper.computePreloadIndices(currentPage = 0, totalCount = 5, radius = 2))
        // End boundary -> [3, 2]
        assertEquals(listOf(3, 2), ViewerPaginationHelper.computePreloadIndices(currentPage = 4, totalCount = 5, radius = 2))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val targetPx = ViewerImageCacheHelper.computeViewerTargetPx(1080, 2400)
        val cacheKey = ViewerImageCacheHelper.buildViewerCacheKey("base_item_42", targetPx)
        val request = ViewerImageCacheHelper.buildViewerPhotoRequest(
            context = context,
            data = Uri.parse("content://media/external/images/media/42"),
            cacheKey = cacheKey,
            targetPx = targetPx,
            disableDiskCache = true
        )
        assertEquals(cacheKey, request.memoryCacheKey?.key)
        assertEquals(Precision.INEXACT, request.precision)
        assertEquals(CachePolicy.ENABLED, request.memoryCachePolicy)
        assertTrue(request.transitionFactory === coil.transition.Transition.Factory.NONE)
        assertNotNull(request.sizeResolver)
        runBlocking {
            assertEquals(Size(Dimension(targetPx), Dimension(targetPx)), request.sizeResolver.size())
        }

        // Adaptive preload radius: radius = 1 for high-res images (>= 2048px), 2 for normal
        assertEquals(1, ViewerPaginationHelper.computeAdaptivePreloadRadius(targetPx = 2048))
        assertEquals(2, ViewerPaginationHelper.computeAdaptivePreloadRadius(targetPx = 1440))
        assertEquals(listOf(3, 1), ViewerPaginationHelper.computePreloadIndices(currentPage = 2, totalCount = 5, radius = 1))
    }

    @Test
    fun channelSyncEngine_olderResponsesDoNotOverwriteNewerData() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            settings.setSelectedChannel(channelId = 556L, title = "TeleVault Version Test", verified = true)
            val tombstones = DeletedMediaTombstoneStore(context)
            val gateway = PagedSyncFakeGateway().apply {
                val newerPayload = FileMetadataPayload(
                    internalId = "cf_stable_doc",
                    originalFilename = "contract_v2.pdf",
                    mimeType = "application/pdf",
                    fileSize = 4096L,
                    sha256Hash = "2".repeat(64),
                    uploadTimestamp = 1700002000000L,
                    versionNumber = 2
                )
                val olderPayload = FileMetadataPayload(
                    internalId = "cf_stable_doc",
                    originalFilename = "contract_v1.pdf",
                    mimeType = "application/pdf",
                    fileSize = 2048L,
                    sha256Hash = "1".repeat(64),
                    uploadTimestamp = 1700001000000L,
                    versionNumber = 1
                )
                pagesByCursor[0L] = ChannelHistoryPage(
                    records = listOf(
                        TelegramMessageRecord(
                            messageId = 500L,
                            chatId = 556L,
                            dateEpochSeconds = 1700002000L,
                            caption = CloudMetadataCodec.encodeFileCaption(newerPayload),
                            fileId = 1500,
                            remoteFileId = "remote_500",
                            fileName = "contract_v2.pdf",
                            mimeType = "application/pdf",
                            fileSize = 4096L,
                            thumbnailFileId = null,
                            thumbnailRemoteFileId = null
                        ),
                        TelegramMessageRecord(
                            messageId = 100L,
                            chatId = 556L,
                            dateEpochSeconds = 1700001000L,
                            caption = CloudMetadataCodec.encodeFileCaption(olderPayload),
                            fileId = 1100,
                            remoteFileId = "remote_100",
                            fileName = "contract_v1.pdf",
                            mimeType = "application/pdf",
                            fileSize = 2048L,
                            thumbnailFileId = null,
                            thumbnailRemoteFileId = null
                        )
                    ),
                    rawCount = 2,
                    oldestRawMessageId = 100L,
                    totalCount = 2
                )
            }
            val engine = ChannelSyncEngine(
                tdLibGateway = gateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                settingsRepository = settings,
                tombstoneStore = tombstones,
                channelScanStateDao = db.channelScanStateDao()
            )

            val res = engine.reconstructFromChannelHistory(556L)
            assertTrue(res.isSuccess)

            val files = db.cloudFileDao().getAllFilesForChannel(556L)
            assertEquals(1, files.size)
            val doc = files.first()
            assertEquals("contract_v2.pdf", doc.originalFilename)
            assertEquals(500L, doc.telegramMessageId)
            assertEquals(2, doc.versionNumber)
            assertEquals("2".repeat(64), doc.sha256Hash)
        } finally {
            db.close()
        }
    }

    @Test
    fun channelSyncEngine_unrecoveredFilesNeverDeletedUnlessExplicitlyConfirmed() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            settings.setSelectedChannel(channelId = 557L, title = "TeleVault Safe Delete Test", verified = true)
            val tombstones = DeletedMediaTombstoneStore(context)
            // Seed a cached file in Room that won't be in the initial history page
            val cachedFile = CloudFileEntity(
                internalId = "cf_cached_local",
                telegramChannelId = 557L,
                telegramMessageId = 300L,
                telegramFileId = 1300,
                telegramRemoteFileId = "remote_300",
                originalFilename = "pre_cached.jpg",
                mimeType = "image/jpeg",
                fileSize = 5000L,
                sha256Hash = "c".repeat(64),
                uploadTimestamp = 1700000500000L,
                syncStatus = SyncStatus.SYNCED.name
            )
            db.cloudFileDao().upsert(cachedFile)

            val gateway = PagedSyncFakeGateway().apply {
                pagesByCursor[0L] = ChannelHistoryPage(
                    records = listOf(makeFileMessage(chatId = 557L, msgId = 500L, id = "cf_500")),
                    rawCount = 1,
                    oldestRawMessageId = 500L,
                    totalCount = 2
                )
                // Message 300 still exists on server (not confirmed deleted)
                freshMessages[300L] = makeFileMessage(chatId = 557L, msgId = 300L, id = "cf_cached_local")
            }
            val engine = ChannelSyncEngine(
                tdLibGateway = gateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                settingsRepository = settings,
                tombstoneStore = tombstones,
                channelScanStateDao = db.channelScanStateDao()
            )

            // Partial response / message not confirmed deleted -> cached file MUST NOT be deleted
            engine.reconstructFromChannelHistory(557L)
            val filesAfterScan = db.cloudFileDao().getAllFilesForChannel(557L)
            assertTrue("Cached file must be preserved", filesAfterScan.any { it.internalId == "cf_cached_local" })

            // Now simulate explicit remote deletion confirmation (404 Not Found)
            gateway.freshMessages[300L] = null // Will return 404 Not Found error
            engine.reconstructFromChannelHistory(557L)
            val filesAfterConfirmedDelete = db.cloudFileDao().getAllFilesForChannel(557L)
            assertFalse("Confirmed deleted file must now be removed", filesAfterConfirmedDelete.any { it.internalId == "cf_cached_local" })
        } finally {
            db.close()
        }
    }

    private fun makeFileMessage(chatId: Long, msgId: Long, id: String): TelegramMessageRecord {
        val payload = FileMetadataPayload(
            internalId = id,
            originalFilename = "photo_$id.jpg",
            mimeType = "image/jpeg",
            fileSize = 2048L,
            sha256Hash = id.padEnd(64, 'a').take(64),
            uploadTimestamp = 1700000000000L + msgId
        )
        return TelegramMessageRecord(
            messageId = msgId,
            chatId = chatId,
            dateEpochSeconds = 1700000000L + msgId,
            caption = CloudMetadataCodec.encodeFileCaption(payload),
            fileId = (msgId + 1000).toInt(),
            remoteFileId = "remote_$id",
            fileName = "photo_$id.jpg",
            mimeType = "image/jpeg",
            fileSize = 2048L,
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
    }
}

private class PagedSyncFakeGateway(
    var page2Gate: CompletableDeferred<Unit>? = null
) : TdLibGateway {
    val pagesByCursor = linkedMapOf<Long, ChannelHistoryPage>()
    val requestedCursors = mutableListOf<Long>()

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()
    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()
    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 4)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    override fun initialize(credentials: TelegramApiCredentials) = Unit
    override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
    override suspend fun submitAuthCode(code: String) = Result.success(Unit)
    override suspend fun resendAuthCode() = Result.success(Unit)
    override suspend fun submitPassword(password: String) = Result.success(Unit)
    override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun loadChannels(limit: Int) = Result.success(emptyList<TelegramChannelInfo>())
    override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String) =
        Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun uploadTextMessage(chatId: Long, text: String) =
        Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String) = Result.success(Unit)
    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String) = Result.success(Unit)
    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) = Result.success(Unit)
    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> =
        Result.success(emptyList())

    override suspend fun getChatHistoryPage(chatId: Long, fromMessageId: Long, limit: Int): Result<ChannelHistoryPage> {
        requestedCursors.add(fromMessageId)
        if (fromMessageId != 0L) {
            page2Gate?.await()
        }
        return Result.success(pagesByCursor[fromMessageId] ?: ChannelHistoryPage(emptyList(), 0, null, null))
    }

    val freshMessages = mutableMapOf<Long, TelegramMessageRecord?>()

    override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
        val record = freshMessages[messageId]
        return if (record != null) {
            Result.success(record)
        } else if (freshMessages.containsKey(messageId)) {
            Result.failure(IllegalStateException("Message not found (404)"))
        } else {
            Result.success(null)
        }
    }

    override suspend fun getMessageLink(chatId: Long, messageId: Long) = Result.success("")
    override suspend fun downloadFile(fileId: Int, priority: Int) = Result.success("")
    override suspend fun resolveRemoteFileId(remoteFileId: String) = Result.success(0)
    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
