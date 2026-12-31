package com.example.gallery

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.graphics.PointF
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Contrast
import androidx.compose.material.icons.filled.Crop
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Security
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import coil.compose.AsyncImage
import com.example.core.prefs.AppSettings
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.database.VirtualFolderEntity
import com.example.scanner.ScannedPage
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import java.io.File
import kotlin.math.hypot

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}

@Composable
fun PrivateVaultScreen(
    settings: AppSettings,
    vaultFiles: List<CloudFileEntity>,
    hasVaultPin: Boolean,
    isUnlocked: Boolean,
    onBack: () -> Unit,
    onSetupPin: (String) -> Result<Unit>,
    onVerifyPin: (String) -> Boolean,
    onBiometricUnlocked: () -> Unit,
    onLockVault: () -> Unit,
    onSetBiometricEnabled: (Boolean) -> Unit,
    onSetEncryptUploads: (Boolean) -> Unit,
    onSetAutoLockSeconds: (Int) -> Unit,
    onExportRecoveryKey: () -> String,
    onImportRecoveryKey: (String) -> Unit,
    onUploadToVault: (List<Uri>) -> Unit,
    onRemoveFromVault: (String) -> Unit,
    onMoveToRecycleBin: (String) -> Unit,
    onOpenViewer: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findFragmentActivity() }
    val palette = TeleVaultTheme.colors
    var pinInput by remember { mutableStateOf("") }
    var confirmPinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var showSecuritySheet by remember { mutableStateOf(false) }
    var showChangePasswordDialog by remember { mutableStateOf(false) }
    var showRecoveryExport by remember { mutableStateOf(false) }
    var showRecoveryImport by remember { mutableStateOf(false) }
    val pinFocusRequester = remember { FocusRequester() }

    val vaultFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onUploadToVault(uris)
    }

    val vaultMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(25)
    ) { uris ->
        if (uris.isNotEmpty()) onUploadToVault(uris)
    }

    val cachedPromptConfig = remember(context, activity) {
        val biometricOnly = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        val deviceCreds = biometricOnly or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val mgr = BiometricManager.from(context)
        val canBiometric = mgr.canAuthenticate(biometricOnly) == BiometricManager.BIOMETRIC_SUCCESS
        val canDeviceCred = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            mgr.canAuthenticate(deviceCreds) == BiometricManager.BIOMETRIC_SUCCESS
        if (!canBiometric && !canDeviceCred) {
            null
        } else {
            val builder = BiometricPrompt.PromptInfo.Builder()
                .setTitle("Private Vault")
                .setConfirmationRequired(false)
            if (canBiometric) {
                builder
                    .setAllowedAuthenticators(biometricOnly)
                    .setNegativeButtonText("Use PIN / Password")
            } else {
                builder.setAllowedAuthenticators(deviceCreds)
            }
            builder.build()
        }
    }
    val biometricAvailable = cachedPromptConfig != null

    val triggerBiometric: () -> Unit = remember(activity, cachedPromptConfig) {
        {
            val promptInfo = cachedPromptConfig
            if (activity == null || promptInfo == null) {
                pinError = "Use PIN or backup password"
                runCatching { pinFocusRequester.requestFocus() }
            } else {
                val executor = ContextCompat.getMainExecutor(activity)
                val prompt = BiometricPrompt(
                    activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            pinError = null
                            pinInput = ""
                            onBiometricUnlocked()
                        }

                        override fun onAuthenticationFailed() {
                            pinError = "Use PIN or password"
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            pinError = when (errorCode) {
                                BiometricPrompt.ERROR_NEGATIVE_BUTTON,
                                BiometricPrompt.ERROR_USER_CANCELED -> null
                                else -> errString.toString()
                            }
                            runCatching { pinFocusRequester.requestFocus() }
                        }
                    }
                )
                prompt.authenticate(promptInfo)
            }
        }
    }

    var biometricAutoPrompted by remember(isUnlocked) { mutableStateOf(false) }
    LaunchedEffect(isUnlocked, hasVaultPin, settings.vaultBiometricEnabled, biometricAvailable) {
        if (!isUnlocked && hasVaultPin && settings.vaultBiometricEnabled && biometricAvailable && !biometricAutoPrompted) {
            biometricAutoPrompted = true
            triggerBiometric()
        }
    }

    val submitPinOrPassword: () -> Unit = {
        if (!hasVaultPin) {
            if (pinInput.length !in 4..64 || pinInput.isBlank()) {
                pinError = "Minimum 4 characters"
            } else if (pinInput != confirmPinInput) {
                pinError = "Entries do not match"
            } else {
                onSetupPin(pinInput)
                    .onSuccess { pinInput = ""; confirmPinInput = ""; pinError = null }
                    .onFailure { pinError = it.message }
            }
        } else {
            if (onVerifyPin(pinInput)) {
                pinInput = ""
                pinError = null
            } else {
                pinError = "Incorrect PIN or password"
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = palette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Private Vault",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isUnlocked) "${vaultFiles.size} protected item(s)" else "Locked",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
            }
            if (isUnlocked) {
                NeuCircleButton(
                    onClick = { showSecuritySheet = true },
                    contentDescription = "Vault settings",
                    size = 48.dp
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(21.dp)
                    )
                }
                NeuCircleButton(
                    onClick = onLockVault,
                    contentDescription = "Lock Vault",
                    isAccent = true,
                    size = 48.dp
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        if (!isUnlocked) {
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 128.dp)
            ) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .teleVaultEnter(
                            entranceKey = "vault_locked_card",
                            offsetY = TeleVaultMotion.HomeCardRiseDp,
                            startScale = TeleVaultMotion.HomeCardStartScale
                        )
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        NeuIconWell(size = 56.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                            Icon(
                                Icons.Default.Lock,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                        Text(
                            text = if (hasVaultPin) "Private Vault" else "Create PIN / Password",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 20.sp,
                            color = palette.text
                        )
                        NeuTextField(
                            value = pinInput,
                            onValueChange = { pinInput = it; pinError = null },
                            placeholder = if (hasVaultPin) "PIN or backup password" else "PIN or password",
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                imeAction = if (hasVaultPin) ImeAction.Done else ImeAction.Next
                            ),
                            keyboardActions = KeyboardActions(
                                onDone = { if (hasVaultPin) submitPinOrPassword() }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(pinFocusRequester)
                                .testTag("vault_pin_input")
                        )
                        if (!hasVaultPin) {
                            NeuTextField(
                                value = confirmPinInput,
                                onValueChange = { confirmPinInput = it; pinError = null },
                                placeholder = "Confirm PIN or password",
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { submitPinOrPassword() }
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_confirm_pin_input")
                            )
                        }
                        val activePinError = pinError
                        if (!activePinError.isNullOrBlank()) {
                            Text(
                                text = activePinError,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.errorTint
                            )
                        }

                        NeuPillButton(
                            onClick = submitPinOrPassword,
                            isAccent = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("vault_unlock_button")
                        ) {
                            Text(
                                text = if (hasVaultPin) "Unlock" else "Save & Unlock",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = palette.onAccent
                            )
                        }

                        if (hasVaultPin && settings.vaultBiometricEnabled && biometricAvailable) {
                            NeuPillButton(
                                onClick = triggerBiometric,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vault_biometric_button")
                            ) {
                                Icon(
                                    Icons.Default.Fingerprint,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "Fingerprint / Biometric",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = palette.text
                                )
                            }
                        }
                    }
                }

                if (hasVaultPin) {
                    NeuPillButton(
                        onClick = { showRecoveryImport = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Key,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Restore Recovery Key",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.text
                        )
                    }
                }
            }
        } else {
            // Unlocked Vault Content
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                NeuPillButton(
                    onClick = {
                        vaultMediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.AddPhotoAlternate,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Encrypt Media",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.onAccent,
                        maxLines = 1
                    )
                }
                NeuPillButton(
                    onClick = { vaultFilePicker.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.CloudUpload,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Encrypt File",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.text,
                        maxLines = 1
                    )
                }
            }

            if (vaultFiles.isEmpty()) {
                EmptyCloudState(
                    title = "Private Vault is Empty",
                    subtitle = "",
                    modifier = Modifier
                        .weight(1f)
                        .padding(bottom = 96.dp)
                )
            } else {
                val vaultSession = rememberEntranceSession("private_vault_unlocked")
                LazyColumn(
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 128.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                ) {
                    itemsIndexed(vaultFiles, key = { _, it -> it.internalId }) { idx, file ->
                        val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                            Modifier.teleVaultEnter(
                                entranceKey = "vf_${file.internalId}",
                                offsetY = TeleVaultMotion.HomeCardRiseDp,
                                startScale = TeleVaultMotion.HomeCardStartScale,
                                delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.HomeCardStaggerMs),
                                sessionTracker = vaultSession
                            )
                        } else Modifier
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            onClick = { onOpenViewer(file.internalId) },
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(enterMod)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                    Icon(
                                        Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = palette.accent
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.originalFilename,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = buildString {
                                            append(HashUtils.formatBytes(file.fileSize))
                                            if (file.isClientEncrypted) append(" • AES-256-GCM")
                                        },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = palette.mutedText
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveFromVault(file.internalId) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.LockOpen,
                                        contentDescription = "Move out of Vault",
                                        tint = palette.mutedText
                                    )
                                }
                                IconButton(
                                    onClick = { onMoveToRecycleBin(file.internalId) },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Delete,
                                        contentDescription = "Move to Recycle Bin",
                                        tint = palette.errorTint
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSecuritySheet) {
        NeuDialog(
            onDismissRequest = { showSecuritySheet = false },
            title = "Vault Security"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "AES-256 Encryption",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    NeuSwitch(
                        checked = settings.vaultEncryptUploads,
                        onCheckedChange = onSetEncryptUploads,
                        contentDescription = "AES-256 Encryption"
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "Fingerprint / Biometric",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.text,
                        modifier = Modifier.weight(1f)
                    )
                    NeuSwitch(
                        checked = settings.vaultBiometricEnabled,
                        onCheckedChange = onSetBiometricEnabled,
                        contentDescription = "Fingerprint / Biometric"
                    )
                }
                Text(
                    text = "Auto-lock",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    listOf(0 to "Immediate", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (sec, label) ->
                        NeuChip(
                            label = label,
                            selected = settings.vaultAutoLockSeconds == sec,
                            onClick = { onSetAutoLockSeconds(sec) }
                        )
                    }
                }
                NeuPillButton(
                    onClick = {
                        showSecuritySheet = false
                        showChangePasswordDialog = true
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Change PIN / Password",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = { showRecoveryExport = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Default.Key,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Export Recovery Key",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = { showRecoveryImport = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Import Recovery Key",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.text
                    )
                }
                Spacer(Modifier.height(4.dp))
                NeuPillButton(
                    onClick = { showSecuritySheet = false },
                    isAccent = true,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Done",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }

    if (showChangePasswordDialog) {
        var newSecret by remember { mutableStateOf("") }
        var confirmSecret by remember { mutableStateOf("") }
        var changeError by remember { mutableStateOf<String?>(null) }
        NeuDialog(
            onDismissRequest = { showChangePasswordDialog = false },
            title = "PIN / Backup Password"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuTextField(
                    value = newSecret,
                    onValueChange = { newSecret = it; changeError = null },
                    placeholder = "New PIN or password",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Next
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_change_pin_input")
                )
                NeuTextField(
                    value = confirmSecret,
                    onValueChange = { confirmSecret = it; changeError = null },
                    placeholder = "Confirm PIN or password",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                changeError?.let { msg ->
                    Text(
                        text = msg,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.errorTint
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuPillButton(
                        onClick = { showChangePasswordDialog = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", fontFamily = RobotoBoldFontFamily, color = palette.text)
                    }
                    NeuPillButton(
                        onClick = {
                            if (newSecret.length !in 4..64 || newSecret.isBlank()) {
                                changeError = "Minimum 4 characters"
                            } else if (newSecret != confirmSecret) {
                                changeError = "Entries do not match"
                            } else {
                                onSetupPin(newSecret)
                                    .onSuccess { showChangePasswordDialog = false }
                                    .onFailure { changeError = it.message }
                            }
                        },
                        isAccent = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Save", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                    }
                }
            }
        }
    }

    if (showRecoveryExport) {
        val hexKey = remember { onExportRecoveryKey() }
        NeuDialog(
            onDismissRequest = { showRecoveryExport = false },
            title = "Recovery Key"
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .neuPressed(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
                    )
                    .padding(12.dp)
            ) {
                Text(
                    text = hexKey,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.accent
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showRecoveryExport = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Close",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cb?.setPrimaryClip(ClipData.newPlainText("TeleVault Recovery Key", hexKey))
                        showRecoveryExport = false
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        Icons.Default.ContentCopy,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Copy Key",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }

    if (showRecoveryImport) {
        var keyHex by remember { mutableStateOf("") }
        NeuDialog(
            onDismissRequest = { showRecoveryImport = false },
            title = "Import Recovery Key"
        ) {
            NeuTextField(
                value = keyHex,
                onValueChange = { keyHex = it },
                placeholder = "64-char hex recovery key"
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showRecoveryImport = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        onImportRecoveryKey(keyHex)
                        showRecoveryImport = false
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Import",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.onAccent
                    )
                }
            }
        }
    }
}

@Composable
fun DocumentScannerScreen(
    scannedPages: List<ScannedPage>,
    folders: List<VirtualFolderEntity>,
    isBusy: Boolean,
    onBack: () -> Unit,
    onCreateCaptureTarget: () -> Pair<File, Uri>,
    onCameraCaptured: (File) -> Unit,
    onAddGalleryImages: (List<Uri>) -> Unit,
    onUpdatePage: (pageId: String, corners: List<PointF>?, rotationDelta: Int, grayscaleContrast: Boolean?) -> Unit,
    onRemovePage: (String) -> Unit,
    onExportPdf: (filename: String, folderId: String?) -> Unit
) {
    val context = LocalContext.current
    val palette = TeleVaultTheme.colors
    var pendingCaptureFile by remember { mutableStateOf<File?>(null) }
    var activePageIndex by remember { mutableIntStateOf(0) }
    var editCropMode by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var cameraDeniedMessage by remember { mutableStateOf<String?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val captured = pendingCaptureFile
        if (success && captured != null) {
            onCameraCaptured(captured)
            activePageIndex = scannedPages.size
        }
        pendingCaptureFile = null
    }

    val launchCameraCapture = {
        val (file, uri) = onCreateCaptureTarget()
        pendingCaptureFile = file
        takePictureLauncher.launch(uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            cameraDeniedMessage = null
            launchCameraCapture()
        } else {
            cameraDeniedMessage = "Camera permission is required to capture document pages directly. You can also import images from Gallery."
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(10)
    ) { uris ->
        if (uris.isNotEmpty()) {
            onAddGalleryImages(uris)
        }
    }

    val safeIndex = activePageIndex.coerceIn(0, (scannedPages.size - 1).coerceAtLeast(0))
    val activePage = scannedPages.getOrNull(safeIndex)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = null,
                    tint = palette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Document Scanner",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${scannedPages.size} page(s) ready",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
            }
            if (isBusy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(22.dp),
                    strokeWidth = 2.5.dp,
                    color = palette.accent
                )
            }
            if (scannedPages.isNotEmpty()) {
                NeuPillButton(
                    onClick = { showExportDialog = true },
                    isAccent = true,
                    enabled = !isBusy,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.Default.PictureAsPdf,
                        contentDescription = null,
                        tint = palette.onAccent,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Save PDF",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.onAccent
                    )
                }
            }
        }

        if (!cameraDeniedMessage.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
                    .neuPressed(
                        shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                        fillColor = palette.errorContainer
                    )
                    .padding(12.dp)
            ) {
                Text(
                    text = cameraDeniedMessage.orEmpty(),
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.errorTint
                )
            }
        }

        if (activePage == null) {
            EmptyCloudState(
                title = "Scan Multi-Page PDF",
                subtitle = "Capture pages with CameraX/Camera or import photos, adjust 4-corner perspective crop, apply high-contrast B&W filter, and upload straight to Telegram.",
                modifier = Modifier.weight(1f)
            )
        } else {
            // Active page preview / 4-corner drag editor
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) {
                    if (editCropMode) {
                        FourCornerCropOverlay(
                            page = activePage,
                            onCommitCorners = { newCorners ->
                                onUpdatePage(activePage.id, newCorners, 0, null)
                            }
                        )
                    } else {
                        AsyncImage(
                            model = activePage.processedFile,
                            contentDescription = "Processed page",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }
                }
            }

            // Page Controls Bar
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuCircleButton(
                        onClick = { editCropMode = !editCropMode },
                        contentDescription = "Adjust 4-corner crop",
                        isSelected = editCropMode,
                        size = 48.dp
                    ) {
                        Icon(
                            Icons.Default.Crop,
                            contentDescription = null,
                            tint = if (editCropMode) palette.accent else palette.mutedText
                        )
                    }
                    NeuCircleButton(
                        onClick = { onUpdatePage(activePage.id, null, 90, null) },
                        contentDescription = "Rotate 90°",
                        size = 48.dp
                    ) {
                        Icon(
                            Icons.Default.RotateRight,
                            contentDescription = null,
                            tint = palette.accent
                        )
                    }
                    NeuCircleButton(
                        onClick = { onUpdatePage(activePage.id, null, 0, !activePage.grayscaleContrast) },
                        contentDescription = "Toggle B&W Contrast",
                        isSelected = activePage.grayscaleContrast,
                        size = 48.dp
                    ) {
                        Icon(
                            Icons.Default.Contrast,
                            contentDescription = null,
                            tint = if (activePage.grayscaleContrast) palette.accent else palette.mutedText
                        )
                    }
                    NeuCircleButton(
                        onClick = {
                            onRemovePage(activePage.id)
                            activePageIndex = (safeIndex - 1).coerceAtLeast(0)
                        },
                        contentDescription = "Remove page",
                        size = 48.dp
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = palette.errorTint
                        )
                    }
                }
            }

            // Thumbnail strip
            if (scannedPages.size > 1) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    itemsIndexed(scannedPages, key = { _, it -> it.id }) { idx, page ->
                        val isSelected = idx == safeIndex
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            CoverThumb(
                                model = page.processedFile,
                                cacheKey = "${page.id}_${page.processedFile.lastModified()}",
                                contentDescription = "Page ${idx + 1}",
                                outerRadius = TeleVaultTheme.Radii.Thumbnail,
                                gap = 2.dp,
                                showShadow = true,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clickable { activePageIndex = idx }
                            )
                            Box(
                                modifier = Modifier
                                    .size(width = 20.dp, height = 3.dp)
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(
                                        if (isSelected) palette.accent else palette.background
                                    )
                            )
                        }
                    }
                }
            }
        }

        // Bottom Action Bar
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
        ) {
            NeuPillButton(
                onClick = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    if (granted) launchCameraCapture()
                    else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                isAccent = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("scanner_capture_button")
            ) {
                Icon(
                    Icons.Default.CameraAlt,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Capture Page",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.onAccent
                )
            }
            NeuPillButton(
                onClick = {
                    galleryPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    Icons.Default.AddPhotoAlternate,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Import",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text
                )
            }
        }
    }

    if (showExportDialog) {
        var docName by remember { mutableStateOf("Scan_${System.currentTimeMillis() / 1000}") }
        var targetFolderId by remember { mutableStateOf<String?>(null) }
        NeuDialog(
            onDismissRequest = { showExportDialog = false },
            title = "Export & Upload PDF (${scannedPages.size} page(s))"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NeuTextField(
                    value = docName,
                    onValueChange = { docName = it },
                    placeholder = "PDF Filename"
                )
                if (folders.isNotEmpty()) {
                    Text(
                        text = "Destination Folder",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        NeuChip(
                            label = "Root Drive",
                            selected = targetFolderId == null,
                            onClick = { targetFolderId = null }
                        )
                        folders.forEach { f ->
                            NeuChip(
                                label = f.name,
                                selected = targetFolderId == f.folderId,
                                onClick = { targetFolderId = f.folderId }
                            )
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuPillButton(
                        onClick = { showExportDialog = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Cancel",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.text
                        )
                    }
                    NeuPillButton(
                        onClick = {
                            onExportPdf(docName, targetFolderId)
                            showExportDialog = false
                            onBack()
                        },
                        isAccent = true,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.CloudUpload,
                            contentDescription = null,
                            tint = palette.onAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Upload PDF",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.onAccent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FourCornerCropOverlay(
    page: ScannedPage,
    onCommitCorners: (List<PointF>) -> Unit
) {
    val palette = TeleVaultTheme.colors
    var corners by remember(page.id, page.corners) {
        mutableStateOf(page.corners.map { PointF(it.x, it.y) })
    }
    var draggedIndex by remember(page.id) { mutableIntStateOf(-1) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
    ) {
        AsyncImage(
            model = page.rawFile,
            contentDescription = "Raw document crop preview",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(page.id) {
                    detectDragGestures(
                        onDragStart = { startOffset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            val h = size.height.toFloat().coerceAtLeast(1f)
                            val nx = startOffset.x / w
                            val ny = startOffset.y / h
                            draggedIndex = corners.indices.minByOrNull { idx ->
                                hypot((corners[idx].x - nx).toDouble(), (corners[idx].y - ny).toDouble())
                            } ?: -1
                        },
                        onDragEnd = {
                            draggedIndex = -1
                            onCommitCorners(corners)
                        },
                        onDragCancel = {
                            draggedIndex = -1
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            val idx = draggedIndex
                            if (idx in 0..3) {
                                val w = size.width.toFloat().coerceAtLeast(1f)
                                val h = size.height.toFloat().coerceAtLeast(1f)
                                val updated = corners.toMutableList()
                                val cur = updated[idx]
                                updated[idx] = PointF(
                                    (cur.x + dragAmount.x / w).coerceIn(0.02f, 0.98f),
                                    (cur.y + dragAmount.y / h).coerceIn(0.02f, 0.98f)
                                )
                                corners = updated
                            }
                        }
                    )
                }
        ) {
            if (corners.size == 4) {
                val pts = corners.map { Offset(it.x * size.width, it.y * size.height) }
                val path = Path().apply {
                    moveTo(pts[0].x, pts[0].y)
                    lineTo(pts[1].x, pts[1].y)
                    lineTo(pts[2].x, pts[2].y)
                    lineTo(pts[3].x, pts[3].y)
                    close()
                }
                drawPath(path = path, color = palette.accent, style = Stroke(width = 4f))
                pts.forEach { pt ->
                    drawCircle(color = palette.accent, radius = 18f, center = pt)
                    drawCircle(color = palette.background, radius = 9f, center = pt)
                }
            }
        }
    }
}
