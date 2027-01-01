package com.example.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.core.prefs.AppSettings
import com.example.core.security.VaultCryptoManager
import com.example.database.CloudFileEntity
import com.example.sync.CloudVaultDiscoveryState
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import javax.crypto.Cipher

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

/**
 * High-level orchestrator for the upgraded TeleVault Private Vault.
 * Supports all 8 screen modes (Create PIN, Recovery Setup, Unlock, Cloud Restore,
 * Legacy Migrate, Checking Cloud, Cloud Error, Unlocked Library/Settings).
 */
@Composable
fun PrivateVaultScreen(
    settings: AppSettings,
    uiState: VaultUiState,
    vaultFiles: List<CloudFileEntity>,
    biometricStrongAvailable: Boolean,
    onBack: () -> Unit,
    onCreatePinOrPassword: (credential: String, isPasswordMode: Boolean) -> Unit,
    onConfirmRecoverySaved: () -> Unit,
    onUnlockWithPin: (credential: String) -> Unit,
    onUnlockWithBiometricSuccess: (cipher: Cipher) -> Unit,
    onCreateBiometricUnlockCipher: () -> Cipher?,
    onUnlockWithRecoveryKey: (recoveryKey: String) -> Unit,
    onRestoreCloudVault: (credential: String, isRecoveryKey: Boolean) -> Unit,
    onRetryCloudDiscovery: () -> Unit,
    onMigrateLegacyVault: (legacyPin: String, upgradedCredential: String?, isPasswordMode: Boolean) -> Unit,
    onLockVault: () -> Unit,
    onRequestEnableFingerprint: (activity: FragmentActivity) -> Unit,
    onDisableFingerprint: () -> Unit,
    onSetAutoLockSeconds: (Int) -> Unit,
    onSetBlockScreenshots: (Boolean) -> Unit,
    onSetEncryptUploads: (Boolean) -> Unit,
    onChangePinOrPassword: (newCred: String, isPasswordMode: Boolean, onDone: (Result<Unit>) -> Unit) -> Unit,
    onRegenerateRecoveryKey: () -> Unit,
    onBackupNow: () -> Unit,
    onEncryptUris: (List<Uri>) -> Unit,
    onOpenViewer: (String) -> Unit,
    onRestoreToPhone: (String) -> Unit,
    onPermanentlyDelete: (String) -> Unit,
    onConfirmRemoveOriginals: (List<String>) -> Unit,
    onDismissRemoveOriginals: () -> Unit
) {
    var showSettingsScreen by rememberSaveable { mutableStateOf(false) }

    when (uiState.mode) {
        VaultScreenMode.CHECKING_CLOUD -> {
            VaultCheckingCloudScreen(onBack = onBack)
        }
        VaultScreenMode.CLOUD_CHECK_ERROR -> {
            VaultCloudCheckErrorScreen(
                errorMessage = uiState.errorMessage ?: "Failed to verify cloud vault state",
                onRetry = onRetryCloudDiscovery,
                onBack = onBack
            )
        }
        VaultScreenMode.CREATE_PIN -> {
            VaultCreatePinScreen(
                onBack = onBack,
                onCreate = onCreatePinOrPassword,
                isBusy = uiState.isBusy,
                errorMessage = uiState.errorMessage
            )
        }
        VaultScreenMode.RECOVERY_SETUP -> {
            val key = uiState.pendingRecoveryKey.orEmpty()
            VaultRecoverySetupScreen(
                formattedRecoveryKey = key,
                onConfirmed = onConfirmRecoverySaved,
                onBack = onBack
            )
        }
        VaultScreenMode.UNLOCK -> {
            VaultUnlockScreen(
                onBack = onBack,
                onUnlockWithPin = onUnlockWithPin,
                onUnlockWithRecoveryKey = onUnlockWithRecoveryKey,
                onUnlockWithBiometricSuccess = onUnlockWithBiometricSuccess,
                onCreateBiometricUnlockCipher = onCreateBiometricUnlockCipher,
                isPasswordMode = uiState.isPasswordMode,
                biometricEnabled = settings.vaultBiometricEnabled && uiState.hasBiometricBinding,
                biometricStrongAvailable = biometricStrongAvailable,
                cooldownRemainingMs = uiState.cooldownRemainingMs,
                isBusy = uiState.isBusy,
                errorMessage = uiState.errorMessage
            )
        }
        VaultScreenMode.CLOUD_RESTORE -> {
            val cloudIsPasswordMode =
                (uiState.cloudDiscovery as? CloudVaultDiscoveryState.Found)?.manifest?.isPasswordMode == true
            VaultRestoreScreen(
                onBack = onBack,
                isPasswordMode = cloudIsPasswordMode,
                onRestoreWithPin = { pin -> onRestoreCloudVault(pin, false) },
                onRestoreWithRecoveryKey = { key -> onRestoreCloudVault(key, true) },
                restoreProgressDone = uiState.restoreProgressDone,
                restoreProgressTotal = uiState.restoreProgressTotal,
                isBusy = uiState.isBusy,
                errorMessage = uiState.errorMessage
            )
        }
        VaultScreenMode.LEGACY_MIGRATE -> {
            VaultLegacyMigrateScreen(
                onBack = onBack,
                onMigrate = onMigrateLegacyVault,
                cooldownRemainingMs = uiState.cooldownRemainingMs,
                isBusy = uiState.isBusy,
                errorMessage = uiState.errorMessage
            )
        }
        VaultScreenMode.UNLOCKED -> {
            if (showSettingsScreen) {
                val context = LocalContext.current
                PrivateVaultSettingsScreen(
                    settings = settings,
                    uiState = uiState,
                    biometricStrongAvailable = biometricStrongAvailable,
                    onClose = { showSettingsScreen = false },
                    onRequestEnableFingerprint = {
                        val act = context.findFragmentActivity()
                        if (act != null) onRequestEnableFingerprint(act)
                    },
                    onDisableFingerprint = onDisableFingerprint,
                    onSetAutoLockSeconds = onSetAutoLockSeconds,
                    onSetBlockScreenshots = onSetBlockScreenshots,
                    onSetEncryptUploads = onSetEncryptUploads,
                    onChangePinOrPassword = onChangePinOrPassword,
                    onRegenerateRecoveryKey = onRegenerateRecoveryKey,
                    onBackupNow = onBackupNow
                )
            } else {
                PrivateVaultUnlockedLibrary(
                    settings = settings,
                    uiState = uiState,
                    vaultFiles = vaultFiles,
                    onBack = onBack,
                    onOpenSettings = { showSettingsScreen = true },
                    onLockVault = onLockVault,
                    onEncryptUris = onEncryptUris,
                    onBackupNow = onBackupNow,
                    onOpenViewer = onOpenViewer,
                    onRestoreToPhone = onRestoreToPhone,
                    onPermanentlyDelete = onPermanentlyDelete,
                    onConfirmRemoveOriginals = onConfirmRemoveOriginals,
                    onDismissRemoveOriginals = onDismissRemoveOriginals
                )
            }
        }
    }
}

/**
 * Screen 1: Create PIN (Matches Mockup Page 1)
 * Minimum 6 digits entered twice, with optional longer password mode.
 */
@Composable
internal fun VaultCreatePinScreen(
    onBack: () -> Unit,
    onCreate: (credential: String, isPasswordMode: Boolean) -> Unit,
    isBusy: Boolean,
    errorMessage: String?
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors

    var pinStep by rememberSaveable { mutableIntStateOf(0) }
    var firstPin by rememberSaveable { mutableStateOf("") }
    var secondPin by rememberSaveable { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }

    var isPasswordMode by rememberSaveable { mutableStateOf(false) }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var confirmPasswordInput by rememberSaveable { mutableStateOf("") }
    var showPasswordChars by rememberSaveable { mutableStateOf(false) }

    val currentPin = if (pinStep == 0) firstPin else secondPin
    val displayError = localError ?: errorMessage

    fun handleDigit(d: String) {
        if (isBusy) return
        localError = null
        if (pinStep == 0) {
            if (firstPin.length < 6) {
                val next = firstPin + d
                firstPin = next
                if (next.length == 6) {
                    pinStep = 1
                }
            }
        } else {
            if (secondPin.length < 6) {
                val next = secondPin + d
                secondPin = next
                if (next.length == 6) {
                    if (next == firstPin) {
                        onCreate(next, false)
                    } else {
                        localError = "PINs do not match. Try again."
                        firstPin = ""
                        secondPin = ""
                        pinStep = 0
                    }
                }
            }
        }
    }

    fun handleBackspace() {
        if (isBusy) return
        localError = null
        if (pinStep == 0) {
            if (firstPin.isNotEmpty()) {
                firstPin = firstPin.dropLast(1)
            }
        } else {
            if (secondPin.isNotEmpty()) {
                secondPin = secondPin.dropLast(1)
            } else {
                pinStep = 0
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(
            onBack = onBack,
            trailingContent = {
                NeuPillButton(
                    onClick = {
                        isPasswordMode = !isPasswordMode
                        firstPin = ""
                        secondPin = ""
                        pinStep = 0
                        localError = null
                    },
                    modifier = Modifier.testTag("vault_toggle_password_mode")
                ) {
                    Text(
                        text = if (isPasswordMode) "Use 6-digit PIN" else "Use password",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.accent
                    )
                }
            }
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 28.dp)
            ) {
                Text(
                    text = if (isPasswordMode) "Create Password" else "Create PIN",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (isPasswordMode) {
                        "Enter at least 6 characters for higher security"
                    } else if (pinStep == 0) {
                        "Enter 6 digits"
                    } else {
                        "Confirm 6 digits"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center
                )

                if (!isPasswordMode) {
                    Spacer(Modifier.height(32.dp))
                    VaultPinDots(
                        filledCount = currentPin.length,
                        totalDots = 6,
                        isError = displayError != null
                    )
                } else {
                    Spacer(Modifier.height(24.dp))
                    NeuTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it; localError = null },
                        placeholder = "Password (min 6 chars)",
                        visualTransformation = if (showPasswordChars) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                        trailingIcon = {
                            IconButton(onClick = { showPasswordChars = !showPasswordChars }) {
                                Icon(
                                    imageVector = if (showPasswordChars) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password visibility",
                                    tint = palette.mutedText
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_create_password_input")
                    )
                    Spacer(Modifier.height(12.dp))
                    NeuTextField(
                        value = confirmPasswordInput,
                        onValueChange = { confirmPasswordInput = it; localError = null },
                        placeholder = "Confirm password",
                        visualTransformation = if (showPasswordChars) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_create_password_confirm_input")
                    )
                    Spacer(Modifier.height(16.dp))
                    NeuPillButton(
                        onClick = {
                            if (passwordInput.length < 6) {
                                localError = "Password must be at least 6 characters"
                            } else if (passwordInput != confirmPasswordInput) {
                                localError = "Passwords do not match"
                            } else {
                                onCreate(passwordInput, true)
                            }
                        },
                        isAccent = true,
                        enabled = !isBusy && passwordInput.length >= 6 && confirmPasswordInput.isNotEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_create_password_submit")
                    ) {
                        Text(
                            text = if (isBusy) "Creating Vault..." else "Set Password",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = palette.onAccent
                        )
                    }
                }

                if (!displayError.isNullOrBlank()) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = displayError,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.errorTint,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("vault_create_error_text")
                    )
                }

                if (isBusy) {
                    Spacer(Modifier.height(16.dp))
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            if (!isPasswordMode) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                ) {
                    NeumorphicVaultKeypad(
                        onDigit = ::handleDigit,
                        onBackspace = ::handleBackspace,
                        enabled = !isBusy
                    )
                }
            }
        }
    }
}

/**
 * Screen 2: Recovery Key Setup
 * Displays formatted 64-character hex code in 16 groups of 4.
 * Requires user to verify 2 random blocks and acknowledge backup before proceeding.
 */
@Composable
internal fun VaultRecoverySetupScreen(
    formattedRecoveryKey: String,
    onConfirmed: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current

    var isCopied by remember { mutableStateOf(false) }
    var hasAcknowledged by remember { mutableStateOf(false) }

    val (verifyIndices, blocks) = remember(formattedRecoveryKey) {
        VaultCryptoManager.buildVerificationBlocks(formattedRecoveryKey)
    }
    val verifyIndexA = verifyIndices.getOrElse(0) { 2.coerceAtMost((blocks.size - 1).coerceAtLeast(0)) }
    val verifyIndexB = verifyIndices.getOrElse(1) { 10.coerceAtMost((blocks.size - 1).coerceAtLeast(0)) }

    var inputBlockA by rememberSaveable { mutableStateOf("") }
    var inputBlockB by rememberSaveable { mutableStateOf("") }
    var verificationError by remember { mutableStateOf<String?>(null) }

    val isVerificationSatisfied = (blocks.size < 4) || (
        inputBlockA.trim().equals(blocks.getOrNull(verifyIndexA), ignoreCase = true) &&
            inputBlockB.trim().equals(blocks.getOrNull(verifyIndexB), ignoreCase = true)
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(
            onBack = onBack,
            title = "Recovery Key"
        )

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "Save your 64-character recovery key",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text
            )
            Text(
                text = "If you forget your PIN or reinstall the app, this recovery key is the ONLY way to recover your encrypted files. Write it down or save it in a password manager outside this phone.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText,
                lineHeight = 18.sp
            )

            // Display formatted key
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_recovery_key_display")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = formattedRecoveryKey,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.accent,
                        textAlign = TextAlign.Center,
                        lineHeight = 22.sp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    )

                    Spacer(Modifier.height(10.dp))
                    NeuPillButton(
                        onClick = {
                            val clip = ClipData.newPlainText("Vault Recovery Key", formattedRecoveryKey)
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(clip)
                            isCopied = true
                        },
                        modifier = Modifier.testTag("vault_copy_recovery_key_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (isCopied) "Copied to Clipboard" else "Copy Key",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = palette.accent
                            )
                        }
                    }
                }
            }

            // Verification confirmation cards
            if (blocks.size >= 4) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "Verify key was saved",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.text
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Enter block #${verifyIndexA + 1} and block #${verifyIndexB + 1} from your key:",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuTextField(
                                value = inputBlockA,
                                onValueChange = {
                                    if (it.length <= 4) inputBlockA = it.uppercase()
                                    verificationError = null
                                },
                                placeholder = "Block #${verifyIndexA + 1}",
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_recovery_verify_a")
                            )
                            NeuTextField(
                                value = inputBlockB,
                                onValueChange = {
                                    if (it.length <= 4) inputBlockB = it.uppercase()
                                    verificationError = null
                                },
                                placeholder = "Block #${verifyIndexB + 1}",
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("vault_recovery_verify_b")
                            )
                        }
                    }
                }
            }

            // Acknowledgment toggle
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(14.dp),
                onClick = { hasAcknowledged = !hasAcknowledged },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_recovery_ack_card")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuSwitch(
                        checked = hasAcknowledged,
                        onCheckedChange = { hasAcknowledged = it },
                        contentDescription = "Confirm recovery key saved",
                        modifier = Modifier.testTag("vault_recovery_ack_switch")
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "I have safely backed up this recovery key and understand it cannot be restored if lost.",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        color = palette.text,
                        lineHeight = 17.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            if (!verificationError.isNullOrBlank()) {
                Text(
                    text = verificationError.orEmpty(),
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.errorTint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Spacer(Modifier.height(8.dp))

            NeuPillButton(
                onClick = {
                    if (!isVerificationSatisfied) {
                        verificationError = "Blocks do not match your recovery key"
                    } else {
                        onConfirmed()
                    }
                },
                isAccent = true,
                enabled = hasAcknowledged && isVerificationSatisfied,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_recovery_continue_button")
            ) {
                Text(
                    text = "Continue to Private Vault",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = palette.onAccent
                )
            }
        }
    }
}

/**
 * Screen 3: Private Vault Unlock (Matches Mockup Page 2)
 * Neumorphic keypad (or password field if vault uses longer password),
 * fingerprint button at bottom-left, lockout cooldown handling.
 */
@Composable
internal fun VaultUnlockScreen(
    onBack: () -> Unit,
    onUnlockWithPin: (credential: String) -> Unit,
    onUnlockWithRecoveryKey: (recoveryKey: String) -> Unit,
    onUnlockWithBiometricSuccess: (cipher: Cipher) -> Unit,
    onCreateBiometricUnlockCipher: () -> Cipher?,
    isPasswordMode: Boolean,
    biometricEnabled: Boolean,
    biometricStrongAvailable: Boolean,
    cooldownRemainingMs: Long,
    isBusy: Boolean,
    errorMessage: String?
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current

    var pinInput by rememberSaveable { mutableStateOf("") }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var showPasswordChars by rememberSaveable { mutableStateOf(false) }
    var showRecoveryDialog by rememberSaveable { mutableStateOf(false) }
    var recoveryKeyInput by rememberSaveable { mutableStateOf("") }

    val isLockedOut = cooldownRemainingMs > 0L
    val cooldownSeconds = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(0L)

    fun launchBiometricPrompt() {
        if (!biometricEnabled || !biometricStrongAvailable || isLockedOut) return
        val activity = context.findFragmentActivity() ?: return
        val cipher = onCreateBiometricUnlockCipher() ?: return
        val executor = ContextCompat.getMainExecutor(context)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val resultCipher = result.cryptoObject?.cipher
                    if (resultCipher != null) {
                        onUnlockWithBiometricSuccess(resultCipher)
                    }
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Falls back to PIN/password naturally
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Private Vault")
            .setSubtitle(if (isPasswordMode) "Touch the sensor or enter password" else "Touch the sensor or enter PIN")
            .setNegativeButtonText(if (isPasswordMode) "Use password" else "Use PIN")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
    }

    LaunchedEffect(biometricEnabled, biometricStrongAvailable, isLockedOut) {
        if (biometricEnabled && biometricStrongAvailable && !isLockedOut) {
            launchBiometricPrompt()
        }
    }

    fun handleDigit(d: String) {
        if (isBusy || isLockedOut) return
        if (pinInput.length < 6) {
            val next = pinInput + d
            pinInput = next
            if (next.length == 6) {
                onUnlockWithPin(next)
                pinInput = ""
            }
        }
    }

    fun handleBackspace() {
        if (isBusy || isLockedOut) return
        if (pinInput.isNotEmpty()) {
            pinInput = pinInput.dropLast(1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(
            onBack = onBack,
            trailingContent = {
                NeuPillButton(
                    onClick = { showRecoveryDialog = true },
                    modifier = Modifier.testTag("vault_unlock_recovery_button")
                ) {
                    Text(
                        text = "Recovery Key",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.accent
                    )
                }
            }
        )

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 28.dp)
            ) {
                Text(
                    text = "Private Vault",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        isLockedOut -> "Too many wrong attempts. Try again in ${cooldownSeconds}s."
                        biometricEnabled && biometricStrongAvailable ->
                            if (isPasswordMode) "Touch the sensor or enter password" else "Touch the sensor or enter PIN"
                        isPasswordMode -> "Enter vault password"
                        else -> "Enter 6-digit PIN"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = if (isLockedOut) palette.errorTint else palette.mutedText,
                    textAlign = TextAlign.Center
                )

                if (!isPasswordMode) {
                    Spacer(Modifier.height(32.dp))
                    VaultPinDots(
                        filledCount = pinInput.length,
                        totalDots = 6,
                        isError = !errorMessage.isNullOrBlank() || isLockedOut
                    )
                } else {
                    Spacer(Modifier.height(24.dp))
                    NeuTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        placeholder = "Vault password",
                        visualTransformation = if (showPasswordChars) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        trailingIcon = {
                            IconButton(onClick = { showPasswordChars = !showPasswordChars }) {
                                Icon(
                                    imageVector = if (showPasswordChars) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password visibility",
                                    tint = palette.mutedText
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_unlock_password_input")
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        if (biometricEnabled && biometricStrongAvailable) {
                            NeuPillButton(
                                onClick = { launchBiometricPrompt() },
                                enabled = !isBusy && !isLockedOut,
                                modifier = Modifier.testTag("vault_fingerprint_key")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Fingerprint,
                                    contentDescription = "Unlock with fingerprint",
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        NeuPillButton(
                            onClick = {
                                val cred = passwordInput
                                passwordInput = ""
                                onUnlockWithPin(cred)
                            },
                            isAccent = true,
                            enabled = !isBusy && !isLockedOut && passwordInput.length >= VaultCryptoManager.MIN_CREDENTIAL_LENGTH,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("vault_unlock_password_submit")
                        ) {
                            Text(
                                text = "Unlock",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = palette.onAccent
                            )
                        }
                    }
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = errorMessage,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.errorTint,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("vault_unlock_error_text")
                    )
                }

                if (isBusy) {
                    Spacer(Modifier.height(16.dp))
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            if (!isPasswordMode) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                ) {
                    NeumorphicVaultKeypad(
                        onDigit = ::handleDigit,
                        onBackspace = ::handleBackspace,
                        showFingerprintButton = biometricEnabled && biometricStrongAvailable,
                        onFingerprintClick = { launchBiometricPrompt() },
                        enabled = !isBusy && !isLockedOut
                    )
                }
            }
        }
    }

    if (showRecoveryDialog) {
        NeuDialog(
            onDismissRequest = { showRecoveryDialog = false },
            title = "Unlock with Recovery Key"
        ) {
            Text(
                text = "Paste or type your 64-character recovery key:",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(12.dp))
            NeuTextField(
                value = recoveryKeyInput,
                onValueChange = { recoveryKeyInput = it },
                placeholder = "XXXX-XXXX-XXXX-...",
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_recovery_key_input")
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showRecoveryDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = palette.mutedText)
                }
                NeuPillButton(
                    onClick = {
                        val key = recoveryKeyInput.trim()
                        if (key.isNotEmpty()) {
                            showRecoveryDialog = false
                            onUnlockWithRecoveryKey(key)
                        }
                    },
                    isAccent = true,
                    enabled = recoveryKeyInput.isNotBlank(),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_recovery_submit_button")
                ) {
                    Text("Unlock", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                }
            }
        }
    }
}

/**
 * Screen 4: Vault Found / Cloud Restore (Matches Mockup Page 3)
 * Lets the user enter their old PIN/password or recovery key to restore encrypted cloud files.
 */
@Composable
internal fun VaultRestoreScreen(
    onBack: () -> Unit,
    isPasswordMode: Boolean = false,
    onRestoreWithPin: (pin: String) -> Unit,
    onRestoreWithRecoveryKey: (key: String) -> Unit,
    restoreProgressDone: Int,
    restoreProgressTotal: Int,
    isBusy: Boolean,
    errorMessage: String?
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors

    var pinInput by rememberSaveable { mutableStateOf("") }
    var passwordInput by rememberSaveable { mutableStateOf("") }
    var showPasswordChars by rememberSaveable { mutableStateOf(false) }
    var isRecoveryKeyMode by rememberSaveable { mutableStateOf(false) }
    var recoveryKeyInput by rememberSaveable { mutableStateOf("") }

    fun handleDigit(d: String) {
        if (isBusy) return
        if (pinInput.length < 6) {
            val next = pinInput + d
            pinInput = next
            if (next.length == 6) {
                onRestoreWithPin(next)
                pinInput = ""
            }
        }
    }

    fun handleBackspace() {
        if (isBusy) return
        if (pinInput.isNotEmpty()) {
            pinInput = pinInput.dropLast(1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(onBack = onBack)

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 24.dp)
            ) {
                Text(
                    text = "Vault found",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        isRecoveryKeyMode -> "Enter your 64-character recovery key"
                        isPasswordMode -> "Enter your old password to restore your files"
                        else -> "Enter your old PIN to restore your files"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(20.dp))

                // Toggle card between PIN/password and recovery key
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(14.dp),
                    onClick = {
                        isRecoveryKeyMode = !isRecoveryKeyMode
                        pinInput = ""
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_restore_toggle_mode_card")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                            Icon(
                                imageVector = if (isRecoveryKeyMode) Icons.Default.Lock else Icons.Default.Key,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    isRecoveryKeyMode && isPasswordMode -> "Use old password"
                                    isRecoveryKeyMode -> "Use old PIN"
                                    else -> "Use recovery key"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = palette.text
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = when {
                                    isRecoveryKeyMode && isPasswordMode -> "If you remember your password"
                                    isRecoveryKeyMode -> "If you remember your PIN"
                                    else -> "If you forgot your PIN"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.mutedText
                            )
                        }
                    }
                }

                if (isRecoveryKeyMode) {
                    Spacer(Modifier.height(16.dp))
                    NeuTextField(
                        value = recoveryKeyInput,
                        onValueChange = { recoveryKeyInput = it },
                        placeholder = "XXXX-XXXX-XXXX-...",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_restore_recovery_input")
                    )
                    Spacer(Modifier.height(12.dp))
                    NeuPillButton(
                        onClick = { onRestoreWithRecoveryKey(recoveryKeyInput.trim()) },
                        isAccent = true,
                        enabled = !isBusy && recoveryKeyInput.isNotBlank(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_restore_recovery_submit")
                    ) {
                        Text(
                            text = if (isBusy) "Restoring..." else "Restore with Key",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.onAccent
                        )
                    }
                } else if (isPasswordMode) {
                    Spacer(Modifier.height(16.dp))
                    NeuTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        placeholder = "Old vault password",
                        visualTransformation = if (showPasswordChars) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        trailingIcon = {
                            IconButton(onClick = { showPasswordChars = !showPasswordChars }) {
                                Icon(
                                    imageVector = if (showPasswordChars) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "Toggle password visibility",
                                    tint = palette.mutedText
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_restore_password_input")
                    )
                    Spacer(Modifier.height(12.dp))
                    NeuPillButton(
                        onClick = { onRestoreWithPin(passwordInput) },
                        isAccent = true,
                        enabled = !isBusy && passwordInput.length >= VaultCryptoManager.MIN_CREDENTIAL_LENGTH,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("vault_restore_password_submit")
                    ) {
                        Text(
                            text = if (isBusy) "Restoring..." else "Restore Vault",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.onAccent
                        )
                    }
                } else {
                    Spacer(Modifier.height(24.dp))
                    VaultPinDots(
                        filledCount = pinInput.length,
                        totalDots = 6,
                        isError = !errorMessage.isNullOrBlank()
                    )
                }

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = errorMessage,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.errorTint,
                        textAlign = TextAlign.Center
                    )
                }

                if (isBusy) {
                    Spacer(Modifier.height(20.dp))
                    if (restoreProgressTotal > 0) {
                        Text(
                            text = "Restoring $restoreProgressDone of $restoreProgressTotal items...",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.accent
                        )
                        Spacer(Modifier.height(8.dp))
                        NeuProgressBar(
                            progress = (restoreProgressDone.toFloat() / restoreProgressTotal.toFloat()).coerceIn(0f, 1f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )
                    } else {
                        CircularProgressIndicator(
                            color = palette.accent,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }

            if (!isRecoveryKeyMode && !isPasswordMode) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 20.dp)
                ) {
                    NeumorphicVaultKeypad(
                        onDigit = ::handleDigit,
                        onBackspace = ::handleBackspace,
                        enabled = !isBusy
                    )
                }
            }
        }
    }
}

/**
 * Loading state during cloud discovery.
 */
@Composable
internal fun VaultCheckingCloudScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        VaultScreenTopBar(onBack = onBack)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
        ) {
            CircularProgressIndicator(
                color = palette.accent,
                strokeWidth = 3.dp,
                modifier = Modifier.size(42.dp)
            )
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Checking cloud vault...",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = palette.text
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Verifying existing encrypted manifest in Telegram",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText,
                textAlign = TextAlign.Center
            )
        }
    }
}

/**
 * Error state during cloud discovery.
 */
@Composable
internal fun VaultCloudCheckErrorScreen(
    errorMessage: String,
    onRetry: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        VaultScreenTopBar(onBack = onBack)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
        ) {
            NeuIconWell(size = 64.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                Icon(
                    imageVector = Icons.Default.CloudOff,
                    contentDescription = null,
                    tint = palette.errorTint,
                    modifier = Modifier.size(32.dp)
                )
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Could not check cloud vault",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = errorMessage,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(24.dp))
            NeuPillButton(
                onClick = onRetry,
                isAccent = true,
                modifier = Modifier.testTag("vault_cloud_retry_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text("Retry Check", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                }
            }
        }
    }
}

/**
 * Screen for migrating legacy TeleVault PIN into Argon2id + AES-256-GCM.
 */
@Composable
internal fun VaultLegacyMigrateScreen(
    onBack: () -> Unit,
    onMigrate: (legacyPin: String, upgradedCredential: String?, isPasswordMode: Boolean) -> Unit,
    cooldownRemainingMs: Long,
    isBusy: Boolean,
    errorMessage: String?
) {
    BackHandler(onBack = onBack)
    val palette = TeleVaultTheme.colors

    var legacyPinInput by rememberSaveable { mutableStateOf("") }
    val isLockedOut = cooldownRemainingMs > 0L
    val cooldownSeconds = ((cooldownRemainingMs + 999L) / 1000L).coerceAtLeast(0L)

    fun handleDigit(d: String) {
        if (isBusy || isLockedOut) return
        if (legacyPinInput.length < 6) {
            val next = legacyPinInput + d
            legacyPinInput = next
            if (next.length == 6) {
                onMigrate(next, null, false)
                legacyPinInput = ""
            }
        }
    }

    fun handleBackspace() {
        if (isBusy || isLockedOut) return
        if (legacyPinInput.isNotEmpty()) {
            legacyPinInput = legacyPinInput.dropLast(1)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(onBack = onBack)

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(top = 28.dp)
            ) {
                Text(
                    text = "Upgrade Private Vault",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 26.sp,
                    color = palette.text,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = if (isLockedOut) {
                        "Too many wrong attempts. Try again in ${cooldownSeconds}s."
                    } else {
                        "Enter your existing PIN to upgrade to AES-256-GCM encryption"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.5.sp,
                    color = if (isLockedOut) palette.errorTint else palette.mutedText,
                    textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(32.dp))

                VaultPinDots(
                    filledCount = legacyPinInput.length,
                    totalDots = 6,
                    isError = !errorMessage.isNullOrBlank() || isLockedOut
                )

                if (!errorMessage.isNullOrBlank()) {
                    Spacer(Modifier.height(18.dp))
                    Text(
                        text = errorMessage,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.errorTint,
                        textAlign = TextAlign.Center
                    )
                }

                if (isBusy) {
                    Spacer(Modifier.height(16.dp))
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 20.dp)
            ) {
                NeumorphicVaultKeypad(
                    onDigit = ::handleDigit,
                    onBackspace = ::handleBackspace,
                    enabled = !isBusy && !isLockedOut
                )
            }
        }
    }
}
