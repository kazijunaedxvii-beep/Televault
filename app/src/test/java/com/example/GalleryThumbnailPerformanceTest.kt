package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.core.util.MediaIdentityUtils
import com.example.database.CloudDatabase
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.search.ContentIndexer
import com.example.storage.DeletedMediaTombstoneStore
import com.example.storage.GalleryScrollGate
import com.example.storage.LifoThumbnailRequestQueue
import com.example.storage.MediaPreloadManager
import com.example.storage.MicroThumbnailStore
import com.example.storage.PersistentNegativeThumbnailStore
import com.example.storage.StorageRepository
import com.example.storage.ThumbnailCacheKeyBuilder
import com.example.storage.ThumbnailEventBus
import com.example.sync.ChannelSyncEngine
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.telegram.ChannelPermissionStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class GalleryThumbnailPerformanceTest {

    @Test
    fun stableThumbnailCacheKey_survivesUrlAndFileIdRotation_andNormalizesBuckets() {
        val original = CloudFileEntity(
            internalId = "vid_1",
            telegramChannelId = -100123L,
            telegramMessageId = 77L,
            telegramFileId = 5001,
            telegramRemoteFileId = "REM_VIDEO_UNIQUE_A",
            thumbnailFileId = 9001,
            thumbnailRemoteFileId = "REM_THUMB_UNIQUE_A",
            originalFilename = "clip.mp4",
            mimeType = "video/mp4",
            fileSize = 12_000_000L,
            sha256Hash = "a".repeat(64),
            uploadTimestamp = 1_750_000_000_000L,
            syncStatus = SyncStatus.SYNCED.name,
            versionNumber = 1
        )
        // Simulate rotated ephemeral TDLib fileIds & changed local path / expiring URL token
        val rotated = original.copy(
            telegramFileId = 88888,
            thumbnailFileId = 99999,
            thumbnailLocalPath = "/tmp/signed_token_rotated_123.jpg"
        )

        val keyA = MediaIdentityUtils.buildStableThumbnailCacheKey(original, sizeBucketPx = 288)
        val keyB = MediaIdentityUtils.buildStableThumbnailCacheKey(rotated, sizeBucketPx = 310)
        assertEquals("Stable key must survive fileId/URL rotation and share 320px bucket", keyA, keyB)

        val keyNewVersion = MediaIdentityUtils.buildStableThumbnailCacheKey(rotated.copy(versionNumber = 2), sizeBucketPx = 320)
        assertNotEquals("New version must invalidate thumbnail cache key", keyA, keyNewVersion)

        val keyDifferentRemote = MediaIdentityUtils.buildStableThumbnailCacheKey(
            rotated.copy(thumbnailRemoteFileId = "REM_THUMB_UNIQUE_B"),
            sizeBucketPx = 320
        )
        assertNotEquals("Different Telegram unique file id must yield distinct key", keyA, keyDifferentRemote)
        assertEquals(320, ThumbnailCacheKeyBuilder.normalizeSizeBucket(288))
        assertEquals(480, ThumbnailCacheKeyBuilder.normalizeSizeBucket(400))
    }

    @Test
    fun lifoThumbnailQueue_dispatchesNewestVisibleFirst_andCancelsScrolledOutKeys() {
        val queue = LifoThumbnailRequestQueue<String>(maxPending = 16)
        // Enqueue older scrolled-past visible tiles first, then newly visible row tiles
        queue.enqueue("old_1", "old_1", priority = MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
        queue.enqueue("old_2", "old_2", priority = MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
        queue.enqueue("look_1", "look_1", priority = MediaPreloadManager.PRIORITY_LOOKAHEAD_THUMB)
        queue.enqueue("new_1", "new_1", priority = MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
        queue.enqueue("new_2", "new_2", priority = MediaPreloadManager.PRIORITY_VISIBLE_THUMB)

        // Newest visible items MUST pop before older scrolled-past ones (LIFO)
        assertEquals("new_2", queue.pollNext()?.key)
        assertEquals("new_1", queue.pollNext()?.key)

        // removeBelowPriority drops lookahead while preserving visible items
        val droppedLookahead = queue.removeBelowPriority(MediaPreloadManager.PRIORITY_VISIBLE_THUMB)
        assertEquals(listOf("look_1"), droppedLookahead)

        // retainOnlyKeys cancels offscreen old items immediately
        val droppedOffscreen = queue.retainOnlyKeys(setOf("old_2"))
        assertEquals(listOf("old_1"), droppedOffscreen)
        assertEquals("old_2", queue.pollNext()?.key)
        assertNull(queue.pollNext())
    }

    @Test
    fun thumbnailEventBus_emitsTilesIndependently_withoutBatchBarrier() = runBlocking {
        val bus = ThumbnailEventBus()
        val emitted = CopyOnWriteArrayList<Pair<String, String>>()
        val collectorJob = launch(Dispatchers.Unconfined) {
            bus.events.collect { emitted.add(it) }
        }

        val slowTileGate = CompletableDeferred<Unit>()
        val slowTask = async(Dispatchers.IO) {
            slowTileGate.await()
            bus.emitReady("vid_slow", "/thumbs/vid_slow.jpg")
        }

        // Fast tile finishes while slow tile is still blocked — MUST emit immediately
        bus.emitReady("vid_fast", "/thumbs/vid_fast.jpg")
        assertEquals("/thumbs/vid_fast.jpg", bus.peekReadyPath("vid_fast"))
        assertNull(bus.peekReadyPath("vid_slow"))
        assertEquals(listOf("vid_fast" to "/thumbs/vid_fast.jpg"), emitted.toList())

        // Now let slow tile finish
        slowTileGate.complete(Unit)
        slowTask.await()
        assertEquals(2, emitted.size)
        assertEquals("vid_fast", emitted[0].first)
        assertEquals("vid_slow", emitted[1].first)

        collectorJob.cancel()
    }

    @Test
    fun persistentNegativeStore_survivesReload_andDistinguishesTransientFailures() {
        var fakeNowMs = 1_000_000L
        val context: Context = ApplicationProvider.getApplicationContext()
        val backingFile = File(context.cacheDir, "test_neg_thumbs_${System.nanoTime()}.tsv")
        try {
            val store1 = PersistentNegativeThumbnailStore(
                backingFile = backingFile,
                clockMs = { fakeNowMs }
            )
            store1.markPermanentMissing("thumb_legacy_video_1", reason = "no_thumb_file_id")
            store1.markTransientFailure("thumb_flaky_2", reason = "timeout", ttlMs = 30_000L)

            assertTrue(store1.isSuppressed("thumb_legacy_video_1"))
            assertTrue(store1.isPermanentMissing("thumb_legacy_video_1"))
            assertTrue(store1.isSuppressed("thumb_flaky_2"))
            assertFalse(store1.isPermanentMissing("thumb_flaky_2"))

            // Clearing transient misses keeps permanent miss intact
            store1.clearTransientOnly()
            assertTrue(store1.isSuppressed("thumb_legacy_video_1"))
            assertFalse(store1.isSuppressed("thumb_flaky_2"))

            // Re-add transient and test TTL expiry
            store1.markTransientFailure("thumb_flaky_3", reason = "net_reset", ttlMs = 10_000L)
            fakeNowMs += 15_000L
            assertFalse(store1.isSuppressed("thumb_flaky_3"))

            // Simulate fresh app restart: reload from disk file
            val store2 = PersistentNegativeThumbnailStore(
                backingFile = backingFile,
                clockMs = { fakeNowMs }
            )
            assertTrue(
                "Permanent missing-thumbnail mark must persist across restarts",
                store2.isPermanentMissing("thumb_legacy_video_1")
            )
            assertTrue(store2.isSuppressed("thumb_legacy_video_1"))

            // Recovery when handle is refreshed clears persistent miss
            store2.clearKey("thumb_legacy_video_1")
            assertFalse(store2.isSuppressed("thumb_legacy_video_1"))
        } finally {
            backingFile.delete()
        }
    }

    @Test
    fun legacyVideoWithoutThumbHandle_isPermanentlyNegativeCached_andNeverRequeried() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            val gateway = CountingPerfGateway()
            val repo = StorageRepository(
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
                settingsRepository = settings,
                cryptoManager = KeystoreCryptoManager(context),
                contentIndexer = ContentIndexer(),
                tombstoneStore = DeletedMediaTombstoneStore(context)
            )
            val legacyVideo = CloudFileEntity(
                internalId = "legacy_vid_no_thumb",
                telegramChannelId = -10055L,
                telegramMessageId = 555L,
                telegramFileId = 7001,
                telegramRemoteFileId = "REM_LEGACY_VID_555",
                thumbnailFileId = null,
                thumbnailRemoteFileId = null,
                originalFilename = "legacy.mp4",
                mimeType = "video/mp4",
                fileSize = 40_000_000L,
                sha256Hash = "d".repeat(64),
                uploadTimestamp = 1_700_000_000_000L,
                syncStatus = SyncStatus.SYNCED.name
            )
            db.cloudFileDao().upsert(legacyVideo)
            gateway.messages[-10055L to 555L] = TelegramMessageRecord(
                messageId = 555L,
                chatId = -10055L,
                dateEpochSeconds = 1_700_000_000L,
                caption = "",
                fileId = 7001,
                remoteFileId = "REM_LEGACY_VID_555",
                fileName = "legacy.mp4",
                mimeType = "video/mp4",
                fileSize = 40_000_000L,
                thumbnailFileId = null,
                thumbnailRemoteFileId = null,
                minithumbnailBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
            )

            // First call queries getMessage once, caches minithumbnail, marks permanently missing
            assertNull(repo.ensureThumbnail(legacyVideo))
            assertEquals(1, gateway.getMessageCalls.get())
            assertTrue("Legacy video must be permanently marked missing", repo.isThumbnailPermanentlyMissing(legacyVideo))
            assertEquals("Original video file must NEVER be downloaded for thumbnail", 0, gateway.downloadCalls.get())
            assertArrayEquals(
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02),
                repo.peekMicroThumbnailBytes(legacyVideo)
            )

            // Second & third calls skip network completely
            assertNull(repo.ensureThumbnail(legacyVideo))
            assertNull(repo.ensureThumbnail(legacyVideo))
            assertEquals(1, gateway.getMessageCalls.get())
        } finally {
            db.close()
        }
    }

    @Test
    fun galleryScrollGate_defersChannelSyncUntilScrollBecomesIdle() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val settings = AppSettingsRepository(context)
            settings.setSelectedChannel(-10099L, "Vault", verified = true)
            val gateway = CountingPerfGateway()
            val scrollGate = GalleryScrollGate()
            val engine = ChannelSyncEngine(
                tdLibGateway = gateway,
                cloudFileDao = db.cloudFileDao(),
                virtualFolderDao = db.virtualFolderDao(),
                photoAlbumDao = db.photoAlbumDao(),
                backupTrackedFileDao = db.backupTrackedFileDao(),
                settingsRepository = settings,
                tombstoneStore = DeletedMediaTombstoneStore(context),
                channelScanStateDao = db.channelScanStateDao()
            )
            engine.attachScrollGate(scrollGate)

            // User starts scrolling -> sync MUST yield before fetching history page
            scrollGate.setScrolling(true)
            val syncDeferred = async(Dispatchers.IO) {
                engine.syncIncremental()
            }
            delay(120L)
            assertEquals(
                "Incremental sync must defer getChatHistoryPage while scrolling",
                0,
                gateway.historyCalls.get()
            )

            // Scroll stops -> sync resumes immediately
            scrollGate.setScrolling(false)
            val result = syncDeferred.await()
            assertTrue(result.isSuccess)
            assertTrue("Sync must execute once scrolling stops", gateway.historyCalls.get() >= 1)
        } finally {
            db.close()
            MicroThumbnailStore.shared.trimMemory(aggressive = true)
        }
    }

    private class CountingPerfGateway : TdLibGateway {
        override val authState: StateFlow<TelegramAuthState> =
            MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null)).asStateFlow()
        override val connectionStatus: StateFlow<ConnectionStatus> =
            MutableStateFlow(ConnectionStatus.READY).asStateFlow()
        override val updates: Flow<TdLibUpdateEvent> = MutableSharedFlow()

        val messages = HashMap<Pair<Long, Long>, TelegramMessageRecord>()
        val getMessageCalls = AtomicInteger(0)
        val downloadCalls = AtomicInteger(0)
        val historyCalls = AtomicInteger(0)

        override fun initialize(credentials: TelegramApiCredentials) {}
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
            Result.success(
                TelegramChannelInfo(
                    chatId = chatId,
                    supergroupId = 1L,
                    title = "Vault",
                    username = null,
                    isPrivate = true,
                    isChannel = true,
                    memberCount = 1,
                    permissions = ChannelPermissionStatus(true, true, true, true, "OK")
                )
            )

        override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> =
            Result.failure(UnsupportedOperationException())

        override suspend fun uploadDocumentMessage(
            chatId: Long,
            localFilePath: String,
            thumbnailPath: String?,
            caption: String
        ): Result<TelegramMessageRecord> = Result.failure(UnsupportedOperationException())

        override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> =
            Result.failure(UnsupportedOperationException())

        override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> =
            Result.success(Unit)

        override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> =
            Result.success(Unit)

        override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> {
            historyCalls.incrementAndGet()
            return Result.success(emptyList())
        }

        override suspend fun getChatHistoryPage(chatId: Long, fromMessageId: Long, limit: Int): Result<ChannelHistoryPage> {
            historyCalls.incrementAndGet()
            return Result.success(ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null))
        }

        override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
            getMessageCalls.incrementAndGet()
            return Result.success(messages[chatId to messageId])
        }

        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> =
            Result.failure(UnsupportedOperationException())

        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
            downloadCalls.incrementAndGet()
            return Result.failure(IllegalStateException("Unexpected download $fileId"))
        }

        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
            Result.failure(IllegalStateException("Missing"))

        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }
}
