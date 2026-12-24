package com.example

import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import com.example.telegram.ChannelHistoryPage
import com.example.telegram.ConnectionStatus
import com.example.telegram.TdLibFileStatus
import com.example.telegram.TdLibGateway
import com.example.telegram.TdLibUpdateEvent
import com.example.telegram.TelegramApiCredentials
import com.example.telegram.TelegramAuthState
import com.example.telegram.TelegramChannelInfo
import com.example.telegram.TelegramMessageRecord
import com.example.telegram.TelegramUserInfo
import com.example.viewer.TdLibVideoDataSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class CloudStreamingDataSourceTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @androidx.annotation.OptIn(UnstableApi::class)
    @Test
    fun `TdLibVideoDataSource streams progressive ranges supports seeking and cleans up incomplete temp on close`() {
        val payload = ByteArray(128 * 1024) { idx -> (idx % 239).toByte() }
        val tdTempFile = tempFolder.newFile("td_stream_99.mp4")
        val gateway = StreamingRangeFakeTdLibGateway(
            fileId = 99,
            fullBytes = payload,
            backingFile = tdTempFile
        )

        val ds = TdLibVideoDataSource.Factory(
            tdLibGateway = gateway,
            fileId = 99,
            knownSize = payload.size.toLong(),
            deleteTdLibTempOnClose = true
        ).createDataSource() as TdLibVideoDataSource

        // Open at seek offset 65536 and read 1024 bytes without downloading full file
        val openedLen = ds.openRange(position = 65_536L, requestedLength = 1_024L)
        assertEquals(1_024L, openedLen)

        val buf = ByteArray(1_024)
        var totalRead = 0
        while (totalRead < buf.size) {
            val r = ds.read(buf, totalRead, buf.size - totalRead)
            assertTrue(r > 0)
            totalRead += r
        }
        assertEquals(1_024, totalRead)
        assertTrue(payload.copyOfRange(65_536, 65_536 + 1_024).contentEquals(buf))
        assertEquals(C.RESULT_END_OF_INPUT, ds.read(ByteArray(16), 0, 16))
        assertTrue(gateway.rangeRequests.any { it.first == 65_536L })

        ds.close()
        assertTrue(gateway.cancelledIds.contains(99))
        assertTrue(gateway.deletedIds.contains(99))
        assertFalse(tdTempFile.exists())
    }
}

private class StreamingRangeFakeTdLibGateway(
    private val fileId: Int,
    private val fullBytes: ByteArray,
    private val backingFile: File
) : TdLibGateway {
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private var downloadOffset = 0L
    private var downloadedPrefix = 0L
    val rangeRequests = mutableListOf<Pair<Long, Long>>()
    val cancelledIds = mutableListOf<Int>()
    val deletedIds = mutableListOf<Int>()

    override suspend fun getFileStatus(fileId: Int): Result<TdLibFileStatus> {
        if (fileId != this.fileId) return Result.failure(NoSuchElementException())
        return Result.success(
            TdLibFileStatus(
                fileId = fileId,
                size = fullBytes.size.toLong(),
                expectedSize = fullBytes.size.toLong(),
                localPath = backingFile.absolutePath,
                downloadOffset = downloadOffset,
                downloadedPrefixSize = downloadedPrefix,
                downloadedSize = downloadedPrefix,
                isDownloadingActive = false,
                isDownloadingCompleted = false
            )
        )
    }

    override suspend fun downloadFileRange(
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long
    ): Result<TdLibFileStatus> {
        if (fileId != this.fileId) return Result.failure(NoSuchElementException())
        rangeRequests += offset to limit
        val start = offset.toInt().coerceIn(0, fullBytes.size)
        val end = (offset + limit).toInt().coerceIn(start, fullBytes.size)
        RandomAccessFile(backingFile, "rw").use { raf ->
            raf.setLength(fullBytes.size.toLong())
            raf.seek(start.toLong())
            raf.write(fullBytes, start, end - start)
        }
        downloadOffset = start.toLong()
        downloadedPrefix = (end - start).toLong()
        return getFileStatus(fileId)
    }

    override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> {
        cancelledIds += fileId
        return Result.success(Unit)
    }

    override suspend fun deleteTdLibFile(fileId: Int): Result<Unit> {
        deletedIds += fileId
        backingFile.delete()
        return Result.success(Unit)
    }

    override fun initialize(credentials: TelegramApiCredentials) {}
    override suspend fun submitPhoneNumber(phoneNumber: String) = Result.success(Unit)
    override suspend fun submitAuthCode(code: String) = Result.success(Unit)
    override suspend fun resendAuthCode() = Result.success(Unit)
    override suspend fun submitPassword(password: String) = Result.success(Unit)
    override suspend fun getCurrentUser(): Result<TelegramUserInfo> = Result.failure(UnsupportedOperationException())
    override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> = Result.success(emptyList())
    override suspend fun verifyChannelPermissions(chatId: Long) = Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun createPrivateCloudChannel(title: String, description: String) = Result.failure<TelegramChannelInfo>(UnsupportedOperationException())
    override suspend fun uploadDocumentMessage(chatId: Long, localFilePath: String, thumbnailPath: String?, caption: String) = Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun uploadTextMessage(chatId: Long, text: String) = Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String) = Result.success(Unit)
    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String) = Result.success(Unit)
    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>) = Result.success(Unit)
    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int) = Result.success(emptyList<TelegramMessageRecord>())
    override suspend fun getChatHistoryPage(chatId: Long, fromMessageId: Long, limit: Int) = Result.success(ChannelHistoryPage(emptyList(), 0, null))
    override suspend fun getMessage(chatId: Long, messageId: Long) = Result.failure<TelegramMessageRecord>(UnsupportedOperationException())
    override suspend fun downloadFile(fileId: Int, priority: Int) = Result.failure<String>(UnsupportedOperationException())
    override suspend fun getMessageLink(chatId: Long, messageId: Long) = Result.failure<String>(UnsupportedOperationException())
    override suspend fun resolveRemoteFileId(remoteFileId: String) = Result.failure<Int>(UnsupportedOperationException())
    override suspend fun logoutAndDestroySession() = Result.success(Unit)
}
