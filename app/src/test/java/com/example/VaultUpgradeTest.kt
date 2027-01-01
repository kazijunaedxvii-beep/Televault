package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.prefs.AppSettings
import com.example.core.security.Argon2Params
import com.example.core.security.Argon2id
import com.example.core.security.KeystoreCryptoManager
import com.example.core.security.VaultBiometricCipherProvider
import com.example.core.security.VaultCryptoManager
import com.example.core.security.VaultUnlockOutcome
import com.example.gallery.PrivateVaultScreen
import com.example.gallery.VaultScreenMode
import com.example.gallery.VaultUiState
import com.example.storage.CloudMetadataCodec
import com.example.storage.VaultCloudManifestPayload
import com.example.sync.CloudVaultDiscoveryState
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VaultUpgradeTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var legacyKeystoreManager: KeystoreCryptoManager
    private lateinit var vaultCryptoManager: VaultCryptoManager

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        legacyKeystoreManager = KeystoreCryptoManager(context)
        vaultCryptoManager = VaultCryptoManager(context, legacyKeystoreManager)
        vaultCryptoManager.clearLocalVaultStateForTestingOrDisconnect(wipeLegacy = true)
        vaultCryptoManager.argon2ParamsOverride = Argon2Params(
            memoryKiB = 64,
            iterations = 1,
            parallelism = 1
        )
    }

    @After
    fun teardown() {
        vaultCryptoManager.clearLocalVaultStateForTestingOrDisconnect(wipeLegacy = true)
    }

    @Test
    fun testArgon2idDeterminismAndPureKotlinDerivation() {
        val password = "StrongMasterPassword123!".toByteArray(Charsets.UTF_8)
        val salt = ByteArray(16) { (it + 1).toByte() }
        val params = Argon2Params(
            memoryKiB = 64,
            iterations = 1,
            parallelism = 1,
            hashLength = 32
        )

        val hash1 = Argon2id.derive(password, salt, params)
        val hash2 = Argon2id.derive(password, salt, params)

        assertEquals(32, hash1.size)
        assertArrayEquals(hash1, hash2)

        val wrongPassword = "WrongPassword".toByteArray(Charsets.UTF_8)
        val hashWrong = Argon2id.derive(wrongPassword, salt, params)
        assertFalse(hash1.contentEquals(hashWrong))
    }

    @Test
    fun testLockoutDelayExponentialBackoffWithoutAutoDeletion() {
        assertEquals(0L, VaultCryptoManager.backoffDelayMsForAttempt(0))
        assertEquals(0L, VaultCryptoManager.backoffDelayMsForAttempt(1))
        assertEquals(0L, VaultCryptoManager.backoffDelayMsForAttempt(2))
        assertEquals(0L, VaultCryptoManager.backoffDelayMsForAttempt(3))
        assertEquals(5_000L, VaultCryptoManager.backoffDelayMsForAttempt(4))
        assertEquals(15_000L, VaultCryptoManager.backoffDelayMsForAttempt(5))
        assertEquals(30_000L, VaultCryptoManager.backoffDelayMsForAttempt(6))
        assertEquals(60_000L, VaultCryptoManager.backoffDelayMsForAttempt(7))
        assertEquals(300_000L, VaultCryptoManager.backoffDelayMsForAttempt(8))
        assertEquals(300_000L, VaultCryptoManager.backoffDelayMsForAttempt(12))
    }

    @Test
    fun testRecoveryKeyFormattingNormalizationAndVerificationBlocks() {
        val randomHex = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val formatted = VaultCryptoManager.formatRecoveryKeyGroups(randomHex)

        // 64 chars in 16 groups of 4 joined by '-' = 64 + 15 = 79 chars
        assertEquals(79, formatted.length)
        val (indices, blocks) = VaultCryptoManager.buildVerificationBlocks(formatted)
        assertEquals(2, indices.size)
        assertEquals(16, blocks.size)
        assertEquals("0123", blocks[0])
        assertEquals("CDEF", blocks[15])

        val messy = " 0123-4567 - 89AB-cdef-0123-4567-89ab-cdef-0123-4567-89ab-cdef-0123-4567-89ab-cdef "
        val normalized = VaultCryptoManager.normalizeRecoveryKeyHex(messy)
        assertEquals("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef", normalized)
    }

    @Test
    fun testCreateVaultUnlockChangePinAndRotateRecoveryKey(): Unit {
        runBlocking {
            assertFalse(vaultCryptoManager.hasV2Envelope())

            // 1. Create vault with PIN
            val outcome = vaultCryptoManager.createNewVault("123456", isPasswordMode = false).getOrThrow()
            assertTrue(vaultCryptoManager.hasV2Envelope())
            assertTrue(vaultCryptoManager.isUnlocked)
            assertEquals(79, outcome.formattedRecoveryKey.length)

            // Lock & zero key
            vaultCryptoManager.lockAndZeroKey()
            assertFalse(vaultCryptoManager.isUnlocked)

            // 2. Unlock with wrong PIN (first 3 fail without cooldown, 4th triggers 5s cooldown)
            val fail1 = vaultCryptoManager.unlockWithPin("000000")
            assertTrue(fail1 is VaultUnlockOutcome.InvalidCredential)
            assertFalse(vaultCryptoManager.isUnlocked)

            // 3. Unlock with correct PIN
            val success = vaultCryptoManager.unlockWithPin("123456")
            assertTrue(success is VaultUnlockOutcome.Success)
            assertTrue(vaultCryptoManager.isUnlocked)

            // 4. Change PIN without re-encrypting vault key
            vaultCryptoManager.changePin("654321", isPasswordMode = false).getOrThrow()
            vaultCryptoManager.lockAndZeroKey()

            val oldPinOutcome = vaultCryptoManager.unlockWithPin("123456")
            assertTrue(oldPinOutcome is VaultUnlockOutcome.InvalidCredential)

            val newPinOutcome = vaultCryptoManager.unlockWithPin("654321")
            assertTrue(newPinOutcome is VaultUnlockOutcome.Success)

            // 5. Rotate recovery key
            val (newRecoveryKey, _) = vaultCryptoManager.rotateRecoveryKey().getOrThrow()
            vaultCryptoManager.lockAndZeroKey()

            vaultCryptoManager.unlockWithRecoveryKey(newRecoveryKey).getOrThrow()
            assertTrue(vaultCryptoManager.isUnlocked)
        }
    }

    @Test
    fun testBiometricCipherBindingLifecycle(): Unit {
        runBlocking {
            val rawBioAesKey = ByteArray(32) { (it + 11).toByte() }
            vaultCryptoManager.biometricProvider = object : VaultBiometricCipherProvider {
                override fun isBiometricKeyAvailable(): Boolean = true
                override fun createEncryptCipher(): Cipher {
                    return Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(Cipher.ENCRYPT_MODE, SecretKeySpec(rawBioAesKey, "AES"))
                    }
                }
                override fun createDecryptCipher(iv: ByteArray): Cipher {
                    return Cipher.getInstance("AES/GCM/NoPadding").apply {
                        init(Cipher.DECRYPT_MODE, SecretKeySpec(rawBioAesKey, "AES"), GCMParameterSpec(128, iv))
                    }
                }
                override fun deleteKey() = Unit
            }

            vaultCryptoManager.createNewVault("123456", isPasswordMode = false).getOrThrow()
            val enrollCipher = vaultCryptoManager.createBiometricEnrollCipher()
            assertNotNull(enrollCipher)
            assertTrue(vaultCryptoManager.completeBiometricEnroll(enrollCipher!!))
            assertTrue(vaultCryptoManager.hasBiometricBinding())

            vaultCryptoManager.lockAndZeroKey()
            assertFalse(vaultCryptoManager.isUnlocked)

            val unlockCipher = vaultCryptoManager.createBiometricUnlockCipher()
            assertNotNull(unlockCipher)
            assertTrue(vaultCryptoManager.completeBiometricUnlock(unlockCipher!!))
            assertTrue(vaultCryptoManager.isUnlocked)
        }
    }

    @Test
    fun testStreamingChunkedEncryptionSplitAndReassemblyRoundtrip(): Unit {
        runBlocking {
            vaultCryptoManager.createNewVault("123456", isPasswordMode = false).getOrThrow()

            val testBytes = ByteArray(1024 * 160) { (it % 251).toByte() }
            val outputDir = File(context.cacheDir, "vault_encrypted_parts_test").apply {
                deleteRecursively()
                mkdirs()
            }

            val splitResult = vaultCryptoManager.splitEncryptStream(
                input = ByteArrayInputStream(testBytes),
                plaintextSize = testBytes.size.toLong(),
                outputDir = outputDir,
                filePrefix = "tv_part",
                splitThresholdBytes = 64 * 1024L
            )

            assertTrue(splitResult.partFiles.size >= 2)
            assertEquals(testBytes.size.toLong(), splitResult.plaintextSize)

            val restoredOut = ByteArrayOutputStream()
            vaultCryptoManager.decryptVaultPartFilesToStream(
                partFiles = splitResult.partFiles.map { it.file },
                output = restoredOut,
                expectedPlaintextSha256 = splitResult.plaintextSha256
            )

            assertArrayEquals(testBytes, restoredOut.toByteArray())
            outputDir.deleteRecursively()
        }
    }

    @Test
    fun testLegacyVaultMigrationPreservesKeyAndCreatesRecovery(): Unit {
        runBlocking {
            legacyKeystoreManager.setVaultPin("1234")
            val legacyKeyBefore = legacyKeystoreManager.getOrCreateVaultDataKey().encoded.copyOf()
            assertTrue(vaultCryptoManager.hasLegacyVaultOnly())

            val migrated = vaultCryptoManager.migrateLegacyVault(
                legacyPin = "1234",
                upgradedPinOrPassword = "654321",
                isPasswordMode = false
            ).getOrThrow()

            assertTrue(vaultCryptoManager.hasV2Envelope())
            assertTrue(vaultCryptoManager.needsLegacyCaptionScrub())
            assertNotNull(migrated.formattedRecoveryKey)
            assertArrayEquals(legacyKeyBefore, vaultCryptoManager.currentSecretKey().encoded)
        }
    }

    @Test
    fun testVaultCloudManifestAndOpaqueCaptionCodecRoundtrip() {
        val payload = VaultCloudManifestPayload(
            argonMemoryKiB = 32_768,
            argonIterations = 3,
            argonParallelism = 1,
            saltBase64 = "c2FsdF92YWx1ZQ==",
            pinWrappedVk = "cGluX3dyYXBwZWQ=",
            recoveryWrappedVk = "cmVjX3dyYXBwZWQ=",
            isPasswordMode = false,
            encryptedIndexBase64 = "ZW5jcnlwdGVkX2luZGV4",
            entryCount = 2,
            revision = 4,
            updatedAt = 1700000000000L
        )

        val encodedText = CloudMetadataCodec.encodeVaultManifestText(payload)
        val decodedText = CloudMetadataCodec.decodeVaultManifestText(encodedText)
        assertNotNull(decodedText)
        assertEquals(payload.revision, decodedText?.revision)
        assertEquals(payload.entryCount, decodedText?.entryCount)

        val opaqueCaption = CloudMetadataCodec.encodeOpaqueVaultCaption("vault_abc", partIndex = 1)
        assertTrue(CloudMetadataCodec.isVaultMessage(opaqueCaption))
        assertFalse(CloudMetadataCodec.isLegacyPlaintextVaultCaption(opaqueCaption))
        assertTrue(CloudMetadataCodec.isLegacyPlaintextVaultCaption("secret_photo.jpg [VAULT] [AES256]"))
    }

    @Test
    fun testComposeUiCreatePinMatchesMockup_PureBlack() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.PURE_BLACK),
                    uiState = VaultUiState(mode = VaultScreenMode.CREATE_PIN),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = true,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithText("Create PIN").assertIsDisplayed()
        composeRule.onNodeWithText("Enter 6 digits").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_pin_dots").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_1").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_9").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_0").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_backspace_key").assertIsDisplayed()
    }

    @Test
    fun testComposeUiCreatePinMatchesMockup_MidnightDim() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.MIDNIGHT_DIM) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.MIDNIGHT_DIM),
                    uiState = VaultUiState(mode = VaultScreenMode.CREATE_PIN),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = true,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithText("Create PIN").assertIsDisplayed()
        composeRule.onNodeWithText("Enter 6 digits").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_pin_dots").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_1").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_9").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_0").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_backspace_key").assertIsDisplayed()
    }

    @Test
    fun testComposeUiCreatePinMatchesMockup_SoftLight() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.SOFT_LIGHT) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.SOFT_LIGHT),
                    uiState = VaultUiState(mode = VaultScreenMode.CREATE_PIN),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = true,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithText("Create PIN").assertIsDisplayed()
        composeRule.onNodeWithText("Enter 6 digits").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_pin_dots").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_1").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_9").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_key_0").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_backspace_key").assertIsDisplayed()
    }

    @Test
    fun testComposeUiUnlockMatchesMockup() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.PURE_BLACK, vaultBiometricEnabled = true),
                    uiState = VaultUiState(mode = VaultScreenMode.UNLOCK, hasBiometricBinding = true),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = true,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithText("Private Vault").assertIsDisplayed()
        composeRule.onNodeWithText("Touch the sensor or enter PIN").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_pin_dots").assertIsDisplayed()
        composeRule.onNodeWithTag("vault_fingerprint_key").assertIsDisplayed()
    }

    @Test
    fun testComposeUiCloudRestoreMatchesMockup() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.PURE_BLACK),
                    uiState = VaultUiState(
                        mode = VaultScreenMode.CLOUD_RESTORE,
                        cloudDiscovery = CloudVaultDiscoveryState.Found(
                            manifest = VaultCloudManifestPayload(
                                saltBase64 = "c2FsdA==",
                                pinWrappedVk = "cGlu",
                                recoveryWrappedVk = "cmVj",
                                encryptedIndexBase64 = "aW5kZXg=",
                                entryCount = 5
                            ),
                            manifestMessageId = 100L,
                            revision = 1,
                            entryCount = 5,
                            updatedAt = 0L
                        )
                    ),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = false,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithText("Vault found").assertIsDisplayed()
        composeRule.onNodeWithText("Enter your old PIN to restore your files").assertIsDisplayed()
        composeRule.onNodeWithText("Use recovery key").assertIsDisplayed()
        composeRule.onNodeWithText("If you forgot your PIN").assertIsDisplayed()
    }

    @Test
    fun testComposeUiSettingsMatchesMockup() {
        composeRule.setContent {
            TeleVaultTheme(themePreference = ThemePreference.PURE_BLACK) {
                PrivateVaultScreen(
                    settings = AppSettings(themePreference = ThemePreference.PURE_BLACK),
                    uiState = VaultUiState(mode = VaultScreenMode.UNLOCKED, hasVaultPin = true, isUnlocked = true),
                    vaultFiles = emptyList(),
                    biometricStrongAvailable = true,
                    onBack = {},
                    onCreatePinOrPassword = { _, _ -> },
                    onConfirmRecoverySaved = {},
                    onUnlockWithPin = {},
                    onUnlockWithBiometricSuccess = {},
                    onCreateBiometricUnlockCipher = { null },
                    onUnlockWithRecoveryKey = {},
                    onRestoreCloudVault = { _, _ -> },
                    onRetryCloudDiscovery = {},
                    onMigrateLegacyVault = { _, _, _ -> },
                    onLockVault = {},
                    onRequestEnableFingerprint = {},
                    onDisableFingerprint = {},
                    onSetAutoLockSeconds = {},
                    onSetBlockScreenshots = {},
                    onSetEncryptUploads = {},
                    onChangePinOrPassword = { _, _, onDone -> onDone(Result.success(Unit)) },
                    onRegenerateRecoveryKey = {},
                    onBackupNow = {},
                    onEncryptUris = {},
                    onOpenViewer = {},
                    onRestoreToPhone = {},
                    onPermanentlyDelete = {},
                    onConfirmRemoveOriginals = {},
                    onDismissRemoveOriginals = {}
                )
            }
        }

        composeRule.onNodeWithTag("vault_open_settings_button").performClick()
        composeRule.onNodeWithText("Vault settings").assertIsDisplayed()
        composeRule.onNodeWithText("Fingerprint unlock").assertIsDisplayed()
        composeRule.onNodeWithText("Block screenshots").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Encrypted cloud backup").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("vault_backup_now_button").performScrollTo().assertIsDisplayed()
    }
}
