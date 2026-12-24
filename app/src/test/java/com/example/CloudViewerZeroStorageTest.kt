package com.example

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
import com.example.viewer.DocumentParsers
import com.example.viewer.DocumentViewerKind
import com.example.viewer.TdLibPdfRangeReader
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
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class CloudViewerZeroStorageTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `TdLibPdfRangeReader reads trailer and middle pages on demand and releases temp file`() {
        val pdfBytes = ByteArray(2 * 1024 * 1024) { idx -> ((idx * 17) % 251).toByte() }
        val tempTdFile = tempFolder.newFile("pdf_stream_42.pdf")
        val gateway = FakePdfRangeGateway(
            fileId = 42,
            fullBytes = pdfBytes,
            backingFile = tempTdFile
        )

        val reader = TdLibPdfRangeReader(
            tdLibGateway = gateway,
            fileId = 42,
            initialKnownSize = pdfBytes.size.toLong(),
            deleteTdLibTempOnRelease = true,
            timeoutMs = 2_000L
        )

        assertEquals(pdfBytes.size.toLong(), reader.getSize())

        // Read PDF header (offset 0 -> only fetches initial 1 MB window)
        val headBuf = ByteArray(16)
        val headRead = reader.readAt(0L, headBuf.size, headBuf)
        assertEquals(16, headRead)
        assertTrue(pdfBytes.copyOfRange(0, 16).contentEquals(headBuf))

        // Seek directly to PDF trailer / xref near EOF without fetching the middle megabyte
        val tailOffset = pdfBytes.size - 512L
        val tailBuf = ByteArray(512)
        val tailRead = reader.readAt(tailOffset, tailBuf.size, tailBuf)
        assertEquals(512, tailRead)
        assertTrue(pdfBytes.copyOfRange(tailOffset.toInt(), pdfBytes.size).contentEquals(tailBuf))
        assertTrue(gateway.requestedOffsets.contains(0L))
        assertTrue(gateway.requestedOffsets.contains(tailOffset))

        // Release cancels TDLib download and deletes temp buffer
        reader.release()
        assertTrue(gateway.cancelledIds.contains(42))
        assertTrue(gateway.deletedIds.contains(42))
        assertFalse(tempTdFile.exists())
    }

    @Test
    fun `TdLibPdfRangeReader throws IOException on interrupted stream timeout without crashing`() {
        val tempTdFile = tempFolder.newFile("pdf_timeout_77.pdf")
        val stalledGateway = FakePdfRangeGateway(
            fileId = 77,
            fullBytes = ByteArray(32_768),
            backingFile = tempTdFile,
            simulateStall = true
        )

        val reader = TdLibPdfRangeReader(
            tdLibGateway = stalledGateway,
            fileId = 77,
            initialKnownSize = 32_768L,
            deleteTdLibTempOnRelease = true,
            timeoutMs = 150L
        )

        try {
            reader.readAt(1_024L, 256, ByteArray(256))
            fail("Expected IOException on timed-out cloud PDF stream")
        } catch (expected: IOException) {
            assertTrue(expected.message?.contains("Timed out") == true)
        } finally {
            reader.release()
        }
        assertTrue(stalledGateway.deletedIds.contains(77))
    }

    @Test
    fun `DocumentParsers enables cloud auto-preview for large PDF and text documents`() {
        val hugeSize = 180L * 1024L * 1024L
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.PDF, hugeSize))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.TEXT, hugeSize))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.CSV, hugeSize))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.RTF, hugeSize))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.IMAGE, hugeSize))
        assertTrue(DocumentParsers.isAutoPreviewSupported(DocumentViewerKind.VIDEO, hugeSize))
    }

    @Test
    fun `TdLibVideoDataSource stream URI preserves fileId internalId and known size`() {
        val uriString = TdLibVideoDataSource.buildCloudStreamUriString(
            fileId = 515,
            internalId = "track_abc",
            fileSize = 14_500_000L
        )
        assertEquals("televault-stream://tdlib/515/track_abc?size=14500000", uriString)
    }
}

private class FakePdfRangeGateway(
    private val fileId: Int,
    private val fullBytes: ByteArray,
    private val backingFile: File,
    private val simulateStall: Boolean = false
) : TdLibGateway {
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Ready(null))
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 8)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private var downloadOffset = 0L
    private var downloadedPrefix = 0L
    val requestedOffsets = mutableListOf<Long>()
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
        requestedOffsets += offset
        if (!simulateStall) {
            val start = offset.toInt().coerceIn(0, fullBytes.size)
            val end = (offset + limit).toInt().coerceIn(start, fullBytes.size)
            RandomAccessFile(backingFile, "rw").use { raf ->
                raf.setLength(fullBytes.size.toLong())
                raf.seek(start.toLong())
                raf.write(fullBytes, start, end - start)
            }
            downloadOffset = start.toLong()
            downloadedPrefix = (end - start).toLong()
        }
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
