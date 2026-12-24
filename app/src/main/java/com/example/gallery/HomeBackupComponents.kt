package com.example.gallery

import android.Manifest
import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileCopy
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DoubleArrow
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.backup.BackupScanProgress
import com.example.backup.DeviceDuplicateScanState
import com.example.backup.FreeSpaceCandidate
import com.example.backup.FreeSpaceSummary
import com.example.core.prefs.AppSettings
import com.example.core.util.HashUtils
import com.example.database.BackupFileStatus
import com.example.database.BackupFolderConfigEntity
import com.example.database.BackupTrackedFileEntity
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuSwitch
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

@Composable
fun HomeDashboardContent(
    allFiles: List<CloudFileEntity>,
    foldersCount: Int = 0,
    vaultFilesCount: Int,
    isVaultUnlocked: Boolean,
    pendingUploads: List<PendingUploadEntity>,
    trackedBackupFiles: List<BackupTrackedFileEntity>,
    backupFolders: List<BackupFolderConfigEntity>,
    revokedFolderUris: Set<String>,
    deviceAlbums: List<DeviceMediaAlbum>,
    galleryPermissionState: GalleryPermissionState,
    backupScanProgress: BackupScanProgress,
    freeSpaceSummary: FreeSpaceSummary,
    settings: AppSettings,
    profileInitials: String,
    profilePhotoPath: String? = null,
    @Suppress("UNUSED_PARAMETER") isDarkTheme: Boolean,
    onMenuClick: () -> Unit,
    onSearchClick: () -> Unit,
    onProfileClick: () -> Unit,
    onOpenMyFiles: () -> Unit = {},
    onOpenVault: () -> Unit,
    onOpenStorage: () -> Unit = {},
    onOpenBackupDashboard: () -> Unit,
    onSetAutoBackup: (Boolean) -> Unit,
    onOpenFoldersSheet: () -> Unit,
    onFreeSpaceMediaStoreDeleted: (Int, Long) -> Unit,
    onFreeSpaceSafDelete: (List<FreeSpaceCandidate.SafDocument>) -> Unit,
    onNotifyUser: (String) -> Unit,
    modifier: Modifier = Modifier,
    duplicateScanState: DeviceDuplicateScanState = DeviceDuplicateScanState(),
    onOpenDuplicates: () -> Unit = onOpenStorage,
    onOpenStorageCategory: (HomeStorageCategory) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = TeleVaultTheme.colors

    val chartData = remember(allFiles) {
        HomeStorageChartCalculator.compute(allFiles)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ ->
        onSetAutoBackup(true)
    }

    var pendingFreeSpaceSummary by remember { mutableStateOf<FreeSpaceSummary?>(null) }

    val mediaDeleteSenderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        val snapshot = pendingFreeSpaceSummary
        if (result.resultCode == Activity.RESULT_OK && snapshot != null) {
            val mediaCount = snapshot.mediaStoreCount
            val mediaBytes = snapshot.candidates
                .filterIsInstance<FreeSpaceCandidate.MediaStoreItem>()
                .sumOf { it.sizeBytes }
            val safDocs = snapshot.safDocuments
            if (safDocs.isNotEmpty()) {
                onFreeSpaceSafDelete(safDocs)
            }
            if (mediaCount > 0) {
                onFreeSpaceMediaStoreDeleted(mediaCount, mediaBytes)
            }
        } else if (result.resultCode != Activity.RESULT_OK) {
            onNotifyUser("Free up space cancelled. No local files deleted.")
        }
        pendingFreeSpaceSummary = null
    }

    val launchFreeSpaceDeletion: (FreeSpaceSummary) -> Unit = { summary ->
        val mediaUris = summary.mediaStoreUris
        val safDocs = summary.safDocuments
        if (mediaUris.isNotEmpty()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                pendingFreeSpaceSummary = summary
                runCatching {
                    val pi = MediaStore.createDeleteRequest(context.contentResolver, mediaUris)
                    mediaDeleteSenderLauncher.launch(
                        IntentSenderRequest.Builder(pi.intentSender).build()
                    )
                }.onFailure { err ->
                    pendingFreeSpaceSummary = null
                    onNotifyUser(err.message ?: "Unable to request media deletion permission")
                }
            } else {
                scope.launch {
                    var deletedCount = 0
                    var freedBytes = 0L
                    val mediaCandidates = summary.candidates.filterIsInstance<FreeSpaceCandidate.MediaStoreItem>()
                    var recoverableRequest: RecoverableSecurityException? = null
                    withContext(Dispatchers.IO) {
                        for (item in mediaCandidates) {
                            try {
                                val rows = context.contentResolver.delete(item.uri, null, null)
                                if (rows > 0) {
                                    deletedCount++
                                    freedBytes += item.sizeBytes
                                }
                            } catch (se: SecurityException) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && se is RecoverableSecurityException) {
                                    recoverableRequest = se
                                    break
                                }
                            }
                        }
                    }
                    if (safDocs.isNotEmpty()) {
                        onFreeSpaceSafDelete(safDocs)
                    }
                    if (deletedCount > 0) {
                        onFreeSpaceMediaStoreDeleted(deletedCount, freedBytes)
                    } else if (recoverableRequest != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        pendingFreeSpaceSummary = summary
                        mediaDeleteSenderLauncher.launch(
                            IntentSenderRequest.Builder(recoverableRequest.userAction.actionIntent.intentSender).build()
                        )
                    }
                }
            }
        } else if (safDocs.isNotEmpty()) {
            onFreeSpaceSafDelete(safDocs)
        }
    }

    val selectedMediaCount = remember(deviceAlbums, settings.selectedMediaBucketIds) {
        if (deviceAlbums.isEmpty()) settings.selectedMediaBucketIds.size
        else deviceAlbums.count { it.bucketId in settings.selectedMediaBucketIds }
    }
    val selectedCustomCount = backupFolders.size
    val totalSelectedFolders = selectedMediaCount + selectedCustomCount

    val autoBackupSubtitle = remember(
        settings.autoBackupEnabled,
        settings.backupPaused,
        settings.wifiOnlyBackup,
        backupScanProgress,
        pendingUploads,
        trackedBackupFiles
    ) {
        val failedCount = trackedBackupFiles.count { it.status == BackupFileStatus.FAILED.name }
        val activePendingCount = pendingUploads.count {
            it.status == "PENDING" || it.status == "UPLOADING"
        }
        when {
            backupScanProgress.isScanning -> {
                val folderLabel = backupScanProgress.currentFolderName.ifBlank { "folders" }
                "Scanning $folderLabel..."
            }
            activePendingCount > 0 -> "Uploading $activePendingCount queued file(s)..."
            failedCount > 0 -> "$failedCount file(s) need retry • Tap to inspect"
            settings.backupPaused -> "Paused • Tap to resume"
            settings.autoBackupEnabled && settings.wifiOnlyBackup -> "On • Wi-Fi only"
            settings.autoBackupEnabled -> "On • Wi-Fi & mobile data"
            else -> "Off • Auto upload new & changed files"
        }
    }
    val hasBackupError = remember(trackedBackupFiles) {
        trackedBackupFiles.any { it.status == BackupFileStatus.FAILED.name }
    }

    val foldersSubtitle = remember(
        selectedMediaCount,
        selectedCustomCount,
        revokedFolderUris,
        galleryPermissionState
    ) {
        when {
            revokedFolderUris.isNotEmpty() ->
                "${revokedFolderUris.size} folder permission(s) revoked • Tap to fix"
            galleryPermissionState == GalleryPermissionState.PARTIAL_GRANTED && totalSelectedFolders > 0 ->
                "$totalSelectedFolders selected • Partial photo access"
            totalSelectedFolders == 0 ->
                "Choose device media & custom folders"
            selectedMediaCount > 0 && selectedCustomCount > 0 ->
                "$selectedMediaCount media, $selectedCustomCount custom folder(s)"
            selectedMediaCount > 0 ->
                "$selectedMediaCount media ${if (selectedMediaCount == 1) "folder" else "folders"} selected"
            else ->
                "$selectedCustomCount custom ${if (selectedCustomCount == 1) "folder" else "folders"} selected"
        }
    }

    val myFilesSubtitle = remember(chartData.totalFiles, foldersCount) {
        val fileLabel = "${chartData.totalFiles} ${if (chartData.totalFiles == 1) "file" else "files"}"
        val folderLabel = "$foldersCount ${if (foldersCount == 1) "folder" else "folders"}"
        "$fileLabel • $folderLabel"
    }

    var showFreeSpaceConfirm by remember { mutableStateOf(false) }
    val homeSession = rememberEntranceSession("home_dashboard")

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("home_dashboard_root")
    ) {
        NeuHeader(
            title = "Overview",
            isSubScreen = false,
            showLogo = true,
            onMenuOrBackClick = onMenuClick,
            onSearchClick = onSearchClick,
            avatarInitials = profileInitials,
            avatarPhotoPath = profilePhotoPath,
            onAvatarClick = onProfileClick,
            modifier = Modifier.teleVaultEnter(
                entranceKey = "home_header",
                offsetY = -TeleVaultMotion.HomeHeaderSlideDp,
                startAlpha = 0f,
                durationMs = TeleVaultMotion.ItemEnterMs,
                sessionTracker = homeSession
            )
        )

        val scrollState = rememberScrollState(0)
        LaunchedEffect(Unit) {
            scrollState.scrollTo(0)
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp)
        ) {
            // 1. 212dp Neumorphic Canvas Donut Chart + 2x2 raised pill legend
            HomeNeumorphicPieChart(
                data = chartData,
                onCategoryClick = onOpenStorageCategory
            )

            // 2. Side-by-side equal-height tiles: Private Vault & Duplicates
            Row(
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max)
            ) {
                HomeFeatureTile(
                    title = "Private Vault",
                    subtitle = if (isVaultUnlocked) {
                        "Unlocked • $vaultFilesCount items"
                    } else {
                        "Locked • AES-256"
                    },
                    icon = if (isVaultUnlocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                    onClick = onOpenVault,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .teleVaultEnter(
                            entranceKey = "home_tile_vault",
                            offsetY = TeleVaultMotion.HomeCardRiseDp,
                            startScale = TeleVaultMotion.HomeCardStartScale,
                            delayMs = TeleVaultMotion.staggerDelay(5, TeleVaultMotion.HomeCardStaggerMs, TeleVaultMotion.HomeCardStartDelayMs),
                            sessionTracker = homeSession
                        )
                        .testTag("home_tile_vault")
                )

                HomeFeatureTile(
                    title = "Duplicates",
                    subtitle = duplicateScanState.homeSubtitle,
                    icon = Icons.Outlined.FileCopy,
                    onClick = onOpenDuplicates,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .teleVaultEnter(
                            entranceKey = "home_tile_duplicates",
                            offsetY = TeleVaultMotion.HomeCardRiseDp,
                            startScale = TeleVaultMotion.HomeCardStartScale,
                            delayMs = TeleVaultMotion.staggerDelay(6, TeleVaultMotion.HomeCardStaggerMs, TeleVaultMotion.HomeCardStartDelayMs),
                            sessionTracker = homeSession
                        )
                        .testTag("home_tile_duplicates")
                )
            }

            // 4. Auto Backup card with neumorphic switch
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                onClick = onOpenBackupDashboard,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "home_auto_backup_row",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(7, TeleVaultMotion.HomeCardStaggerMs, TeleVaultMotion.HomeCardStartDelayMs),
                        sessionTracker = homeSession
                    )
                    .testTag("home_auto_backup_row")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                        Icon(
                            imageVector = if (settings.autoBackupEnabled) {
                                Icons.Outlined.CloudDone
                            } else {
                                Icons.Outlined.CloudUpload
                            },
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Auto Backup",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = autoBackupSubtitle,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (hasBackupError) colors.errorTint else colors.mutedText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    NeuSwitch(
                        checked = settings.autoBackupEnabled,
                        onCheckedChange = { checked ->
                            if (checked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!granted) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    return@NeuSwitch
                                }
                            }
                            onSetAutoBackup(checked)
                        },
                        contentDescription = "Toggle Auto Backup",
                        modifier = Modifier.testTag("home_auto_backup_switch")
                    )
                }
            }

            // 5. Backup Folders card
            NeuCard(
                cornerRadius = TeleVaultTheme.Radii.Card,
                onClick = onOpenFoldersSheet,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "home_backup_folders_row",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(8, TeleVaultMotion.HomeCardStaggerMs, TeleVaultMotion.HomeCardStartDelayMs),
                        sessionTracker = homeSession
                    )
                    .testTag("home_backup_folders_row")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = if (revokedFolderUris.isNotEmpty()) colors.errorTint else colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Backup Folders",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = foldersSubtitle,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = if (revokedFolderUris.isNotEmpty()) colors.errorTint else colors.mutedText,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = "Manage backup folders",
                        tint = colors.mutedText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }

            // 6. Swipe to free space pill track
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "home_free_space",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(9, TeleVaultMotion.HomeCardStaggerMs, TeleVaultMotion.HomeCardStartDelayMs),
                        sessionTracker = homeSession
                    )
            ) {
                SwipeToFreeSpaceControl(
                    summary = freeSpaceSummary,
                    onSwipeCompleted = {
                        if (freeSpaceSummary.fileCount > 0 && freeSpaceSummary.totalBytes > 0L) {
                            showFreeSpaceConfirm = true
                        } else {
                            onNotifyUser("No backed-up, unchanged local files eligible to remove.")
                        }
                    }
                )
            }

            Spacer(
                modifier = Modifier
                    .navigationBarsPadding()
                    .height(128.dp)
            )
        }
    }

    if (showFreeSpaceConfirm) {
        NeuDialog(
            onDismissRequest = { showFreeSpaceConfirm = false },
            title = "Free up ${HashUtils.formatBytes(freeSpaceSummary.totalBytes)}?"
        ) {
            Text(
                text = "${freeSpaceSummary.fileCount} verified backed-up local ${if (freeSpaceSummary.fileCount == 1) "file" else "files"} will be deleted from this phone.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = colors.text
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Your Telegram cloud backups will NOT be deleted and remain safely accessible in TeleVault.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Spacer(modifier = Modifier.height(18.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showFreeSpaceConfirm = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "Cancel",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                NeuPillButton(
                    onClick = {
                        showFreeSpaceConfirm = false
                        launchFreeSpaceDeletion(freeSpaceSummary)
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("confirm_free_space_button")
                ) {
                    Text(
                        text = "Free Space",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        color = colors.onAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeFeatureTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        onClick = onClick,
        contentPadding = PaddingValues(16.dp),
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .sizeIn(minHeight = 104.dp)
        ) {
            NeuIconWell(size = 44.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = colors.accent,
                    modifier = Modifier.size(21.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun SwipeToFreeSpaceControl(
    summary: FreeSpaceSummary,
    onSwipeCompleted: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val dragOffset = remember { Animatable(0f) }
    var dragTriggered by remember { mutableStateOf(false) }

    val hasSpaceToFree = summary.fileCount > 0 && summary.totalBytes > 0L
    val labelText = if (hasSpaceToFree) {
        "Swipe to free ${HashUtils.formatBytes(summary.totalBytes)}"
    } else {
        "No backed-up files to free"
    }
    val subText = if (hasSpaceToFree) {
        "${summary.fileCount} ${if (summary.fileCount == 1) "file" else "files"} safe on Telegram"
    } else {
        "Back up files first to free local storage"
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(60.dp)
            .neuPressed(
                shape = CircleShape,
                fillColor = colors.surface,
                shadowOffset = TeleVaultTheme.Shadows.PressedOffset,
                blurRadius = TeleVaultTheme.Shadows.PressedBlur
            )
            .testTag("home_swipe_free_space")
    ) {
        BoxWithConstraints(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
        ) {
            val handleDiameterPx = with(density) { 50.dp.toPx() }
            val trackWidthPx = with(density) { maxWidth.toPx() }
            val maxDragPx = (trackWidthPx - handleDiameterPx).coerceAtLeast(1f)
            var currentFraction by remember { mutableFloatStateOf(0f) }
            currentFraction = (dragOffset.value / maxDragPx).coerceIn(0f, 1f)

            if (hasSpaceToFree) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(
                            fraction = ((dragOffset.value + handleDiameterPx) / trackWidthPx).coerceIn(0f, 1f)
                        )
                        .height(50.dp)
                        .clip(CircleShape)
                        .background(colors.accent.copy(alpha = 0.12f + 0.18f * currentFraction))
                )
            }

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 56.dp, end = 20.dp)
            ) {
                Text(
                    text = labelText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = if (hasSpaceToFree) colors.text else colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset { IntOffset(if (hasSpaceToFree) dragOffset.value.roundToInt() else 0, 0) }
                    .size(50.dp)
                    .neuRaised(
                        shape = CircleShape,
                        fillColor = if (hasSpaceToFree) colors.accent else colors.surface,
                        shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                        blurRadius = TeleVaultTheme.Shadows.RaisedBlur,
                        allowWhenNested = true
                    )
                    .clip(CircleShape)
                    .then(
                        if (hasSpaceToFree) {
                            Modifier.pointerInput(hasSpaceToFree, maxDragPx) {
                                detectHorizontalDragGestures(
                                    onDragStart = { dragTriggered = false },
                                    onDragEnd = {
                                        if (!dragTriggered) {
                                            scope.launch {
                                                dragOffset.animateTo(
                                                    targetValue = 0f,
                                                    animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                                )
                                            }
                                        }
                                    },
                                    onDragCancel = {
                                        scope.launch {
                                            dragOffset.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    val next = (dragOffset.value + dragAmount).coerceIn(0f, maxDragPx)
                                    scope.launch {
                                        dragOffset.snapTo(next)
                                    }
                                    if (!dragTriggered && next >= maxDragPx * 0.72f) {
                                        dragTriggered = true
                                        onSwipeCompleted()
                                        scope.launch {
                                            dragOffset.animateTo(
                                                targetValue = 0f,
                                                animationSpec = spring(stiffness = Spring.StiffnessMedium)
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.DoubleArrow,
                    contentDescription = if (hasSpaceToFree) "Swipe to free space" else "Free space unavailable",
                    tint = if (hasSpaceToFree) colors.onAccent else colors.mutedText.copy(alpha = 0.55f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupFoldersManagerSheet(
    settings: AppSettings,
    deviceAlbums: List<DeviceMediaAlbum>,
    backupFolders: List<BackupFolderConfigEntity>,
    revokedFolderUris: Set<String>,
    trackedBackupFiles: List<BackupTrackedFileEntity>,
    galleryPermissionState: GalleryPermissionState,
    @Suppress("UNUSED_PARAMETER") isDarkTheme: Boolean,
    onToggleMediaBucket: (String, Boolean) -> Unit,
    onAddSafFolder: (Uri) -> Unit,
    onRemoveSafFolder: (String) -> Unit,
    onRefreshGallery: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val colors = TeleVaultTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val galleryPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        onRefreshGallery()
    }

    val addFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onAddSafFolder(uri)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.background,
        modifier = Modifier.testTag("backup_folders_manager_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .padding(horizontal = 20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Backup Folders",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp,
                        color = colors.text
                    )
                    Text(
                        text = "Only selected folders are backed up automatically",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = colors.mutedText
                    )
                }
                NeuCircleButton(
                    onClick = onDismiss,
                    contentDescription = "Close",
                    size = 48.dp
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = colors.mutedText,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (galleryPermissionState != GalleryPermissionState.FULL_GRANTED) {
                NeuCard(
                    cornerRadius = TeleVaultTheme.Radii.Card,
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NeuIconWell(size = 40.dp, cornerRadius = 12.dp) {
                            Icon(
                                imageVector = Icons.Outlined.WarningAmber,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (galleryPermissionState == GalleryPermissionState.PARTIAL_GRANTED) {
                                    "Partial photo access enabled"
                                } else {
                                    "Media permission required"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.text
                            )
                            Text(
                                text = if (galleryPermissionState == GalleryPermissionState.PARTIAL_GRANTED) {
                                    "Allow full access to see all MediaStore folders."
                                } else {
                                    "Grant permission to pick Camera, Screenshots, and more."
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = colors.mutedText
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        NeuPillButton(
                            onClick = {
                                if (galleryPermissionState == GalleryPermissionState.PARTIAL_GRANTED) {
                                    GalleryPermissionHelper.openAppSettings(context)
                                } else {
                                    galleryPermissionLauncher.launch(
                                        GalleryPermissionHelper.requiredGalleryPermissions()
                                    )
                                }
                            },
                            isAccent = true,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = if (galleryPermissionState == GalleryPermissionState.PARTIAL_GRANTED) {
                                    "Allow All"
                                } else {
                                    "Grant"
                                },
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.onAccent
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
            }

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 4.dp),
                modifier = Modifier.weight(1f, fill = false)
            ) {
                item(key = "header_media_folders") {
                    Text(
                        text = "Media Folders",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = colors.accent,
                        modifier = Modifier.padding(vertical = 2.dp)
                    )
                }

                if (deviceAlbums.isEmpty()) {
                    item(key = "empty_media_folders") {
                        Text(
                            text = "No device media folders visible yet.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.mutedText,
                            modifier = Modifier.padding(vertical = 6.dp)
                        )
                    }
                } else {
                    items(items = deviceAlbums, key = { "album_${it.bucketId}" }) { album ->
                        val checked = album.bucketId in settings.selectedMediaBucketIds
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            pressed = checked,
                            onClick = { onToggleMediaBucket(album.bucketId, !checked) },
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("media_bucket_row_${album.bucketId}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                CoverThumb(
                                    model = ImageRequest.Builder(context)
                                        .data(album.coverItem.contentUri())
                                        .size(160, 160)
                                        .crossfade(false)
                                        .build(),
                                    cacheKey = "${album.bucketId}_${album.coverItem.uniqueKey}",
                                    contentDescription = album.bucketName,
                                    outerRadius = TeleVaultTheme.Radii.Thumbnail,
                                    gap = 2.dp,
                                    showShadow = true,
                                    modifier = Modifier.size(46.dp)
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = album.bucketName,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = colors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${album.itemCount} ${if (album.itemCount == 1) "item" else "items"}",
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = colors.mutedText
                                    )
                                }
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { onToggleMediaBucket(album.bucketId, it) },
                                    colors = CheckboxDefaults.colors(
                                        checkedColor = colors.accent,
                                        uncheckedColor = colors.mutedText,
                                        checkmarkColor = colors.onAccent
                                    )
                                )
                            }
                        }
                    }
                }

                item(key = "header_custom_folders") {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Other Folders",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.accent
                        )
                        NeuPillButton(
                            onClick = { addFolderLauncher.launch(null) },
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("add_other_backup_folder_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "Add folder",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = colors.accent
                            )
                        }
                    }
                }

                if (backupFolders.isEmpty()) {
                    item(key = "empty_custom_folders") {
                        Text(
                            text = "Tap \"Add folder\" to include documents, downloads, or SD card subfolders.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.mutedText,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }
                } else {
                    items(items = backupFolders, key = { "saf_${it.treeUri}" }) { folder ->
                        val isRevoked = folder.treeUri in revokedFolderUris
                        val backedUpCount = trackedBackupFiles.count {
                            it.treeUri == folder.treeUri && it.status == BackupFileStatus.BACKED_UP.name
                        }
                        NeuCard(
                            cornerRadius = TeleVaultTheme.Radii.Card,
                            contentPadding = PaddingValues(16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("saf_folder_row_${folder.displayName}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                NeuIconWell(size = 42.dp, cornerRadius = 12.dp) {
                                    Icon(
                                        imageVector = if (isRevoked) Icons.Outlined.WarningAmber else Icons.Outlined.Folder,
                                        contentDescription = null,
                                        tint = if (isRevoked) colors.errorTint else colors.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.displayName,
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = colors.text,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isRevoked) {
                                            "Permission revoked • Tap Add folder to re-grant"
                                        } else {
                                            "$backedUpCount backed-up file(s)"
                                        },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (isRevoked) colors.errorTint else colors.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveSafFolder(folder.treeUri) },
                                    modifier = Modifier.testTag("remove_saf_folder_${folder.displayName}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.DeleteOutline,
                                        contentDescription = "Remove ${folder.displayName}",
                                        tint = colors.errorTint
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            NeuPillButton(
                onClick = onDismiss,
                isAccent = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_backup_folders_button")
            ) {
                Text(
                    text = "Done",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    color = colors.onAccent
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}
