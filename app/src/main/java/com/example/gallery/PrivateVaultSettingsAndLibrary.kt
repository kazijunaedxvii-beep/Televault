package com.example.gallery

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.prefs.AppSettings
import com.example.core.security.VaultCryptoManager
import com.example.core.security.VaultEncryptedPartInfo
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import kotlinx.serialization.json.Json

private val vaultUiJson = Json { ignoreUnknownKeys = true }

private fun parsePartCount(partManifestJson: String?): Int {
    if (partManifestJson.isNullOrBlank()) return 1
    return runCatching {
        vaultUiJson.decodeFromString<List<VaultEncryptedPartInfo>>(partManifestJson).size.coerceAtLeast(1)
    }.getOrDefault(1)
}

@Composable
internal fun PrivateVaultUnlockedLibrary(
    settings: AppSettings,
    uiState: VaultUiState,
    vaultFiles: List<CloudFileEntity>,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onLockVault: () -> Unit,
    onEncryptUris: (List<Uri>) -> Unit,
    onBackupNow: () -> Unit,
    onOpenViewer: (String) -> Unit,
    onRestoreToPhone: (String) -> Unit,
    onPermanentlyDelete: (String) -> Unit,
    onConfirmRemoveOriginals: (List<String>) -> Unit,
    onDismissRemoveOriginals: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    var pendingDeleteTarget by remember { mutableStateOf<CloudFileEntity?>(null) }

    val vaultFilePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onEncryptUris(uris)
    }

    val vaultMediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(25)
    ) { uris ->
        if (uris.isNotEmpty()) onEncryptUris(uris)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        VaultScreenTopBar(
            onBack = onBack,
            title = "Private Vault",
            subtitle = "${vaultFiles.size} item(s) • ${uiState.backedUpCount} backed up"
        ) {
            NeuCircleButton(
                onClick = onOpenSettings,
                contentDescription = "Vault settings",
                size = 48.dp,
                modifier = Modifier.testTag("vault_open_settings_button")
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
                size = 48.dp,
                modifier = Modifier.testTag("vault_lock_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        // Encrypt Media & Encrypt File actions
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
                enabled = !uiState.isBusy,
                isAccent = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("vault_encrypt_media_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AddPhotoAlternate,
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            NeuPillButton(
                onClick = { vaultFilePicker.launch(arrayOf("*/*")) },
                enabled = !uiState.isBusy,
                modifier = Modifier
                    .weight(1f)
                    .testTag("vault_encrypt_file_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CloudUpload,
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
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Encryption / backup progress banner
        if (uiState.isBusy && uiState.backupProgressTotal > 0) {
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    CircularProgressIndicator(
                        color = palette.accent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = uiState.backupProgressLabel.ifBlank { "Working..." },
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${uiState.backupProgressDone}/${uiState.backupProgressTotal}",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.accent
                    )
                }
                Spacer(Modifier.height(8.dp))
                val fraction = (uiState.backupProgressDone.toFloat() /
                    uiState.backupProgressTotal.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                NeuProgressBar(progress = fraction)
            }
        }

        // Unbacked warning banner if any files remain local-only
        val unbackedCount = (uiState.totalVaultCount - uiState.backedUpCount).coerceAtLeast(0)
        if (unbackedCount > 0 && !uiState.isBusy) {
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = palette.errorTint,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "$unbackedCount item(s) not backed up",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.text
                        )
                        Text(
                            text = if (settings.vaultEncryptUploads) {
                                "Tap Back up now to sync to Telegram"
                            } else {
                                "Cloud backup is paused on this phone"
                            },
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.5.sp,
                            color = palette.mutedText
                        )
                    }
                    NeuPillButton(
                        onClick = onBackupNow,
                        isAccent = true,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("vault_inline_backup_now")
                    ) {
                        Text(
                            text = "Back up now",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.onAccent
                        )
                    }
                }
            }
        }

        if (vaultFiles.isEmpty()) {
            EmptyCloudState(
                title = "Private Vault is Empty",
                subtitle = "Encrypt photos, videos, or documents with AES-256-GCM.",
                modifier = Modifier
                    .weight(1f)
                    .padding(bottom = 96.dp)
            )
        } else {
            val vaultSession = rememberEntranceSession("private_vault_unlocked")
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 128.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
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
                    val partCount = remember(file.vaultPartManifestJson) {
                        parsePartCount(file.vaultPartManifestJson)
                    }
                    val itemIcon = when {
                        file.isImage -> Icons.Default.Image
                        file.isVideo -> Icons.Default.VideoFile
                        file.isDedicatedDocument -> Icons.Default.Description
                        else -> Icons.Default.Lock
                    }

                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        onClick = { onOpenViewer(file.internalId) },
                        contentPadding = PaddingValues(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .testTag("vault_item_${file.internalId}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = itemIcon,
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
                                Spacer(Modifier.height(4.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = HashUtils.formatBytes(file.effectivePlaintextSize),
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = palette.mutedText
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (file.isVaultBackedUp) {
                                                Icons.Default.CloudDone
                                            } else {
                                                Icons.Default.CloudOff
                                            },
                                            contentDescription = null,
                                            tint = if (file.isVaultBackedUp) palette.accent else palette.errorTint,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = if (file.isVaultBackedUp) "Backed up" else "Not backed up",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.5.sp,
                                            color = if (file.isVaultBackedUp) palette.accent else palette.errorTint
                                        )
                                    }
                                    if (partCount > 1) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(palette.surfaceMuted)
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = "Split $partCount parts",
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.5.sp,
                                                color = palette.mutedText
                                            )
                                        }
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onRestoreToPhone(file.internalId) },
                                enabled = !uiState.isBusy,
                                modifier = Modifier.testTag("vault_restore_item_${file.internalId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Download,
                                    contentDescription = "Restore to phone",
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            IconButton(
                                onClick = { pendingDeleteTarget = file },
                                enabled = !uiState.isBusy,
                                modifier = Modifier.testTag("vault_delete_item_${file.internalId}")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete permanently",
                                    tint = palette.errorTint,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Confirmed permanent deletion dialog (phone + Telegram)
    pendingDeleteTarget?.let { target ->
        NeuDialog(
            onDismissRequest = { pendingDeleteTarget = null },
            title = "Delete permanently?"
        ) {
            Text(
                text = "Permanently delete \"${target.originalFilename}\" from your phone and Telegram? This cannot be undone.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { pendingDeleteTarget = null },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = palette.text)
                }
                NeuPillButton(
                    onClick = {
                        val id = target.internalId
                        pendingDeleteTarget = null
                        onPermanentlyDelete(id)
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_confirm_permanent_delete")
                ) {
                    Text("Delete", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                }
            }
        }
    }

    // Prompt to remove originals ONLY after verified encrypted backup
    if (uiState.promptRemoveOriginalIds.isNotEmpty()) {
        val count = uiState.promptRemoveOriginalIds.size
        NeuDialog(
            onDismissRequest = onDismissRemoveOriginals,
            title = "Backup verified"
        ) {
            Text(
                text = if (count == 1) {
                    "Backup verified. Remove original from phone?"
                } else {
                    "Backup verified for $count items. Remove originals from phone?"
                },
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = onDismissRemoveOriginals,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Keep original", fontFamily = RobotoBoldFontFamily, color = palette.text)
                }
                NeuPillButton(
                    onClick = { onConfirmRemoveOriginals(uiState.promptRemoveOriginalIds) },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_confirm_remove_originals")
                ) {
                    Text("Remove", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                }
            }
        }
    }
}

@Composable
internal fun PrivateVaultSettingsScreen(
    settings: AppSettings,
    uiState: VaultUiState,
    biometricStrongAvailable: Boolean,
    onClose: () -> Unit,
    onRequestEnableFingerprint: () -> Unit,
    onDisableFingerprint: () -> Unit,
    onSetAutoLockSeconds: (Int) -> Unit,
    onSetBlockScreenshots: (Boolean) -> Unit,
    onSetEncryptUploads: (Boolean) -> Unit,
    onChangePinOrPassword: (newCred: String, isPasswordMode: Boolean, onDone: (Result<Unit>) -> Unit) -> Unit,
    onRegenerateRecoveryKey: () -> Unit,
    onBackupNow: () -> Unit
) {
    BackHandler(onBack = onClose)

    val palette = TeleVaultTheme.colors
    var showChangePinDialog by remember { mutableStateOf(false) }
    var showRegenerateRecoveryDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .navigationBarsPadding()
    ) {
        VaultScreenTopBar(onBack = onClose)

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Text(
                    text = "Vault settings",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Security and backup",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.mutedText
                )
            }

            // 1. Fingerprint unlock
            VaultSettingSwitchCard(
                title = "Fingerprint unlock",
                subtitle = if (!biometricStrongAvailable) {
                    "Requires strong biometric enrolled on device"
                } else {
                    "Set up again after reinstall"
                },
                checked = settings.vaultBiometricEnabled && uiState.hasBiometricBinding,
                enabled = biometricStrongAvailable,
                testTag = "vault_setting_fingerprint",
                onCheckedChange = { wantEnable ->
                    if (wantEnable) onRequestEnableFingerprint() else onDisableFingerprint()
                }
            )

            // 2. Auto lock (with selectable delay chips)
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_setting_autolock")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Auto lock",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp,
                                color = palette.text
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "When you leave the app",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp,
                                color = palette.mutedText
                            )
                        }
                        val activeLabel = when (settings.vaultAutoLockSeconds) {
                            0 -> "Immediate"
                            30 -> "30s"
                            60 -> "1m"
                            else -> "5m"
                        }
                        Text(
                            text = activeLabel,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.5.sp,
                            color = palette.accent
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        listOf(0 to "Immediate", 30 to "30s", 60 to "1m", 300 to "5m").forEach { (sec, label) ->
                            NeuChip(
                                label = label,
                                selected = settings.vaultAutoLockSeconds == sec,
                                onClick = { onSetAutoLockSeconds(sec) },
                                modifier = Modifier.testTag("vault_autolock_${sec}")
                            )
                        }
                    }
                }
            }

            // 3. Block screenshots
            VaultSettingSwitchCard(
                title = "Block screenshots",
                subtitle = "Hide vault in recent apps",
                checked = settings.vaultBlockScreenshots,
                enabled = true,
                testTag = "vault_setting_block_screenshots",
                onCheckedChange = onSetBlockScreenshots
            )

            // 4. Encrypted cloud backup + real status count
            val unbackedCount = (uiState.totalVaultCount - uiState.backedUpCount).coerceAtLeast(0)
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_setting_cloud_backup")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Encrypted cloud backup",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.5.sp,
                                color = palette.text
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = if (uiState.totalVaultCount > 0) {
                                    "Needed to restore files • ${uiState.backedUpCount} of ${uiState.totalVaultCount} backed up"
                                } else {
                                    "Needed to restore files"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.5.sp,
                                color = palette.mutedText
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        NeuSwitch(
                            checked = settings.vaultEncryptUploads,
                            onCheckedChange = onSetEncryptUploads,
                            contentDescription = "Encrypted cloud backup"
                        )
                    }
                    if (!settings.vaultEncryptUploads || unbackedCount > 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(palette.errorContainer)
                                .border(
                                    width = 1.dp,
                                    color = palette.errorTint.copy(alpha = 0.35f),
                                    shape = RoundedCornerShape(12.dp)
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (!settings.vaultEncryptUploads) {
                                    "New files stay on this phone only until you turn backup on or tap Back up now."
                                } else {
                                    "$unbackedCount item(s) waiting for Telegram backup."
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.5.sp,
                                color = palette.errorTint
                            )
                        }
                    }
                }
            }

            // 5. Change PIN / password
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                onClick = { showChangePinDialog = true },
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_settings_change_pin")
            ) {
                Text(
                    text = if (uiState.isPasswordMode) "Change password" else "Change PIN",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Files stay safe",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    color = palette.mutedText
                )
            }

            // 6. Recovery key
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                onClick = { showRegenerateRecoveryDialog = true },
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("vault_settings_recovery_key")
            ) {
                Text(
                    text = "Recovery key",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "Save it outside this phone",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    color = palette.mutedText
                )
            }

            if (uiState.isBusy && uiState.backupProgressTotal > 0) {
                val fraction = (uiState.backupProgressDone.toFloat() /
                    uiState.backupProgressTotal.coerceAtLeast(1).toFloat()).coerceIn(0f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "${uiState.backupProgressLabel} (${uiState.backupProgressDone}/${uiState.backupProgressTotal})",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                    NeuProgressBar(progress = fraction)
                }
            }

            Spacer(Modifier.height(8.dp))
        }

        // Bottom accent pill: Back up now (matching mockup page 4)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            NeuPillButton(
                onClick = onBackupNow,
                isAccent = true,
                enabled = !uiState.isBusy,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .testTag("vault_backup_now_button")
            ) {
                if (uiState.isBusy) {
                    CircularProgressIndicator(
                        color = palette.onAccent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = if (uiState.isBusy) "Backing up..." else "Back up now",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    color = palette.onAccent
                )
            }
        }
    }

    if (showChangePinDialog) {
        var usePassword by remember { mutableStateOf(uiState.isPasswordMode) }
        var cred1 by remember { mutableStateOf("") }
        var cred2 by remember { mutableStateOf("") }
        var revealSecret by remember { mutableStateOf(false) }
        var errMsg by remember { mutableStateOf<String?>(null) }

        NeuDialog(
            onDismissRequest = { showChangePinDialog = false },
            title = if (usePassword) "New vault password" else "New vault PIN"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Use longer password",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.mutedText
                    )
                    NeuSwitch(
                        checked = usePassword,
                        onCheckedChange = {
                            usePassword = it
                            cred1 = ""
                            cred2 = ""
                            errMsg = null
                        },
                        contentDescription = "Use longer password"
                    )
                }

                NeuTextField(
                    value = cred1,
                    onValueChange = { next ->
                        cred1 = if (usePassword) next else next.filter { it.isDigit() }.take(32)
                        errMsg = null
                    },
                    placeholder = if (usePassword) "Minimum 6 characters" else "Minimum 6 digits",
                    visualTransformation = if (revealSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (usePassword) KeyboardType.Password else KeyboardType.NumberPassword,
                        imeAction = ImeAction.Next
                    ),
                    trailingIcon = {
                        IconButton(onClick = { revealSecret = !revealSecret }) {
                            Icon(
                                imageVector = if (revealSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = if (revealSecret) "Hide" else "Show",
                                tint = palette.mutedText
                            )
                        }
                    },
                    modifier = Modifier.testTag("vault_change_pin_input")
                )

                NeuTextField(
                    value = cred2,
                    onValueChange = { next ->
                        cred2 = if (usePassword) next else next.filter { it.isDigit() }.take(32)
                        errMsg = null
                    },
                    placeholder = if (usePassword) "Confirm password" else "Confirm PIN",
                    visualTransformation = if (revealSecret) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (usePassword) KeyboardType.Password else KeyboardType.NumberPassword,
                        imeAction = ImeAction.Done
                    ),
                    modifier = Modifier.testTag("vault_change_pin_confirm_input")
                )

                errMsg?.let { msg ->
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
                        onClick = { showChangePinDialog = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", fontFamily = RobotoBoldFontFamily, color = palette.text)
                    }
                    NeuPillButton(
                        onClick = {
                            if (!VaultCryptoManager.isValidCredential(cred1, usePassword)) {
                                errMsg = if (usePassword) {
                                    "Minimum 6 characters required"
                                } else {
                                    "Minimum 6 digits required"
                                }
                            } else if (cred1 != cred2) {
                                errMsg = "Entries do not match"
                            } else {
                                onChangePinOrPassword(cred1, usePassword) { res ->
                                    res.onSuccess { showChangePinDialog = false }
                                        .onFailure { errMsg = it.message ?: "Unable to update PIN" }
                                }
                            }
                        },
                        isAccent = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("vault_change_pin_save")
                    ) {
                        Text("Save", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                    }
                }
            }
        }
    }

    if (showRegenerateRecoveryDialog) {
        NeuDialog(
            onDismissRequest = { showRegenerateRecoveryDialog = false },
            title = "New recovery key?"
        ) {
            Text(
                text = "Generating a new recovery key will replace your previous key. Encrypted files stay safe.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.5.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showRegenerateRecoveryDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = palette.text)
                }
                NeuPillButton(
                    onClick = {
                        showRegenerateRecoveryDialog = false
                        onRegenerateRecoveryKey()
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("vault_confirm_regenerate_key")
                ) {
                    Text("Generate", fontFamily = RobotoBoldFontFamily, color = palette.onAccent)
                }
            }
        }
    }
}

@Composable
private fun VaultSettingSwitchCard(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.5.sp,
                    color = palette.text
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.5.sp,
                    color = palette.mutedText
                )
            }
            Spacer(Modifier.width(10.dp))
            NeuSwitch(
                checked = checked,
                enabled = enabled,
                onCheckedChange = onCheckedChange,
                contentDescription = title
            )
        }
    }
}
