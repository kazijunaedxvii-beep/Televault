package com.example.telegram

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Gateway interface abstracting TDLib client operations so production uses native JNI TDLib
 * and unit tests can exercise login, channel selection, upload, download, and sync
 * deterministically without live Telegram network servers.
 */
interface TdLibGateway {
    val authState: StateFlow<TelegramAuthState>
    val connectionStatus: StateFlow<ConnectionStatus>
    val updates: Flow<TdLibUpdateEvent>

    fun initialize(credentials: TelegramApiCredentials)
    suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit>
    suspend fun submitAuthCode(code: String): Result<Unit>
    suspend fun resendAuthCode(): Result<Unit>
    suspend fun submitPassword(password: String): Result<Unit>
    suspend fun getCurrentUser(): Result<TelegramUserInfo>
    suspend fun resolveProfilePhotoPath(selectedChannelId: Long? = null): String? = null

    suspend fun loadChannels(limit: Int = 100): Result<List<TelegramChannelInfo>>
    suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo>
    suspend fun createPrivateCloudChannel(title: String, description: String): Result<TelegramChannelInfo>

    suspend fun uploadDocumentMessage(
        chatId: Long,
        localFilePath: String,
        thumbnailPath: String?,
        caption: String
    ): Result<TelegramMessageRecord>

    suspend fun uploadTextMessage(
        chatId: Long,
        text: String
    ): Result<TelegramMessageRecord>

    suspend fun editMessageCaption(
        chatId: Long,
        messageId: Long,
        newCaption: String
    ): Result<Unit>

    suspend fun editTextMessage(
        chatId: Long,
        messageId: Long,
        newText: String
    ): Result<Unit>

    suspend fun deleteMessages(
        chatId: Long,
        messageIds: List<Long>
    ): Result<Unit>

    suspend fun openChat(chatId: Long): Result<Unit> = Result.success(Unit)

    suspend fun closeChat(chatId: Long): Result<Unit> = Result.success(Unit)

    suspend fun getChatHistory(
        chatId: Long,
        fromMessageId: Long = 0L,
        limit: Int = 100
    ): Result<List<TelegramMessageRecord>>

    suspend fun getChatHistoryPage(
        chatId: Long,
        fromMessageId: Long = 0L,
        limit: Int = 100
    ): Result<ChannelHistoryPage> = getChatHistory(chatId, fromMessageId, limit).map { list ->
        ChannelHistoryPage(
            records = list,
            rawCount = list.size,
            oldestRawMessageId = list.minOfOrNull { it.messageId }
        )
    }

    suspend fun getMessage(
        chatId: Long,
        messageId: Long
    ): Result<TelegramMessageRecord?> = Result.success(null)

    suspend fun getMessageFresh(
        chatId: Long,
        messageId: Long
    ): Result<TelegramMessageRecord?> = getMessage(chatId, messageId)

    suspend fun getMessageLink(
        chatId: Long,
        messageId: Long
    ): Result<String>

    suspend fun downloadFile(
        fileId: Int,
        priority: Int = 16
    ): Result<String>

    suspend fun getFileStatus(fileId: Int): Result<TdLibFileStatus?> = Result.success(null)

    suspend fun downloadFileRange(
        fileId: Int,
        priority: Int = 32,
        offset: Long = 0L,
        limit: Long = 0L
    ): Result<TdLibFileStatus?> = Result.success(null)

    suspend fun deleteTdLibFile(fileId: Int): Result<Unit> = Result.success(Unit)

    suspend fun cancelDownloadFile(fileId: Int): Result<Unit> = Result.success(Unit)

    suspend fun cancelUploadFile(
        chatId: Long,
        messageId: Long,
        fileId: Int? = null
    ): Result<Unit> = Result.success(Unit)

    suspend fun setNetworkType(networkType: TdNetworkType): Result<Unit> = Result.success(Unit)

    suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int>

    suspend fun refreshRemoteFileId(remoteFileId: String): Result<Int> = resolveRemoteFileId(remoteFileId)

    suspend fun logoutAndDestroySession(): Result<Unit>
}
