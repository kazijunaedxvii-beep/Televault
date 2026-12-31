package com.example.viewer

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.example.core.util.HashUtils
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.database.PhotoAlbumEntity
import com.example.storage.DeleteMediaScope
import com.example.storage.EditedSaveMode
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoInfoBottomSheet(
    item: MediaItemEntity,
    exifInfo: PhotoExifInfo,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceElevated,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("photo_info_sheet")
        ) {
            Text(
                text = "Photo Info",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text
            )
            PhotoMetaRow("Filename", item.displayName)
            if (exifInfo.widthPx > 0 && exifInfo.heightPx > 0) {
                PhotoMetaRow("Resolution", "${exifInfo.widthPx} × ${exifInfo.heightPx} px")
            }
            PhotoMetaRow("File Size", HashUtils.formatBytes(item.size))
            PhotoMetaRow("Format", item.mimeType)
            exifInfo.dateTakenFormatted?.let { PhotoMetaRow("Date Taken", it) }
            exifInfo.cameraModel?.let { PhotoMetaRow("Camera", it) }
            exifInfo.lensOrExposure?.let { PhotoMetaRow("Lens / Exposure", it) }
            exifInfo.isoSpeed?.let { PhotoMetaRow("ISO", it) }
            val backupLabel = when (item.parsedBackupState) {
                MediaBackupState.BACKED_UP -> "Backed up to Telegram"
                MediaBackupState.UPLOADING -> "Uploading (${item.uploadProgress}%)"
                MediaBackupState.FAILED -> "Backup failed (${item.lastError ?: "Retry needed"})"
                MediaBackupState.NOT_BACKED_UP -> "Not backed up (device only)"
            }
            PhotoMetaRow("Cloud Sync", backupLabel)
            PhotoMetaRow(
                "Storage Location",
                buildString {
                    append(if (!item.localUri.isNullOrBlank()) "Device (${item.bucketName})" else "Cloud only")
                    if (item.telegramMessageId != null) {
                        append(" • Telegram Msg #${item.telegramMessageId}")
                    }
                }
            )
            if (item.hash.isNotBlank()) {
                PhotoMetaRow("SHA-256", item.hash)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun PhotoMetaRow(label: String, value: String) {
    val palette = TeleVaultTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 12.sp,
            color = palette.mutedText
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            color = palette.text
        )
    }
}

@Composable
fun PhotoDeleteOptionsDialog(
    displayName: String,
    hasLocalCopy: Boolean,
    hasCloudCopy: Boolean,
    onSelectScope: (DeleteMediaScope) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Delete '$displayName'?"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Choose where to remove this photo. Items stay recoverable in Trash for 30 days.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            if (hasLocalCopy) {
                DeleteScopeOptionRow(
                    icon = Icons.Default.PhotoLibrary,
                    label = "Delete from device",
                    subtitle = if (hasCloudCopy) "Keeps cloud copy safe on Telegram" else "Removes from device gallery",
                    tint = palette.text,
                    onClick = { onSelectScope(DeleteMediaScope.DEVICE_ONLY) },
                    testTag = "delete_scope_device"
                )
            }
            if (hasCloudCopy) {
                DeleteScopeOptionRow(
                    icon = Icons.Default.CloudOff,
                    label = "Delete from cloud",
                    subtitle = "Moves cloud message to 30-day Recycle Bin",
                    tint = palette.text,
                    onClick = { onSelectScope(DeleteMediaScope.CLOUD_ONLY) },
                    testTag = "delete_scope_cloud"
                )
            }
            if (hasLocalCopy && hasCloudCopy) {
                DeleteScopeOptionRow(
                    icon = Icons.Default.Delete,
                    label = "Delete from both",
                    subtitle = "Removes device copy and moves cloud copy to 30-day Trash",
                    tint = palette.errorTint,
                    onClick = { onSelectScope(DeleteMediaScope.BOTH) },
                    testTag = "delete_scope_both"
                )
            }
            Spacer(Modifier.height(4.dp))
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent
                )
            }
        }
    }
}

@Composable
private fun DeleteScopeOptionRow(
    icon: ImageVector,
    label: String,
    subtitle: String,
    tint: Color,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = tint
                )
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText
                )
            }
        }
    }
}

@Composable
fun PhotoSaveEditModeDialog(
    title: String,
    canReplaceOriginal: Boolean,
    onSelectMode: (EditedSaveMode) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        Text(
            text = "Save edited image as a new copy in Pictures/TeleVault or overwrite the original file.",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = palette.mutedText
        )
        Spacer(Modifier.height(14.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            NeuPillButton(
                onClick = { onSelectMode(EditedSaveMode.SAVE_AS_COPY) },
                isAccent = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("edit_save_as_copy")
            ) {
                Text(
                    text = "Save as copy",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent
                )
            }
            if (canReplaceOriginal) {
                NeuPillButton(
                    onClick = { onSelectMode(EditedSaveMode.REPLACE_ORIGINAL) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_replace_original")
                ) {
                    Text(
                        text = "Replace original",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.accent
                    )
                }
            }
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.text
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoAddToAlbumSheet(
    albums: List<PhotoAlbumEntity>,
    currentAlbumId: String?,
    onSelectAlbum: (String) -> Unit,
    onCreateAlbum: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    var newAlbumName by remember { mutableStateOf("") }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("add_to_album_sheet")
        ) {
            Text(
                text = "Add to Album",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuTextField(
                    value = newAlbumName,
                    onValueChange = { newAlbumName = it },
                    placeholder = "New album name",
                    modifier = Modifier.weight(1f)
                )
                NeuCircleButton(
                    onClick = {
                        if (newAlbumName.isNotBlank()) {
                            onCreateAlbum(newAlbumName.trim())
                            onDismiss()
                        }
                    },
                    contentDescription = "Create album",
                    isAccent = true,
                    enabled = newAlbumName.isNotBlank(),
                    size = 48.dp
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = palette.onAccent)
                }
            }
            if (albums.isEmpty()) {
                Text(
                    text = "No cloud albums yet. Create one above.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText,
                    modifier = Modifier.padding(vertical = 8.dp)
                )
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    albums.forEach { album ->
                        val isCurrent = album.albumId == currentAlbumId
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            pressed = isCurrent,
                            onClick = {
                                onSelectAlbum(album.albumId)
                                onDismiss()
                            },
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = null, tint = palette.accent)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = album.name,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    color = palette.text,
                                    modifier = Modifier.weight(1f)
                                )
                                if (isCurrent) {
                                    Text(
                                        text = "Added",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        color = palette.accent
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
fun PhotoRenameDialog(
    currentName: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    var text by remember(currentName) { mutableStateOf(currentName) }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Rename Photo"
    ) {
        NeuTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = "Filename",
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = onDismiss,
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
                onClick = { if (text.isNotBlank()) onConfirm(text.trim()) },
                isAccent = true,
                enabled = text.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = "Save",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent
                )
            }
        }
    }
}

@Composable
fun PhotoVaultVerifyDialog(
    hasVaultPin: Boolean,
    biometricEnabled: Boolean,
    onVerifyPin: (String) -> Boolean,
    onVerified: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    val context = LocalContext.current
    var pinInput by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }

    val canUseBiometric = remember(context, biometricEnabled) {
        biometricEnabled &&
            BiometricManager.from(context).canAuthenticate(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            ) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun launchBiometric() {
        val activity = context as? FragmentActivity ?: return
        val executor = ContextCompat.getMainExecutor(context)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onVerified()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    pinError = errString.toString()
                }
            }
        )
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Verify Private Vault")
            .setSubtitle("Authenticate to hide photo in Private Vault")
            .setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
            .build()
        prompt.authenticate(info)
    }

    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Hide in Private Vault"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (hasVaultPin) "Confirm with your Private Vault PIN or biometric authentication."
                else "Move this item into Private Vault? It will be hidden from the main gallery.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )
            if (hasVaultPin) {
                NeuTextField(
                    value = pinInput,
                    onValueChange = {
                        pinInput = it
                        pinError = null
                    },
                    placeholder = "Vault PIN",
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth()
                )
                pinError?.let { errorMessage ->
                    Text(
                        text = errorMessage,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.errorTint
                    )
                }
                if (canUseBiometric) {
                    NeuPillButton(
                        onClick = { launchBiometric() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Default.Fingerprint,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Use Biometrics / Device Lock",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.text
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
                    onClick = onDismiss,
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
                        if (!hasVaultPin) {
                            onVerified()
                        } else if (onVerifyPin(pinInput)) {
                            onVerified()
                        } else {
                            pinError = "Incorrect Vault PIN"
                        }
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Hide Photo",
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
fun SharePrepareProgressDialog(
    fileName: String,
    progressPercent: Int,
    onCancel: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    NeuDialog(
        onDismissRequest = onCancel,
        title = "Preparing to Share"
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Downloading $fileName ($progressPercent%)...",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            NeuProgressBar(progress = (progressPercent / 100f).coerceIn(0f, 1f))
            NeuPillButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Cancel",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.errorTint
                )
            }
        }
    }
}
