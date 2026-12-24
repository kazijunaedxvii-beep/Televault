package com.example.telegram

import com.example.BuildConfig
import com.example.core.prefs.AppSettingsRepository
import com.example.core.security.KeystoreCryptoManager
import com.example.storage.StorageRepository
import dagger.Lazy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TelegramAuthManager @Inject constructor(
    private val tdLibGateway: TdLibGateway,
    private val cryptoManager: KeystoreCryptoManager,
    private val settingsRepository: AppSettingsRepository,
    private val storageRepositoryLazy: Lazy<StorageRepository>
) {
    val authState: StateFlow<TelegramAuthState> = tdLibGateway.authState
    val connectionStatus: StateFlow<ConnectionStatus> = tdLibGateway.connectionStatus
    val updates: Flow<TdLibUpdateEvent> = tdLibGateway.updates

    fun resolveStoredCredentials(): TelegramApiCredentials {
        val envId = BuildConfig.TELEGRAM_API_ID.toIntOrNull() ?: 0
        val envHash = BuildConfig.TELEGRAM_API_HASH
        val envCreds = TelegramApiCredentials(envId, envHash)
        if (envCreds.isValid) return envCreds

        val savedId = cryptoManager.readEncryptedString(KeystoreCryptoManager.KEY_API_ID)?.toIntOrNull() ?: 0
        val savedHash = cryptoManager.readEncryptedString(KeystoreCryptoManager.KEY_API_HASH) ?: ""
        return TelegramApiCredentials(savedId, savedHash)
    }

    fun startIfCredentialsAvailable() {
        val creds = resolveStoredCredentials()
        tdLibGateway.initialize(creds)
    }

    fun saveAndInitializeCredentials(apiId: Int, apiHash: String): Result<Unit> {
        val creds = TelegramApiCredentials(apiId, apiHash.trim())
        if (!creds.isValid) {
            return Result.failure(IllegalArgumentException("API ID must be a positive number and API Hash cannot be blank."))
        }
        cryptoManager.saveEncryptedString(KeystoreCryptoManager.KEY_API_ID, creds.apiId.toString())
        cryptoManager.saveEncryptedString(KeystoreCryptoManager.KEY_API_HASH, creds.apiHash)
        tdLibGateway.initialize(creds)
        return Result.success(Unit)
    }

    suspend fun submitPhoneNumber(phoneNumber: String): Result<Unit> {
        val normalized = phoneNumber.trim()
        if (!normalized.startsWith("+") || normalized.length < 8) {
            return Result.failure(IllegalArgumentException("Include country code starting with + (e.g. +15551234567)."))
        }
        return tdLibGateway.submitPhoneNumber(normalized)
    }

    suspend fun submitVerificationCode(code: String): Result<Unit> {
        val waitCodeState = authState.value as? TelegramAuthState.WaitCode
        val validated = VerificationCodeValidator.normalizeAndValidate(
            rawInput = code,
            waitCodeState = waitCodeState
        ).getOrElse { err ->
            return Result.failure(err)
        }
        return tdLibGateway.submitAuthCode(validated)
    }

    suspend fun resendCode(): Result<Unit> = tdLibGateway.resendAuthCode()

    suspend fun submitTwoFactorPassword(password: String): Result<Unit> {
        if (password.isEmpty()) {
            return Result.failure(IllegalArgumentException("Password cannot be empty."))
        }
        return tdLibGateway.submitPassword(password)
    }

    suspend fun listChannels(): Result<List<TelegramChannelInfo>> = tdLibGateway.loadChannels()

    suspend fun selectAndVerifyChannel(chatId: Long): Result<TelegramChannelInfo> {
        val result = tdLibGateway.verifyChannelPermissions(chatId)
        result.onSuccess { info ->
            if (!info.permissions.isFullyAuthorized) {
                return Result.failure(
                    IllegalStateException(
                        "Channel permissions incomplete (${info.permissions.statusLabel}). You need post, edit, and delete rights."
                    )
                )
            }
            settingsRepository.setSelectedChannel(
                channelId = info.chatId,
                title = info.title,
                verified = true
            )
        }
        return result
    }

    suspend fun createAndSelectPrivateChannel(title: String): Result<TelegramChannelInfo> {
        val created = tdLibGateway.createPrivateCloudChannel(
            title = title,
            description = "TeleVault Personal Cloud Storage Backend"
        )
        created.onSuccess { info ->
            settingsRepository.setSelectedChannel(
                channelId = info.chatId,
                title = info.title,
                verified = info.permissions.isFullyAuthorized
            )
        }
        return created
    }

    suspend fun disconnectAccount(): Result<Unit> {
        val res = tdLibGateway.logoutAndDestroySession()
        settingsRepository.clearSelectedChannel()
        runCatching { storageRepositoryLazy.get().clearAllLocalUserData() }
        return res
    }
}
