package com.example.telegram

import android.content.Context
import android.os.Build
import android.util.Log
import com.example.core.security.KeystoreCryptoManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

@Singleton
class RealTdLibClient @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cryptoManager: KeystoreCryptoManager
) : TdLibGateway {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var client: Client? = null
    private var activeCredentials: TelegramApiCredentials? = null
    private var lastPhoneNumber: String = ""
    private var cachedSelfUser: TelegramUserInfo? = null

    private val _authState = MutableStateFlow<TelegramAuthState>(TelegramAuthState.Uninitialized)
    override val authState: StateFlow<TelegramAuthState> = _authState.asStateFlow()

    private val _connectionStatus = MutableStateFlow(ConnectionStatus.CONNECTING)
    override val connectionStatus: StateFlow<ConnectionStatus> = _connectionStatus.asStateFlow()

    private val _updates = MutableSharedFlow<TdLibUpdateEvent>(extraBufferCapacity = 512)
    override val updates: Flow<TdLibUpdateEvent> = _updates.asSharedFlow()

    private val messageCache = TtlAsyncCache<Pair<Long, Long>, TelegramMessageRecord?>(
        ttlMs = MESSAGE_CACHE_TTL_MS,
        maxEntries = 256,
        scope = scope
    )
    private val remoteFileIdCache = TtlAsyncCache<String, Int>(
        ttlMs = REMOTE_FILE_ID_CACHE_TTL_MS,
        maxEntries = 512,
        scope = scope
    )

    private val updateHandler = Client.ResultHandler { obj ->
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuthorizationState(obj.authorizationState)
            is TdApi.UpdateConnectionState -> handleConnectionState(obj.state)
            is TdApi.UpdateFile -> handleFileUpdate(obj.file)
            is TdApi.UpdateNewMessage -> {
                mapMessageToRecord(obj.message)?.let { record ->
                    messageCache.put(record.chatId to record.messageId, record)
                    scope.launch {
                        _updates.emit(TdLibUpdateEvent.NewChannelMessage(record))
                    }
                }
            }
            is TdApi.UpdateMessageSendSucceeded -> {
                messageCache.invalidate(obj.message.chatId to obj.oldMessageId)
                mapMessageToRecord(obj.message)?.let { record ->
                    messageCache.put(record.chatId to record.messageId, record)
                    scope.launch {
                        _updates.emit(
                            TdLibUpdateEvent.MessageSendSucceeded(
                                chatId = obj.message.chatId,
                                oldMessageId = obj.oldMessageId,
                                message = record
                            )
                        )
                    }
                }
            }
            is TdApi.UpdateMessageSendFailed -> {
                messageCache.invalidate(obj.message.chatId to obj.oldMessageId)
                scope.launch {
                    _updates.emit(
                        TdLibUpdateEvent.MessageSendFailed(
                            chatId = obj.message.chatId,
                            oldMessageId = obj.oldMessageId,
                            errorCode = obj.error?.code ?: -1,
                            errorMessage = obj.error?.message ?: "Upload failed"
                        )
                    )
                }
            }
            is TdApi.UpdateMessageContent -> {
                val chatId = obj.chatId
                val messageId = obj.messageId
                messageCache.invalidate(chatId to messageId)
                scope.launch {
                    val res = sendAsync(TdApi.GetMessage(chatId, messageId))
                    val msg = res.getOrNull() as? TdApi.Message ?: return@launch
                    mapMessageToRecord(msg)?.let { record ->
                        messageCache.put(record.chatId to record.messageId, record)
                        _updates.emit(TdLibUpdateEvent.MessageEdited(record))
                    }
                }
            }
            is TdApi.UpdateDeleteMessages -> {
                if (obj.isPermanent) {
                    obj.messageIds.forEach { msgId ->
                        messageCache.invalidate(obj.chatId to msgId)
                    }
                    scope.launch {
                        _updates.emit(
                            TdLibUpdateEvent.MessagesDeleted(
                                chatId = obj.chatId,
                                messageIds = obj.messageIds.toList()
                            )
                        )
                    }
                }
            }
            is TdApi.UpdateUser -> {
                if (obj.user.id == cachedSelfUser?.id) {
                    cachedSelfUser = null
                    profilePhotoCache.clear()
                    scope.launch {
                        _updates.emit(TdLibUpdateEvent.ProfileUpdated(userId = obj.user.id))
                    }
                }
            }
            is TdApi.UpdateChatPhoto -> {
                profilePhotoCache.clear()
                scope.launch {
                    _updates.emit(TdLibUpdateEvent.ProfileUpdated(chatId = obj.chatId))
                }
            }
            is TdApi.Error -> {
                Log.w(TAG, "TDLib async error ${obj.code}: ${obj.message}")
                scope.launch {
                    _updates.emit(TdLibUpdateEvent.ApiError(obj.code, obj.message))
                }
            }
        }
    }

    private val profilePhotoCache = ConcurrentHashMap<Int, String>()

    @Synchronized
    override fun initialize(credentials: TelegramApiCredentials) {
        if (!credentials.isValid) {
            _authState.value = TelegramAuthState.WaitApiCredentials
            return
        }
        activeCredentials = credentials
        if (client != null) {
            if (_authState.value is TelegramAuthState.WaitTdlibParameters ||
                _authState.value is TelegramAuthState.WaitApiCredentials
            ) {
                sendTdlibParameters(credentials)
            }
            return
        }

        runCatching {
            // Ensure TDLib logging verbosity stays quiet to avoid leaking any user data
            Client.execute(TdApi.SetLogVerbosityLevel(1))
        }

        client = Client.create(
            updateHandler,
            { e -> Log.e(TAG, "TDLib update exception: ${e.message}") },
            { e -> Log.e(TAG, "TDLib default exception: ${e.message}") }
        )
    }

    private fun handleConnectionState(state: TdApi.ConnectionState) {
        _connectionStatus.value = when (state) {
            is TdApi.ConnectionStateReady -> ConnectionStatus.READY
            is TdApi.ConnectionStateConnecting -> ConnectionStatus.CONNECTING
            is TdApi.ConnectionStateConnectingToProxy -> ConnectionStatus.CONNECTING_TO_PROXY
            is TdApi.ConnectionStateUpdating -> ConnectionStatus.UPDATING
            is TdApi.ConnectionStateWaitingForNetwork -> ConnectionStatus.WAITING_FOR_NETWORK
            else -> ConnectionStatus.CONNECTING
        }
    }

    private fun handleAuthorizationState(state: TdApi.AuthorizationState) {
        when (state) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                _authState.value = TelegramAuthState.WaitTdlibParameters
                val creds = activeCredentials
                if (creds != null && creds.isValid) {
                    sendTdlibParameters(creds)
                } else {
                    _authState.value = TelegramAuthState.WaitApiCredentials
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                _authState.value = TelegramAuthState.WaitPhoneNumber()
            }
            is TdApi.AuthorizationStateWaitCode -> {
                _authState.value = TdLibAuthCodeParser.parseWaitCode(
                    state = state,
                    fallbackPhoneNumber = lastPhoneNumber
                )
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                _authState.value = TelegramAuthState.WaitPassword(
                    passwordHint = state.passwordHint ?: "",
                    recoveryEmailPattern = state.recoveryEmailAddressPattern ?: ""
                )
            }
            is TdApi.AuthorizationStateReady -> {
                scope.launch {
                    val user = getCurrentUser().getOrNull()
                    cachedSelfUser = user
                    _authState.value = TelegramAuthState.Ready(user)
                }
            }
            is TdApi.AuthorizationStateLoggingOut -> {
                messageCache.clear()
                remoteFileIdCache.clear()
                _authState.value = TelegramAuthState.LoggingOut
            }
            is TdApi.AuthorizationStateClosed -> {
                client = null
                cachedSelfUser = null
                messageCache.clear()
                remoteFileIdCache.clear()
                _authState.value = TelegramAuthState.Closed
            }
            else -> Unit
        }
    }

    private fun sendTdlibParameters(credentials: TelegramApiCredentials) {
        val tdRoot = File(context.filesDir, "tdlib").apply { mkdirs() }
        val dbDir = File(tdRoot, "db").apply { mkdirs() }
        val filesDir = File(tdRoot, "files").apply { mkdirs() }
        val dbEncryptionKey = cryptoManager.getOrCreateTdlibDatabaseKey()

        val params = TdApi.SetTdlibParameters().apply {
            useTestDc = false
            databaseDirectory = dbDir.absolutePath
            filesDirectory = filesDir.absolutePath
            databaseEncryptionKey = dbEncryptionKey
            useFileDatabase = true
            useChatInfoDatabase = true
            useMessageDatabase = true
            useSecretChats = false
            apiId = credentials.apiId
            apiHash = credentials.apiHash
            systemLanguageCode = context.resources.configuration.locales[0]?.language ?: "en"
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim()
            systemVersion = Build.VERSION.RELEASE ?: "Android"
            applicationVersion = "1.0.0"
        }

        client?.send(params) { result ->
            if (result is TdApi.Error) {
                Log.e(TAG, "SetTdlibParameters error: ${result.code} ${result.message}")
                if (result.code == 400 && result.message.contains("API", ignoreCase = true)) {
                    _authState.value = TelegramAuthState.WaitApiCredentials
                }
            }
        }
    }

    private fun handleFileUpdate(file: TdApi.File) {
        val local = file.local
        val remote = file.remote
        val expected = maxOf(file.expectedSize, file.size)
        val event = TdLibUpdateEvent.FileProgress(
            fileId = file.id,
            remoteFileId = remote?.id ?: "",
            localPath = local?.path ?: "",
            downloadedSize = local?.downloadedSize ?: 0L,
            uploadedSize = remote?.uploadedSize ?: 0L,
            expectedSize = expected,
            isDownloadingActive = local?.isDownloadingActive ?: false,
            isDownloadingCompleted = local?.isDownloadingCompleted ?: false,
            isUploadingActive = remote?.isUploadingActive ?: false,
            isUploadingCompleted = remote?.isUploadingCompleted ?: false
        )
        if (!_updates.tryEmit(event)) {
            scope.launch { _updates.emit(event) }
        }
    }

    private suspend fun sendAsync(function: TdApi.Function<*>): Result<TdApi.Object> {
        val activeClient = client ?: return Result.failure(
            IllegalStateException("TDLib client is not initialized yet.")
        )
        return suspendCancellableCoroutine { continuation ->
            activeClient.send(function) { result ->
                if (!continuation.isActive) return@send
                if (result is TdApi.Error) {
                    continuation.resume(
                        Result.failure(TdLibException(result.code, result.message))
                    )
                } else {
                    continuation.resume(Result.success(result))
                }
            }
        }
    }

    private suspend fun sendAsyncWithRetry(
        maxAttempts: Int = 3,
        functionFactory: () -> TdApi.Function<*>
    ): Result<TdApi.Object> {
        var attempt = 0
        var lastResult: Result<TdApi.Object> = Result.failure(IllegalStateException("Request not executed"))
        while (attempt < maxAttempts) {
            coroutineContext.ensureActive()
            attempt++
            lastResult = sendAsync(functionFactory())
            val err = lastResult.exceptionOrNull() as? TdLibException ?: return lastResult
            val retrySeconds = TdLibRateLimitParser.parseRetryAfterSeconds(err.code, err.message)
                ?: return lastResult
            if (attempt >= maxAttempts) return lastResult
            delay((retrySeconds.coerceIn(1L, 15L) * 1000L) + 250L)
        }
        return lastResult
    }

    override suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> {
        val cleaned = phoneNumber.trim()
        lastPhoneNumber = cleaned
        val settings = TdApi.PhoneNumberAuthenticationSettings().apply {
            allowFlashCall = false
            allowMissedCall = false
            isCurrentPhoneNumber = false
            allowSmsRetrieverApi = false
        }
        val res = sendAsync(TdApi.SetAuthenticationPhoneNumber(cleaned, settings))
        res.onFailure { err ->
            _authState.value = TelegramAuthState.WaitPhoneNumber(errorMessage = err.message)
        }
        return res.map { }
    }

    override suspend fun submitAuthCode(code: String): Result<Unit> {
        // Code is forwarded directly to TDLib and never stored or logged.
        val trimmed = code.trim()
        val res = sendAsync(TdApi.CheckAuthenticationCode(trimmed))
        res.onFailure { err ->
            val current = _authState.value
            if (current is TelegramAuthState.WaitCode) {
                _authState.value = current.copy(errorMessage = err.message)
            }
        }
        return res.map { }
    }

    override suspend fun resendAuthCode(): Result<Unit> {
        return sendAsync(TdApi.ResendAuthenticationCode()).map { }
    }

    override suspend fun submitPassword(password: String): Result<Unit> {
        // 2FA password is forwarded directly to TDLib and never stored or logged.
        val res = sendAsync(TdApi.CheckAuthenticationPassword(password))
        res.onFailure { err ->
            val current = _authState.value
            if (current is TelegramAuthState.WaitPassword) {
                _authState.value = current.copy(errorMessage = err.message)
            }
        }
        return res.map { }
    }

    override suspend fun getCurrentUser(): Result<TelegramUserInfo> {
        return sendAsync(TdApi.GetMe()).mapCatching { obj ->
            val user = obj as? TdApi.User
                ?: throw IllegalStateException("Unexpected GetMe response")
            val activeUsername = user.usernames?.activeUsernames?.firstOrNull() ?: ""
            val photoFile = user.profilePhoto?.small ?: user.profilePhoto?.big
            val readyLocal = photoFile?.local?.takeIf {
                it.isDownloadingCompleted &&
                    it.path.isNotBlank() &&
                    File(it.path).let { f -> f.exists() && f.length() > 0L }
            }?.path
            TelegramUserInfo(
                id = user.id,
                firstName = user.firstName ?: "",
                lastName = user.lastName ?: "",
                username = activeUsername,
                phoneNumber = user.phoneNumber ?: "",
                profilePhotoLocalPath = readyLocal,
                profilePhotoFileId = photoFile?.id
            )
        }
    }

    override suspend fun resolveProfilePhotoPath(selectedChannelId: Long?): String? {
        val currentUser = getCurrentUser().getOrNull()?.also { cachedSelfUser = it }
        val existingUserPath = currentUser?.profilePhotoLocalPath
        if (!existingUserPath.isNullOrBlank() && File(existingUserPath).let { it.exists() && it.length() > 0L }) {
            currentUser.profilePhotoFileId?.let { profilePhotoCache[it] = existingUserPath }
            return existingUserPath
        }
        val userPhotoFileId = currentUser?.profilePhotoFileId
        if (userPhotoFileId != null) {
            resolveOrDownloadPhotoFile(userPhotoFileId)?.let { return it }
        }
        if (selectedChannelId != null) {
            val chat = sendAsync(TdApi.GetChat(selectedChannelId)).getOrNull() as? TdApi.Chat
            val chatPhotoFile = chat?.photo?.small ?: chat?.photo?.big
            if (chatPhotoFile != null) {
                val readyChatLocal = chatPhotoFile.local?.takeIf {
                    it.isDownloadingCompleted &&
                        it.path.isNotBlank() &&
                        File(it.path).let { f -> f.exists() && f.length() > 0L }
                }?.path
                if (readyChatLocal != null) {
                    profilePhotoCache[chatPhotoFile.id] = readyChatLocal
                    return readyChatLocal
                }
                resolveOrDownloadPhotoFile(chatPhotoFile.id)?.let { return it }
            }
        }
        return null
    }

    private suspend fun resolveOrDownloadPhotoFile(fileId: Int): String? {
        profilePhotoCache[fileId]?.let { cached ->
            if (File(cached).let { it.exists() && it.length() > 0L }) {
                return cached
            }
            profilePhotoCache.remove(fileId)
        }
        val status = getFileStatus(fileId).getOrNull()
        val existing = status?.takeIf {
            it.isDownloadingCompleted &&
                it.localPath.isNotBlank() &&
                File(it.localPath).let { f -> f.exists() && f.length() > 0L }
        }?.localPath
        if (existing != null) {
            profilePhotoCache[fileId] = existing
            return existing
        }
        val downloaded = downloadFile(fileId, priority = 8).getOrNull()
        if (!downloaded.isNullOrBlank() && File(downloaded).let { it.exists() && it.length() > 0L }) {
            profilePhotoCache[fileId] = downloaded
            return downloaded
        }
        return null
    }

    override suspend fun loadChannels(limit: Int): Result<List<TelegramChannelInfo>> {
        val chatLists = listOf<TdApi.ChatList>(TdApi.ChatListMain(), TdApi.ChatListArchive())
        val fetchedChatIds = LinkedHashSet<Long>()
        var anyListSucceeded = false
        var lastError: Throwable? = null
        val fetchLimit = maxOf(limit, 1000)

        for (chatList in chatLists) {
            var loadFailedNon404: Throwable? = null
            // Loop LoadChats until TDLib returns 404 (all chats loaded for this list).
            var batches = 0
            while (batches < 50) {
                coroutineContext.ensureActive()
                batches++
                val loadRes = sendAsyncWithRetry { TdApi.LoadChats(chatList, 100) }
                if (loadRes.isFailure) {
                    val err = loadRes.exceptionOrNull()
                    val code = (err as? TdLibException)?.code
                    // TDLib signals end-of-list with HTTP-style 404.
                    if (code != 404) {
                        loadFailedNon404 = err
                    }
                    break
                }
            }
            val chatsResult = sendAsyncWithRetry { TdApi.GetChats(chatList, fetchLimit) }
            val ids = (chatsResult.getOrNull() as? TdApi.Chats)?.chatIds
            if (ids != null) {
                anyListSucceeded = true
                ids.forEach { fetchedChatIds.add(it) }
            } else {
                lastError = chatsResult.exceptionOrNull() ?: loadFailedNon404
            }
            if (loadFailedNon404 != null && (ids == null || ids.isEmpty())) {
                lastError = loadFailedNon404
            }
        }

        if (!anyListSucceeded && lastError != null) {
            return Result.failure(lastError)
        }

        val channels = mutableListOf<TelegramChannelInfo>()
        for (chatId in fetchedChatIds) {
            coroutineContext.ensureActive()
            val chat = sendAsync(TdApi.GetChat(chatId)).getOrNull() as? TdApi.Chat ?: continue
            val sgType = chat.type as? TdApi.ChatTypeSupergroup ?: continue
            if (!sgType.isChannel) continue
            val info = verifyChannelPermissions(chat.id).getOrNull() ?: continue
            if (info.isChannel && info.permissions.isCreator) {
                channels.add(info)
            }
        }
        return Result.success(channels)
    }

    override suspend fun verifyChannelPermissions(chatId: Long): Result<TelegramChannelInfo> {
        val chatObj = sendAsync(TdApi.GetChat(chatId)).getOrElse { return Result.failure(it) }
        val chat = chatObj as? TdApi.Chat
            ?: return Result.failure(IllegalStateException("Chat not found"))

        val supergroupType = chat.type as? TdApi.ChatTypeSupergroup
            ?: return Result.failure(IllegalArgumentException("Selected chat is not a channel"))

        if (!supergroupType.isChannel) {
            return Result.failure(IllegalArgumentException("Selected supergroup is not a broadcast channel"))
        }

        val supergroup = sendAsync(TdApi.GetSupergroup(supergroupType.supergroupId)).getOrNull() as? TdApi.Supergroup
        val selfUser = cachedSelfUser ?: getCurrentUser().getOrNull()?.also { cachedSelfUser = it }

        val permStatus = if (supergroup != null) {
            extractPermissions(supergroup.status)
        } else if (selfUser != null) {
            val member = sendAsync(
                TdApi.GetChatMember(chatId, TdApi.MessageSenderUser(selfUser.id))
            ).getOrNull() as? TdApi.ChatMember
            extractPermissions(member?.status)
        } else {
            ChannelPermissionStatus(
                canPostMessages = false,
                canEditMessages = false,
                canDeleteMessages = false,
                isCreatorOrAdmin = false,
                statusLabel = "Unknown permissions"
            )
        }

        val activeUsername = supergroup?.usernames?.activeUsernames?.firstOrNull()
        val isPrivate = activeUsername.isNullOrBlank()
        val chatPhotoFile = chat.photo?.small ?: chat.photo?.big
        val chatPhotoPath = chatPhotoFile?.local?.takeIf {
            it.isDownloadingCompleted &&
                it.path.isNotBlank() &&
                File(it.path).let { f -> f.exists() && f.length() > 0L }
        }?.path
        return Result.success(
            TelegramChannelInfo(
                chatId = chat.id,
                supergroupId = supergroupType.supergroupId,
                title = chat.title ?: "Private Channel",
                username = activeUsername,
                isPrivate = isPrivate,
                isChannel = supergroupType.isChannel,
                memberCount = supergroup?.memberCount ?: 1,
                permissions = permStatus,
                photoLocalPath = chatPhotoPath,
                photoFileId = chatPhotoFile?.id
            )
        )
    }

    private fun extractPermissions(status: TdApi.ChatMemberStatus?): ChannelPermissionStatus {
        return when (status) {
            is TdApi.ChatMemberStatusCreator -> ChannelPermissionStatus(
                canPostMessages = true,
                canEditMessages = true,
                canDeleteMessages = true,
                isCreatorOrAdmin = true,
                statusLabel = "Channel Owner (Full Access)",
                isCreator = true
            )
            is TdApi.ChatMemberStatusAdministrator -> {
                val rights = status.rights
                val canPost = rights?.canPostMessages ?: false
                val canEdit = rights?.canEditMessages ?: false
                val canDelete = rights?.canDeleteMessages ?: false
                ChannelPermissionStatus(
                    canPostMessages = canPost,
                    canEditMessages = canEdit,
                    canDeleteMessages = canDelete,
                    isCreatorOrAdmin = true,
                    statusLabel = if (canPost && canEdit && canDelete) {
                        "Admin (Full Storage Access)"
                    } else {
                        "Admin (Limited: post=$canPost, edit=$canEdit, delete=$canDelete)"
                    }
                )
            }
            is TdApi.ChatMemberStatusMember -> ChannelPermissionStatus(
                canPostMessages = false,
                canEditMessages = false,
                canDeleteMessages = false,
                isCreatorOrAdmin = false,
                statusLabel = "Read-Only Member (Cannot Upload)"
            )
            else -> ChannelPermissionStatus(
                canPostMessages = false,
                canEditMessages = false,
                canDeleteMessages = false,
                isCreatorOrAdmin = false,
                statusLabel = "No Write Access"
            )
        }
    }

    override suspend fun createPrivateCloudChannel(
        title: String,
        description: String
    ): Result<TelegramChannelInfo> {
        val request = TdApi.CreateNewSupergroupChat().apply {
            this.title = title.trim().ifBlank { "TeleVault Cloud" }
            this.isForum = false
            this.isChannel = true
            this.description = description
            this.location = null
            this.messageAutoDeleteTime = 0
            this.forImport = false
        }
        val chatObj = sendAsync(request).getOrElse { return Result.failure(it) }
        val chat = chatObj as? TdApi.Chat
            ?: return Result.failure(IllegalStateException("Failed to create channel"))
        return verifyChannelPermissions(chat.id)
    }

    override suspend fun uploadDocumentMessage(
        chatId: Long,
        localFilePath: String,
        thumbnailPath: String?,
        caption: String
    ): Result<TelegramMessageRecord> {
        val inputThumb = if (!thumbnailPath.isNullOrBlank() && File(thumbnailPath).exists()) {
            val (tw, th) = extractThumbnailBounds(thumbnailPath)
            TdApi.InputThumbnail().apply {
                thumbnail = TdApi.InputFileLocal(thumbnailPath)
                width = tw
                height = th
            }
        } else null

        // Always upload via InputMessageDocument so Telegram preserves original quality, bytes, and filename.
        val inputDoc = TdApi.InputDocument().apply {
            document = TdApi.InputFileLocal(localFilePath)
            thumbnail = inputThumb
            disableContentTypeDetection = true
        }
        val docContent = TdApi.InputMessageDocument().apply {
            document = inputDoc
            this.caption = TdApi.FormattedText(caption, emptyArray())
        }

        val options = TdApi.MessageSendOptions().apply {
            disableNotification = true
            fromBackground = true
        }

        val sendMessage = TdApi.SendMessage().apply {
            this.chatId = chatId
            this.topicId = null
            this.replyTo = null
            this.options = options
            this.replyMarkup = null
            this.inputMessageContent = docContent
        }

        return sendAsyncWithRetry { sendMessage }.mapCatching { obj ->
            val msg = obj as? TdApi.Message
                ?: throw IllegalStateException("Unexpected SendMessage response")
            mapMessageToRecord(msg)
                ?: TelegramMessageRecord(
                    messageId = msg.id,
                    chatId = msg.chatId,
                    dateEpochSeconds = msg.date.toLong(),
                    caption = caption,
                    fileId = null,
                    remoteFileId = null,
                    fileName = File(localFilePath).name,
                    mimeType = null,
                    fileSize = File(localFilePath).length(),
                    thumbnailFileId = null,
                    thumbnailRemoteFileId = null,
                    isSending = true
                )
        }
    }

    override suspend fun uploadTextMessage(chatId: Long, text: String): Result<TelegramMessageRecord> {
        val content = TdApi.InputMessageText().apply {
            this.text = TdApi.FormattedText(text, emptyArray())
        }
        val options = TdApi.MessageSendOptions().apply {
            disableNotification = true
            fromBackground = true
        }
        val request = TdApi.SendMessage().apply {
            this.chatId = chatId
            this.topicId = null
            this.replyTo = null
            this.options = options
            this.replyMarkup = null
            this.inputMessageContent = content
        }
        return sendAsyncWithRetry { request }.mapCatching { obj ->
            val msg = obj as? TdApi.Message
                ?: throw IllegalStateException("Unexpected SendMessage response")
            mapMessageToRecord(msg)
                ?: TelegramMessageRecord(
                    messageId = msg.id,
                    chatId = msg.chatId,
                    dateEpochSeconds = msg.date.toLong(),
                    caption = text,
                    fileId = null,
                    remoteFileId = null,
                    fileName = null,
                    mimeType = null,
                    fileSize = 0L,
                    thumbnailFileId = null,
                    thumbnailRemoteFileId = null,
                    isSending = true
                )
        }
    }

    override suspend fun editMessageCaption(
        chatId: Long,
        messageId: Long,
        newCaption: String
    ): Result<Unit> {
        val request = TdApi.EditMessageCaption().apply {
            this.chatId = chatId
            this.messageId = messageId
            this.replyMarkup = null
            this.caption = TdApi.FormattedText(newCaption, emptyArray())
            this.showCaptionAboveMedia = false
        }
        return sendAsyncWithRetry { request }.map {
            messageCache.invalidate(chatId to messageId)
        }
    }

    override suspend fun editTextMessage(
        chatId: Long,
        messageId: Long,
        newText: String
    ): Result<Unit> {
        val request = TdApi.EditMessageText().apply {
            this.chatId = chatId
            this.messageId = messageId
            this.replyMarkup = null
            this.inputMessageContent = TdApi.InputMessageText().apply {
                this.text = TdApi.FormattedText(newText, emptyArray())
            }
        }
        return sendAsyncWithRetry { request }.map {
            messageCache.invalidate(chatId to messageId)
        }
    }

    override suspend fun deleteMessages(chatId: Long, messageIds: List<Long>): Result<Unit> {
        if (messageIds.isEmpty()) return Result.success(Unit)
        val request = TdApi.DeleteMessages().apply {
            this.chatId = chatId
            this.messageIds = messageIds.toLongArray()
            this.revoke = true
        }
        return sendAsyncWithRetry { request }.map {
            messageIds.forEach { msgId -> messageCache.invalidate(chatId to msgId) }
        }
    }

    override suspend fun openChat(chatId: Long): Result<Unit> =
        sendAsync(TdApi.OpenChat(chatId)).map { }

    override suspend fun closeChat(chatId: Long): Result<Unit> =
        sendAsync(TdApi.CloseChat(chatId)).map { }

    override suspend fun getChatHistory(
        chatId: Long,
        fromMessageId: Long,
        limit: Int
    ): Result<List<TelegramMessageRecord>> =
        getChatHistoryPage(chatId, fromMessageId, limit).map { it.records }

    override suspend fun getChatHistoryPage(
        chatId: Long,
        fromMessageId: Long,
        limit: Int
    ): Result<ChannelHistoryPage> {
        val request = TdApi.GetChatHistory().apply {
            this.chatId = chatId
            this.fromMessageId = fromMessageId
            this.offset = 0
            this.limit = limit.coerceIn(1, 100)
            this.onlyLocal = false
        }
        return sendAsyncWithRetry { request }.mapCatching { obj ->
            val messages = obj as? TdApi.Messages
                ?: throw IllegalStateException("Unexpected GetChatHistory response")
            val rawMessages = messages.messages ?: emptyArray()
            val mapped = rawMessages.mapNotNull { mapMessageToRecord(it) }
            mapped.forEach { record ->
                messageCache.put(record.chatId to record.messageId, record)
            }
            ChannelHistoryPage(
                records = mapped,
                rawCount = rawMessages.size,
                oldestRawMessageId = rawMessages.minOfOrNull { it.id },
                totalCount = messages.totalCount.takeIf { it > 0 }
            )
        }
    }

    override suspend fun getMessage(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
        return messageCache.getOrLoad(chatId to messageId) {
            sendAsyncWithRetry { TdApi.GetMessage(chatId, messageId) }.mapCatching { obj ->
                val msg = obj as? TdApi.Message ?: return@mapCatching null
                mapMessageToRecord(msg)
            }.onFailure { err ->
                Log.e(TAG, "TDLib getMessage($chatId, $messageId) failed: ${err.message}", err)
            }
        }
    }

    override suspend fun getMessageFresh(chatId: Long, messageId: Long): Result<TelegramMessageRecord?> {
        messageCache.invalidate(chatId to messageId)
        val res = sendAsyncWithRetry { TdApi.GetMessage(chatId, messageId) }.mapCatching { obj ->
            val msg = obj as? TdApi.Message ?: return@mapCatching null
            mapMessageToRecord(msg)
        }
        res.onSuccess { record ->
            messageCache.put(chatId to messageId, record)
        }.onFailure { err ->
            Log.e(TAG, "TDLib getMessageFresh($chatId, $messageId) failed: ${err.message}", err)
        }
        return res
    }

    override suspend fun getMessageLink(chatId: Long, messageId: Long): Result<String> {
        val request = TdApi.GetMessageLink().apply {
            this.chatId = chatId
            this.messageId = messageId
            this.mediaTimestamp = 0
            this.forAlbum = false
            this.inMessageThread = false
        }
        return sendAsyncWithRetry { request }.mapCatching { obj ->
            val link = obj as? TdApi.MessageLink
                ?: throw IllegalStateException("Unexpected GetMessageLink response")
            if (link.link.isNullOrBlank()) {
                throw IllegalStateException("Telegram did not provide a link for this channel message.")
            }
            link.link
        }
    }

    override suspend fun downloadFile(fileId: Int, priority: Int): Result<String> {
        val request = TdApi.DownloadFile().apply {
            this.fileId = fileId
            this.priority = priority.coerceIn(1, 32)
            this.offset = 0L
            this.limit = 0L
            this.synchronous = true
        }
        return sendAsyncWithRetry { request }.mapCatching { obj ->
            val file = obj as? TdApi.File
                ?: throw IllegalStateException("Unexpected DownloadFile response")
            val path = file.local?.path ?: ""
            val localFile = if (path.isNotBlank()) File(path) else null
            if (localFile == null || !localFile.exists() || localFile.length() <= 0L) {
                if (localFile != null && localFile.exists() && localFile.length() <= 0L) {
                    runCatching { localFile.delete() }
                }
                throw IllegalStateException("Downloaded file empty or unavailable (fileId=$fileId)")
            }
            path
        }.onFailure { err ->
            Log.e(TAG, "TDLib downloadFile(fileId=$fileId) failed: ${err.message}", err)
        }
    }

    override suspend fun getFileStatus(fileId: Int): Result<TdLibFileStatus?> {
        return sendAsyncWithRetry { TdApi.GetFile(fileId) }.mapCatching { obj ->
            val file = obj as? TdApi.File ?: return@mapCatching null
            mapTdFileToStatus(file)
        }
    }

    override suspend fun downloadFileRange(
        fileId: Int,
        priority: Int,
        offset: Long,
        limit: Long
    ): Result<TdLibFileStatus?> {
        val request = TdApi.DownloadFile().apply {
            this.fileId = fileId
            this.priority = priority.coerceIn(1, 32)
            this.offset = offset.coerceAtLeast(0L)
            this.limit = limit.coerceAtLeast(0L)
            this.synchronous = false
        }
        return sendAsyncWithRetry { request }.mapCatching { obj ->
            val file = obj as? TdApi.File ?: return@mapCatching null
            mapTdFileToStatus(file)
        }
    }

    override suspend fun deleteTdLibFile(fileId: Int): Result<Unit> {
        return sendAsync(TdApi.DeleteFile(fileId)).map { }
    }

    private fun mapTdFileToStatus(file: TdApi.File): TdLibFileStatus {
        val local = file.local
        return TdLibFileStatus(
            fileId = file.id,
            localPath = local?.path.orEmpty(),
            size = file.size,
            expectedSize = file.expectedSize,
            downloadOffset = local?.downloadOffset ?: 0L,
            downloadedPrefixSize = local?.downloadedPrefixSize ?: 0L,
            downloadedSize = local?.downloadedSize ?: 0L,
            isDownloadingActive = local?.isDownloadingActive ?: false,
            isDownloadingCompleted = local?.isDownloadingCompleted ?: false
        )
    }

    override suspend fun cancelDownloadFile(fileId: Int): Result<Unit> {
        return sendAsync(TdApi.CancelDownloadFile(fileId, false)).map { }
    }

    override suspend fun cancelUploadFile(
        chatId: Long,
        messageId: Long,
        fileId: Int?
    ): Result<Unit> {
        if (fileId != null && fileId > 0) {
            runCatching { sendAsync(TdApi.CancelPreliminaryUploadFile(fileId)) }
        }
        return if (chatId != 0L && messageId != 0L) {
            sendAsync(
                TdApi.DeleteMessages().apply {
                    this.chatId = chatId
                    this.messageIds = longArrayOf(messageId)
                    this.revoke = true
                }
            ).map { }
        } else {
            Result.success(Unit)
        }
    }

    override suspend fun setNetworkType(networkType: TdNetworkType): Result<Unit> {
        val tdType = when (networkType) {
            TdNetworkType.WIFI -> TdApi.NetworkTypeWiFi()
            TdNetworkType.MOBILE -> TdApi.NetworkTypeMobile()
            TdNetworkType.MOBILE_ROAMING -> TdApi.NetworkTypeMobileRoaming()
            TdNetworkType.OTHER -> TdApi.NetworkTypeOther()
            TdNetworkType.NONE -> TdApi.NetworkTypeNone()
        }
        return sendAsync(TdApi.SetNetworkType(tdType)).map { }
    }

    override suspend fun resolveRemoteFileId(remoteFileId: String): Result<Int> {
        return remoteFileIdCache.getOrLoad(remoteFileId) {
            sendAsyncWithRetry { TdApi.GetRemoteFile(remoteFileId, null) }.mapCatching { obj ->
                val file = obj as? TdApi.File
                    ?: throw IllegalStateException("Remote file not found")
                file.id
            }.onFailure { err ->
                Log.e(TAG, "TDLib resolveRemoteFileId failed: ${err.message}", err)
            }
        }
    }

    override suspend fun refreshRemoteFileId(remoteFileId: String): Result<Int> {
        remoteFileIdCache.invalidate(remoteFileId)
        val res = sendAsyncWithRetry { TdApi.GetRemoteFile(remoteFileId, null) }.mapCatching { obj ->
            val file = obj as? TdApi.File
                ?: throw IllegalStateException("Remote file not found")
            file.id
        }
        res.onSuccess { fileId ->
            remoteFileIdCache.put(remoteFileId, fileId)
        }.onFailure { err ->
            Log.e(TAG, "TDLib refreshRemoteFileId failed: ${err.message}", err)
        }
        return res
    }

    override suspend fun logoutAndDestroySession(): Result<Unit> {
        messageCache.clear()
        remoteFileIdCache.clear()
        val res = sendAsync(TdApi.LogOut()).map { }
        cryptoManager.clearAllSecrets()
        File(context.filesDir, "tdlib").deleteRecursively()
        return res
    }

    private fun inferMimeFromName(mimeType: String?, fileName: String?): String {
        val cleaned = mimeType?.trim().orEmpty()
        if (cleaned.isNotBlank() && !cleaned.equals("application/octet-stream", ignoreCase = true)) {
            return cleaned
        }
        val ext = fileName?.substringAfterLast('.', "")?.lowercase().orEmpty()
        return when (ext) {
            "jpg", "jpeg", "jpe" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "heic" -> "image/heic"
            "heif" -> "image/heif"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            "tif", "tiff" -> "image/tiff"
            "dng" -> "image/x-adobe-dng"
            "mp4", "m4v" -> "video/mp4"
            "mov" -> "video/quicktime"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "3gp", "3gpp" -> "video/3gpp"
            "avi" -> "video/x-msvideo"
            "mpeg", "mpg" -> "video/mpeg"
            else -> cleaned.ifBlank { "application/octet-stream" }
        }
    }

    private fun pickBestPhotoThumbnail(sizes: Array<TdApi.PhotoSize>?): TdApi.File? {
        if (sizes.isNullOrEmpty()) return null
        // Prefer medium ("m" or ~320px) for crisp gallery thumbnails without touching the highest-res original
        val preferred = sizes
            .filter { it.width >= 160 || it.height >= 160 }
            .minByOrNull { kotlin.math.abs(maxOf(it.width, it.height) - 320) }
        return (preferred ?: sizes.minByOrNull { it.width.toLong() * it.height.toLong() })?.photo
    }

    private fun extractThumbnailBounds(path: String): Pair<Int, Int> {
        return runCatching {
            val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(path, opts)
            opts.outWidth.coerceAtLeast(0) to opts.outHeight.coerceAtLeast(0)
        }.getOrDefault(0 to 0)
    }

    private fun extractMinithumbnailBytes(mini: TdApi.Minithumbnail?): ByteArray? {
        val data = mini?.data ?: return null
        return if (data.isNotEmpty() && data.size <= 8 * 1024) data else null
    }

    private fun mapMessageToRecord(message: TdApi.Message?): TelegramMessageRecord? {
        if (message == null) return null
        val isSending = message.sendingState != null
        return when (val content = message.content) {
            is TdApi.MessageDocument -> {
                val doc = content.document
                val file = doc?.document
                val thumb = doc?.thumbnail?.file
                val fileName = doc?.fileName
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.caption?.text ?: "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = fileName,
                    mimeType = inferMimeFromName(doc?.mimeType, fileName),
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumb?.id,
                    thumbnailRemoteFileId = thumb?.remote?.id,
                    isSending = isSending,
                    minithumbnailBytes = extractMinithumbnailBytes(doc?.minithumbnail)
                )
            }
            is TdApi.MessageAudio -> {
                val audio = content.audio
                val file = audio?.audio
                val thumb = audio?.albumCoverThumbnail?.file
                val fileName = audio?.fileName?.takeIf { it.isNotBlank() } ?: "audio_${message.id}.mp3"
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.caption?.text ?: "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = fileName,
                    mimeType = inferMimeFromName(audio?.mimeType, fileName),
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumb?.id,
                    thumbnailRemoteFileId = thumb?.remote?.id,
                    durationSeconds = audio?.duration ?: 0,
                    isSending = isSending,
                    audioTitle = audio?.title?.trim()?.takeIf { it.isNotBlank() },
                    audioPerformer = audio?.performer?.trim()?.takeIf { it.isNotBlank() },
                    minithumbnailBytes = extractMinithumbnailBytes(audio?.albumCoverMinithumbnail)
                )
            }
            is TdApi.MessagePhoto -> {
                val sizes = content.photo?.sizes
                // Always choose highest-resolution variant as the original photo
                val bestSize = sizes?.maxByOrNull { it.width.toLong() * it.height.toLong() }
                val file = bestSize?.photo
                val thumbFile = pickBestPhotoThumbnail(sizes)
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.caption?.text ?: "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = "photo_${message.id}.jpg",
                    mimeType = "image/jpeg",
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumbFile?.id,
                    thumbnailRemoteFileId = thumbFile?.remote?.id,
                    width = bestSize?.width ?: 0,
                    height = bestSize?.height ?: 0,
                    isSending = isSending,
                    minithumbnailBytes = extractMinithumbnailBytes(content.photo?.minithumbnail)
                )
            }
            is TdApi.MessageVideo -> {
                val video = content.video
                val file = video?.video
                val thumb = video?.thumbnail?.file
                val name = video?.fileName?.takeIf { it.isNotBlank() } ?: "video_${message.id}.mp4"
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.caption?.text ?: "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = name,
                    mimeType = inferMimeFromName(video?.mimeType ?: "video/mp4", name),
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumb?.id,
                    thumbnailRemoteFileId = thumb?.remote?.id,
                    width = video?.width ?: 0,
                    height = video?.height ?: 0,
                    durationSeconds = video?.duration ?: 0,
                    isSending = isSending,
                    minithumbnailBytes = extractMinithumbnailBytes(video?.minithumbnail)
                )
            }
            is TdApi.MessageAnimation -> {
                val anim = content.animation
                val file = anim?.animation
                val thumb = anim?.thumbnail?.file
                val name = anim?.fileName?.takeIf { it.isNotBlank() } ?: "animation_${message.id}.mp4"
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.caption?.text ?: "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = name,
                    mimeType = inferMimeFromName(anim?.mimeType ?: "video/mp4", name),
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumb?.id,
                    thumbnailRemoteFileId = thumb?.remote?.id,
                    width = anim?.width ?: 0,
                    height = anim?.height ?: 0,
                    durationSeconds = anim?.duration ?: 0,
                    isSending = isSending,
                    minithumbnailBytes = extractMinithumbnailBytes(anim?.minithumbnail)
                )
            }
            is TdApi.MessageVideoNote -> {
                val note = content.videoNote
                val file = note?.video
                val thumb = note?.thumbnail?.file
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = "",
                    fileId = file?.id,
                    remoteFileId = file?.remote?.id,
                    fileName = "videonote_${message.id}.mp4",
                    mimeType = "video/mp4",
                    fileSize = maxOf(file?.expectedSize ?: 0L, file?.size ?: 0L),
                    thumbnailFileId = thumb?.id,
                    thumbnailRemoteFileId = thumb?.remote?.id,
                    width = note?.length ?: 0,
                    height = note?.length ?: 0,
                    durationSeconds = note?.duration ?: 0,
                    isSending = isSending,
                    minithumbnailBytes = extractMinithumbnailBytes(note?.minithumbnail)
                )
            }
            is TdApi.MessageText -> {
                TelegramMessageRecord(
                    messageId = message.id,
                    chatId = message.chatId,
                    dateEpochSeconds = message.date.toLong(),
                    caption = content.text?.text ?: "",
                    fileId = null,
                    remoteFileId = null,
                    fileName = null,
                    mimeType = "text/plain",
                    fileSize = 0L,
                    thumbnailFileId = null,
                    thumbnailRemoteFileId = null,
                    isSending = isSending
                )
            }
            else -> null
        }
    }

    companion object {
        private const val TAG = "RealTdLibClient"
        private const val MESSAGE_CACHE_TTL_MS = 15_000L
        private const val REMOTE_FILE_ID_CACHE_TTL_MS = 5L * 60_000L
    }
}

/**
 * Thread-safe bounded TTL cache with in-flight request deduplication so concurrent callers for the
 * same key share a single RPC executed on the client scope.
 */
class TtlAsyncCache<K : Any, V>(
    private val ttlMs: Long,
    private val maxEntries: Int = 256,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private data class CacheEntry<V>(val value: V, val storedAtMs: Long)

    private val stateLock = Any()
    private val entries = HashMap<K, CacheEntry<V>>()
    private val inFlight = HashMap<K, CompletableDeferred<Result<V>>>()

    fun put(key: K, value: V) {
        synchronized(stateLock) {
            // Supersede any older in-flight load so it cannot overwrite this newer value.
            inFlight.remove(key)
            putLocked(key, value)
        }
    }

    fun invalidate(key: K) {
        synchronized(stateLock) {
            entries.remove(key)
            inFlight.remove(key)
        }
    }

    fun clear() {
        synchronized(stateLock) {
            entries.clear()
            inFlight.clear()
        }
    }

    suspend fun getOrLoad(key: K, loader: suspend () -> Result<V>): Result<V> {
        val freshDeferred = CompletableDeferred<Result<V>>()
        val existingDeferred: CompletableDeferred<Result<V>>? = synchronized(stateLock) {
            val now = nowMs()
            val cached = entries[key]
            if (cached != null) {
                if (now - cached.storedAtMs < ttlMs) {
                    return Result.success(cached.value)
                }
                entries.remove(key)
            }

            val existing = inFlight[key]
            if (existing != null) {
                existing
            } else {
                inFlight[key] = freshDeferred
                null
            }
        }
        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        scope.launch {
            val outcome = try {
                loader()
            } catch (t: Throwable) {
                Result.failure(t)
            }
            // Update cache and clear in-flight tracking BEFORE resuming awaiters so a caller
            // calling invalidate() immediately after getOrLoad() never sees a completed stale entry.
            synchronized(stateLock) {
                if (inFlight[key] === freshDeferred) {
                    inFlight.remove(key)
                    outcome.onSuccess { value ->
                        putLocked(key, value)
                    }
                }
            }
            freshDeferred.complete(outcome)
        }
        return freshDeferred.await()
    }

    private fun putLocked(key: K, value: V) {
        if (ttlMs <= 0L) return
        val now = nowMs()
        if (entries.size >= maxEntries && !entries.containsKey(key)) {
            pruneExpiredLocked(now)
            if (entries.size >= maxEntries) {
                entries.clear()
            }
        }
        entries[key] = CacheEntry(value = value, storedAtMs = now)
    }

    private fun pruneExpiredLocked(now: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            if (now - it.next().value.storedAtMs >= ttlMs) {
                it.remove()
            }
        }
    }
}

class TdLibException(val code: Int, override val message: String) : Exception(message)

object TdLibRateLimitParser {
    private val retryRegex = Regex("""retry after\s+(\d+)""", RegexOption.IGNORE_CASE)

    fun parseRetryAfterSeconds(code: Int, message: String?): Long? {
        if (code != 429 && message?.contains("FLOOD_WAIT", ignoreCase = true) != true &&
            message?.contains("Too Many Requests", ignoreCase = true) != true
        ) {
            return null
        }
        val match = message?.let { retryRegex.find(it) }
        return match?.groupValues?.getOrNull(1)?.toLongOrNull()?.coerceAtLeast(1L) ?: 3L
    }
}
