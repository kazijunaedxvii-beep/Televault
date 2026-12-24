package com.example

import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.database.SyncStatus
import com.example.gallery.DefaultMediaComparator
import com.example.storage.CloudMetadataCodec
import com.example.storage.FileMetadataPayload
import com.example.storage.MediaPreloadManager
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ChannelPermissionStatus
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class MediaLoadingMappingAndPreloadTest {

    @Test
    fun `hidden filter preserves synced Telegram media with initial 0-byte metadata and infers raw or octet-stream formats`() {
        assertEquals("image/heic", CloudHiddenFilter.inferMimeType(mimeType = "application/octet-stream", fileName = "IMG_20260401.HEIC"))
        assertEquals("image/x-adobe-dng", CloudHiddenFilter.inferMimeType(mimeType = "application/octet-stream", fileName = "RAW_SHOT_01.DNG"))
        assertEquals("video/x-matroska", CloudHiddenFilter.inferMimeType(mimeType = "application/octet-stream", fileName = "Trip_4K.mkv"))
        assertEquals("video/quicktime", CloudHiddenFilter.inferMimeType(mimeType = "application/octet-stream", fileName = "Clip.MOV"))

        val syncedPhotoZeroSize = CloudFileEntity(
            internalId = "tg_-1001_42",
            telegramChannelId = -1001L,
            telegramMessageId = 42L,
            telegramFileId = 9001,
            telegramRemoteFileId = "AgAC_remote_42",
            originalFilename = "Sunset.HEIC",
            mimeType = "application/octet-stream",
            fileSize = 0L,
            sha256Hash = "",
            uploadTimestamp = 1_700_000_000_000L
        )
        assertTrue(syncedPhotoZeroSize.isImage)
        assertFalse(CloudHiddenFilter.isHiddenOrBlankImage(syncedPhotoZeroSize))

        val syncedDocumentVideo = CloudFileEntity(
            internalId = "tg_-1001_43",
            telegramChannelId = -1001L,
            telegramMessageId = 43L,
            telegramFileId = 9002,
            telegramRemoteFileId = "BAAC_remote_43",
            originalFilename = "Dashcam_Raw.mkv",
            mimeType = "application/octet-stream",
            fileSize = 0L,
            sha256Hash = "",
            uploadTimestamp = 1_700_000_100_000L
        )
        assertTrue(syncedDocumentVideo.isVideo)
        assertFalse(CloudHiddenFilter.isHiddenOrBlankImage(syncedDocumentVideo))

        val dotHiddenFile = syncedPhotoZeroSize.copy(
            internalId = "tg_-1001_44",
            telegramMessageId = 44L,
            originalFilename = ".hidden_thumb.jpg"
        )
        assertTrue(CloudHiddenFilter.isHiddenOrBlankImage(dotHiddenFile))
    }

    @Test
    fun `pagination across sparse service-message pages recovers every older photo and video without skipping or duplicates`() = runBlocking {
        val tempDir = Files.createTempDirectory("televault_pagetest").toFile()
        try {
            val gw = TestPaginationTdLibGateway(tempDir)
            val chatId = -100888L
            gw.seedServiceMessage(chatId, messageId = 10L)
            val oldestPhotoBytes = ByteArray(4096) { (it * 7).toByte() }
            val oldestVideoBytes = ByteArray(8192) { (it * 13).toByte() }
            gw.seedMediaMessage(chatId, messageId = 11L, fileName = "old_photo.dng", mimeType = "application/octet-stream", bytes = oldestPhotoBytes, isVideo = false)
            gw.seedMediaMessage(chatId, messageId = 12L, fileName = "old_clip.mkv", mimeType = "video/x-matroska", bytes = oldestVideoBytes, isVideo = true)
            // Entire middle page consists solely of service/text messages (rawCount == 3, media == 0)
            gw.seedServiceMessage(chatId, messageId = 13L)
            gw.seedServiceMessage(chatId, messageId = 14L)
            gw.seedServiceMessage(chatId, messageId = 15L)
            gw.seedMediaMessage(chatId, messageId = 16L, fileName = "newest.jpg", mimeType = "image/jpeg", bytes = ByteArray(1024) { 3 }, isVideo = false)

            val collected = mutableListOf<TelegramMessageRecord>()
            var fromMsgId = 0L
            var guard = 0
            while (guard++ < 20) {
                val page = gw.getChatHistoryPage(chatId, fromMessageId = fromMsgId, limit = 2).getOrThrow()
                if (page.rawCount == 0) break
                collected += page.records
                val nextCursor = page.oldestRawMessageId ?: break
                if (nextCursor == fromMsgId) break
                fromMsgId = nextCursor
            }

            // Must cross sparse pages 13..15 cleanly and reach 10..12
            val distinctMsgIds = collected.map { it.messageId }.distinct()
            assertEquals(7, distinctMsgIds.size)
            val mediaOnly = collected.filter { it.fileId != null || it.remoteFileId != null }
            assertEquals(listOf(16L, 12L, 11L), mediaOnly.map { it.messageId })

            // Verify byte-for-byte integrity on downloaded oldest RAW & MKV
            val photoPath = gw.downloadFile(mediaOnly.first { it.messageId == 11L }.fileId!!, priority = 32).getOrThrow()
            val videoPath = gw.downloadFile(mediaOnly.first { it.messageId == 12L }.fileId!!, priority = 32).getOrThrow()
            assertEquals(HashUtils.sha256(oldestPhotoBytes.inputStream()), HashUtils.sha256(File(photoPath)))
            assertEquals(HashUtils.sha256(oldestVideoBytes.inputStream()), HashUtils.sha256(File(videoPath)))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `deterministic media comparator and viewer target resolution prevent zero-index mismatch`() {
        val sameTs = 1_700_000_500_000L
        val items = listOf(
            CloudFileEntity("id_b", -1001L, 100L, 1, "r1", "b.jpg", "image/jpeg", 1000L, "hb", sameTs),
            CloudFileEntity("id_a", -1001L, 102L, 2, "r2", "a.jpg", "image/jpeg", 1000L, "ha", sameTs),
            CloudFileEntity("id_c", -1001L, 99L, 3, "r3", "c.jpg", "image/jpeg", 1000L, "hc", sameTs - 1000L)
        )
        val sortedA = items.sortedWith(DefaultMediaComparator)
        val sortedB = items.reversed().sortedWith(DefaultMediaComparator)
        assertEquals(sortedA.map { it.internalId }, sortedB.map { it.internalId })
        assertEquals(listOf("id_a", "id_b", "id_c"), sortedA.map { it.internalId })

        // Resolving clicked photo by initialTargetId even if selected item is at index 2
        val targetId = "id_c"
        val resolvedIdx = sortedA.indexOfFirst { it.internalId == targetId }
        assertEquals(2, resolvedIdx)
        assertEquals(99L, sortedA[resolvedIdx].telegramMessageId)
        assertEquals(3, sortedA[resolvedIdx].telegramFileId)
    }

    @Test
    fun `viewer preload plan orders nearby photos plus or minus 4 nearest-first and next 2 videos while skipping cached and encrypted items`() {
        val tempDir = Files.createTempDirectory("televault_preload_plan").toFile()
        try {
            val cachedFile = File(tempDir, "cached.jpg").apply { writeBytes(ByteArray(100) { 1 }) }
            val now = 1_700_000_000_000L
            val items = (0..12).map { i ->
                when (i) {
                    6 -> CloudFileEntity("img_$i", -1L, i.toLong(), i, null, "cached_$i.jpg", "image/jpeg", 100L, "h$i", now - i, localCachedPath = cachedFile.absolutePath)
                    7 -> CloudFileEntity("vid_$i", -1L, i.toLong(), i, null, "v_$i.mp4", "video/mp4", 500L, "h$i", now - i)
                    8 -> CloudFileEntity("img_$i", -1L, i.toLong(), i, null, "enc_$i.jpg", "image/jpeg", 100L, "h$i", now - i, isClientEncrypted = true)
                    10 -> CloudFileEntity("vid_$i", -1L, i.toLong(), i, null, "v_$i.mp4", "video/mp4", 500L, "h$i", now - i)
                    11 -> CloudFileEntity("vid_$i", -1L, i.toLong(), i, null, "v_$i.mp4", "video/mp4", 500L, "h$i", now - i)
                    else -> CloudFileEntity("img_$i", -1L, i.toLong(), i, null, "p_$i.jpg", "image/jpeg", 100L, "h$i", now - i)
                }
            }

            // Active viewer is index 5 -> +/-4 photos excludes 6 (cached) and 8 (encrypted), nearest-first: 4, 3, 2, 9, 1
            // Next 2 videos after index 5 -> vid_7, vid_10 (vid_11 is 3rd video so excluded)
            val plan = MediaPreloadManager.computeViewerPreloadPlan(items, activeIndex = 5)
            val planIds = plan.map { it.file.internalId }

            assertFalse("Cached item img_6 must not be preloaded", "img_6" in planIds)
            assertFalse("Encrypted item img_8 must not be preloaded", "img_8" in planIds)
            assertTrue("vid_7 should be queued", "vid_7" in planIds)
            assertTrue("vid_10 should be queued", "vid_10" in planIds)
            assertFalse("3rd video vid_11 exceeds maxAheadVideos=2", "vid_11" in planIds)
            assertEquals("img_4", plan.first().file.internalId)
            assertEquals(MediaPreloadManager.PRIORITY_VIEWER_PHOTO, plan.first().priority)
            assertEquals(MediaPreloadManager.PRIORITY_VIEWER_VIDEO, plan.last().priority)

            val galleryWarm = MediaPreloadManager.computeGalleryWarmPlan(items, maxPhotos = 3, maxVideos = 1)
            assertEquals(4, galleryWarm.size)
            assertEquals(3, galleryWarm.count { it.file.isImage })
            assertEquals(1, galleryWarm.count { it.file.isVideo })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `getMessage refreshes stale fileId cleanly and cancelDownloadFile triggers clean cancellation`() = runBlocking {
        val tempDir = Files.createTempDirectory("televault_stale_test").toFile()
        try {
            val gw = TestPaginationTdLibGateway(tempDir)
            val bytes = "ORIGINAL_HIGH_RES_PHOTO_PAYLOAD".toByteArray()
            val msg = gw.seedMediaMessage(-100777L, 50L, "original.png", "image/png", bytes, isVideo = false)

            // Rotate internal fileId on gateway while message lookup returns updated handle
            val refreshed = gw.rotateFileIdForMessage(-100777L, 50L)
            assertTrue(refreshed != msg.fileId)
            assertTrue(gw.downloadFile(msg.fileId!!, priority = 32).isFailure)

            val fetchedMsg = gw.getMessage(-100777L, 50L).getOrThrow()
            assertEquals(refreshed, fetchedMsg.fileId)
            val dlPath = gw.downloadFile(fetchedMsg.fileId!!, priority = 32).getOrThrow()
            assertEquals(HashUtils.sha256(bytes.inputStream()), HashUtils.sha256(File(dlPath)))

            // Verify cancellation tracking
            assertTrue(gw.cancelDownloadFile(refreshed).isSuccess)
            assertTrue(gw.cancelledFileIds.contains(refreshed))
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class TestPaginationTdLibGateway(
    private val tempDir: File
) : TdLibGateway {
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 16)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private val messages = mutableMapOf<Long, MutableList<TelegramMessageRecord>>()
    private val files = mutableMapOf<Int, File>()
    private val fileIdSeq = AtomicInteger(100)
    val cancelledFileIds = mutableSetOf<Int>()

    fun seedServiceMessage(chatId: Long, messageId: Long) {
        messages.getOrPut(chatId) { mutableListOf() }.add(
            TelegramMessageRecord(
                messageId = messageId,
                chatId = chatId,
                dateEpochSeconds = 1000L + messageId,
                caption = "",
                fileId = null,
                remoteFileId = null,
                fileName = null,
                mimeType = "text/plain",
                fileSize = 0L,
                thumbnailFileId = null,
                thumbnailRemoteFileId = null
            )
        )
    }

    fun seedMediaMessage(
        chatId: Long,
        messageId: Long,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        isVideo: Boolean
    ): TelegramMessageRecord {
        val fid = fileIdSeq.incrementAndGet()
        val f = File(tempDir, "tg_${fid}_$fileName").apply { writeBytes(bytes) }
        files[fid] = f
        val rec = TelegramMessageRecord(
            messageId = messageId,
            chatId = chatId,
            dateEpochSeconds = 1000L + messageId,
            caption = "",
            fileId = fid,
            remoteFileId = "remote_$messageId",
            fileName = fileName,
            mimeType = mimeType,
            fileSize = bytes.size.toLong(),
            thumbnailFileId = null,
            thumbnailRemoteFileId = null,
            width = if (isVideo) 1920 else 4000,
            height = if (isVideo) 1080 else 3000,
            durationSeconds = if (isVideo) 12 else 0
        )
        messages.getOrPut(chatId) { mutableListOf() }.add(rec)
        return rec
    }

    fun rotateFileIdForMessage(chatId: Long, messageId: Long): Int {
        val list = messages[chatId]!!
        val idx = list.indexOfFirst { it.messageId == messageId }
        val old = list[idx]
        val oldFile = files.remove(old.fileId!!)!!
        val newFid = fileIdSeq.incrementAndGet()
        files[newFid] = oldFile
        list[idx] = old.copy(fileId = newFid)
        return newFid
    }

    override fun initialize(credentials: TelegramApiCredentials) {}
    override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
    override suspend fun submitAuthCode(code: String) = Result.success(Unit)
    override suspend fun resendAuthCode() = Result.success(Unit)
    override suspend fun submitPassword(password: String) = Result.success(Unit)
    override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> =
        Result.success(emptyList())
    override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> =
        Result.failure(UnsupportedOperationException())
    override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String): Result<TelegramMessageRecord> =
        Result.failure(UnsupportedOperationException())
    override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> =
        Result.failure(UnsupportedOperationException())
    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String) = Result.success(Unit)
    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String) = Result.success(Unit)
    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) = Result.success(Unit)

    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> =
        getChatHistoryPage(chatId, fromMessageId, limit).map { it.records }

    override suspend fun getChatHistoryPage(chatId: Long, fromMessageId: Long, limit: Int): Result<ChannelHistoryPage> {
        val sorted = messages[chatId].orEmpty().sortedByDescending { it.messageId }
        val slice = (if (fromMessageId == 0L) sorted else sorted.filter { it.messageId < fromMessageId }).take(limit)
        return Result.success(
            ChannelHistoryPage(
                records = slice,
                rawCount = slice.size,
                oldestRawMessageId = slice.minOfOrNull { it.messageId }
            )
        )
    }

    override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord> =
        messages[chatId]?.find { it.messageId == messageId }?.let { Result.success(it) }
            ?: Result.failure(NoSuchElementException("Message $messageId missing"))

    override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> =
        files[fileId]?.let { Result.success(it.absolutePath) }
            ?: Result.failure(IllegalStateException("Stale fileId $fileId"))

    override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> {
        cancelledFileIds += fileId
        return Result.success(Unit)
    }

    override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> =
        Result.success("https://t.me/c/$chatId/$messageId")

    override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
        Result.failure(IllegalArgumentException("Use getMessage"))

    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
