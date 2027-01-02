package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.MediaItemEntity
import com.example.database.SyncStatus
import com.example.gallery.DeviceMediaItem
import com.example.gallery.DeviceMediaRepository
import com.example.gallery.GalleryPermissionState
import com.example.gallery.GooglePhotosGalleryScreen
import com.example.gallery.MediaStoreUriResolver
import com.example.gallery.UnifiedGalleryGridEntry
import com.example.gallery.UnifiedGalleryGridPagingSource
import com.example.gallery.UnifiedGalleryItem
import com.example.gallery.UnifiedGalleryMerger
import com.example.gallery.UnifiedGalleryPagerFactory
import com.example.storage.CloudMetadataCodec
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.FileMetadataPayload
import com.example.sync.ChannelSyncEngine
import com.example.sync.GallerySyncPhase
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
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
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
import java.time.LocalDate
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class GalleryCacheFirstTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleUnifiedItem(
        id: String,
        isBackedUp: Boolean = true,
        isCloudOnly: Boolean = false
    ): UnifiedGalleryItem {
        val ts = LocalDate.of(2026, 12, 10)
            .atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val dev = if (!isCloudOnly) {
            DeviceMediaItem(
                uniqueKey = "dev_$id",
                mediaStoreId = id.hashCode().toLong().coerceAtLeast(1L),
                contentUriString = "content://media/external/images/media/${id.hashCode().coerceAtLeast(1)}",
                displayName = "IMG_$id.jpg",
                mimeType = "image/jpeg",
                isVideo = false,
                dateTakenMs = ts,
                dateModifiedSec = ts / 1000L,
                dateAddedSec = ts / 1000L,
                sortTimestampMs = ts,
                durationMs = 0L,
                sizeBytes = 1024L,
                width = 1920,
                height = 1080,
                bucketId = "camera",
                bucketName = "Camera",
                relativePath = "DCIM/Camera/"
            )
        } else null
        val cloud = if (isBackedUp || isCloudOnly) {
            CloudFileEntity(
                internalId = "c_$id",
                telegramMessageId = 100L + id.hashCode().coerceAtLeast(1),
                telegramFileId = 200 + id.hashCode().coerceAtLeast(1),
                telegramRemoteFileId = "remote_$id",
                originalFilename = "IMG_$id.jpg",
                mimeType = "image/jpeg",
                fileSize = 1024L,
                sha256Hash = "a".repeat(64),
                uploadTimestamp = ts,
                telegramChannelId = 999L,
                syncStatus = SyncStatus.SYNCED.name
            )
        } else null
        return UnifiedGalleryItem(
            stableKey = if (isCloudOnly) "cloud_c_$id" else "local_dev_$id",
            deviceItem = dev,
            cloudFile = cloud,
            isBackedUp = isBackedUp || isCloudOnly,
            isCloudOnly = isCloudOnly,
            displayName = "IMG_$id.jpg",
            isVideo = false,
            sortTimestampMs = ts,
            durationMs = 0L,
            sizeBytes = 1024L,
            bucketName = if (isCloudOnly) "Cloud" else "Camera",
            mimeType = "image/jpeg"
        )
    }

    @Test
    fun stableGridPagerController_skipsIdenticalUpdatesAndInvalidatesOnDiff() = runTest {
        val baseItems = listOf(sampleUnifiedItem("1"), sampleUnifiedItem("2"))
        val initialEntries = UnifiedGalleryMerger.buildFlattenedGridEntries(
            UnifiedGalleryMerger.groupByMonthYear(baseItems, zoneId = ZoneOffset.UTC)
        )
        val controller = UnifiedGalleryPagerFactory.StableGridPagerController(initialEntries)
        val originalPager = controller.pager

        // Same reference -> false
        assertFalse(controller.updateEntries(initialEntries))
        // Structurally identical copy -> false
        assertFalse(controller.updateEntries(initialEntries.toList()))

        // New item appended -> true, same Pager instance preserved
        val expandedItems = listOf(sampleUnifiedItem("1"), sampleUnifiedItem("2"), sampleUnifiedItem("3"))
        val expandedEntries = UnifiedGalleryMerger.buildFlattenedGridEntries(
            UnifiedGalleryMerger.groupByMonthYear(expandedItems, zoneId = ZoneOffset.UTC)
        )
        assertTrue(controller.updateEntries(expandedEntries))
        assertTrue(controller.pager === originalPager)

        val refreshed = UnifiedGalleryGridPagingSource(expandedEntries).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 60, placeholdersEnabled = true)
        ) as PagingSource.LoadResult.Page
        assertEquals(expandedEntries.size, refreshed.data.size)
    }

    @Test
    fun migration6To7_addsThumbnailLocalPathAndDaoCachesDeviceItems() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbFile = File(context.cacheDir, "migration_6_7_test.db")
        if (dbFile.exists()) dbFile.delete()

        val callback = object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(6) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `media_items` (
                        `id` TEXT NOT NULL,
                        `cloudInternalId` TEXT,
                        `deviceUniqueKey` TEXT,
                        `telegramFileId` INTEGER,
                        `telegramMessageId` INTEGER,
                        `telegramChannelId` INTEGER,
                        `localUri` TEXT,
                        `displayName` TEXT NOT NULL,
                        `mimeType` TEXT NOT NULL,
                        `type` TEXT NOT NULL,
                        `size` INTEGER NOT NULL,
                        `width` INTEGER NOT NULL,
                        `height` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `dateTaken` INTEGER NOT NULL,
                        `bucketName` TEXT NOT NULL,
                        `favorite` INTEGER NOT NULL,
                        `backupState` TEXT NOT NULL,
                        `uploadProgress` INTEGER NOT NULL,
                        `hash` TEXT NOT NULL,
                        `albumId` TEXT,
                        `isVaultLocked` INTEGER NOT NULL,
                        `trashedAt` INTEGER,
                        `trashedScope` TEXT,
                        `playbackPositionMs` INTEGER NOT NULL,
                        `subtitleUri` TEXT,
                        `lastError` TEXT,
                        `updatedAt` INTEGER NOT NULL,
                        `relativePath` TEXT,
                        `volumeName` TEXT,
                        `dateModifiedSec` INTEGER NOT NULL DEFAULT 0,
                        `mediaStoreId` INTEGER NOT NULL DEFAULT 0,
                        `uriStatus` TEXT NOT NULL DEFAULT 'UNKNOWN',
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT INTO media_items (
                        id, deviceUniqueKey, displayName, mimeType, type, size, width, height,
                        durationMs, dateTaken, bucketName, favorite, backupState, uploadProgress,
                        hash, isVaultLocked, playbackPositionMs, updatedAt, dateModifiedSec,
                        mediaStoreId, uriStatus
                    ) VALUES (
                        'm_existing', 'dev_existing', 'photo.jpg', 'image/jpeg', 'PHOTO', 2048,
                        1080, 1920, 0, 1700000000000, 'Camera', 0, 'NONE', 0, '', 0, 0,
                        1700000000000, 1700000000, 11, 'VALID'
                    )
                    """.trimIndent()
                )
            }

            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(callback)
                .build()
        )
        val sqlite = helper.writableDatabase
        CloudDatabase.MIGRATION_6_7.migrate(sqlite)
        val cursor = sqlite.query("SELECT id, thumbnailLocalPath FROM media_items WHERE id = 'm_existing'")
        assertTrue(cursor.moveToFirst())
        assertEquals("m_existing", cursor.getString(0))
        assertTrue(cursor.isNull(1))
        cursor.close()
        sqlite.close()
        helper.close()
        dbFile.delete()

        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.mediaItemDao()
            dao.upsertAll(
                listOf(
                    MediaItemEntity(
                        id = "dev_1",
                        deviceUniqueKey = "u_dev_1",
                        displayName = "local.jpg",
                        mimeType = "image/jpeg",
                        type = "PHOTO",
                        size = 4096L,
                        width = 1000,
                        height = 1000,
                        durationMs = 0L,
                        dateTaken = 2000L,
                        bucketName = "Camera"
                    ),
                    MediaItemEntity(
                        id = "cloud_1",
                        cloudInternalId = "cf_1",
                        deviceUniqueKey = null,
                        displayName = "cloud.jpg",
                        mimeType = "image/jpeg",
                        type = "PHOTO",
                        size = 8192L,
                        width = 1000,
                        height = 1000,
                        durationMs = 0L,
                        dateTaken = 3000L,
                        bucketName = "Cloud",
                        thumbnailLocalPath = "/cache/thumb_cloud_1.jpg"
                    )
                )
            )
            dao.updateThumbnailLocalPath("dev_1", "/cache/thumb_dev_1.jpg")
            val activeDevice = dao.getActiveDeviceCached()
            assertEquals(1, activeDevice.size)
            assertEquals("/cache/thumb_dev_1.jpg", activeDevice.first().thumbnailLocalPath)

            dao.deleteCloudOnlyItems()
            val remaining = dao.getAllSnapshot()
            assertEquals(1, remaining.size)
            assertEquals("dev_1", remaining.first().id)
        } finally {
            db.close()
        }
    }

    @Test
    fun deviceMediaRepository_clearCachedMetadata_emptiesStateAndSnapshot() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tombstones = DeletedMediaTombstoneStore(context)
        val resolver = MediaStoreUriResolver(context)
        val repo = DeviceMediaRepository(context, resolver, tombstones)
        repo.clearCachedMetadata()

        assertTrue(repo.mediaItems.value.isEmpty())
        assertTrue(repo.imageItems.value.isEmpty())
        assertTrue(repo.albums.value.isEmpty())
        assertTrue(repo.newItemKeys.value.isEmpty())
    }

    @Test
    fun channelSyncEngine_incrementalTracksNewItemsOfflineErrorAndReset() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            settings.setSelectedChannel(channelId = 777L, title = "Vault Test", verified = true)
            val tombstones = DeletedMediaTombstoneStore(context)
            val gateway = FakeCacheFirstGateway()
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

            // 1. New cloud photo arrives -> UP_TO_DATE with exact newItemKeys
            val payload = FileMetadataPayload(
                internalId = "cf_new_1",
                originalFilename = "vacation.jpg",
                mimeType = "image/jpeg",
                fileSize = 4096L,
                sha256Hash = "b".repeat(64),
                uploadTimestamp = 1700001000000L
            )
            gateway.pages = listOf(
                ChannelHistoryPage(
                    records = listOf(
                        TelegramMessageRecord(
                            messageId = 501L,
                            chatId = 777L,
                            dateEpochSeconds = 1700001000L,
                            caption = CloudMetadataCodec.encodeFileCaption(payload),
                            fileId = 801,
                            remoteFileId = "remote_801",
                            fileName = "vacation.jpg",
                            mimeType = "image/jpeg",
                            fileSize = 4096L,
                            thumbnailFileId = null,
                            thumbnailRemoteFileId = null
                        )
                    ),
                    rawCount = 1,
                    oldestRawMessageId = 501L
                )
            )
            val ok = engine.syncIncremental()
            assertTrue(ok.isSuccess)
            val upToDate = engine.syncState.value
            assertEquals(GallerySyncPhase.UP_TO_DATE, upToDate.phase)
            assertEquals(1, upToDate.newItemsCount)
            assertTrue(upToDate.newItemKeys.contains("cloud_cf_new_1"))
            assertFalse(upToDate.isOffline)
            assertTrue(upToDate.lastUpdatedMs > 0L)

            // 2. Network error -> ERROR with isOffline = true
            gateway.failWith = IllegalStateException("Network unreachable: no internet")
            val fail = engine.syncIncremental()
            assertTrue(fail.isFailure)
            val errorState = engine.syncState.value
            assertEquals(GallerySyncPhase.ERROR, errorState.phase)
            assertTrue(errorState.isOffline)
            assertNotNull(errorState.errorMessage)

            // 3. Logout/account switch reset -> back to clean IDLE state
            engine.resetSyncState()
            val resetState = engine.syncState.value
            assertEquals(GallerySyncPhase.IDLE, resetState.phase)
            assertEquals(0, resetState.newItemsCount)
            assertTrue(resetState.newItemKeys.isEmpty())
            assertFalse(resetState.isOffline)
        } finally {
            db.close()
        }
    }

    @Test
    fun galleryScreen_rendersSkeletonCheckingUpToDateOfflineRetryAndNewBadge() {
        var retryClicks = 0
        val syncStateHolder = androidx.compose.runtime.mutableStateOf(
            SyncProgressState(phase = GallerySyncPhase.CHECKING, isSyncing = true)
        )
        val itemsHolder = androidx.compose.runtime.mutableStateOf<List<UnifiedGalleryItem>>(emptyList())
        val isLoadingHolder = androidx.compose.runtime.mutableStateOf(true)
        val newKeysHolder = androidx.compose.runtime.mutableStateOf<Set<String>>(emptySet())

        composeRule.setContent {
            TeleVaultTheme {
                GooglePhotosGalleryScreen(
                    deviceMediaItems = emptyList(),
                    deviceAlbums = emptyList(),
                    permissionState = GalleryPermissionState.FULL_GRANTED,
                    isLoadingMedia = isLoadingHolder.value,
                    unifiedGalleryItems = itemsHolder.value,
                    syncState = syncStateHolder.value,
                    newItemKeys = newKeysHolder.value,
                    onRefreshGallery = {},
                    onOpenDeviceViewer = { _, _ -> },
                    onUploadSelectedUris = {},
                    onShareDeviceItems = {},
                    onRetrySync = { retryClicks++ }
                )
            }
        }

        // First launch: skeleton tiles + "Checking for new files" progress bar
        composeRule.onNodeWithTag("gallery_skeleton_grid").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_sync_progress_bar").assertIsDisplayed()
        composeRule.onNodeWithText("Checking for new files").assertIsDisplayed()

        // Saved item arrives + sync finishes -> skeleton gone, "Up to date" row remains hidden (per upper layout redesign) + "New" badge visible
        val item = sampleUnifiedItem("42", isBackedUp = true)
        composeRule.runOnIdle {
            itemsHolder.value = listOf(item)
            isLoadingHolder.value = false
            newKeysHolder.value = setOf(item.stableKey)
            syncStateHolder.value = SyncProgressState(
                phase = GallerySyncPhase.UP_TO_DATE,
                newItemsCount = 1,
                newItemKeys = setOf(item.stableKey),
                lastUpdatedMs = System.currentTimeMillis()
            )
        }
        composeRule.mainClock.advanceTimeBy(500L)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Up to date \u2022 1 new").assertDoesNotExist()
        composeRule.onNodeWithTag("gallery_new_badge_${item.stableKey}", useUnmergedTree = true).assertIsDisplayed()

        // Offline error -> keeps showing saved gallery item + retry message
        composeRule.runOnIdle {
            syncStateHolder.value = SyncProgressState(
                phase = GallerySyncPhase.ERROR,
                isOffline = true,
                errorMessage = "Offline \u2022 Showing saved gallery"
            )
        }
        composeRule.mainClock.advanceTimeBy(400L)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("gallery_tile_${item.stableKey}").assertIsDisplayed()
        composeRule.onNodeWithText("Offline \u2022 Showing saved gallery").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_sync_retry_button").performClick()
        assertEquals(1, retryClicks)
    }
}

private class FakeCacheFirstGateway : TdLibGateway {
    var pages: List<ChannelHistoryPage> = emptyList()
    var failWith: Throwable? = null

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
        failWith?.let { return Result.failure(it) }
        val page = if (fromMessageId == 0L) pages.firstOrNull() else null
        return Result.success(page ?: ChannelHistoryPage(emptyList(), 0, null))
    }

    override suspend fun getMessageLink(chatId: Long, messageId: Long) = Result.success("")
    override suspend fun downloadFile(fileId: Int, priority: Int) = Result.success("")
    override suspend fun resolveRemoteFileId(remoteFileId: String) = Result.success(0)
    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
