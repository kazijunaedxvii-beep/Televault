package com.example.gallery

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.backup.AutoBackupFolderItem
import com.example.backup.PresetBackupFolderId
import com.example.backup.PresetBackupFolderMatcher
import com.example.core.prefs.AppSettings
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter

@Composable
fun AutoBackupScreen(
    settings: AppSettings,
    folders: List<AutoBackupFolderItem>,
    onBack: () -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onTogglePresetFolder: (PresetBackupFolderId, Boolean) -> Unit,
    onToggleCustomFolder: (String, Boolean) -> Unit,
    onAddFolder: (Uri) -> Unit,
    onRemoveCustomFolder: (String) -> Unit,
    onRefreshFolders: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val palette = TeleVaultTheme.colors

    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    var pendingPresetEnableAfterPermission by remember { mutableStateOf<PresetBackupFolderId?>(null) }
    var showDocumentsSafDialog by remember { mutableStateOf(false) }

    val displayFolders = remember(folders, settings.enabledPresetBackupFolders) {
        if (folders.isNotEmpty()) {
            folders
        } else {
            PresetBackupFolderId.entries.map { preset ->
                AutoBackupFolderItem(
                    id = preset.syntheticTreeUri,
                    displayName = preset.displayName,
                    fileCount = 0,
                    isEnabled = preset.key in settings.enabledPresetBackupFolders,
                    isPreset = true,
                    presetId = preset
                )
            }
        }
    }

    val mediaPermissionState = remember(context, permissionRefreshTick) {
        GalleryPermissionHelper.checkPermissionState(context)
    }
    val hasAudioPermission = remember(context, permissionRefreshTick) {
        GalleryPermissionHelper.hasAudioAccess(context)
    }
    val hasFullAutoBackupAccess = remember(context, permissionRefreshTick) {
        GalleryPermissionHelper.hasFullAutoBackupMediaAccess(context)
    }

    LaunchedEffect(Unit) {
        onRefreshFolders()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefreshTick++
                onRefreshFolders()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionRefreshTick++
        onRefreshFolders()
        val pendingPreset = pendingPresetEnableAfterPermission
        pendingPresetEnableAfterPermission = null
        if (pendingPreset != null) {
            onTogglePresetFolder(pendingPreset, true)
        }
    }

    val addFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onAddFolder(uri)
        }
    }

    val documentsSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onAddFolder(uri)
        }
    }

    val launchDocumentsSafPicker = {
        val initialUri = PresetBackupFolderMatcher.initialTreeUriForPreset(PresetBackupFolderId.DOCUMENTS)
        documentsSafLauncher.launch(initialUri)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .testTag("auto_backup_screen_root")
    ) {
        // Header: Circular Back Button + "Auto Backup" + "Choose folders to back up"
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
                .teleVaultEnter(
                    entranceKey = "auto_backup_header",
                    offsetX = TeleVaultMotion.FolderHeaderSlideDp,
                    durationMs = TeleVaultMotion.FolderFadeMs
                )
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp,
                modifier = Modifier.testTag("auto_backup_back_button")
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
                    text = "Auto Backup",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Choose folders to back up",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Wi-Fi Only Switch directly below the header
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = Icons.Rounded.Wifi,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "Wi-Fi only",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = palette.text,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                NeuSwitch(
                    checked = settings.wifiOnlyBackup,
                    onCheckedChange = onSetWifiOnly,
                    contentDescription = "Wi-Fi only",
                    modifier = Modifier.testTag("auto_backup_wifi_only_switch")
                )
            }
        }

        val listSession = rememberEntranceSession("auto_backup_folders_list")
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 2.dp,
                bottom = 12.dp
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .testTag("auto_backup_folder_list")
        ) {
            if (!hasFullAutoBackupAccess) {
                item(key = "permission_banner") {
                    val isPartial = mediaPermissionState == GalleryPermissionState.PARTIAL_GRANTED
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 40.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = Icons.Outlined.WarningAmber,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        isPartial -> "Limited media access"
                                        mediaPermissionState == GalleryPermissionState.FULL_GRANTED && !hasAudioPermission ->
                                            "Audio access needed"
                                        else -> "Media access required"
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text
                                )
                                Text(
                                    text = when {
                                        isPartial ->
                                            "Allow all photos, videos & audio so TeleVault can count and back up folders."
                                        mediaPermissionState == GalleryPermissionState.FULL_GRANTED && !hasAudioPermission ->
                                            "Allow audio permission to count and back up Music and Recordings."
                                        else ->
                                            "Allow media access to discover files across your device folders."
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = palette.mutedText
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NeuPillButton(
                                onClick = {
                                    if (isPartial) {
                                        GalleryPermissionHelper.openAppSettings(context)
                                    } else {
                                        permissionLauncher.launch(
                                            GalleryPermissionHelper.requiredAutoBackupPermissions()
                                        )
                                    }
                                },
                                isAccent = true,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 9.dp),
                                modifier = Modifier.testTag("auto_backup_grant_permission_button")
                            ) {
                                Text(
                                    text = if (isPartial) "Settings" else "Allow",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = palette.onAccent
                                )
                            }
                        }
                    }
                }
            }

            itemsIndexed(
                items = displayFolders,
                key = { _, item -> item.id }
            ) { index, item ->
                val needsAudioPerm = item.presetId == PresetBackupFolderId.MUSIC ||
                    item.presetId == PresetBackupFolderId.RECORDINGS
                val needsVisualPerm = item.presetId != null && !needsAudioPerm

                val handleSwitchChange: (Boolean) -> Unit = { checked ->
                    val preset = item.presetId
                    if (preset != null) {
                        if (checked) {
                            val missingRequiredPerm = when {
                                needsAudioPerm && !hasAudioPermission -> true
                                needsVisualPerm && !GalleryPermissionHelper.hasAnyMediaAccess(mediaPermissionState) -> true
                                else -> false
                            }
                            if (missingRequiredPerm) {
                                pendingPresetEnableAfterPermission = preset
                                permissionLauncher.launch(
                                    GalleryPermissionHelper.requiredAutoBackupPermissions()
                                )
                            } else {
                                onTogglePresetFolder(preset, true)
                                if (preset == PresetBackupFolderId.DOCUMENTS && item.needsSafGrantForNonMedia) {
                                    showDocumentsSafDialog = true
                                }
                            }
                        } else {
                            onTogglePresetFolder(preset, false)
                        }
                    } else if (item.treeUri != null) {
                        if (checked && item.isPermissionRevoked) {
                            addFolderLauncher.launch(null)
                        } else {
                            onToggleCustomFolder(item.treeUri, checked)
                        }
                    }
                }

                AutoBackupFolderRow(
                    item = item,
                    onToggle = handleSwitchChange,
                    onRowActionClick = {
                        when {
                            item.presetId == PresetBackupFolderId.DOCUMENTS && item.needsSafGrantForNonMedia -> {
                                showDocumentsSafDialog = true
                            }
                            item.isPermissionRevoked && !item.isPreset -> {
                                addFolderLauncher.launch(null)
                            }
                            else -> handleSwitchChange(!item.isEnabled)
                        }
                    },
                    onRemoveCustomFolder = {
                        item.treeUri?.let(onRemoveCustomFolder)
                    },
                    modifier = Modifier
                        .teleVaultEnter(
                            entranceKey = "auto_backup_row_${item.id}",
                            delayMs = TeleVaultMotion.staggerDelay(index, 22),
                            offsetY = TeleVaultMotion.ItemSlideDp,
                            sessionTracker = listSession
                        )
                        .testTag("auto_backup_row_${item.presetId?.key ?: item.displayName.lowercase()}")
                )
            }
        }

        // Bottom "+ Add folder" pill button
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            NeuPillButton(
                onClick = { addFolderLauncher.launch(null) },
                isAccent = true,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 15.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auto_backup_add_folder_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Add folder",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = palette.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showDocumentsSafDialog) {
        NeuDialog(
            onDismissRequest = { showDocumentsSafDialog = false },
            title = "Include PDFs & Documents?"
        ) {
            Text(
                text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    "On Android 11+, media permissions only cover images, videos, and audio. Select the Documents folder once to back up PDFs, Office files, and non-media documents."
                } else {
                    "Select your Documents folder to back up PDFs and all document files recursively."
                },
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = palette.mutedText
            )
            Spacer(Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showDocumentsSafDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Later",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = palette.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        showDocumentsSafDialog = false
                        launchDocumentsSafPicker()
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("auto_backup_grant_documents_saf")
                ) {
                    Text(
                        text = "Select Folder",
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
private fun AutoBackupFolderRow(
    item: AutoBackupFolderItem,
    onToggle: (Boolean) -> Unit,
    onRowActionClick: () -> Unit,
    onRemoveCustomFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        onClick = onRowActionClick,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = if (item.isPermissionRevoked) palette.errorTint else palette.accent,
                modifier = Modifier.size(24.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = item.displayName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.countLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = if (item.isPermissionRevoked) palette.errorTint else palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!item.helperHint.isNullOrBlank()) {
                    Text(
                        text = item.helperHint,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = if (item.isPermissionRevoked) palette.errorTint else palette.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!item.isPreset) {
                IconButton(
                    onClick = onRemoveCustomFolder,
                    modifier = Modifier.testTag("auto_backup_remove_${item.displayName.lowercase()}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Remove ${item.displayName} from backup",
                        tint = palette.mutedText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(Modifier.width(6.dp))

            NeuSwitch(
                checked = item.isEnabled,
                onCheckedChange = onToggle,
                contentDescription = "Toggle ${item.displayName} backup",
                modifier = Modifier.testTag("auto_backup_switch_${item.presetId?.key ?: item.displayName.lowercase()}")
            )
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF141820)
@Composable
private fun AutoBackupScreenPreview() {
    val sampleFolders = listOf(
        AutoBackupFolderItem("preset://camera", "Camera", 120, isEnabled = true, isPreset = true, presetId = PresetBackupFolderId.CAMERA),
        AutoBackupFolderItem("preset://screenshots", "Screenshots", 45, isEnabled = true, isPreset = true, presetId = PresetBackupFolderId.SCREENSHOTS),
        AutoBackupFolderItem("preset://pictures", "Pictures", 0, isEnabled = true, isPreset = true, presetId = PresetBackupFolderId.PICTURES),
        AutoBackupFolderItem("preset://documents", "Documents", 18, isEnabled = true, isPreset = true, presetId = PresetBackupFolderId.DOCUMENTS),
        AutoBackupFolderItem("preset://download", "Download", 62, isEnabled = false, isPreset = true, presetId = PresetBackupFolderId.DOWNLOAD),
        AutoBackupFolderItem("preset://movies", "Movies", 0, isEnabled = false, isPreset = true, presetId = PresetBackupFolderId.MOVIES),
        AutoBackupFolderItem("preset://music", "Music", 210, isEnabled = false, isPreset = true, presetId = PresetBackupFolderId.MUSIC),
        AutoBackupFolderItem("preset://whatsapp_images", "WhatsApp Images", 300, isEnabled = false, isPreset = true, presetId = PresetBackupFolderId.WHATSAPP_IMAGES),
        AutoBackupFolderItem("preset://recordings", "Recordings", 0, isEnabled = false, isPreset = true, presetId = PresetBackupFolderId.RECORDINGS)
    )
    TeleVaultTheme(themePreference = com.example.ui.theme.ThemePreference.DARK_NEUMORPHIC) {
        AutoBackupScreen(
            settings = AppSettings(wifiOnlyBackup = true),
            folders = sampleFolders,
            onBack = {},
            onSetWifiOnly = {},
            onTogglePresetFolder = { _, _ -> },
            onToggleCustomFolder = { _, _ -> },
            onAddFolder = {},
            onRemoveCustomFolder = {},
            onRefreshFolders = {}
        )
    }
}
