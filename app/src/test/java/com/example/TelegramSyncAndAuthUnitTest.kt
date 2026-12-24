package com.example

import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.storage.CloudMetadataCodec
import com.example.storage.FileMetadataPayload
import com.example.telegram.ChannelPermissionStatus
import com.example.telegram.ConnectionStatus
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

class TelegramSyncAndAuthUnitTest {

    @Test
    fun `tdlib auth state transitions through credentials phone code 2fa and ready`() = runBlocking {
        val gateway = InMemoryTdLibGateway()
        gateway.initialize(TelegramApiCredentials(0, ""))
        assertTrue(gateway.authState.value is TelegramAuthState.WaitApiCredentials)

        gateway.initialize(TelegramApiCredentials(123456, "valid_hash"))
        assertTrue(gateway.authState.value is TelegramAuthState.WaitPhoneNumber)

        assertTrue(gateway.submitPhoneNumber("+15551234567").isSuccess)
        assertTrue(gateway.authState.value is TelegramAuthState.WaitCode)

        assertTrue(gateway.submitAuthCode("55112").isSuccess)
        assertTrue(gateway.authState.value is TelegramAuthState.WaitPassword)

        assertTrue(gateway.submitPassword("my2fa").isSuccess)
        val ready = gateway.authState.value as? TelegramAuthState.Ready
        assertNotNull(ready)
        assertEquals("TeleVaultOwner", ready?.user?.username)
    }

    @Test
    fun `channel permissions verify creator vs read only member and support creating private channel`() = runBlocking {
        val gateway = InMemoryTdLibGateway()
        val channels = gateway.loadChannels().getOrThrow()
        assertEquals(2, channels.size)

        val ownerChannel = gateway.verifyChannelPermissions(InMemoryTdLibGateway.PRIVATE_CHANNEL_ID).getOrThrow()
        assertTrue(ownerChannel.isPrivate)
        assertTrue(ownerChannel.permissions.isFullyAuthorized)

        val readOnly = gateway.verifyChannelPermissions(InMemoryTdLibGateway.READ_ONLY_CHANNEL_ID).getOrThrow()
        assertFalse(readOnly.permissions.isFullyAuthorized)

        val created = gateway.createPrivateCloudChannel("Archive 2026", "Personal Cloud").getOrThrow()
        assertTrue(created.isPrivate)
        assertTrue(created.permissions.isFullyAuthorized)
        assertEquals("Archive 2026", created.title)
    }

    @Test
    fun `upload download rename and full channel history metadata recovery roundtrip`() = runBlocking {
        val tempDir = Files.createTempDirectory("televault_test").toFile()
        try {
            val gateway = InMemoryTdLibGateway(tempDir)
            val originalFile = File(tempDir, "receipt_2026.pdf").apply {
                writeBytes("ORIGINAL_PDF_CONTENT_BYTES".toByteArray())
            }
            val sha256 = HashUtils.sha256(originalFile)

            // Publish folder + album index message to channel
            val folder = VirtualFolderEntity("f-100", "Receipts", null, 1000L)
            val album = PhotoAlbumEntity("a-200", "Travel", null, 2000L)
            val indexText = CloudMetadataCodec.encodeIndexMessage(listOf(folder), listOf(album))
            gateway.uploadTextMessage(InMemoryTdLibGateway.PRIVATE_CHANNEL_ID, indexText).getOrThrow()

            // Upload original file with structured metadata caption
            val meta = FileMetadataPayload(
                internalId = "file-uuid-1",
                originalFilename = "receipt_2026.pdf",
                mimeType = "application/pdf",
                fileSize = originalFile.length(),
                sha256Hash = sha256,
                uploadTimestamp = 3000L,
                folderId = folder.folderId,
                folderName = folder.name,
                albumId = album.albumId,
                albumName = album.name
            )
            val uploaded = gateway.uploadDocumentMessage(
                chatId = InMemoryTdLibGateway.PRIVATE_CHANNEL_ID,
                localFilePath = originalFile.absolutePath,
                thumbnailPath = null,
                caption = CloudMetadataCodec.encodeFileCaption(meta)
            ).getOrThrow()

            // Download file and verify byte-for-byte integrity
            val downloadedPath = gateway.downloadFile(uploaded.fileId!!).getOrThrow()
            assertEquals(sha256, HashUtils.sha256(File(downloadedPath)))

            // Rename file in Telegram message caption
            val renamedMeta = meta.copy(originalFilename = "tax_receipt_2026.pdf")
            gateway.editMessageCaption(
                chatId = InMemoryTdLibGateway.PRIVATE_CHANNEL_ID,
                messageId = uploaded.messageId,
                newCaption = CloudMetadataCodec.encodeFileCaption(renamedMeta)
            ).getOrThrow()

            // Simulate fresh device scanning channel history to reconstruct folders, albums, and files
            val history = gateway.getChatHistory(InMemoryTdLibGateway.PRIVATE_CHANNEL_ID).getOrThrow()
            val recoveredIndex = history.firstNotNullOfOrNull { CloudMetadataCodec.decodeIndexMessage(it.caption) }
            val recoveredFiles = history.mapNotNull { msg ->
                val parsed = CloudMetadataCodec.decodeFileCaption(msg.caption) ?: return@mapNotNull null
                CloudFileEntity(
                    internalId = parsed.internalId,
                    telegramChannelId = msg.chatId,
                    telegramMessageId = msg.messageId,
                    telegramFileId = msg.fileId,
                    telegramRemoteFileId = msg.remoteFileId,
                    originalFilename = parsed.originalFilename,
                    mimeType = parsed.mimeType,
                    fileSize = parsed.fileSize,
                    sha256Hash = parsed.sha256Hash,
                    uploadTimestamp = parsed.uploadTimestamp,
                    folderId = parsed.folderId,
                    albumId = parsed.albumId,
                    syncStatus = SyncStatus.SYNCED.name
                )
            }

            assertNotNull(recoveredIndex)
            assertEquals("Receipts", recoveredIndex?.folders?.first()?.name)
            assertEquals("Travel", recoveredIndex?.albums?.first()?.name)
            assertEquals(1, recoveredFiles.size)
            assertEquals("tax_receipt_2026.pdf", recoveredFiles.first().originalFilename)
            assertEquals(sha256, recoveredFiles.first().sha256Hash)
            assertEquals(folder.folderId, recoveredFiles.first().folderId)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

private class InMemoryTdLibGateway(
    private val tempDir: File = Files.createTempDirectory("td_gw").toFile()
) : TdLibGateway {
    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.READY)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 16)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private val channels = mutableListOf(
        TelegramChannelInfo(
            chatId = PRIVATE_CHANNEL_ID,
            supergroupId = 10L,
            title = "Private Cloud",
            username = null,
            isPrivate = true,
            isChannel = true,
            memberCount = 1,
            permissions = ChannelPermissionStatus(true, true, true, true, "Owner")
        ),
        TelegramChannelInfo(
            chatId = READ_ONLY_CHANNEL_ID,
            supergroupId = 11L,
            title = "Read Only News",
            username = "news",
            isPrivate = false,
            isChannel = true,
            memberCount = 500,
            permissions = ChannelPermissionStatus(false, false, false, false, "Read-Only")
        )
    )

    private val messages = mutableMapOf<Long, MutableList<TelegramMessageRecord>>()
    private val files = mutableMapOf<Int, File>()
    private var nextMsgId = 1L
    private var nextFileId = 1

    override fun initialize(credentials: TelegramApiCredentials) {
        _authState.value = if (credentials.isValid) {
            TelegramAuthState.WaitPhoneNumber()
        } else {
            TelegramAuthState.WaitApiCredentials
        }
    }

    override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> {
        _authState.value = TelegramAuthState.WaitCode(phoneNumber)
        return Result.success(Unit)
    }

    override suspend fun submitAuthCode(code: String): Result<Unit> {
        _authState.value = TelegramAuthState.WaitPassword("hint")
        return Result.success(Unit)
    }

    override suspend fun resendAuthCode(): Result<Unit> = Result.success(Unit)

    override suspend fun submitPassword(password: String): Result<Unit> {
        _authState.value = TelegramAuthState.Ready(getCurrentUser().getOrNull())
        return Result.success(Unit)
    }

    override suspend fun getCurrentUser(): Result<TelegramUserInfo> =
        Result.success(TelegramUserInfo(1L, "TeleVault", "Owner", "TeleVaultOwner", "+15551234567"))

    override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> =
        Result.success(channels.toList())

    override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> =
        channels.find { it.chatId == chatId }?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("Not found"))

    override suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo> {
        val created = TelegramChannelInfo(
            chatId = -10099L - channels.size,
            supergroupId = 99L + channels.size,
            title = title,
            username = null,
            isPrivate = true,
            isChannel = true,
            memberCount = 1,
            permissions = ChannelPermissionStatus(true, true, true, true, "Owner")
        )
        channels.add(created)
        return Result.success(created)
    }

    override suspend fun uploadDocumentMessage(
        chatId: Long,
        localFilePath: String,
        thumbnailPath: String?,
        caption: String
    ): Result<TelegramMessageRecord> {
        val msgId = nextMsgId++
        val fileId = nextFileId++
        val src = File(localFilePath)
        val copy = File(tempDir, "cloud_${fileId}_${src.name}")
        src.copyTo(copy, overwrite = true)
        files[fileId] = copy
        val rec = TelegramMessageRecord(
            messageId = msgId,
            chatId = chatId,
            dateEpochSeconds = 1000L,
            caption = caption,
            fileId = fileId,
            remoteFileId = "rem_$fileId",
            fileName = src.name,
            mimeType = "application/octet-stream",
            fileSize = src.length(),
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
        messages.getOrPut(chatId) { mutableListOf() }.add(rec)
        return Result.success(rec)
    }

    override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> {
        val msgId = nextMsgId++
        val rec = TelegramMessageRecord(
            messageId = msgId,
            chatId = chatId,
            dateEpochSeconds = 1000L,
            caption = text,
            fileId = null,
            remoteFileId = null,
            fileName = null,
            mimeType = "text/plain",
            fileSize = 0L,
            thumbnailFileId = null,
            thumbnailRemoteFileId = null
        )
        messages.getOrPut(chatId) { mutableListOf() }.add(rec)
        return Result.success(rec)
    }

    override suspend fun editMessageCaption(chatId: Long, messageId: Long, newCaption: String): Result<Unit> {
        val list = messages[chatId] ?: return Result.success(Unit)
        val idx = list.indexOfFirst { it.messageId == messageId }
        if (idx >= 0) list[idx] = list[idx].copy(caption = newCaption)
        return Result.success(Unit)
    }

    override suspend fun editTextMessage(chatId: Long, messageId: Long, newText: String): Result<Unit> =
        editMessageCaption(chatId, messageId, newText)

    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
        messages[chatId]?.removeAll { it.messageId in messageIds }
        return Result.success(Unit)
    }

    override suspend fun getChatHistory(chatId: Long, fromMessageId: Long, limit: Int): Result<List<TelegramMessageRecord>> {
        val all = messages[chatId]?.sortedByDescending { it.messageId }.orEmpty()
        val filtered = if (fromMessageId == 0L) all else all.filter { it.messageId < fromMessageId }
        return Result.success(filtered.take(limit))
    }

    override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> =
        files[fileId]?.let { Result.success(it.absolutePath) }
            ?: Result.failure(IllegalStateException("Missing file"))

    override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> {
        val channelPart = chatId.toString().removePrefix("-100")
        return Result.success("https://t.me/c/$channelPart/$messageId")
    }

    override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> =
        remoteFileId.removePrefix("rem_").toIntOrNull()?.let { Result.success(it) }
            ?: Result.failure(IllegalArgumentException("Bad remote id"))

    override suspend fun logoutAndDestroySession(): Result<Unit> = Result.success(Unit)

    companion object {
        const val PRIVATE_CHANNEL_ID = -100123456L
        const val READ_ONLY_CHANNEL_ID = -100654321L
    }
}
