package com.example.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class VaultKeyEnvelope(
    val version: Int = 2,
    val argonMemoryKiB: Int = Argon2Params.DEFAULT_MEMORY_KIB,
    val argonIterations: Int = Argon2Params.DEFAULT_ITERATIONS,
    val argonParallelism: Int = Argon2Params.DEFAULT_PARALLELISM,
    val saltBase64: String,
    val pinWrappedVk: String,
    val recoveryWrappedVk: String,
    val isPasswordMode: Boolean = false,
    val recoveryConfirmed: Boolean = false,
    val revision: Int = 1,
    val updatedAt: Long = 0L
)

@Serializable
data class VaultEncryptedPartInfo(
    val partIndex: Int,
    val messageId: Long = 0L,
    val fileId: Int? = null,
    val remoteFileId: String? = null,
    val encryptedSize: Long,
    val encryptedSha256: String
)

@Serializable
data class VaultManifestFileEntry(
    val internalId: String,
    val originalFilename: String,
    val mimeType: String,
    val plaintextSize: Long,
    val plaintextSha256: String,
    val encryptedSize: Long,
    val encryptedSha256: String,
    val uploadTimestamp: Long,
    val mediaWidth: Int = 0,
    val mediaHeight: Int = 0,
    val durationSeconds: Int = 0,
    val telegramMessageId: Long = 0L,
    val telegramRemoteFileId: String? = null,
    val parts: List<VaultEncryptedPartInfo> = emptyList(),
    val versionNumber: Int = 1
)

data class VaultEncryptedPartFile(
    val partIndex: Int,
    val file: File,
    val encryptedSize: Long,
    val encryptedSha256: String
)

data class VaultSplitEncryptionResult(
    val partFiles: List<VaultEncryptedPartFile>,
    val plaintextSize: Long,
    val plaintextSha256: String,
    val totalEncryptedSize: Long
)

sealed interface VaultUnlockOutcome {
    data object Success : VaultUnlockOutcome
    data class InvalidCredential(val failedAttempts: Int, val cooldownMs: Long) : VaultUnlockOutcome
    data class CooldownActive(val remainingMs: Long) : VaultUnlockOutcome
    data object NotInitialized : VaultUnlockOutcome
}

data class VaultCreationOutcome(
    val formattedRecoveryKey: String,
    val envelope: VaultKeyEnvelope
)

interface VaultBiometricCipherProvider {
    fun isBiometricKeyAvailable(): Boolean
    fun createEncryptCipher(): Cipher?
    fun createDecryptCipher(iv: ByteArray): Cipher?
    fun deleteKey()
}

internal class AndroidKeyStoreVaultBiometricProvider : VaultBiometricCipherProvider {
    private fun getKeyStoreOrNull(): KeyStore? {
        if (Build.FINGERPRINT == null || Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return null
        }
        return runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        }.getOrNull()
    }

    override fun isBiometricKeyAvailable(): Boolean = getKeyStoreOrNull() != null

    private fun getOrCreateKey(): SecretKey? {
        val ks = getKeyStoreOrNull() ?: return null
        val existing = runCatching { ks.getKey(BIO_KEY_ALIAS, null) as? SecretKey }.getOrNull()
        if (existing != null) return existing
        return runCatching {
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            val builder = KeyGenParameterSpec.Builder(
                BIO_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(true)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                builder.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            } else {
                @Suppress("DEPRECATION")
                builder.setUserAuthenticationValidityDurationSeconds(-1)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                builder.setInvalidatedByBiometricEnrollment(true)
            }
            gen.init(builder.build())
            gen.generateKey()
        }.getOrNull()
    }

    override fun createEncryptCipher(): Cipher? {
        val key = getOrCreateKey() ?: return null
        return try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.ENCRYPT_MODE, key)
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKey()
            val fresh = getOrCreateKey() ?: return null
            runCatching {
                Cipher.getInstance(TRANSFORMATION).apply {
                    init(Cipher.ENCRYPT_MODE, fresh)
                }
            }.getOrNull()
        } catch (_: Throwable) {
            null
        }
    }

    override fun createDecryptCipher(iv: ByteArray): Cipher? {
        val ks = getKeyStoreOrNull() ?: return null
        val key = runCatching { ks.getKey(BIO_KEY_ALIAS, null) as? SecretKey }.getOrNull() ?: return null
        return try {
            Cipher.getInstance(TRANSFORMATION).apply {
                init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            deleteKey()
            null
        } catch (_: Throwable) {
            null
        }
    }

    override fun deleteKey() {
        runCatching {
            val ks = getKeyStoreOrNull() ?: return
            if (ks.containsAlias(BIO_KEY_ALIAS)) {
                ks.deleteEntry(BIO_KEY_ALIAS)
            }
        }
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val BIO_KEY_ALIAS = "televault_vault_bio_key_v2"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

@Singleton
class VaultCryptoManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val legacyKeystoreManager: KeystoreCryptoManager
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val secureRandom = SecureRandom()

    @Volatile
    private var unlockedVk: ByteArray? = null

    @Volatile
    var clockMs: () -> Long = { System.currentTimeMillis() }

    @Volatile
    var argon2ParamsOverride: Argon2Params? = null

    @Volatile
    var biometricProvider: VaultBiometricCipherProvider = AndroidKeyStoreVaultBiometricProvider()

    val isUnlocked: Boolean
        get() = unlockedVk?.size == VK_SIZE_BYTES

    fun hasV2Envelope(): Boolean = readEnvelope() != null

    fun hasLegacyVaultOnly(): Boolean = !hasV2Envelope() && legacyKeystoreManager.hasVaultPin()

    fun hasAnyVaultConfigured(): Boolean = hasV2Envelope() || legacyKeystoreManager.hasVaultPin()

    fun isPasswordMode(): Boolean = readEnvelope()?.isPasswordMode ?: false

    fun isRecoveryConfirmed(): Boolean = readEnvelope()?.recoveryConfirmed ?: false

    fun needsLegacyCaptionScrub(): Boolean = prefs.getBoolean(KEY_NEEDS_CAPTION_SCRUB, false)

    fun markLegacyCaptionsScrubbed() {
        prefs.edit().putBoolean(KEY_NEEDS_CAPTION_SCRUB, false).apply()
    }

    fun hasBiometricBinding(): Boolean = !prefs.getString(KEY_BIO_WRAPPED_VK, null).isNullOrBlank()

    fun readEnvelope(): VaultKeyEnvelope? {
        val raw = prefs.getString(KEY_ENVELOPE_JSON, null) ?: return null
        return runCatching { json.decodeFromString<VaultKeyEnvelope>(raw) }.getOrNull()
    }

    private fun saveEnvelope(envelope: VaultKeyEnvelope) {
        prefs.edit().putString(KEY_ENVELOPE_JSON, json.encodeToString(envelope)).apply()
    }

    fun currentSecretKey(): SecretKey {
        val vk = unlockedVk ?: throw IllegalStateException("Private Vault is locked")
        return SecretKeySpec(vk, "AES")
    }

    @Synchronized
    fun lockAndZeroKey() {
        unlockedVk?.fill(0)
        unlockedVk = null
    }

    fun clearLocalVaultStateForTestingOrDisconnect(wipeLegacy: Boolean = false) {
        lockAndZeroKey()
        prefs.edit().clear().apply()
        biometricProvider.deleteKey()
        if (wipeLegacy) {
            legacyKeystoreManager.clearVaultPin()
        }
    }

    fun remainingCooldownMs(): Long {
        val until = prefs.getLong(KEY_LOCKOUT_UNTIL_MS, 0L)
        val rem = until - clockMs()
        return if (rem > 0L) rem else 0L
    }

    fun failedAttemptsCount(): Int = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)

    private fun resetFailedAttempts() {
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL_MS, 0L)
            .apply()
    }

    private fun recordFailedAttempt(): Pair<Int, Long> {
        val attempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
        val cooldownMs = backoffDelayMsForAttempt(attempts)
        val lockoutUntil = if (cooldownMs > 0L) clockMs() + cooldownMs else 0L
        prefs.edit()
            .putInt(KEY_FAILED_ATTEMPTS, attempts)
            .putLong(KEY_LOCKOUT_UNTIL_MS, lockoutUntil)
            .apply()
        return attempts to cooldownMs
    }

    suspend fun createNewVault(
        pinOrPassword: String,
        isPasswordMode: Boolean
    ): Result<VaultCreationOutcome> = withContext(Dispatchers.Default) {
        runCatching {
            require(isValidCredential(pinOrPassword, isPasswordMode)) {
                if (isPasswordMode) "Password must be at least $MIN_CREDENTIAL_LENGTH characters."
                else "PIN must be at least $MIN_CREDENTIAL_LENGTH digits."
            }
            val vk = ByteArray(VK_SIZE_BYTES).also { secureRandom.nextBytes(it) }
            val recoveryHex = generateRecoveryKeyHex()
            val envelope = buildAndPersistEnvelope(
                vk = vk,
                pinOrPassword = pinOrPassword,
                recoveryHex = recoveryHex,
                isPasswordMode = isPasswordMode,
                recoveryConfirmed = false,
                revision = 1
            )
            setUnlockedVk(vk)
            resetFailedAttempts()
            VaultCreationOutcome(
                formattedRecoveryKey = formatRecoveryKeyGroups(recoveryHex),
                envelope = envelope
            )
        }
    }

    suspend fun migrateLegacyVault(
        legacyPin: String,
        upgradedPinOrPassword: String?,
        isPasswordMode: Boolean
    ): Result<VaultCreationOutcome> = withContext(Dispatchers.Default) {
        runCatching {
            check(legacyKeystoreManager.verifyVaultPin(legacyPin)) {
                "Incorrect PIN or password"
            }
            val targetCred = upgradedPinOrPassword?.takeIf { it.isNotBlank() } ?: legacyPin
            require(isValidCredential(targetCred, isPasswordMode)) {
                if (isPasswordMode) "New password must be at least $MIN_CREDENTIAL_LENGTH characters."
                else "Please upgrade your PIN to at least $MIN_CREDENTIAL_LENGTH digits."
            }
            val legacyKey = legacyKeystoreManager.getOrCreateVaultDataKey().encoded.copyOf()
            require(legacyKey.size == VK_SIZE_BYTES) { "Legacy vault key is corrupted" }
            val recoveryHex = legacyKeystoreManager.exportVaultRecoveryKeyHex()
            val envelope = buildAndPersistEnvelope(
                vk = legacyKey,
                pinOrPassword = targetCred,
                recoveryHex = recoveryHex,
                isPasswordMode = isPasswordMode,
                recoveryConfirmed = false,
                revision = 1
            )
            prefs.edit().putBoolean(KEY_NEEDS_CAPTION_SCRUB, true).apply()
            setUnlockedVk(legacyKey)
            resetFailedAttempts()
            VaultCreationOutcome(
                formattedRecoveryKey = formatRecoveryKeyGroups(recoveryHex),
                envelope = envelope
            )
        }
    }

    fun confirmRecoveryKeySaved() {
        val env = readEnvelope() ?: return
        if (!env.recoveryConfirmed) {
            saveEnvelope(env.copy(recoveryConfirmed = true, updatedAt = clockMs()))
        }
    }

    suspend fun unlockWithPin(pinOrPassword: String): VaultUnlockOutcome = withContext(Dispatchers.Default) {
        val remaining = remainingCooldownMs()
        if (remaining > 0L) {
            return@withContext VaultUnlockOutcome.CooldownActive(remaining)
        }
        val envelope = readEnvelope() ?: return@withContext VaultUnlockOutcome.NotInitialized
        val salt = Base64.decode(envelope.saltBase64, Base64.NO_WRAP)
        val params = Argon2Params(
            memoryKiB = envelope.argonMemoryKiB,
            iterations = envelope.argonIterations,
            parallelism = envelope.argonParallelism
        )
        val pinBytes = pinOrPassword.toByteArray(Charsets.UTF_8)
        val kek = Argon2id.derive(pinBytes, salt, params)
        pinBytes.fill(0)
        val vk = try {
            unwrapKeyWithKek(envelope.pinWrappedVk, kek, AAD_PIN_WRAP)
        } finally {
            kek.fill(0)
        }
        if (vk != null && vk.size == VK_SIZE_BYTES) {
            setUnlockedVk(vk)
            resetFailedAttempts()
            VaultUnlockOutcome.Success
        } else {
            val (attempts, cooldown) = recordFailedAttempt()
            VaultUnlockOutcome.InvalidCredential(attempts, cooldown)
        }
    }

    suspend fun verifyLegacyPinWithBackoff(pin: String): VaultUnlockOutcome = withContext(Dispatchers.Default) {
        val remaining = remainingCooldownMs()
        if (remaining > 0L) {
            return@withContext VaultUnlockOutcome.CooldownActive(remaining)
        }
        if (legacyKeystoreManager.verifyVaultPin(pin)) {
            resetFailedAttempts()
            VaultUnlockOutcome.Success
        } else {
            val (attempts, cooldown) = recordFailedAttempt()
            VaultUnlockOutcome.InvalidCredential(attempts, cooldown)
        }
    }

    suspend fun unlockWithRecoveryKey(recoveryKeyInput: String): Result<Unit> = withContext(Dispatchers.Default) {
        val remaining = remainingCooldownMs()
        if (remaining > 0L) {
            return@withContext Result.failure(IllegalStateException("Too many attempts. Wait ${(remaining + 999L) / 1000L}s"))
        }
        val envelope = readEnvelope()
            ?: return@withContext Result.failure(IllegalStateException("Vault is not initialized"))
        return@withContext unwrapFromEnvelopeWithRecoveryKey(envelope, recoveryKeyInput).map { vk ->
            setUnlockedVk(vk)
            resetFailedAttempts()
        }.onFailure {
            recordFailedAttempt()
        }
    }

    suspend fun restoreFromCloudEnvelope(
        envelope: VaultKeyEnvelope,
        credential: String,
        isRecoveryKey: Boolean
    ): Result<Unit> = withContext(Dispatchers.Default) {
        val remaining = remainingCooldownMs()
        if (remaining > 0L) {
            return@withContext Result.failure(IllegalStateException("Try again in ${(remaining + 999L) / 1000L}s"))
        }
        val vkResult = if (isRecoveryKey) {
            unwrapFromEnvelopeWithRecoveryKey(envelope, credential)
        } else {
            unwrapFromEnvelopeWithPin(envelope, credential)
        }
        vkResult.onSuccess { vk ->
            clearBiometricBinding()
            saveEnvelope(envelope.copy(recoveryConfirmed = true))
            setUnlockedVk(vk)
            resetFailedAttempts()
        }.onFailure {
            recordFailedAttempt()
        }.map { }
    }

    suspend fun changePin(
        newPinOrPassword: String,
        isPasswordMode: Boolean
    ): Result<VaultKeyEnvelope> = withContext(Dispatchers.Default) {
        runCatching {
            val vk = unlockedVk?.copyOf() ?: error("Unlock Private Vault before changing PIN")
            try {
                require(isValidCredential(newPinOrPassword, isPasswordMode)) {
                    if (isPasswordMode) "Password must be at least $MIN_CREDENTIAL_LENGTH characters."
                    else "PIN must be at least $MIN_CREDENTIAL_LENGTH digits."
                }
                val currentEnv = readEnvelope() ?: error("Vault envelope missing")
                val params = effectiveArgonParams()
                val newSalt = ByteArray(SALT_SIZE_BYTES).also { secureRandom.nextBytes(it) }
                val credBytes = newPinOrPassword.toByteArray(Charsets.UTF_8)
                val newKek = Argon2id.derive(credBytes, newSalt, params)
                credBytes.fill(0)
                val newWrappedPin = try {
                    wrapKeyWithKek(vk, newKek, AAD_PIN_WRAP)
                } finally {
                    newKek.fill(0)
                }
                val updatedEnv = currentEnv.copy(
                    argonMemoryKiB = params.memoryKiB,
                    argonIterations = params.iterations,
                    argonParallelism = params.parallelism,
                    saltBase64 = Base64.encodeToString(newSalt, Base64.NO_WRAP),
                    pinWrappedVk = newWrappedPin,
                    isPasswordMode = isPasswordMode,
                    revision = currentEnv.revision + 1,
                    updatedAt = clockMs()
                )
                saveEnvelope(updatedEnv)
                updatedEnv
            } finally {
                vk.fill(0)
            }
        }
    }

    suspend fun rotateRecoveryKey(): Result<Pair<String, VaultKeyEnvelope>> = withContext(Dispatchers.Default) {
        runCatching {
            val vk = unlockedVk?.copyOf() ?: error("Unlock Private Vault before generating a new recovery key")
            try {
                val currentEnv = readEnvelope() ?: error("Vault envelope missing")
                val newHex = generateRecoveryKeyHex()
                val recKek = deriveRecoveryKek(newHex)
                val newRecWrapped = try {
                    wrapKeyWithKek(vk, recKek, AAD_RECOVERY_WRAP)
                } finally {
                    recKek.fill(0)
                }
                val updatedEnv = currentEnv.copy(
                    recoveryWrappedVk = newRecWrapped,
                    recoveryConfirmed = false,
                    revision = currentEnv.revision + 1,
                    updatedAt = clockMs()
                )
                saveEnvelope(updatedEnv)
                formatRecoveryKeyGroups(newHex) to updatedEnv
            } finally {
                vk.fill(0)
            }
        }
    }

    fun createBiometricEnrollCipher(): Cipher? {
        if (!isUnlocked) return null
        return biometricProvider.createEncryptCipher()
    }

    fun completeBiometricEnroll(cipher: Cipher): Boolean {
        val vk = unlockedVk ?: return false
        return runCatching {
            val encryptedVk = cipher.doFinal(vk)
            val iv = cipher.iv ?: return false
            val combined = ByteArray(iv.size + encryptedVk.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encryptedVk, 0, combined, iv.size, encryptedVk.size)
            prefs.edit().putString(KEY_BIO_WRAPPED_VK, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
            true
        }.getOrDefault(false)
    }

    fun createBiometricUnlockCipher(): Cipher? {
        val raw = prefs.getString(KEY_BIO_WRAPPED_VK, null) ?: return null
        val combined = runCatching { Base64.decode(raw, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (combined.size <= GCM_IV_BYTES) return null
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        return biometricProvider.createDecryptCipher(iv)
    }

    fun completeBiometricUnlock(cipher: Cipher): Boolean {
        val raw = prefs.getString(KEY_BIO_WRAPPED_VK, null) ?: return false
        val combined = runCatching { Base64.decode(raw, Base64.NO_WRAP) }.getOrNull() ?: return false
        if (combined.size <= GCM_IV_BYTES) return false
        val cipherPayload = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        return runCatching {
            val vk = cipher.doFinal(cipherPayload)
            if (vk != null && vk.size == VK_SIZE_BYTES) {
                setUnlockedVk(vk)
                resetFailedAttempts()
                true
            } else {
                false
            }
        }.getOrDefault(false)
    }

    fun clearBiometricBinding() {
        prefs.edit().remove(KEY_BIO_WRAPPED_VK).apply()
        biometricProvider.deleteKey()
    }

    fun splitEncryptStream(
        input: InputStream,
        plaintextSize: Long,
        outputDir: File,
        filePrefix: String,
        splitThresholdBytes: Long = DEFAULT_SPLIT_PLAINTEXT_BYTES
    ): VaultSplitEncryptionResult {
        val vk = unlockedVk ?: throw IllegalStateException("Unlock Private Vault to encrypt files")
        outputDir.mkdirs()

        val partFiles = mutableListOf<VaultEncryptedPartFile>()
        val digestSha = MessageDigest.getInstance("SHA-256")
        var totalPlainBytes = 0L
        var totalEncBytes = 0L

        var currentPartIndex = 0
        var currentPartBytes = 0L
        var currentPartFile = File(outputDir, "${filePrefix}.part${currentPartIndex}.tve1")
        var currentPartDigest = MessageDigest.getInstance("SHA-256")
        var currentDos = DataOutputStream(FileOutputStream(currentPartFile))

        writePartHeader(currentDos)

        val buffer = ByteArray(VAULT_CHUNK_SIZE)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES)
        var chunkIndex = 0L

        try {
            while (true) {
                val read = input.read(buffer)
                if (read == -1) break
                if (read == 0) continue

                totalPlainBytes += read
                digestSha.update(buffer, 0, read)

                if (currentPartBytes >= splitThresholdBytes) {
                    currentDos.flush()
                    currentDos.close()
                    val pSha = bytesToHex(currentPartDigest.digest())
                    partFiles.add(
                        VaultEncryptedPartFile(
                            partIndex = currentPartIndex,
                            file = currentPartFile,
                            encryptedSize = currentPartFile.length(),
                            encryptedSha256 = pSha
                        )
                    )
                    totalEncBytes += currentPartFile.length()

                    currentPartIndex++
                    currentPartBytes = 0L
                    chunkIndex = 0L
                    currentPartFile = File(outputDir, "${filePrefix}.part${currentPartIndex}.tve1")
                    currentPartDigest = MessageDigest.getInstance("SHA-256")
                    currentDos = DataOutputStream(FileOutputStream(currentPartFile))
                    writePartHeader(currentDos)
                }

                secureRandom.nextBytes(iv)
                cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(vk, "AES"), GCMParameterSpec(128, iv))
                cipher.updateAAD(longToBytes(chunkIndex))
                val encryptedChunk = cipher.doFinal(buffer, 0, read)

                val chunkHeader = ByteArray(16)
                System.arraycopy(iv, 0, chunkHeader, 0, 12)
                chunkHeader[12] = ((encryptedChunk.size ushr 24) and 0xFF).toByte()
                chunkHeader[13] = ((encryptedChunk.size ushr 16) and 0xFF).toByte()
                chunkHeader[14] = ((encryptedChunk.size ushr 8) and 0xFF).toByte()
                chunkHeader[15] = (encryptedChunk.size and 0xFF).toByte()

                currentDos.write(chunkHeader)
                currentDos.write(encryptedChunk)
                currentPartDigest.update(chunkHeader)
                currentPartDigest.update(encryptedChunk)

                val written = chunkHeader.size + encryptedChunk.size
                currentPartBytes += written
                chunkIndex++
            }

            currentDos.flush()
            currentDos.close()
            val finalPartSha = bytesToHex(currentPartDigest.digest())
            partFiles.add(
                VaultEncryptedPartFile(
                    partIndex = currentPartIndex,
                    file = currentPartFile,
                    encryptedSize = currentPartFile.length(),
                    encryptedSha256 = finalPartSha
                )
            )
            totalEncBytes += currentPartFile.length()

            return VaultSplitEncryptionResult(
                partFiles = partFiles,
                plaintextSize = totalPlainBytes,
                plaintextSha256 = bytesToHex(digestSha.digest()),
                totalEncryptedSize = totalEncBytes
            )
        } catch (e: Throwable) {
            runCatching { currentDos.close() }
            for (p in partFiles) {
                runCatching { p.file.delete() }
            }
            runCatching { currentPartFile.delete() }
            throw e
        } finally {
            buffer.fill(0)
            iv.fill(0)
        }
    }

    fun decryptVaultPartFilesToStream(
        partFiles: List<File>,
        output: OutputStream,
        expectedPlaintextSha256: String? = null
    ) {
        val vk = unlockedVk ?: throw IllegalStateException("Unlock Private Vault to decrypt files")
        require(partFiles.isNotEmpty()) { "No vault part files provided" }

        val digestSha = MessageDigest.getInstance("SHA-256")
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES)

        for (part in partFiles) {
            val dis = DataInputStream(part.inputStream().buffered())
            try {
                verifyPartHeader(dis)
                var chunkIndex = 0L

                while (true) {
                    try {
                        dis.readFully(iv)
                    } catch (_: EOFException) {
                        break
                    }
                    val chunkSize = dis.readInt()
                    require(chunkSize in 1..(VAULT_CHUNK_SIZE + 32)) { "Invalid chunk size: $chunkSize" }

                    val encryptedChunk = ByteArray(chunkSize)
                    dis.readFully(encryptedChunk)

                    cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(vk, "AES"), GCMParameterSpec(128, iv))
                    cipher.updateAAD(longToBytes(chunkIndex))
                    val plaintextChunk = cipher.doFinal(encryptedChunk)

                    output.write(plaintextChunk)
                    digestSha.update(plaintextChunk)
                    chunkIndex++
                }
            } finally {
                dis.close()
            }
        }

        output.flush()
        if (!expectedPlaintextSha256.isNullOrBlank()) {
            val actualSha = bytesToHex(digestSha.digest())
            check(actualSha.equals(expectedPlaintextSha256, ignoreCase = true)) {
                "Vault file failed integrity check: expected $expectedPlaintextSha256 but got $actualSha"
            }
        }
    }

    fun encryptBytesWithUnlockedVk(data: ByteArray, aad: ByteArray): ByteArray {
        val vk = unlockedVk ?: throw IllegalStateException("Unlock Private Vault first")
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(vk, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(data)
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return combined
    }

    fun decryptBytesWithUnlockedVk(data: ByteArray, aad: ByteArray): ByteArray {
        val vk = unlockedVk ?: throw IllegalStateException("Unlock Private Vault first")
        require(data.size > GCM_IV_BYTES) { "Corrupted ciphertext payload" }
        val iv = data.copyOfRange(0, GCM_IV_BYTES)
        val cipherPayload = data.copyOfRange(GCM_IV_BYTES, data.size)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(vk, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        return cipher.doFinal(cipherPayload)
    }

    private fun setUnlockedVk(key: ByteArray) {
        unlockedVk?.fill(0)
        unlockedVk = key.copyOf()
    }

    private fun effectiveArgonParams(): Argon2Params = argon2ParamsOverride ?: Argon2Params()

    private fun buildAndPersistEnvelope(
        vk: ByteArray,
        pinOrPassword: String,
        recoveryHex: String,
        isPasswordMode: Boolean,
        recoveryConfirmed: Boolean,
        revision: Int
    ): VaultKeyEnvelope {
        val params = effectiveArgonParams()
        val salt = ByteArray(SALT_SIZE_BYTES).also { secureRandom.nextBytes(it) }
        val credBytes = pinOrPassword.toByteArray(Charsets.UTF_8)
        val kek = Argon2id.derive(credBytes, salt, params)
        credBytes.fill(0)

        val pinWrapped = try {
            wrapKeyWithKek(vk, kek, AAD_PIN_WRAP)
        } finally {
            kek.fill(0)
        }
        val recKek = deriveRecoveryKek(recoveryHex)
        val recWrapped = try {
            wrapKeyWithKek(vk, recKek, AAD_RECOVERY_WRAP)
        } finally {
            recKek.fill(0)
        }
        val envelope = VaultKeyEnvelope(
            version = 2,
            argonMemoryKiB = params.memoryKiB,
            argonIterations = params.iterations,
            argonParallelism = params.parallelism,
            saltBase64 = Base64.encodeToString(salt, Base64.NO_WRAP),
            pinWrappedVk = pinWrapped,
            recoveryWrappedVk = recWrapped,
            isPasswordMode = isPasswordMode,
            recoveryConfirmed = recoveryConfirmed,
            revision = revision,
            updatedAt = clockMs()
        )
        saveEnvelope(envelope)
        return envelope
    }

    private fun unwrapFromEnvelopeWithPin(envelope: VaultKeyEnvelope, pinOrPassword: String): Result<ByteArray> {
        val salt = runCatching { Base64.decode(envelope.saltBase64, Base64.NO_WRAP) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Corrupted vault salt"))
        val params = Argon2Params(
            memoryKiB = envelope.argonMemoryKiB,
            iterations = envelope.argonIterations,
            parallelism = envelope.argonParallelism
        )
        val credBytes = pinOrPassword.toByteArray(Charsets.UTF_8)
        val kek = Argon2id.derive(credBytes, salt, params)
        credBytes.fill(0)
        val vk = try {
            unwrapKeyWithKek(envelope.pinWrappedVk, kek, AAD_PIN_WRAP)
        } finally {
            kek.fill(0)
        }
        return if (vk != null && vk.size == VK_SIZE_BYTES) {
            Result.success(vk)
        } else {
            Result.failure(IllegalArgumentException("Incorrect PIN or password"))
        }
    }

    private fun unwrapFromEnvelopeWithRecoveryKey(envelope: VaultKeyEnvelope, recoveryInput: String): Result<ByteArray> {
        val normalized = normalizeRecoveryKeyHex(recoveryInput)
            ?: return Result.failure(IllegalArgumentException("Recovery key must be 64 hexadecimal characters"))
        val recKek = deriveRecoveryKek(normalized)
        val vk = try {
            unwrapKeyWithKek(envelope.recoveryWrappedVk, recKek, AAD_RECOVERY_WRAP)
        } finally {
            recKek.fill(0)
        }
        return if (vk != null && vk.size == VK_SIZE_BYTES) {
            Result.success(vk)
        } else {
            Result.failure(IllegalArgumentException("Recovery key does not match this vault"))
        }
    }

    private fun wrapKeyWithKek(targetKey: ByteArray, kek: ByteArray, aad: ByteArray): String {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(targetKey)
        val combined = ByteArray(iv.size + encrypted.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun unwrapKeyWithKek(wrappedBase64: String, kek: ByteArray, aad: ByteArray): ByteArray? {
        val combined = runCatching { Base64.decode(wrappedBase64, Base64.NO_WRAP) }.getOrNull() ?: return null
        if (combined.size <= GCM_IV_BYTES) return null
        val iv = combined.copyOfRange(0, GCM_IV_BYTES)
        val cipherPayload = combined.copyOfRange(GCM_IV_BYTES, combined.size)
        return runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(kek, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(cipherPayload)
        }.getOrNull()
    }

    private fun generateRecoveryKeyHex(): String {
        val raw = ByteArray(VK_SIZE_BYTES).also { secureRandom.nextBytes(it) }
        return bytesToHex(raw)
    }

    private fun deriveRecoveryKek(normalizedHex: String): ByteArray {
        val raw = ByteArray(VK_SIZE_BYTES) { idx ->
            normalizedHex.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        return try {
            VaultKdf.hkdfSha256(
                ikm = raw,
                salt = RECOVERY_HKDF_SALT,
                info = RECOVERY_HKDF_INFO,
                outputLength = VK_SIZE_BYTES
            )
        } finally {
            raw.fill(0)
        }
    }

    private fun writePartHeader(dos: DataOutputStream) {
        dos.write(VAULT_FILE_MAGIC)
        dos.writeByte(1) // format version
    }

    private fun verifyPartHeader(dis: DataInputStream) {
        val magic = ByteArray(4)
        dis.readFully(magic)
        check(magic.contentEquals(VAULT_FILE_MAGIC)) { "Not a valid TeleVault encrypted file" }
        val ver = dis.readByte().toInt()
        check(ver == 1) { "Unsupported vault file format version: $ver" }
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }

    companion object {
        private const val PREFS_NAME = "televault_vault_v2_prefs"
        private const val KEY_ENVELOPE_JSON = "vault_envelope_json"
        private const val KEY_BIO_WRAPPED_VK = "vault_bio_wrapped_vk"
        private const val KEY_FAILED_ATTEMPTS = "vault_failed_attempts"
        private const val KEY_LOCKOUT_UNTIL_MS = "vault_lockout_until_ms"
        private const val KEY_NEEDS_CAPTION_SCRUB = "vault_needs_caption_scrub"

        const val MIN_CREDENTIAL_LENGTH = 6
        const val MAX_CREDENTIAL_LENGTH = 128
        const val VK_SIZE_BYTES = 32
        private const val SALT_SIZE_BYTES = 16
        private const val GCM_IV_BYTES = 12
        private const val VAULT_CHUNK_SIZE = 64 * 1024
        const val DEFAULT_SPLIT_PLAINTEXT_BYTES = 1_850L * 1024L * 1024L
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"

        private val VAULT_FILE_MAGIC = byteArrayOf('T'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
        private val AAD_PIN_WRAP = "televault_vk_pin_v2".toByteArray(Charsets.UTF_8)
        private val AAD_RECOVERY_WRAP = "televault_vk_recovery_v2".toByteArray(Charsets.UTF_8)
        private val RECOVERY_HKDF_SALT = "TeleVault-Vault-Recovery-v1".toByteArray(Charsets.UTF_8)
        private val RECOVERY_HKDF_INFO = "televault-rec-kek-v1".toByteArray(Charsets.UTF_8)

        fun isValidCredential(input: String, isPasswordMode: Boolean): Boolean {
            if (input.isBlank() || input.length !in MIN_CREDENTIAL_LENGTH..MAX_CREDENTIAL_LENGTH) {
                return false
            }
            return if (isPasswordMode) true else input.all { it.isDigit() }
        }

        fun backoffDelayMsForAttempt(attempts: Int): Long = when {
            attempts <= 3 -> 0L
            attempts == 4 -> 5_000L
            attempts == 5 -> 15_000L
            attempts == 6 -> 30_000L
            attempts == 7 -> 60_000L
            else -> 300_000L
        }

        fun formatRecoveryKeyGroups(hex: String): String {
            val clean = normalizeRecoveryKeyHex(hex)?.uppercase() ?: hex.uppercase()
            return clean.chunked(4).joinToString("-")
        }

        fun normalizeRecoveryKeyHex(input: String): String? {
            val cleaned = input.trim().lowercase()
                .replace("-", "")
                .replace(" ", "")
                .replace("\n", "")
            if (cleaned.length != 64 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' }) {
                return null
            }
            return cleaned
        }

        fun buildVerificationBlocks(formattedKey: String): Pair<List<Int>, List<String>> {
            val groups = formattedKey.split("-").filter { it.isNotBlank() }
            if (groups.size != 16) return emptyList<Int>() to emptyList()
            val indices = (0 until 16).shuffled(SecureRandom()).take(2).sorted()
            return indices to groups
        }

        private fun longToBytes(v: Long): ByteArray = ByteArray(8) { idx ->
            ((v ushr ((7 - idx) * 8)) and 0xFFL).toByte()
        }
    }
}
