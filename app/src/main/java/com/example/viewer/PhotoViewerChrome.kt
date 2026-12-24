package com.example.viewer

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.storage.MediaTransferKind
import com.example.storage.MediaTransferState
import com.example.storage.MediaTransferStatus
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme

@Composable
internal fun ViewerFlatChromeSurface(
    modifier: Modifier = Modifier,
    shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
    content: @Composable () -> Unit
) {
    val palette = TeleVaultTheme.colors
    val fillColor = palette.surface.copy(alpha = 0.92f)
    Box(
        modifier = modifier
            .clip(shape)
            .background(fillColor)
    ) {
        content()
    }
}

@Composable
fun PhotoViewerTopChrome(
    item: MediaItemEntity,
    positionIndex: Int,
    totalCount: Int,
    transferState: MediaTransferState?,
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenInfo: () -> Unit,
    onToggleSlideshow: () -> Unit,
    isSlideshowActive: Boolean,
    onRename: () -> Unit,
    onSetWallpaper: () -> Unit,
    onOpenWith: () -> Unit,
    onAddToAlbum: () -> Unit,
    onHideInVault: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        ViewerFlatChromeSurface(
            shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("photo_viewer_back")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = palette.textPrimary
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.displayName,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val dateStr = remember(item.dateTaken) {
                        PhotoViewerMetadataExtractor.formatDateTimeLabel(item.dateTaken)
                    }
                    if (dateStr.isNotBlank()) {
                        Text(
                            text = dateStr,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val favTint by animateColorAsState(
                    targetValue = if (item.favorite) palette.errorTint else palette.textPrimary,
                    animationSpec = tween(TeleVaultTheme.FadeDurationMs),
                    label = "favoriteTint"
                )
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("photo_viewer_favorite")
                ) {
                    Icon(
                        imageVector = if (item.favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                        contentDescription = if (item.favorite) "Remove favorite" else "Add to favorites",
                        tint = favTint
                    )
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("photo_viewer_menu")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More actions",
                            tint = palette.textPrimary
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(palette.surfaceElevated)
                    ) {
                        DropdownMenuItem(
                            text = { Text("Info", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onOpenInfo() }
                        )
                        DropdownMenuItem(
                            text = { Text(if (isSlideshowActive) "Stop slideshow" else "Slideshow", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onToggleSlideshow() }
                        )
                        DropdownMenuItem(
                            text = { Text("Rename", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onRename() }
                        )
                        DropdownMenuItem(
                            text = { Text("Set as wallpaper", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onSetWallpaper() }
                        )
                        DropdownMenuItem(
                            text = { Text("Open with", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onOpenWith() }
                        )
                        DropdownMenuItem(
                            text = { Text("Add to album", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onAddToAlbum() }
                        )
                        DropdownMenuItem(
                            text = { Text("Hide in Private Vault", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.textPrimary) },
                            onClick = { menuExpanded = false; onHideInVault() }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.errorTint) },
                            onClick = { menuExpanded = false; onDelete() }
                        )
                    }
                }
            }
        }

        // Top-left Live Room Backup Status Chip & Top-right Position Chip
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BackupStatusGlassChip(item = item)

                if (transferState != null &&
                    transferState.kind == MediaTransferKind.DOWNLOAD_TO_GALLERY &&
                    transferState.status == MediaTransferStatus.RUNNING
                ) {
                    ViewerFlatChromeSurface(
                        shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                        modifier = Modifier.clickable(onClick = onCancelDownload)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            CircularProgressIndicator(
                                progress = { (transferState.progressPercent / 100f).coerceIn(0.05f, 1f) },
                                strokeWidth = 2.dp,
                                color = palette.accent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = "Downloading ${transferState.progressPercent}% • Cancel",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = palette.textPrimary
                            )
                        }
                    }
                }
            }

            if (totalCount > 0) {
                ViewerFlatChromeSurface(
                    shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                    modifier = Modifier.testTag("photo_viewer_position_chip")
                ) {
                    Text(
                        text = "${positionIndex + 1} / $totalCount",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.textPrimary,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BackupStatusGlassChip(item: MediaItemEntity) {
    val palette = TeleVaultTheme.colors
    val backupState = item.parsedBackupState
    val label = when (backupState) {
        MediaBackupState.NOT_BACKED_UP -> "Not backed up"
        MediaBackupState.UPLOADING -> "Uploading ${item.uploadProgress}%"
        MediaBackupState.BACKED_UP -> "Backed up"
        MediaBackupState.FAILED -> "Backup failed"
    }
    ViewerFlatChromeSurface(
        shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
        modifier = Modifier.testTag("photo_viewer_backup_chip")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        ) {
            when (backupState) {
                MediaBackupState.UPLOADING -> {
                    CircularProgressIndicator(
                        progress = { (item.uploadProgress / 100f).coerceIn(0.08f, 1f) },
                        color = palette.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(13.dp)
                    )
                }
                MediaBackupState.BACKED_UP -> {
                    Icon(
                        imageVector = Icons.Outlined.CloudDone,
                        contentDescription = "Backed up",
                        tint = palette.accent,
                        modifier = Modifier.size(15.dp)
                    )
                }
                MediaBackupState.FAILED -> {
                    Icon(
                        imageVector = Icons.Outlined.ErrorOutline,
                        contentDescription = "Backup failed",
                        tint = palette.errorTint,
                        modifier = Modifier.size(15.dp)
                    )
                }
                MediaBackupState.NOT_BACKED_UP -> {
                    Icon(
                        imageVector = Icons.Outlined.CloudOff,
                        contentDescription = "Not backed up",
                        tint = palette.textSecondary,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = if (backupState == MediaBackupState.FAILED) palette.errorTint else palette.textPrimary
            )
        }
    }
}

@Composable
fun PhotoViewerBottomChrome(
    activeItem: MediaItemEntity,
    isInlineRotating: Boolean,
    inlineRotationDeg: Int,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onBackup: () -> Unit,
    onRotate: () -> Unit,
    onCrop: () -> Unit,
    onRotateStepCw: () -> Unit,
    onCancelRotate: () -> Unit,
    onSaveRotate: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        if (isInlineRotating) {
            ViewerFlatChromeSurface(
                shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    PhotoPillAction(
                        icon = Icons.Default.Close,
                        label = "Cancel",
                        onClick = onCancelRotate,
                        testTag = "rotate_cancel_button"
                    )
                    PhotoPillAction(
                        icon = Icons.AutoMirrored.Filled.RotateRight,
                        label = "Rotate (${inlineRotationDeg % 360}°)",
                        onClick = onRotateStepCw,
                        testTag = "rotate_step_button"
                    )
                    PhotoAccentCircleAction(
                        icon = Icons.Default.Check,
                        label = "Save",
                        onClick = onSaveRotate,
                        testTag = "rotate_save_button"
                    )
                }
            }
        } else {
            val isBackedUp = activeItem.parsedBackupState == MediaBackupState.BACKED_UP
            ViewerFlatChromeSurface(
                shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("photo_viewer_bottom_pill")
            ) {
                Row(
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    PhotoPillAction(
                        icon = Icons.Outlined.Share,
                        label = "Share",
                        onClick = onShare,
                        testTag = "photo_action_share"
                    )
                    PhotoPillAction(
                        icon = Icons.Outlined.Download,
                        label = "Download",
                        onClick = onDownload,
                        testTag = "photo_action_download"
                    )
                    PhotoAccentCircleAction(
                        icon = if (isBackedUp) Icons.Outlined.CloudDone else Icons.Outlined.CloudUpload,
                        label = if (isBackedUp) "Backed up" else "Backup",
                        onClick = onBackup,
                        testTag = "photo_action_backup"
                    )
                    PhotoPillAction(
                        icon = Icons.AutoMirrored.Filled.RotateRight,
                        label = "Rotate",
                        onClick = onRotate,
                        testTag = "photo_action_rotate"
                    )
                    PhotoPillAction(
                        icon = Icons.Outlined.Crop,
                        label = "Crop",
                        onClick = onCrop,
                        testTag = "photo_action_crop"
                    )
                }
            }
        }
    }
}

@Composable
private fun PhotoPillAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = TeleVaultTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .size(width = 60.dp, height = 50.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = palette.textPrimary,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = TeleVaultTheme.ActionLabelStyle,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun PhotoAccentCircleAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = TeleVaultTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .size(width = 64.dp, height = 52.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .testTag(testTag)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(palette.accent, CircleShape)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = palette.onAccent,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            style = TeleVaultTheme.ActionLabelStyle,
            color = palette.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
