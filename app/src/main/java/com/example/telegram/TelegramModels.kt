package com.example.telegram

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@Immutable
sealed class TelegramAuthState {
    data object Uninitialized : TelegramAuthState()
    data object WaitApiCredentials : TelegramAuthState()
    data object WaitTdlibParameters : TelegramAuthState()
    data class WaitPhoneNumber(val errorMessage: String? = null) : TelegramAuthState()
    data class WaitCode(
        val phoneNumber: String,
        val codeLength: Int? = null,
        val deliveryType: String = "Telegram app",
        val nextDeliveryType: String? = null,
        val timeoutSeconds: Int? = null,
        val isNumericOnly: Boolean = true,
        val errorMessage: String? = null
    ) : TelegramAuthState()
    data class WaitPassword(
        val passwordHint: String = "",
        val recoveryEmailPattern: String = "",
        val errorMessage: String? = null
    ) : TelegramAuthState()
    data class Ready(val user: TelegramUserInfo?) : TelegramAuthState()
    data object LoggingOut : TelegramAuthState()
    data object Closed : TelegramAuthState()
}

enum class ConnectionStatus {
    CONNECTING,
    CONNECTING_TO_PROXY,
    UPDATING,
    READY,
    WAITING_FOR_NETWORK
}

@Immutable
data class TelegramUserInfo(
    val id: Long,
    val firstName: String,
    val lastName: String,
    val username: String,
    val phoneNumber: String,
    val profilePhotoLocalPath: String? = null,
    val profilePhotoFileId: Int? = null
) {
    val displayName: String
        get() = listOf(firstName, lastName).filter { it.isNotBlank() }.joinToString(" ")
            .ifBlank { username.ifBlank { "Telegram User" } }
}

@Immutable
data class TelegramChannelInfo(
    val chatId: Long,
    val supergroupId: Long,
    val title: String,
    val username: String?,
    val isPrivate: Boolean,
    val isChannel: Boolean,
    val memberCount: Int,
    val permissions: ChannelPermissionStatus,
    val photoLocalPath: String? = null,
    val photoFileId: Int? = null
)

@Immutable
data class ChannelPermissionStatus(
    val canPostMessages: Boolean,
    val canEditMessages: Boolean,
    val canDeleteMessages: Boolean,
    val isCreatorOrAdmin: Boolean,
    val statusLabel: String
) {
    val isFullyAuthorized: Boolean
        get() = canPostMessages && canEditMessages && canDeleteMessages
}

data class TelegramMessageRecord(
    val messageId: Long,
    val chatId: Long,
    val dateEpochSeconds: Long,
    val caption: String,
    val fileId: Int?,
    val remoteFileId: String?,
    val fileName: String?,
    val mimeType: String?,
    val fileSize: Long,
    val thumbnailFileId: Int?,
    val thumbnailRemoteFileId: String?,
    val width: Int = 0,
    val height: Int = 0,
    val durationSeconds: Int = 0,
    val isSending: Boolean = false,
    val audioTitle: String? = null,
    val audioPerformer: String? = null
)

data class ChannelHistoryPage(
    val records: List<TelegramMessageRecord>,
    val rawCount: Int,
    val oldestRawMessageId: Long?,
    val totalCount: Int? = null
)

sealed class TdLibUpdateEvent {
    data class FileProgress(
        val fileId: Int,
        val remoteFileId: String,
        val localPath: String,
        val downloadedSize: Long,
        val uploadedSize: Long,
        val expectedSize: Long,
        val isDownloadingActive: Boolean,
        val isDownloadingCompleted: Boolean,
        val isUploadingActive: Boolean,
        val isUploadingCompleted: Boolean
    ) : TdLibUpdateEvent()

    data class MessageSendSucceeded(
        val chatId: Long,
        val oldMessageId: Long,
        val message: TelegramMessageRecord
    ) : TdLibUpdateEvent()

    data class MessageSendFailed(
        val chatId: Long,
        val oldMessageId: Long,
        val errorCode: Int,
        val errorMessage: String
    ) : TdLibUpdateEvent()

    data class NewChannelMessage(
        val message: TelegramMessageRecord
    ) : TdLibUpdateEvent()

    data class MessagesDeleted(
        val chatId: Long,
        val messageIds: List<Long>
    ) : TdLibUpdateEvent()

    data class ProfileUpdated(
        val userId: Long? = null,
        val chatId: Long? = null
    ) : TdLibUpdateEvent()

    data class ApiError(
        val code: Int,
        val message: String
    ) : TdLibUpdateEvent()
}

data class TelegramApiCredentials(
    val apiId: Int,
    val apiHash: String
) {
    val isValid: Boolean
        get() = apiId > 0 && apiHash.isNotBlank() && !apiHash.startsWith("YOUR_")
}

data class TdLibFileStatus(
    val fileId: Int,
    val localPath: String,
    val size: Long,
    val expectedSize: Long,
    val downloadOffset: Long,
    val downloadedPrefixSize: Long,
    val downloadedSize: Long,
    val isDownloadingActive: Boolean,
    val isDownloadingCompleted: Boolean
)

