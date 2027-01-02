package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudDatabase
import com.example.storage.DeletedMediaTombstoneStore
import com.example.sync.ChannelSyncEngine
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibException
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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChannelsAndFirstScanTest {

    private class FakeScanGateway : TdLibGateway {
        override val authState: StateFlow<TelegramAuthState> =
            MutableStateFlow(TelegramAuthState.Ready(null))
        override val connectionStatus: StateFlow<ConnectionStatus> =
            MutableStateFlow(ConnectionStatus.READY)
        override val updates: Flow<TdLibUpdateEvent> =
            MutableSharedFlow(extraBufferCapacity = 16)

        val pagesByChannel = mutableMapOf<Long, MutableMap<Long, ChannelHistoryPage>>()
        val queuedFailures = mutableMapOf<Pair<Long, Long>, ArrayDeque<Throwable>>()
        val requestedCursors = mutableListOf<Pair<Long, Long>>()

        override fun initialize(credentials: TelegramApiCredentials) = Unit
        override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> = Result.success(Unit)
        override suspend fun submitAuthCode(code: String): Result<Unit> = Result.success(Unit)
        override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)
        override suspend fun submitPassword(password: String): Result<Unit> = Result.success(Unit)
        override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> =
            Result.success(emptyList())

        override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun createPrivateCloudChannel(
            title: String,
            description: String
        ): Result<TelegramChannelInfo> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun uploadDocumentMessage(
            chatId: Long,
            localFilePath: String,
            thumbnailPath: String?,
            caption: String
        ): Result<TelegramMessageRecord> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun uploadTextMessage(
            chatId: Long,
            text: String
        ): Result<TelegramMessageRecord> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun editMessageCaption(
            chatId: Long,
            messageId: Long,
            newCaption: String
        ): Result<Unit> = Result.success(Unit)

        override suspend fun editTextMessage(
            chatId: Long,
            messageId: Long,
            newText: String
        ): Result<Unit> = Result.success(Unit)

        override suspend fun deleteMessages(
            chatId: Long,
            messageIds: List<Long>
        ): Result<Unit> = Result.success(Unit)

        override suspend fun getChatHistory(
            chatId: Long,
            fromMessageId: Long,
            limit: Int
        ): Result<List<TelegramMessageRecord>> {
            val page = getChatHistoryPage(chatId, fromMessageId, limit).getOrElse {
                return Result.failure(it)
            }
            return Result.success(page.records)
        }

        override suspend fun getChatHistoryPage(
            chatId: Long,
            fromMessageId: Long,
            limit: Int
        ): Result<ChannelHistoryPage> {
            requestedCursors += chatId to fromMessageId
            val errQueue = queuedFailures[chatId to fromMessageId]
            if (errQueue != null && errQueue.isNotEmpty()) {
                return Result.failure(errQueue.removeFirst())
            }
            val page = pagesByChannel[chatId]?.get(fromMessageId)
                ?: ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
            return Result.success(page)
        }

        override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> =
            Result.success("https://t.me/c/$chatId/$messageId")

        override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
            Result.failure(UnsupportedOperationException("Not needed"))

        override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)
    }

    private fun makeMsg(
        chatId: Long,
        msgId: Long,
        fileName: String,
        mimeType: String,
        size: Long = 1024L
    ): TelegramMessageRecord = TelegramMessageRecord(
        messageId = msgId,
        chatId = chatId,
        dateEpochSeconds = 1_700_000_000L + msgId,
        caption = "",
        fileId = (msgId % Int.MAX_VALUE).toInt().coerceAtLeast(1),
        remoteFileId = "remote_${chatId}_$msgId",
        fileName = fileName,
        mimeType = mimeType,
        fileSize = size,
        thumbnailFileId = null,
        thumbnailRemoteFileId = null
    )

    private fun createEngine(
        context: Context,
        db: CloudDatabase,
        gateway: TdLibGateway
    ): ChannelSyncEngine {
        return ChannelSyncEngine(
            tdLibGateway = gateway,
            cloudFileDao = db.cloudFileDao(),
            virtualFolderDao = db.virtualFolderDao(),
            photoAlbumDao = db.photoAlbumDao(),
            backupTrackedFileDao = db.backupTrackedFileDao(),
            settingsRepository = AppSettingsRepository(context),
            tombstoneStore = DeletedMediaTombstoneStore(context),
            channelScanStateDao = db.channelScanStateDao()
        )
    }

    @Test
    fun firstScan_multiPageSingleCountExactSumAndCompletesOnlyOnLastPage() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100111L
                val gateway = FakeScanGateway()
                val duplicateMsg = makeMsg(channelId, 500L, "dup.jpg", "image/jpeg")
                gateway.pagesByChannel[channelId] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(
                            duplicateMsg,
                            duplicateMsg, // duplicate within same page must count once
                            makeMsg(channelId, 499L, "clip.mp4", "video/mp4")
                        ),
                        rawCount = 3,
                        oldestRawMessageId = 499L
                    ),
                    499L to ChannelHistoryPage(
                        records = listOf(
                            duplicateMsg, // duplicate across pages must count once
                            makeMsg(channelId, 400L, "song.mp3", "audio/mpeg"),
                            makeMsg(channelId, 399L, "doc.pdf", "application/pdf"),
                            makeMsg(channelId, 398L, "backup.zip", "application/zip")
                        ),
                        rawCount = 4,
                        oldestRawMessageId = 398L
                    ),
                    398L to ChannelHistoryPage(
                        records = emptyList(),
                        rawCount = 0,
                        oldestRawMessageId = null
                    )
                )
                val engine = createEngine(context, db, gateway)
                var completedCallbackChannel: Long? = null

                val result = engine.runInitialChannelScan(
                    channelId = channelId,
                    onCompleted = { completedCallbackChannel = it }
                )

                assertTrue(result.isSuccess)
                val saved = result.getOrThrow()
                assertTrue(saved.isCompleted)
                assertEquals(channelId, completedCallbackChannel)
                assertEquals(1, saved.photosCount)
                assertEquals(1, saved.videosCount)
                assertEquals(1, saved.musicCount)
                assertEquals(1, saved.documentsCount)
                assertEquals(1, saved.otherCount)
                assertEquals(5, saved.totalFilesFound)
                assertEquals(
                    saved.photosCount + saved.videosCount + saved.musicCount +
                        saved.documentsCount + saved.otherCount,
                    saved.totalFilesFound
                )
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun firstScan_reopenAfterCompletionSkipsHistoryScan() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100222L
                val gateway = FakeScanGateway()
                gateway.pagesByChannel[channelId] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(makeMsg(channelId, 10L, "a.jpg", "image/jpeg")),
                        rawCount = 1,
                        oldestRawMessageId = 10L
                    ),
                    10L to ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                )
                val engine = createEngine(context, db, gateway)
                assertTrue(engine.runInitialChannelScan(channelId).isSuccess)
                val callsAfterFirst = gateway.requestedCursors.size

                // Reopen: must short-circuit with zero additional history RPC calls.
                val second = engine.runInitialChannelScan(channelId)
                assertTrue(second.isSuccess)
                assertTrue(second.getOrThrow().isCompleted)
                assertEquals(callsAfterFirst, gateway.requestedCursors.size)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun firstScan_offlineMidScanSavesCursorAndPartialCountsWithoutCompleting() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100333L
                val gateway = FakeScanGateway()
                gateway.pagesByChannel[channelId] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(
                            makeMsg(channelId, 200L, "p1.jpg", "image/jpeg"),
                            makeMsg(channelId, 199L, "v1.mp4", "video/mp4")
                        ),
                        rawCount = 2,
                        oldestRawMessageId = 199L
                    )
                )
                gateway.queuedFailures[channelId to 199L] = ArrayDeque(
                    listOf(IllegalStateException("Network connection unreachable"))
                )
                val engine = createEngine(context, db, gateway)

                val result = engine.runInitialChannelScan(channelId)
                assertTrue(result.isFailure)

                val persisted = db.channelScanStateDao().getState(channelId)
                assertNotNull(persisted)
                assertFalse(persisted!!.isCompleted)
                assertEquals(199L, persisted.resumeFromMessageId)
                assertEquals(1, persisted.photosCount)
                assertEquals(1, persisted.videosCount)
                assertEquals(2, persisted.totalFilesFound)
                assertTrue(engine.firstScanState.value?.isOffline == true)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun firstScan_restartDuringScanResumesFromSavedCursorWithoutDoubleCounting() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100444L
                val gateway = FakeScanGateway()
                gateway.pagesByChannel[channelId] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(
                            makeMsg(channelId, 300L, "p1.png", "image/png"),
                            makeMsg(channelId, 299L, "m1.flac", "audio/flac")
                        ),
                        rawCount = 2,
                        oldestRawMessageId = 299L
                    ),
                    299L to ChannelHistoryPage(
                        records = listOf(
                            makeMsg(channelId, 299L, "m1.flac", "audio/flac"), // boundary overlap
                            makeMsg(channelId, 298L, "d1.pdf", "application/pdf")
                        ),
                        rawCount = 2,
                        oldestRawMessageId = 298L
                    ),
                    298L to ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                )
                gateway.queuedFailures[channelId to 299L] = ArrayDeque(
                    listOf(IllegalStateException("Network timeout"))
                )

                val firstEngine = createEngine(context, db, gateway)
                assertTrue(firstEngine.runInitialChannelScan(channelId).isFailure)
                gateway.requestedCursors.clear()

                // Simulate app restart with a brand new ChannelSyncEngine reading Room state.
                val restartedEngine = createEngine(context, db, gateway)
                val resumed = restartedEngine.runInitialChannelScan(channelId)
                assertTrue(resumed.isSuccess)
                val finalState = resumed.getOrThrow()
                assertTrue(finalState.isCompleted)
                assertEquals(299L, gateway.requestedCursors.first().second)
                assertEquals(1, finalState.photosCount)
                assertEquals(1, finalState.musicCount)
                assertEquals(1, finalState.documentsCount)
                assertEquals(3, finalState.totalFilesFound)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun firstScan_rateLimitWaitsExactSecondsAndRetriesSamePage() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100555L
                val gateway = FakeScanGateway()
                gateway.pagesByChannel[channelId] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(makeMsg(channelId, 50L, "pic.jpg", "image/jpeg")),
                        rawCount = 1,
                        oldestRawMessageId = 50L
                    ),
                    50L to ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                )
                gateway.queuedFailures[channelId to 0L] = ArrayDeque(
                    listOf(TdLibException(429, "Too Many Requests: retry after 7"))
                )
                val recordedDelays = mutableListOf<Long>()
                val engine = createEngine(context, db, gateway)

                val result = engine.runInitialChannelScan(
                    channelId = channelId,
                    delayFn = { ms -> recordedDelays += ms }
                )

                assertTrue(result.isSuccess)
                assertEquals(listOf(7_000L), recordedDelays)
                assertEquals(1, result.getOrThrow().totalFilesFound)
                assertTrue(result.getOrThrow().isCompleted)
                assertEquals(listOf(channelId to 0L, channelId to 0L, channelId to 50L), gateway.requestedCursors)
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun channelSwitching_preservesEachChannelsIndexAndCompletionSeparately() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val chA = -100601L
                val chB = -100602L
                val gateway = FakeScanGateway()
                gateway.pagesByChannel[chA] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(makeMsg(chA, 100L, "a_photo.jpg", "image/jpeg")),
                        rawCount = 1,
                        oldestRawMessageId = 100L
                    ),
                    100L to ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                )
                gateway.pagesByChannel[chB] = mutableMapOf(
                    0L to ChannelHistoryPage(
                        records = listOf(
                            makeMsg(chB, 200L, "b_video.mp4", "video/mp4"),
                            makeMsg(chB, 199L, "b_doc.pdf", "application/pdf")
                        ),
                        rawCount = 2,
                        oldestRawMessageId = 199L
                    ),
                    199L to ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                )

                val engine = createEngine(context, db, gateway)
                assertTrue(engine.runInitialChannelScan(chA).isSuccess)
                assertTrue(engine.runInitialChannelScan(chB).isSuccess)

                val filesA = db.cloudFileDao().getAllFilesForChannel(chA)
                val filesB = db.cloudFileDao().getAllFilesForChannel(chB)
                assertEquals(1, filesA.size)
                assertEquals("a_photo.jpg", filesA.first().originalFilename)
                assertEquals(2, filesB.size)
                assertTrue(engine.isChannelScanCompleted(chA))
                assertTrue(engine.isChannelScanCompleted(chB))
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun firstScan_tenThousandPlusFilesAcross103PagesCountsAccurately() {
        runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val db = Room.inMemoryDatabaseBuilder(context, CloudDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            try {
                val channelId = -100777L
                val totalFiles = 10_250
                val pageSize = 100
                val gateway = FakeScanGateway()
                val channelPages = mutableMapOf<Long, ChannelHistoryPage>()
                var cursor = 0L
                var remaining = totalFiles
                var nextMsgId = totalFiles.toLong()
                var expectedPhotos = 0
                var expectedVideos = 0
                var expectedMusic = 0
                var expectedDocs = 0
                var expectedOther = 0

                while (remaining > 0) {
                    val count = minOf(pageSize, remaining)
                    val records = ArrayList<TelegramMessageRecord>(count)
                    repeat(count) {
                        val id = nextMsgId--
                        val bucket = (id % 5L).toInt()
                        val (name, mime) = when (bucket) {
                            0 -> {
                                expectedPhotos++
                                "img_$id.jpg" to "image/jpeg"
                            }
                            1 -> {
                                expectedVideos++
                                "vid_$id.mp4" to "video/mp4"
                            }
                            2 -> {
                                expectedMusic++
                                "aud_$id.mp3" to "audio/mpeg"
                            }
                            3 -> {
                                expectedDocs++
                                "doc_$id.pdf" to "application/pdf"
                            }
                            else -> {
                                expectedOther++
                                "arc_$id.zip" to "application/zip"
                            }
                        }
                        records += makeMsg(channelId, id, name, mime)
                    }
                    val oldestId = records.last().messageId
                    channelPages[cursor] = ChannelHistoryPage(
                        records = records,
                        rawCount = records.size,
                        oldestRawMessageId = oldestId
                    )
                    cursor = oldestId
                    remaining -= count
                }
                channelPages[cursor] = ChannelHistoryPage(emptyList(), rawCount = 0, oldestRawMessageId = null)
                gateway.pagesByChannel[channelId] = channelPages

                val engine = createEngine(context, db, gateway)
                val result = engine.runInitialChannelScan(channelId)

                assertTrue(result.isSuccess)
                val saved = result.getOrThrow()
                assertTrue(saved.isCompleted)
                assertEquals(expectedPhotos, saved.photosCount)
                assertEquals(expectedVideos, saved.videosCount)
                assertEquals(expectedMusic, saved.musicCount)
                assertEquals(expectedDocs, saved.documentsCount)
                assertEquals(expectedOther, saved.otherCount)
                assertEquals(totalFiles, saved.totalFilesFound)
                assertEquals(totalFiles, db.cloudFileDao().getMessageIdAndMimeForChannel(channelId).size)
            } finally {
                db.close()
            }
        }
    }
}
