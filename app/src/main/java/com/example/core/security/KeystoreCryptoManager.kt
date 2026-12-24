package com.example.core.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Protects sensitive local secrets (TDLib SQLite key, Telegram API credentials,
 * Vault PIN verifier, and Private Vault AES-256-GCM data encryption key) using
 * hardware-backed AndroidKeyStore.
 *
 * Telegram verification codes and 2FA passwords are NEVER persisted or logged.
 */
@Singleton
class KeystoreCryptoManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private fun isKeystoreUnavailable(): Boolean {
        if (Build.FINGERPRINT == null || Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return true
        }
        return runCatching {
            KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            false
        }.getOrDefault(true)
    }

    private fun getOrCreateMasterKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encryptBytes(plainBytes: ByteArray): String {
        if (isKeystoreUnavailable()) {
            return Base64.encodeToString(plainBytes, Base64.NO_WRAP)
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateMasterKey())
        val iv = cipher.iv
        val cipherText = cipher.doFinal(plainBytes)
        val combined = ByteArray(1 + iv.size + cipherText.size)
        combined[0] = iv.size.toByte()
        System.arraycopy(iv, 0, combined, 1, iv.size)
        System.arraycopy(cipherText, 0, combined, 1 + iv.size, cipherText.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decryptBytes(encoded: String): ByteArray {
        val decoded = Base64.decode(encoded, Base64.NO_WRAP)
        if (isKeystoreUnavailable()) {
            return decoded
        }
        val ivLength = decoded[0].toInt() and 0xFF
        val iv = decoded.copyOfRange(1, 1 + ivLength)
        val cipherText = decoded.copyOfRange(1 + ivLength, decoded.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateMasterKey(), GCMParameterSpec(128, iv))
        return cipher.doFinal(cipherText)
    }

    /**
     * Returns a persistent 32-byte encryption key for TDLib's local database,
     * wrapped by AndroidKeyStore.
     */
    @Synchronized
    fun getOrCreateTdlibDatabaseKey(): ByteArray {
        val stored = prefs.getString(KEY_TDLIB_DB_SECRET, null)
        if (stored != null) {
            return runCatching { decryptBytes(stored) }.getOrElse {
                generateAndStoreTdlibDbKey()
            }
        }
        return generateAndStoreTdlibDbKey()
    }

    private fun generateAndStoreTdlibDbKey(): ByteArray {
        val randomKey = ByteArray(32)
        SecureRandom().nextBytes(randomKey)
        prefs.edit().putString(KEY_TDLIB_DB_SECRET, encryptBytes(randomKey)).apply()
        return randomKey
    }

    fun saveEncryptedString(key: String, value: String) {
        val encrypted = encryptBytes(value.toByteArray(Charsets.UTF_8))
        prefs.edit().putString(key, encrypted).apply()
    }

    fun readEncryptedString(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return runCatching {
            decryptBytes(stored).toString(Charsets.UTF_8)
        }.getOrNull()
    }

    fun removeEncryptedKey(key: String) {
        prefs.edit().remove(key).apply()
    }

    // ---- Private Vault PIN Security ----

    fun hasVaultPin(): Boolean = !prefs.getString(KEY_VAULT_PIN_HASH, null).isNullOrBlank()

    fun setVaultPin(pin: String) {
        require(pin.length in 4..64 && pin.isNotBlank()) { "PIN or password must be 4 to 64 characters." }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val derived = derivePinHash(pin, salt)
        prefs.edit()
            .putString(KEY_VAULT_PIN_SALT, encryptBytes(salt))
            .putString(KEY_VAULT_PIN_HASH, encryptBytes(derived))
            .apply()
    }

    fun verifyVaultPin(pin: String): Boolean {
        val saltEnc = prefs.getString(KEY_VAULT_PIN_SALT, null) ?: return false
        val hashEnc = prefs.getString(KEY_VAULT_PIN_HASH, null) ?: return false
        val salt = runCatching { decryptBytes(saltEnc) }.getOrNull() ?: return false
        val expected = runCatching { decryptBytes(hashEnc) }.getOrNull() ?: return false
        val actual = derivePinHash(pin, salt)
        return MessageDigest.isEqual(expected, actual)
    }

    fun clearVaultPin() {
        prefs.edit()
            .remove(KEY_VAULT_PIN_SALT)
            .remove(KEY_VAULT_PIN_HASH)
            .apply()
    }

    private fun derivePinHash(pin: String, salt: ByteArray): ByteArray {
        return runCatching {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(pin.toCharArray(), salt, 32_000, 256)
            factory.generateSecret(spec).encoded
        }.getOrElse {
            MessageDigest.getInstance("SHA-256").run {
                update(salt)
                update(pin.toByteArray(Charsets.UTF_8))
                digest()
            }
        }
    }

    // ---- Private Vault Client-Side File Encryption (AES-256-GCM Chunked Stream) ----

    @Synchronized
    fun getOrCreateVaultDataKey(): SecretKey {
        val stored = prefs.getString(KEY_VAULT_FILE_DEK, null)
        val rawKey = if (stored != null) {
            runCatching { decryptBytes(stored) }.getOrNull()?.takeIf { it.size == 32 }
        } else null

        val keyBytes = rawKey ?: ByteArray(32).also { generated ->
            SecureRandom().nextBytes(generated)
            prefs.edit().putString(KEY_VAULT_FILE_DEK, encryptBytes(generated)).apply()
        }
        return SecretKeySpec(keyBytes, "AES")
    }

    fun exportVaultRecoveryKeyHex(): String {
        return getOrCreateVaultDataKey().encoded.joinToString("") { "%02x".format(it) }
    }

    fun importVaultRecoveryKeyHex(hex: String): Result<Unit> {
        val cleaned = hex.trim().lowercase().replace("-", "").replace(" ", "")
        if (cleaned.length != 64 || !cleaned.all { it in '0'..'9' || it in 'a'..'f' }) {
            return Result.failure(IllegalArgumentException("Recovery key must be 64 hexadecimal characters."))
        }
        val bytes = ByteArray(32) { i ->
            cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        prefs.edit().putString(KEY_VAULT_FILE_DEK, encryptBytes(bytes)).apply()
        return Result.success(Unit)
    }

    /**
     * Encrypts [input] into [output] using 64KB framed AES-256-GCM (`TVE1`) without buffering the whole
     * file in RAM. Returns the SHA-256 hex digest of the encrypted output stream.
     */
    fun encryptVaultStream(
        input: InputStream,
        output: OutputStream,
        keyOverride: SecretKey? = null
    ): String {
        val secretKey = keyOverride ?: getOrCreateVaultDataKey()
        return encryptVaultStreamWithKey(input, output, secretKey)
    }

    fun decryptVaultStream(
        input: InputStream,
        output: OutputStream,
        keyOverride: SecretKey? = null
    ) {
        val secretKey = keyOverride ?: getOrCreateVaultDataKey()
        decryptVaultStreamWithKey(input, output, secretKey)
    }

    fun clearAllSecrets() {
        prefs.edit().clear().apply()
        if (!isKeystoreUnavailable()) {
            runCatching {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (keyStore.containsAlias(KEY_ALIAS)) {
                    keyStore.deleteEntry(KEY_ALIAS)
                }
            }
        }
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "televault_master_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val PREFS_NAME = "televault_keystore_prefs"
        private const val KEY_TDLIB_DB_SECRET = "tdlib_db_secret_v1"
        private const val KEY_VAULT_PIN_SALT = "vault_pin_salt_v1"
        private const val KEY_VAULT_PIN_HASH = "vault_pin_hash_v1"
        private const val KEY_VAULT_FILE_DEK = "vault_file_dek_v1"
        private val VAULT_FILE_MAGIC = byteArrayOf('T'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte(), '1'.code.toByte())
        private const val VAULT_CHUNK_SIZE = 64 * 1024

        const val KEY_API_ID = "telegram_api_id_enc"
        const val KEY_API_HASH = "telegram_api_hash_enc"
        const val KEY_GEMINI_API_KEY = "gemini_optional_api_key_enc"

        fun encryptVaultStreamWithKey(
            input: InputStream,
            output: OutputStream,
            secretKey: SecretKey
        ): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val dataOut = DataOutputStream(object : OutputStream() {
                override fun write(b: Int) {
                    digest.update(b.toByte())
                    output.write(b)
                }

                override fun write(b: ByteArray, off: Int, len: Int) {
                    digest.update(b, off, len)
                    output.write(b, off, len)
                }

                override fun flush() = output.flush()
            })

            dataOut.write(VAULT_FILE_MAGIC)
            val buffer = ByteArray(VAULT_CHUNK_SIZE)
            val secureRandom = SecureRandom()
            var chunkIndex = 0L

            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                cipher.updateAAD(longToBytes(chunkIndex))
                val encrypted = cipher.doFinal(buffer, 0, read)
                dataOut.writeByte(iv.size)
                dataOut.write(iv)
                dataOut.writeInt(encrypted.size)
                dataOut.write(encrypted)
                chunkIndex++
            }
            dataOut.writeByte(0)
            dataOut.flush()
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        fun decryptVaultStreamWithKey(
            input: InputStream,
            output: OutputStream,
            secretKey: SecretKey
        ) {
            val dataIn = DataInputStream(input)
            val magic = ByteArray(4)
            dataIn.readFully(magic)
            if (!magic.contentEquals(VAULT_FILE_MAGIC)) {
                throw IllegalStateException("Unsupported vault encryption header")
            }

            var chunkIndex = 0L
            while (true) {
                val ivLen = try {
                    dataIn.readUnsignedByte()
                } catch (_: EOFException) {
                    break
                }
                if (ivLen == 0) break
                val iv = ByteArray(ivLen)
                dataIn.readFully(iv)
                val encLen = dataIn.readInt()
                if (encLen <= 0 || encLen > VAULT_CHUNK_SIZE + 1024) {
                    throw IllegalStateException("Corrupted encrypted chunk size: $encLen")
                }
                val encBytes = ByteArray(encLen)
                dataIn.readFully(encBytes)

                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
                cipher.updateAAD(longToBytes(chunkIndex))
                val plain = cipher.doFinal(encBytes)
                output.write(plain)
                chunkIndex++
            }
            output.flush()
        }

        private fun longToBytes(v: Long): ByteArray = ByteArray(8) { idx ->
            ((v ushr ((7 - idx) * 8)) and 0xFFL).toByte()
        }
    }
}
