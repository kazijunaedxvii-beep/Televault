package com.example.viewer

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Brightness6
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.HashUtils
import com.example.database.MediaBackupState
import com.example.database.MediaItemEntity
import com.example.storage.MediaTransferKind
import com.example.storage.MediaTransferState
import com.example.storage.MediaTransferStatus
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuRaised
import kotlin.math.roundToInt

@Composable
fun VideoPlayerTopBar(
    item: MediaItemEntity,
    statusBadgeText: String,
    isCloudStream: Boolean,
    playbackSpeed: Float,
    qualityLabel: String,
    showQualitySelector: Boolean,
    hasActiveSubtitles: Boolean,
    transferState: MediaTransferState?,
    autoplayNext: Boolean,
    hasPlaylistMultiple: Boolean,
    onBack: () -> Unit,
    onOpenSpeedMenu: () -> Unit,
    onOpenQualityMenu: () -> Unit,
    onOpenSubtitleMenu: () -> Unit,
    onShare: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onBackup: () -> Unit,
    onOpenInfo: () -> Unit,
    onOpenDelete: () -> Unit,
    onPlayAudioInBackground: () -> Unit,
    onToggleAutoplayNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val isDownloading = transferState?.kind == MediaTransferKind.DOWNLOAD_TO_GALLERY &&
        transferState.status == MediaTransferStatus.RUNNING

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        GlassSurface(
            shape = CircleShape,
            modifier = Modifier.size(48.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = palette.textPrimary
                )
            }
        }

        GlassSurface(
            shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
            modifier = Modifier.weight(1f)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                Text(
                    text = item.displayName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val statusIcon = if (isCloudStream) Icons.Default.CloudUpload else Icons.Default.CloudDone
                    Icon(
                        imageVector = statusIcon,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = statusBadgeText,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Speed pill
        GlassCompactChipButton(
            label = VideoPlayerMath.formatSpeedLabel(playbackSpeed),
            icon = null,
            isActive = playbackSpeed != 1.0f,
            onClick = onOpenSpeedMenu,
            contentDescription = "Playback speed",
            testTag = "video_speed_button"
        )

        // Quality chip (only shown when multiple quality tracks exist)
        if (showQualitySelector) {
            GlassCompactChipButton(
                label = qualityLabel,
                icon = Icons.Default.HighQuality,
                isActive = qualityLabel != "Auto",
                onClick = onOpenQualityMenu,
                contentDescription = "Video quality",
                testTag = "video_quality_button"
            )
        }

        // CC Subtitles chip
        GlassSurface(
            shape = CircleShape,
            fillColor = if (hasActiveSubtitles) palette.accent else null,
            modifier = Modifier.size(48.dp)
        ) {
            IconButton(
                onClick = onOpenSubtitleMenu,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_subtitles_button")
            ) {
                Icon(
                    imageVector = Icons.Default.ClosedCaption,
                    contentDescription = "Subtitles",
                    tint = if (hasActiveSubtitles) palette.onAccent else palette.textPrimary
                )
            }
        }

        // Details chip
        GlassSurface(
            shape = CircleShape,
            modifier = Modifier.size(48.dp)
        ) {
            IconButton(
                onClick = onOpenInfo,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_details_button")
            ) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "Details",
                    tint = palette.textPrimary
                )
            }
        }

        // 3-dot Overflow Menu
        Box {
            GlassSurface(
                shape = CircleShape,
                modifier = Modifier.size(48.dp)
            ) {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("video_overflow_menu_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "More options",
                        tint = palette.textPrimary
                    )
                }
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = palette.surface
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            "Share",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onShare()
                    }
                )
                if (isDownloading) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Cancel Download (${transferState?.progressPercent ?: 0}%)",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.errorTint
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.Close, contentDescription = null, tint = palette.errorTint) },
                        onClick = {
                            menuExpanded = false
                            onCancelDownload()
                        }
                    )
                } else {
                    DropdownMenuItem(
                        text = {
                            Text(
                                "Download to Movies/TeleVault",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.Download, contentDescription = null, tint = palette.textPrimary) },
                        onClick = {
                            menuExpanded = false
                            onDownload()
                        }
                    )
                }
                if (item.parsedBackupState != MediaBackupState.BACKED_UP) {
                    val backupTitle = when (item.parsedBackupState) {
                        MediaBackupState.UPLOADING -> "Uploading (${item.uploadProgress}%)"
                        MediaBackupState.FAILED -> "Retry Backup"
                        MediaBackupState.NOT_BACKED_UP -> "Back up to Telegram"
                        MediaBackupState.BACKED_UP -> "Backed up"
                    }
                    DropdownMenuItem(
                        text = {
                            Text(
                                backupTitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                        },
                        leadingIcon = { Icon(Icons.Outlined.CloudUpload, contentDescription = null, tint = palette.accent) },
                        enabled = item.parsedBackupState != MediaBackupState.UPLOADING,
                        onClick = {
                            menuExpanded = false
                            onBackup()
                        }
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            "Play Audio in Background",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                    },
                    leadingIcon = { Icon(Icons.Default.Headphones, contentDescription = null, tint = palette.accent) },
                    onClick = {
                        menuExpanded = false
                        onPlayAudioInBackground()
                    }
                )
                if (hasPlaylistMultiple) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (autoplayNext) "Autoplay Next: On" else "Autoplay Next: Off",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.SkipNext, contentDescription = null, tint = palette.textPrimary) },
                        trailingIcon = {
                            if (autoplayNext) {
                                Icon(Icons.Default.Check, contentDescription = null, tint = palette.accent)
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleAutoplayNext()
                        }
                    )
                }
                DropdownMenuItem(
                    text = {
                        Text(
                            "Video Details",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null, tint = palette.textPrimary) },
                    onClick = {
                        menuExpanded = false
                        onOpenInfo()
                    }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            "Delete / Move to Trash",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = palette.errorTint
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null, tint = palette.errorTint) },
                    onClick = {
                        menuExpanded = false
                        onOpenDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun GlassCompactChipButton(
    label: String,
    icon: ImageVector?,
    isActive: Boolean,
    onClick: () -> Unit,
    contentDescription: String,
    testTag: String
) {
    val palette = TeleVaultTheme.colors
    GlassSurface(
        shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
        fillColor = if (isActive) palette.accent else null,
        pressed = isActive,
        modifier = Modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.PillCornerRadius))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .testTag(testTag)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    tint = if (isActive) palette.onAccent else palette.textPrimary,
                    modifier = Modifier.size(16.dp)
                )
            }
            Text(
                text = label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = TeleVaultTheme.ActionLabelSize,
                color = if (isActive) palette.onAccent else palette.textPrimary
            )
        }
    }
}

@Composable
fun VideoPlayerCenterControls(
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onRewind10s: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward10s: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = modifier
    ) {
        if (hasPrevious) {
            GlassSurface(
                shape = CircleShape,
                modifier = Modifier.size(48.dp)
            ) {
                IconButton(
                    onClick = onPrevious,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("video_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous video",
                        tint = palette.textPrimary
                    )
                }
            }
        }

        GlassSurface(
            shape = CircleShape,
            modifier = Modifier.size(52.dp)
        ) {
            IconButton(
                onClick = onRewind10s,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_rewind_10_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Replay10,
                    contentDescription = "Rewind 10 seconds",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        GlassSurface(
            shape = CircleShape,
            fillColor = palette.accent,
            modifier = Modifier.size(68.dp)
        ) {
            IconButton(
                onClick = onTogglePlayPause,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_play_pause_button")
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = palette.onAccent,
                        strokeWidth = 2.5.dp,
                        modifier = Modifier.size(28.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause" else "Play",
                        tint = palette.onAccent,
                        modifier = Modifier.size(34.dp)
                    )
                }
            }
        }

        GlassSurface(
            shape = CircleShape,
            modifier = Modifier.size(52.dp)
        ) {
            IconButton(
                onClick = onForward10s,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("video_forward_10_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Forward10,
                    contentDescription = "Forward 10 seconds",
                    tint = palette.textPrimary,
                    modifier = Modifier.size(28.dp)
                )
            }
        }

        if (hasNext) {
            GlassSurface(
                shape = CircleShape,
                modifier = Modifier.size(48.dp)
            ) {
                IconButton(
                    onClick = onNext,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("video_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next video",
                        tint = palette.textPrimary
                    )
                }
            }
        }
    }
}

@Composable
fun VideoPlayerBottomBar(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    isLocked: Boolean,
    isLooping: Boolean,
    isLandscapeLocked: Boolean,
    showPipButton: Boolean,
    scrubPreviewBitmap: Bitmap?,
    onScrubStart: () -> Unit,
    onScrubPreviewPosition: (Long) -> Unit,
    onScrubCommit: (Long) -> Unit,
    onToggleLock: () -> Unit,
    onToggleLoop: () -> Unit,
    onEnterPip: () -> Unit,
    onToggleFullscreenRotate: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color(0x99000000),
                        Color(0xE6000000)
                    )
                )
            )
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 10.dp)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 680.dp)
                .align(Alignment.CenterHorizontally)
        ) {
            TeleVaultVideoSeekBar(
                positionMs = positionMs,
                bufferedPositionMs = bufferedPositionMs,
                durationMs = durationMs,
                scrubPreviewBitmap = scrubPreviewBitmap,
                onScrubStart = onScrubStart,
                onScrubPreviewPosition = onScrubPreviewPosition,
                onScrubCommit = onScrubCommit,
                seekBarTestTag = "video_seek_bar",
                currentTimeTestTag = "video_current_time",
                remainingTimeTestTag = "video_remaining_time"
            )

            // Utility action row below the seek bar & timestamps
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.End,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    BottomUtilityIcon(
                        icon = if (isLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                        label = "Lock",
                        isActive = isLocked,
                        onClick = onToggleLock,
                        testTag = "video_lock_button"
                    )
                    BottomUtilityIcon(
                        icon = if (isLooping) Icons.Default.RepeatOne else Icons.Default.Repeat,
                        label = "Loop",
                        isActive = isLooping,
                        onClick = onToggleLoop,
                        testTag = "video_loop_button"
                    )
                    if (showPipButton) {
                        BottomUtilityIcon(
                            icon = Icons.Default.PictureInPictureAlt,
                            label = "PiP",
                            isActive = false,
                            onClick = onEnterPip,
                            testTag = "video_pip_button"
                        )
                    }
                    BottomUtilityIcon(
                        icon = Icons.Default.ScreenRotation,
                        label = if (isLandscapeLocked) "Portrait" else "Rotate",
                        isActive = isLandscapeLocked,
                        onClick = onToggleFullscreenRotate,
                        testTag = "video_rotate_button"
                    )
                }
            }
        }
    }
}

/**
 * Exact shared video seek bar matching the visual target (`Main_2x_315dbb67.png`):
 * - Floating white rounded pill tooltip above the thumb showing the scrub timestamp (plus optional frame preview).
 * - Rounded 6.dp track: dark charcoal inactive -> medium grey buffered -> vibrant orange played.
 * - Bright orange thumb with a soft translucent orange outer halo (expands while scrubbing).
 * - Bottom row: elapsed time (white, left) and negative remaining time (muted grey, right) in tabular digits.
 */
@Composable
fun TeleVaultVideoSeekBar(
    positionMs: Long,
    bufferedPositionMs: Long,
    durationMs: Long,
    modifier: Modifier = Modifier,
    scrubPreviewBitmap: Bitmap? = null,
    onScrubStart: () -> Unit = {},
    onScrubPreviewPosition: (Long) -> Unit = {},
    onScrubCommit: (Long) -> Unit,
    seekBarTestTag: String = "video_seek_bar",
    currentTimeTestTag: String = "player_current_time",
    remainingTimeTestTag: String = "player_total_duration"
) {
    var isDraggingBar by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var barWidthPx by remember { mutableIntStateOf(0) }
    var tooltipWidthPx by remember { mutableIntStateOf(0) }

    val density = LocalDensity.current
    val safeDuration = durationMs.coerceAtLeast(1L)
    val hasValidDuration = durationMs > 0L
    val playedFraction = if (isDraggingBar) {
        dragFraction
    } else if (hasValidDuration) {
        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val bufferedFraction = if (hasValidDuration) {
        (bufferedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val displayPosMs = if (isDraggingBar) {
        (dragFraction * safeDuration).toLong()
    } else {
        positionMs.coerceIn(0L, safeDuration)
    }

    val haloScale by animateFloatAsState(
        targetValue = if (isDraggingBar) 1.0f else 0.78f,
        animationSpec = tween(durationMillis = 120),
        label = "seekThumbHalo"
    )
    val thumbScale by animateFloatAsState(
        targetValue = if (isDraggingBar) 1.08f else 1.0f,
        animationSpec = tween(durationMillis = 120),
        label = "seekThumbInner"
    )

    val playedColor = Color(0xFFFF8A00)
    val thumbHaloColor = Color(0x4DFF8A00)
    val bufferedColor = Color(0xFF8E8E93)
    val inactiveTrackColor = Color(0xFF3E3E40)
    val tooltipBgColor = Color(0xFFFFFFFF)
    val tooltipTextColor = Color(0xFF0A0A0A)
    val elapsedTextColor = Color(0xFFFFFFFF)
    val remainingTextColor = Color(0xFF9E9E9E)

    val trackInsetPx = with(density) { 10.dp.toPx() }
    val usableWidthPx = (barWidthPx - trackInsetPx * 2f).coerceAtLeast(1f)
    val thumbCenterPx = trackInsetPx + (usableWidthPx * playedFraction)
    val tooltipGapPx = with(density) { 6.dp.toPx() }

    fun fractionFromX(xPx: Float): Float {
        if (barWidthPx <= 0) return 0f
        return ((xPx - trackInsetPx) / usableWidthPx).coerceIn(0f, 1f)
    }

    Column(
        modifier = modifier.fillMaxWidth()
    ) {
        // Floating tooltip area positioned directly above the thumb while scrubbing
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (scrubPreviewBitmap != null && isDraggingBar) 92.dp else 40.dp),
            contentAlignment = Alignment.BottomStart
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = isDraggingBar && hasValidDuration,
                enter = fadeIn(tween(100)),
                exit = fadeOut(tween(140)),
                modifier = Modifier.offset {
                    val maxX = (barWidthPx - tooltipWidthPx).coerceAtLeast(0)
                    val desiredX = (thumbCenterPx - (tooltipWidthPx / 2f)).roundToInt().coerceIn(0, maxX)
                    IntOffset(x = desiredX, y = (-tooltipGapPx).roundToInt())
                }
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.onSizeChanged { sz ->
                        if (sz.width > 0) tooltipWidthPx = sz.width
                    }
                ) {
                    if (scrubPreviewBitmap != null) {
                        Image(
                            bitmap = scrubPreviewBitmap.asImageBitmap(),
                            contentDescription = "Frame preview",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 96.dp, height = 54.dp)
                                .clip(RoundedCornerShape(8.dp))
                        )
                    }
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(tooltipBgColor)
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = VideoPlayerMath.formatTimestamp(displayPosMs),
                            style = TextStyle(
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = tooltipTextColor,
                                fontFeatureSettings = "tnum"
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Interactive 3-layer seek bar (48.dp touch target)
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .onSizeChanged { sz ->
                    if (sz.width > 0) barWidthPx = sz.width
                }
                .semantics {
                    contentDescription = "Video progress"
                    stateDescription = if (hasValidDuration) {
                        "${VideoPlayerMath.formatTimestamp(displayPosMs)} of ${VideoPlayerMath.formatTimestamp(durationMs)}"
                    } else {
                        "Loading duration"
                    }
                    progressBarRangeInfo = ProgressBarRangeInfo(
                        current = playedFraction,
                        range = 0f..1f
                    )
                    setProgress(label = "Seek video") { targetFraction ->
                        if (!hasValidDuration) return@setProgress false
                        val clamped = targetFraction.coerceIn(0f, 1f)
                        onScrubCommit((clamped * durationMs).toLong())
                        true
                    }
                }
                .testTag(seekBarTestTag)
                .pointerInput(durationMs, barWidthPx) {
                    detectTapGestures { offset ->
                        if (!hasValidDuration) return@detectTapGestures
                        val frac = fractionFromX(offset.x)
                        onScrubCommit((frac * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs, barWidthPx) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            if (!hasValidDuration) return@detectHorizontalDragGestures
                            isDraggingBar = true
                            onScrubStart()
                            val frac = fractionFromX(offset.x)
                            dragFraction = frac
                            onScrubPreviewPosition((frac * durationMs).toLong())
                        },
                        onHorizontalDrag = { change, _ ->
                            if (!hasValidDuration) return@detectHorizontalDragGestures
                            change.consume()
                            val frac = fractionFromX(change.position.x)
                            dragFraction = frac
                            onScrubPreviewPosition((frac * durationMs).toLong())
                        },
                        onDragEnd = {
                            if (isDraggingBar) {
                                val target = (dragFraction * durationMs).toLong()
                                isDraggingBar = false
                                onScrubCommit(target)
                            }
                        },
                        onDragCancel = {
                            isDraggingBar = false
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val barH = 6.dp.toPx()
                val cy = size.height / 2f
                val topY = cy - barH / 2f
                val radius = CornerRadius(barH / 2f, barH / 2f)
                val inset = 10.dp.toPx()
                val usableW = (size.width - inset * 2f).coerceAtLeast(1f)

                // Inactive dark charcoal track
                drawRoundRect(
                    color = inactiveTrackColor,
                    topLeft = Offset(inset, topY),
                    size = Size(usableW, barH),
                    cornerRadius = radius
                )
                // Buffered medium-grey track
                if (bufferedFraction > 0f) {
                    drawRoundRect(
                        color = bufferedColor,
                        topLeft = Offset(inset, topY),
                        size = Size(usableW * bufferedFraction, barH),
                        cornerRadius = radius
                    )
                }
                // Played vibrant orange track
                val playedW = usableW * playedFraction
                if (playedW > 0f) {
                    drawRoundRect(
                        color = playedColor,
                        topLeft = Offset(inset, topY),
                        size = Size(playedW, barH),
                        cornerRadius = radius
                    )
                }
                // Thumb halo + solid orange inner circle
                val cx = (inset + playedW).coerceIn(inset, size.width - inset)
                val haloR = 18.dp.toPx() * haloScale
                val thumbR = 8.5.dp.toPx() * thumbScale
                drawCircle(
                    color = thumbHaloColor,
                    radius = haloR,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = if (hasValidDuration) playedColor else bufferedColor,
                    radius = thumbR,
                    center = Offset(cx, cy)
                )
            }
        }

        // Elapsed (left, white) and remaining (right, muted grey, leading minus)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp)
        ) {
            Text(
                text = VideoPlayerMath.formatTimestamp(displayPosMs),
                style = TextStyle(
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = elapsedTextColor,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                modifier = Modifier.testTag(currentTimeTestTag)
            )
            Text(
                text = if (hasValidDuration) {
                    VideoPlayerMath.formatRemainingTimestamp(displayPosMs, durationMs)
                } else {
                    "-0:00"
                },
                style = TextStyle(
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = remainingTextColor,
                    fontFeatureSettings = "tnum"
                ),
                maxLines = 1,
                modifier = Modifier.testTag(remainingTimeTestTag)
            )
        }
    }
}

@Composable
private fun BottomUtilityIcon(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val palette = TeleVaultTheme.colors
    val tint = if (isActive) palette.accent else palette.textPrimary
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .size(width = 52.dp, height = 48.dp)
            .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = true),
                onClick = onClick
            )
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = TeleVaultTheme.ActionLabelSize,
            color = tint,
            maxLines = 1
        )
    }
}

@Composable
fun VideoGestureHudOverlay(
    hudState: VideoGestureHudState,
    scrubFrameBitmap: Bitmap?,
    modifier: Modifier = Modifier
) {
    val palette = TeleVaultTheme.colors
    AnimatedVisibility(
        visible = hudState != VideoGestureHudState.None,
        enter = fadeIn(tween(120)),
        exit = fadeOut(tween(180)),
        modifier = modifier
    ) {
        when (hudState) {
            VideoGestureHudState.None -> Unit
            is VideoGestureHudState.SpeedHoldHud -> {
                GlassSurface(shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Default.FastForward, contentDescription = null, tint = palette.accent)
                        Text(
                            text = "2x Speed",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }
            is VideoGestureHudState.BrightnessHud -> {
                GlassHudMeterPill(
                    icon = Icons.Default.Brightness6,
                    title = "Brightness",
                    percent = hudState.percent
                )
            }
            is VideoGestureHudState.VolumeHud -> {
                GlassHudMeterPill(
                    icon = Icons.AutoMirrored.Filled.VolumeUp,
                    title = "Volume",
                    percent = hudState.percent
                )
            }
            is VideoGestureHudState.DoubleTapJump -> {
                GlassSurface(shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(
                            imageVector = if (hudState.isForward) Icons.Default.FastForward else Icons.Default.FastRewind,
                            contentDescription = null,
                            tint = palette.accent
                        )
                        val sign = if (hudState.accumulatedDeltaSeconds > 0) "+" else ""
                        Text(
                            text = "$sign${hudState.accumulatedDeltaSeconds}s",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }
            is VideoGestureHudState.SeekPreview -> {
                GlassSurface(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card)) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        if (scrubFrameBitmap != null) {
                            Image(
                                bitmap = scrubFrameBitmap.asImageBitmap(),
                                contentDescription = "Seek frame",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 136.dp, height = 78.dp)
                                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Thumbnail))
                            )
                        }
                        val deltaSec = hudState.deltaMs / 1000L
                        val deltaPrefix = if (deltaSec >= 0L) "+" else ""
                        Text(
                            text = "${VideoPlayerMath.formatTimestamp(hudState.targetPositionMs)} / ${VideoPlayerMath.formatTimestamp(hudState.durationMs)} (${deltaPrefix}${deltaSec}s)",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassHudMeterPill(
    icon: ImageVector,
    title: String,
    percent: Int
) {
    val palette = TeleVaultTheme.colors
    GlassSurface(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card)) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(icon, contentDescription = title, tint = palette.accent, modifier = Modifier.size(20.dp))
                Text(
                    text = "$title $percent%",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.textPrimary
                )
            }
            Box(
                modifier = Modifier
                    .width(120.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(palette.textPrimary.copy(alpha = 0.2f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((percent / 100f).coerceIn(0f, 1f))
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(palette.accent)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSpeedMenuSheet(
    currentSpeed: Float,
    onSelectSpeed: (Float) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = "Playback Speed",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = palette.text
            )
            Spacer(Modifier.height(4.dp))
            VIDEO_SPEED_OPTIONS.forEach { speed ->
                val selected = kotlin.math.abs(currentSpeed - speed) < 0.05f
                SelectableSheetRow(
                    title = if (speed == 1.0f) "1x (Normal)" else VideoPlayerMath.formatSpeedLabel(speed),
                    subtitle = null,
                    isSelected = selected,
                    onClick = {
                        onSelectSpeed(speed)
                        onDismiss()
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoQualityMenuSheet(
    options: List<VideoQualityOption>,
    selectedId: String,
    onSelectOption: (VideoQualityOption) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = "Video Quality",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = palette.text
            )
            Spacer(Modifier.height(4.dp))
            options.forEach { option ->
                val subtitle = if (!option.isAuto && option.bitrate > 0) {
                    "${option.bitrate / 1000} kbps"
                } else null
                SelectableSheetRow(
                    title = option.label,
                    subtitle = subtitle,
                    isSelected = option.id == selectedId,
                    onClick = {
                        onSelectOption(option)
                        onDismiss()
                    }
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoSubtitleMenuSheet(
    options: List<SubtitleTrackOption>,
    selectedId: String,
    onSelectOption: (SubtitleTrackOption) -> Unit,
    onPickExternalSubtitle: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
        ) {
            Text(
                text = "Subtitles (CC)",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = palette.text
            )
            options.forEach { option ->
                SelectableSheetRow(
                    title = option.label,
                    subtitle = option.language,
                    isSelected = option.id == selectedId,
                    onClick = {
                        onSelectOption(option)
                        onDismiss()
                    }
                )
            }
            Spacer(Modifier.height(2.dp))
            NeuPillButton(
                onClick = {
                    onDismiss()
                    onPickExternalSubtitle()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("video_load_external_subtitle_button")
            ) {
                Icon(Icons.Default.Subtitles, contentDescription = null, tint = palette.accent)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Load .srt or .vtt file",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.accent
                )
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoInfoBottomSheet(
    item: MediaItemEntity,
    meta: VideoTechnicalMetadata,
    detailedMeta: VideoDetailedMetadata = VideoDetailedMetadata(),
    isCloudStream: Boolean,
    onDismiss: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = palette.surface,
        shape = RoundedCornerShape(topStart = TeleVaultTheme.SheetCornerRadius, topEnd = TeleVaultTheme.SheetCornerRadius),
        dragHandle = null
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("video_info_sheet")
        ) {
            Text(
                text = "Video Details",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text
            )
            detailedMeta.asRows().forEach { (label, value) ->
                VideoInfoRow(label, value)
            }
            VideoInfoRow(
                "Playback Mode",
                if (isCloudStream) "Streaming from Telegram (TDLib)" else "Offline / Local Storage"
            )
            val backupText = when (item.parsedBackupState) {
                MediaBackupState.BACKED_UP -> "Backed up to Telegram"
                MediaBackupState.UPLOADING -> "Uploading (${item.uploadProgress}%)"
                MediaBackupState.FAILED -> "Backup failed (${item.lastError ?: "Retry needed"})"
                MediaBackupState.NOT_BACKED_UP -> "Not backed up (device only)"
            }
            VideoInfoRow("Cloud Sync", backupText)
            if (item.hash.isNotBlank()) {
                VideoInfoRow("SHA-256", item.hash)
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun VideoInfoRow(label: String, value: String) {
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
private fun SelectableSheetRow(
    title: String,
    subtitle: String?,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val palette = TeleVaultTheme.colors
    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        pressed = isSelected,
        onClick = onClick,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        modifier = Modifier.fillMaxWidth()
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
                    fontSize = 14.sp,
                    color = if (isSelected) palette.accent else palette.text
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        color = palette.mutedText
                    )
                }
            }
            if (isSelected) {
                Icon(Icons.Default.Check, contentDescription = "Selected", tint = palette.accent)
            }
        }
    }
}
