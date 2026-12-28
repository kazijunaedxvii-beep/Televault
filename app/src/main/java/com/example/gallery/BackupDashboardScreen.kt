package com.example.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FilterAlt
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.backup.BackupScanProgress
import com.example.core.prefs.AppSettings
import com.example.core.util.HashUtils
import com.example.database.BackupEventType
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupHistoryEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.ui.theme.NeuCard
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
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class BackupDashboardTab(val label: String) {
    FOLDERS("Folders"),
    QUEUE("Queue"),
    HISTORY("History")
}

@Composable
fun BackupDashboardScreen(
    settings: AppSettings,
    backupFolders: List<BackupFolderConfigEntity>,
    revokedFolderUris: Set<String> = emptySet(),
    trackedFiles: List<BackupTrackedFileEntity>,
    pendingUploads: List<PendingUploadEntity>,
    backupHistory: List<BackupHistoryEntity>,
    scanProgress: BackupScanProgress,
    restoreProgress: RestoreProgressState,
    onBack: () -> Unit,
    onSetAutoBackup: (Boolean) -> Unit,
    onSetAutoVideoBackup: (Boolean) -> Unit = {},
    onSetWifiOnly: (Boolean) -> Unit,
    onPauseBackup: () -> Unit,
    onResumeBackup: () -> Unit,
    onBackupNow: () -> Unit,
    onRetryFailed: () -> Unit,
    onAddFolder: (Uri) -> Unit,
    onChangeFolder: (String?, Uri) -> Unit = { _, _ -> },
    onRemoveFolder: (String) -> Unit,
    onUpdateFolderExclusions: (String, String) -> Unit,
    onUpdateGlobalExclusions: (String) -> Unit,
    onRestoreFolder: (BackupFolderConfigEntity, Uri) -> Unit,
    onRestoreFile: (BackupTrackedFileEntity, Uri) -> Unit
) {
    val context = LocalContext.current
    val palette = TeleVaultTheme.colors
    var activeTab by remember { mutableStateOf(BackupDashboardTab.FOLDERS) }
    var editingGlobalExclusions by remember { mutableStateOf(false) }
    var editingFolderExclusions by remember { mutableStateOf<BackupFolderConfigEntity?>(null) }
    var pendingRestoreFolder by remember { mutableStateOf<BackupFolderConfigEntity?>(null) }
    var pendingRestoreFile by remember { mutableStateOf<BackupTrackedFileEntity?>(null) }
    var folderTreeToReplace by remember { mutableStateOf<String?>(null) }

    val dateFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onSetAutoBackup(true)
    }

    val addFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onAddFolder(uri)
    }

    val changeFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        val oldUri = folderTreeToReplace
        folderTreeToReplace = null
        if (uri != null) onChangeFolder(oldUri, uri)
    }

    val restoreDestinationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { destUri ->
        val folder = pendingRestoreFolder
        val file = pendingRestoreFile
        pendingRestoreFolder = null
        pendingRestoreFile = null
        if (destUri != null) {
            when {
                folder != null -> onRestoreFolder(folder, destUri)
                file != null -> onRestoreFile(file, destUri)
            }
        }
    }

    val activeTracked = remember(trackedFiles) {
        trackedFiles.filter { it.status != BackupFileStatus.LOCAL_DELETED.name }
    }
    val trackedPhotos = remember(activeTracked) {
        activeTracked.filter { it.mimeType.startsWith("image/", ignoreCase = true) }
    }
    val uploadedPhotos = remember(trackedPhotos) {
        trackedPhotos.filter { it.status == BackupFileStatus.BACKED_UP.name }
    }
    val trackedVideos = remember(activeTracked) {
        activeTracked.filter { it.mimeType.startsWith("video/", ignoreCase = true) }
    }
    val uploadedVideos = remember(trackedVideos) {
        trackedVideos.filter { it.status == BackupFileStatus.BACKED_UP.name }
    }
    val backedUpFiles = remember(activeTracked) {
        activeTracked.filter { it.status == BackupFileStatus.BACKED_UP.name }
    }

    val totalFoldersCount = backupFolders.size
    val totalPhotosDetected = trackedPhotos.size
    val photosUploadedCount = uploadedPhotos.size
    val totalVideosDetected = trackedVideos.size
    val videosUploadedCount = uploadedVideos.size
    val totalFilesDetected = remember(activeTracked, backupFolders) {
        maxOf(activeTracked.size, backupFolders.sumOf { it.totalFilesDetected })
    }
    val backedUpCount = remember(backedUpFiles, backupFolders) {
        maxOf(backedUpFiles.size, backupFolders.sumOf { it.backedUpFilesCount })
    }
    val totalPhotoCloudBytes = remember(uploadedPhotos) {
        uploadedPhotos.sumOf { it.fileSize }
    }
    val totalUploadedBytes = remember(backedUpFiles, backupFolders) {
        maxOf(backedUpFiles.sumOf { it.fileSize }, backupFolders.sumOf { it.totalBackedUpBytes })
    }
    val pendingCount = remember(pendingUploads) {
        pendingUploads.count {
            it.status == SyncStatus.PENDING.name || it.status == SyncStatus.UPLOADING.name
        }
    }
    val failedTracked = remember(trackedFiles) {
        trackedFiles.filter { it.status == BackupFileStatus.FAILED.name }
    }
    val failedUploadsCount = remember(pendingUploads, failedTracked) {
        maxOf(
            pendingUploads.count { it.status == SyncStatus.FAILED.name },
            failedTracked.size
        )
    }
    val activeUploadItem = remember(pendingUploads) {
        pendingUploads.firstOrNull { it.status == SyncStatus.UPLOADING.name }
    }

    val lastBackupLabel = remember(settings.lastBackupTimestamp) {
        if (settings.lastBackupTimestamp > 0L) {
            dateFormatter.format(Date(settings.lastBackupTimestamp))
        } else {
            "Never"
        }
    }

    val statusText = when {
        restoreProgress.isRestoring -> "Restoring (${restoreProgress.completedCount}/${restoreProgress.totalCount})"
        scanProgress.isScanning -> "Scanning ${scanProgress.currentFolderName}"
        activeUploadItem != null -> "Uploading ${activeUploadItem.originalFilename}"
        settings.backupPaused -> "Paused"
        settings.autoBackupEnabled -> if (settings.wifiOnlyBackup) "Active • Wi-Fi Only" else "Active • All Networks"
        else -> "Manual Mode"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
    ) {
        // Neumorphic Top Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(palette.background)
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .teleVaultEnter(
                    entranceKey = "backup_dashboard_header",
                    offsetX = TeleVaultMotion.FolderHeaderSlideDp,
                    durationMs = TeleVaultMotion.FolderFadeMs
                )
        ) {
            NeuCircleButton(
                onClick = onBack,
                contentDescription = "Back",
                size = 48.dp,
                modifier = Modifier.testTag("backup_dashboard_back")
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
                    text = "Smart Backup",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = statusText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            NeuCircleButton(
                onClick = { if (settings.backupPaused) onResumeBackup() else onPauseBackup() },
                contentDescription = if (settings.backupPaused) "Resume backup" else "Pause backup",
                isSelected = settings.backupPaused,
                size = 48.dp,
                modifier = Modifier.testTag("backup_pause_resume_top")
            ) {
                Icon(
                    imageVector = if (settings.backupPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                    contentDescription = null,
                    tint = if (settings.backupPaused) palette.accent else palette.text,
                    modifier = Modifier.size(21.dp)
                )
            }
            NeuCircleButton(
                onClick = onBackupNow,
                contentDescription = "Back up now",
                isAccent = true,
                size = 48.dp,
                modifier = Modifier.testTag("backup_now_top_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = palette.onAccent,
                    modifier = Modifier.size(21.dp)
                )
            }
        }

        val backupFoldersSession = rememberEntranceSession("backup_dashboard_folders")
        LazyColumn(
            contentPadding = PaddingValues(
                start = 20.dp,
                end = 20.dp,
                top = 12.dp,
                bottom = 36.dp
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Live Progress Banner
            if (scanProgress.isScanning || activeUploadItem != null || restoreProgress.isRestoring) {
                item(key = "live_progress") {
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                restoreProgress.isRestoring -> {
                                    val pct = if (restoreProgress.totalCount > 0) {
                                        restoreProgress.completedCount.toFloat() / restoreProgress.totalCount.toFloat()
                                    } else 0f
                                    Text(
                                        text = "Restoring ${restoreProgress.currentFileName}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    NeuProgressBar(progress = pct.coerceIn(0f, 1f))
                                    Text(
                                        text = "${restoreProgress.completedCount} of ${restoreProgress.totalCount} files • SHA-256 verified",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = palette.mutedText
                                    )
                                }
                                activeUploadItem != null -> {
                                    val progress = if (activeUploadItem.fileSize > 0L) {
                                        (activeUploadItem.bytesUploaded.toFloat() / activeUploadItem.fileSize.toFloat()).coerceIn(0f, 1f)
                                    } else 0f
                                    Text(
                                        text = "Uploading: ${activeUploadItem.originalFilename}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    NeuProgressBar(progress = progress)
                                    Text(
                                        text = "${HashUtils.formatBytes(activeUploadItem.bytesUploaded)} / ${HashUtils.formatBytes(activeUploadItem.fileSize)} • Original Quality",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = palette.mutedText
                                    )
                                }
                                scanProgress.isScanning -> {
                                    Text(
                                        text = "Scanning ${scanProgress.currentFolderName}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = palette.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(10.dp)
                                            .neuPressed(
                                                shape = CircleShape
                                            )
                                            .clip(CircleShape)
                                    ) {
                                        LinearProgressIndicator(
                                            color = palette.accent,
                                            trackColor = Color.Transparent,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Text(
                                        text = "${scanProgress.filesDiscovered} files checked • ${scanProgress.currentFileName}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = palette.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Metrics Grid Card
            item(key = "metrics_card") {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NeuIconWell(size = 38.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    Icons.Default.Backup,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = "Photo Sync & Cloud Status",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp,
                                color = palette.text
                            )
                        }

                        // Selected Photo Folder Summary Row (pressed well)
                        val primaryFolder = backupFolders.firstOrNull()
                        val isPrimaryRevoked = primaryFolder != null && primaryFolder.treeUri in revokedFolderUris
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .neuPressed(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.Default.Folder,
                                contentDescription = null,
                                tint = if (isPrimaryRevoked) palette.errorTint else palette.accent,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        primaryFolder == null -> "No photo folder selected"
                                        backupFolders.size == 1 -> primaryFolder.displayName
                                        else -> "${primaryFolder.displayName} +${backupFolders.size - 1} folder(s)"
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        primaryFolder == null -> "Pick DCIM/Camera or Pictures once"
                                        isPrimaryRevoked -> "Folder permission revoked — tap Re-select"
                                        else -> "$totalFoldersCount folder(s) • $totalFilesDetected files tracked"
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = if (isPrimaryRevoked) palette.errorTint else palette.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NeuPillButton(
                                onClick = {
                                    if (primaryFolder == null) {
                                        addFolderLauncher.launch(null)
                                    } else {
                                        folderTreeToReplace = primaryFolder.treeUri
                                        changeFolderLauncher.launch(null)
                                    }
                                },
                                isAccent = isPrimaryRevoked || primaryFolder == null,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("dashboard_select_change_folder_button")
                            ) {
                                Text(
                                    text = when {
                                        primaryFolder == null -> "Select"
                                        isPrimaryRevoked -> "Re-select"
                                        else -> "Change"
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = if (isPrimaryRevoked || primaryFolder == null) palette.onAccent else palette.text
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BackupStatTile(
                                label = "Photos Detected",
                                value = totalPhotosDetected.toString(),
                                icon = Icons.Default.Folder,
                                modifier = Modifier.weight(1f)
                            )
                            BackupStatTile(
                                label = "Photos Uploaded",
                                value = photosUploadedCount.toString(),
                                icon = Icons.Default.CloudDone,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BackupStatTile(
                                label = "Videos Synced",
                                value = "$videosUploadedCount / $totalVideosDetected",
                                icon = Icons.Default.CloudDone,
                                modifier = Modifier.weight(1f)
                            )
                            BackupStatTile(
                                label = "Waiting Upload",
                                value = pendingCount.toString(),
                                icon = Icons.Default.Schedule,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BackupStatTile(
                                label = "Failed Uploads",
                                value = failedUploadsCount.toString(),
                                icon = Icons.Default.ErrorOutline,
                                tintOverride = if (failedUploadsCount > 0) palette.errorTint else null,
                                modifier = Modifier.weight(1f)
                            )
                            BackupStatTile(
                                label = "Pending Queue",
                                value = (pendingCount + failedUploadsCount).toString(),
                                icon = Icons.Default.Backup,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            BackupStatTile(
                                label = "Photo Cloud Used",
                                value = HashUtils.formatBytes(totalPhotoCloudBytes),
                                icon = Icons.Default.CloudUpload,
                                modifier = Modifier.weight(1f)
                            )
                            BackupStatTile(
                                label = "Total Backed Up",
                                value = "$backedUpCount (${HashUtils.formatBytes(totalUploadedBytes)})",
                                icon = Icons.Default.CheckCircle,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .neuPressed(
                                    shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Icon(
                                Icons.Default.History,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Last successful backup",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.mutedText,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = lastBackupLabel,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = palette.text
                            )
                        }
                    }
                }
            }

            // Controls Card
            item(key = "controls_card") {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = "Automation Controls",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = palette.text
                        )

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Automatic Folder Backup",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text
                                )
                                Text(
                                    text = "Detects new, modified, and renamed files recursively",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = palette.mutedText
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NeuSwitch(
                                checked = settings.autoBackupEnabled,
                                onCheckedChange = { checked ->
                                    if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        onSetAutoBackup(checked)
                                    }
                                },
                                contentDescription = "Automatic Folder Backup",
                                modifier = Modifier.testTag("dashboard_auto_backup_switch")
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Automatic Video Backup",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text
                                )
                                Text(
                                    text = "Auto-upload captured & existing videos at original resolution",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = palette.mutedText
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NeuSwitch(
                                checked = settings.autoVideoBackupEnabled,
                                onCheckedChange = { checked ->
                                    if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    onSetAutoVideoBackup(checked)
                                },
                                contentDescription = "Automatic Video Backup",
                                modifier = Modifier.testTag("dashboard_auto_video_backup_switch")
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 38.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    Icons.Default.Wifi,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Wi-Fi Only Backup",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.text
                                )
                                Text(
                                    text = "Pause background uploads on mobile data",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    color = palette.mutedText
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            NeuSwitch(
                                checked = settings.wifiOnlyBackup,
                                onCheckedChange = onSetWifiOnly,
                                contentDescription = "Wi-Fi Only Backup",
                                modifier = Modifier.testTag("dashboard_wifi_only_switch")
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NeuPillButton(
                                onClick = { if (settings.backupPaused) onResumeBackup() else onPauseBackup() },
                                isSelected = settings.backupPaused,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dashboard_pause_resume_button")
                            ) {
                                Icon(
                                    imageVector = if (settings.backupPaused) Icons.Default.PlayArrow else Icons.Default.Pause,
                                    contentDescription = null,
                                    tint = if (settings.backupPaused) palette.accent else palette.text,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = if (settings.backupPaused) "Resume" else "Pause",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = if (settings.backupPaused) palette.accent else palette.text,
                                    maxLines = 1
                                )
                            }

                            NeuPillButton(
                                onClick = onBackupNow,
                                isAccent = true,
                                enabled = backupFolders.isNotEmpty() || settings.backupFolderUris.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dashboard_backup_now_button")
                            ) {
                                Icon(
                                    Icons.Default.CloudUpload,
                                    contentDescription = null,
                                    tint = palette.onAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Sync Now",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.onAccent,
                                    maxLines = 1
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            NeuPillButton(
                                onClick = { addFolderLauncher.launch(null) },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dashboard_add_folder_button")
                            ) {
                                Icon(
                                    Icons.Default.CreateNewFolder,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Add Folder",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            NeuPillButton(
                                onClick = { editingGlobalExclusions = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("dashboard_exclude_patterns_button")
                            ) {
                                Icon(
                                    Icons.Default.FilterAlt,
                                    contentDescription = null,
                                    tint = palette.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Exclusions",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = palette.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (failedUploadsCount > 0) {
                            NeuPillButton(
                                onClick = onRetryFailed,
                                isAccent = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("dashboard_retry_failed_button")
                            ) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = null,
                                    tint = palette.onAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Retry $failedUploadsCount Failed Upload(s)",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.onAccent
                                )
                            }
                        }
                    }
                }
            }

            // Tab Bar (Neumorphic raised/pressed pills)
            item(key = "dashboard_tabs") {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    BackupDashboardTab.entries.forEach { tab ->
                        val selected = activeTab == tab
                        NeuPillButton(
                            onClick = { activeTab = tab },
                            isSelected = selected,
                            cornerRadius = 18.dp,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("backup_tab_${tab.name.lowercase()}")
                        ) {
                            Text(
                                text = tab.label,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = if (selected) palette.accent else palette.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            when (activeTab) {
                BackupDashboardTab.FOLDERS -> {
                    if (backupFolders.isEmpty()) {
                        item(key = "empty_folders") {
                            EmptyCloudState(
                                title = "No Backup Folders Selected",
                                subtitle = "Add any device folder to automatically mirror its full subfolder hierarchy into your private Telegram channel at 100% original quality.",
                                actionLabel = "Add Backup Folder",
                                onAction = { addFolderLauncher.launch(null) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp)
                            )
                        }
                    } else {
                        itemsIndexed(backupFolders, key = { _, f -> "cfg_${f.treeUri}" }) { idx, folder ->
                            val isRevoked = folder.treeUri in revokedFolderUris
                            val cardEnterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                                Modifier.teleVaultEnter(
                                    entranceKey = "bd_cfg_${folder.treeUri}",
                                    offsetY = TeleVaultMotion.HomeCardRiseDp,
                                    startScale = TeleVaultMotion.HomeCardStartScale,
                                    delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.HomeCardStaggerMs),
                                    sessionTracker = backupFoldersSession
                                )
                            } else Modifier
                            NeuCard(
                                cornerRadius = TeleVaultTheme.Radii.Card,
                                contentPadding = PaddingValues(16.dp),
                                modifier = cardEnterMod.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                            Icon(
                                                Icons.Default.Folder,
                                                contentDescription = null,
                                                tint = if (isRevoked) palette.errorTint else palette.accent
                                            )
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = folder.displayName,
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 15.sp,
                                                color = palette.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = "${folder.backedUpFilesCount}/${folder.totalFilesDetected} backed up • ${HashUtils.formatBytes(folder.totalBackedUpBytes)}",
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = palette.mutedText
                                            )
                                            if (folder.excludePatterns.isNotBlank()) {
                                                Text(
                                                    text = "Excluded: ${folder.excludePatterns}",
                                                    fontFamily = RobotoBoldFontFamily,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 11.sp,
                                                    color = palette.mutedText,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { editingFolderExclusions = folder },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.FilterAlt,
                                                contentDescription = "Edit exclusions",
                                                tint = palette.accent
                                            )
                                        }
                                        IconButton(
                                            onClick = { onRemoveFolder(folder.treeUri) },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Remove folder",
                                                tint = palette.errorTint
                                            )
                                        }
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        if (isRevoked) {
                                            Row(
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .defaultMinSize(minHeight = 48.dp)
                                                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                                                    .background(palette.errorTint)
                                                    .clickable {
                                                        folderTreeToReplace = folder.treeUri
                                                        changeFolderLauncher.launch(null)
                                                    }
                                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                            ) {
                                                Text(
                                                    text = "Re-select",
                                                    fontFamily = RobotoBoldFontFamily,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    color = palette.onAccent,
                                                    maxLines = 1
                                                )
                                            }
                                        } else {
                                            NeuPillButton(
                                                onClick = {
                                                    folderTreeToReplace = folder.treeUri
                                                    changeFolderLauncher.launch(null)
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Text(
                                                    text = "Change Folder",
                                                    fontFamily = RobotoBoldFontFamily,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 13.sp,
                                                    color = palette.text,
                                                    maxLines = 1
                                                )
                                            }
                                        }

                                        NeuPillButton(
                                            onClick = {
                                                pendingRestoreFile = null
                                                pendingRestoreFolder = folder
                                                restoreDestinationLauncher.launch(null)
                                            },
                                            enabled = folder.backedUpFilesCount > 0 && !restoreProgress.isRestoring,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("restore_folder_${folder.displayName}")
                                        ) {
                                            Icon(
                                                Icons.Default.Restore,
                                                contentDescription = null,
                                                tint = palette.accent,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = "Restore",
                                                fontFamily = RobotoBoldFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = palette.text,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (activeTracked.isNotEmpty()) {
                            item(key = "tracked_files_header") {
                                Text(
                                    text = "Tracked Files (${activeTracked.size})",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = palette.mutedText,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            itemsIndexed(activeTracked.take(150), key = { _, f -> "trk_${f.sourceUri}" }) { _, item ->
                                TrackedBackupFileRow(
                                    item = item,
                                    onRestore = {
                                        pendingRestoreFolder = null
                                        pendingRestoreFile = item
                                        restoreDestinationLauncher.launch(null)
                                    },
                                    onRetry = onRetryFailed
                                )
                            }
                        }
                    }
                }

                BackupDashboardTab.QUEUE -> {
                    val queueItems = trackedFiles.filter {
                        it.status == BackupFileStatus.QUEUED.name ||
                            it.status == BackupFileStatus.UPLOADING.name ||
                            it.status == BackupFileStatus.MODIFIED.name ||
                            it.status == BackupFileStatus.FAILED.name
                    }
                    if (queueItems.isEmpty()) {
                        item(key = "empty_queue") {
                            EmptyCloudState(
                                title = "No Pending or Failed Backups",
                                subtitle = "All detected files are safely backed up to your Telegram storage channel.",
                                actionLabel = null,
                                onAction = {},
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp)
                            )
                        }
                    } else {
                        itemsIndexed(queueItems, key = { _, f -> "q_${f.sourceUri}" }) { _, item ->
                            TrackedBackupFileRow(
                                item = item,
                                onRestore = {},
                                onRetry = onRetryFailed
                            )
                        }
                    }
                }

                BackupDashboardTab.HISTORY -> {
                    if (backupHistory.isEmpty()) {
                        item(key = "empty_history") {
                            EmptyCloudState(
                                title = "No Backup History Yet",
                                subtitle = "Uploads, renames, integrity checks, and restores will appear here.",
                                actionLabel = null,
                                onAction = {},
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp)
                            )
                        }
                    } else {
                        itemsIndexed(backupHistory, key = { _, h -> h.historyId }) { _, entry ->
                            val isFailed = entry.status == "FAILED"
                            NeuCard(
                                cornerRadius = TeleVaultTheme.Radii.Card,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    NeuIconWell(size = 44.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                        Icon(
                                            imageVector = historyEventIcon(entry.eventType),
                                            contentDescription = null,
                                            tint = if (isFailed) palette.errorTint else palette.accent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.eventType.replace('_', ' ')} • ${entry.fileName}",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 14.sp,
                                            color = palette.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${entry.relativePath} • ${dateFormatter.format(Date(entry.timestamp))}",
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                            color = palette.mutedText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = entry.detail,
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = if (isFailed) palette.errorTint else palette.mutedText,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (editingGlobalExclusions) {
        ExclusionPatternDialog(
            title = "Global Exclude Patterns",
            initialPatterns = settings.backupExcludePatterns,
            onDismiss = { editingGlobalExclusions = false },
            onSave = { updated ->
                onUpdateGlobalExclusions(updated)
                editingGlobalExclusions = false
            }
        )
    }

    editingFolderExclusions?.let { target ->
        ExclusionPatternDialog(
            title = "Exclude in ${target.displayName}",
            initialPatterns = target.excludePatterns,
            onDismiss = { editingFolderExclusions = null },
            onSave = { updated ->
                onUpdateFolderExclusions(target.treeUri, updated)
                editingFolderExclusions = null
            }
        )
    }
}

@Composable
private fun BackupStatTile(
    label: String,
    value: String,
    icon: ImageVector,
    tintOverride: Color? = null,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .neuPressed(
                shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell)
            )
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tintOverride ?: palette.accent,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column {
            Text(
                text = value,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = palette.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TrackedBackupFileRow(
    item: BackupTrackedFileEntity,
    onRestore: () -> Unit,
    onRetry: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    val isFailed = item.status == BackupFileStatus.FAILED.name
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            NeuIconWell(size = 44.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                Icon(
                    imageVector = fileTypeIcon(item.mimeType),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.fileName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${item.relativePath} • ${HashUtils.formatBytes(item.fileSize)}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val detail = item.lastError?.takeIf { isFailed }
                    ?: item.status.replace('_', ' ')
                Text(
                    text = detail,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isFailed) palette.errorTint else palette.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            when (item.status) {
                BackupFileStatus.BACKED_UP.name -> {
                    if (item.cloudFileInternalId != null) {
                        IconButton(
                            onClick = onRestore,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                Icons.Default.Restore,
                                contentDescription = "Restore file",
                                tint = palette.accent
                            )
                        }
                    }
                }
                BackupFileStatus.FAILED.name -> {
                    IconButton(
                        onClick = onRetry,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            Icons.Default.Refresh,
                            contentDescription = "Retry upload",
                            tint = palette.accent
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ExclusionPatternDialog(
    title: String,
    initialPatterns: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    val palette = TeleVaultTheme.colors
    var value by remember { mutableStateOf(initialPatterns) }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        Text(
            text = "Comma-separated globs to skip (hidden files and all formats are backed up unless listed here). Examples: *.tmp, .Trash*, cache/*",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = palette.mutedText
        )
        Spacer(Modifier.height(10.dp))
        NeuTextField(
            value = value,
            onValueChange = { value = it },
            placeholder = "*.tmp, *.bak"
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
                onClick = { onSave(value) },
                isAccent = true,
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

private fun historyEventIcon(eventType: String): ImageVector {
    return when (eventType) {
        BackupEventType.UPLOADED.name,
        BackupEventType.MODIFIED.name -> Icons.Default.CloudDone
        BackupEventType.RESTORED.name -> Icons.Default.Restore
        BackupEventType.FAILED.name -> Icons.Default.ErrorOutline
        else -> Icons.Default.History
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFE6EBF2)
@Composable
fun BackupDashboardPreview() {
    val now = System.currentTimeMillis()
    val sampleFolder = BackupFolderConfigEntity(
        treeUri = "content://com.android.externalstorage.documents/tree/primary%3ADocuments",
        displayName = "Documents",
        rootFolderId = "root-1",
        totalFilesDetected = 148,
        backedUpFilesCount = 145,
        totalBackedUpBytes = 1_450_000_000L,
        excludePatterns = "*.tmp"
    )
    val sampleTracked = listOf(
        BackupTrackedFileEntity(
            sourceUri = "content://doc/1",
            treeUri = sampleFolder.treeUri,
            relativePath = "Documents/University/Notes.pdf",
            fileName = "Notes.pdf",
            mimeType = "application/pdf",
            fileSize = 3_420_000L,
            lastModified = now,
            sha256Hash = "abc123",
            cloudFileInternalId = "cf-1",
            telegramMessageId = 901L,
            status = BackupFileStatus.BACKED_UP.name
        ),
        BackupTrackedFileEntity(
            sourceUri = "content://doc/2",
            treeUri = sampleFolder.treeUri,
            relativePath = "Documents/Media/Clip_4K.mp4",
            fileName = "Clip_4K.mp4",
            mimeType = "video/mp4",
            fileSize = 248_000_000L,
            lastModified = now,
            sha256Hash = "def456",
            status = BackupFileStatus.QUEUED.name
        )
    )
    val sampleHistory = listOf(
        BackupHistoryEntity(
            historyId = "h1",
            eventType = BackupEventType.UPLOADED.name,
            fileName = "Notes.pdf",
            relativePath = "Documents/University/Notes.pdf",
            fileSize = 3_420_000L,
            status = "SUCCESS",
            detail = "Verified 3.3 MB • SHA-256 abc123..."
        )
    )

    TeleVaultTheme(themePreference = com.example.ui.theme.ThemePreference.SOFT_LIGHT) {
        BackupDashboardScreen(
            settings = AppSettings(
                autoBackupEnabled = true,
                wifiOnlyBackup = true,
                lastBackupTimestamp = now
            ),
            backupFolders = listOf(sampleFolder),
            trackedFiles = sampleTracked,
            pendingUploads = emptyList(),
            backupHistory = sampleHistory,
            scanProgress = BackupScanProgress(),
            restoreProgress = RestoreProgressState(),
            onBack = {},
            onSetAutoBackup = {},
            onSetWifiOnly = {},
            onPauseBackup = {},
            onResumeBackup = {},
            onBackupNow = {},
            onRetryFailed = {},
            onAddFolder = {},
            onRemoveFolder = {},
            onUpdateFolderExclusions = { _, _ -> },
            onUpdateGlobalExclusions = {},
            onRestoreFolder = { _, _ -> },
            onRestoreFile = { _, _ -> }
        )
    }
}
