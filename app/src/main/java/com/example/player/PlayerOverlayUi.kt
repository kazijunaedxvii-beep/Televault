package com.example.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PictureInPictureAlt
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.viewer.VideoDetailedMetadata
import com.example.viewer.VideoPlayerMath

/**
 * Independent dark transparent player palette — never affected by TeleVault's
 * neumorphic Light or Dark themes.
 */
object PlayerDarkColors {
    val Background = Color(0xFF000000)
    val ChromeEdge = Color(0xCC000000)
    val ChromeMid = Color(0x66000000)
    val IconPrimary = Color(0xFFFFFFFF)
    val IconMuted = Color(0xB3FFFFFF)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xCCFFFFFF)
    val AccentOrange = Color(0xFFFF7A00)
    val BufferedTrack = Color(0x66FFFFFF)
    val InactiveTrack = Color(0x38FFFFFF)
    val ChipSurface = Color(0x99141414)
    val MenuSurface = Color(0xEE18181A)
    val ErrorRed = Color(0xFFFF6B6B)
}

@Composable
fun VideoPlayerOverlay(
    title: String,
    isPlaying: Boolean,
    isBuffering: Boolean,
    isDownloading: Boolean,
    downloadProgress: Float?,
    downloadLabel: String?,
    errorMessage: String?,
    positionMs: Long,
    durationMs: Long,
    bufferedPositionMs: Long,
    controlsVisible: Boolean,
    isLocked: Boolean,
    isLooping: Boolean,
    isBackgroundAudioEnabled: Boolean,
    playbackSpeed: Float,
    aspectRatioMode: VideoAspectRatioMode,
    supportsPip: Boolean,
    isInPipMode: Boolean,
    doubleTapDeltaSeconds: Int?,
    doubleTapIsForward: Boolean,
    statusToast: String?,
    onBack: () -> Unit,
    onToggleControls: () -> Unit,
    onDoubleTapSeek: (isForward: Boolean) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekByMs: (Long) -> Unit,
    onSeekToMs: (Long) -> Unit,
    onToggleLock: () -> Unit,
    onTogglePip: () -> Unit,
    onToggleRotation: () -> Unit,
    onCycleAspectRatio: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onToggleLoop: () -> Unit,
    onToggleBackgroundAudio: () -> Unit,
    onRetry: () -> Unit,
    showDetailsSheet: Boolean = false,
    detailsMetadata: VideoDetailedMetadata = VideoDetailedMetadata(),
    isLoadingDetails: Boolean = false,
    onOpenDetails: () -> Unit = {},
    onDismissDetails: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (isInPipMode) {
        if (isBuffering || isDownloading) {
            Box(contentAlignment = Alignment.Center, modifier = modifier.fillMaxSize()) {
                CircularProgressIndicator(
                    color = PlayerDarkColors.AccentOrange,
                    strokeWidth = 2.5.dp,
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        return
    }

    var speedMenuExpanded by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val widthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)

        // Full-screen gesture layer: single tap toggles chrome, double tap left/right skips +/-10s
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(isLocked, widthPx) {
                    detectTapGestures(
                        onTap = { onToggleControls() },
                        onDoubleTap = { offset ->
                            if (!isLocked) {
                                onDoubleTapSeek(offset.x >= widthPx * 0.5f)
                            } else {
                                onToggleControls()
                            }
                        }
                    )
                }
        )

        // Double-tap skip visual indicator (-10s / +10s)
        AnimatedVisibility(
            visible = doubleTapDeltaSeconds != null && !isLocked,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(240)),
            modifier = Modifier
                .align(if (doubleTapIsForward) Alignment.CenterEnd else Alignment.CenterStart)
                .padding(horizontal = 40.dp)
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(PlayerDarkColors.ChipSurface)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Icon(
                    imageVector = if (doubleTapIsForward) Icons.Rounded.Forward10 else Icons.Rounded.Replay10,
                    contentDescription = null,
                    tint = PlayerDarkColors.AccentOrange,
                    modifier = Modifier.size(34.dp)
                )
                Spacer(Modifier.height(4.dp))
                val secs = doubleTapDeltaSeconds ?: 0
                Text(
                    text = if (secs > 0) "+${secs}s" else "${secs}s",
                    color = PlayerDarkColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }

        // Centered loading / download progress indicator
        if (errorMessage == null && (isDownloading || isBuffering)) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(18.dp))
                    .background(PlayerDarkColors.ChipSurface)
                    .padding(horizontal = 22.dp, vertical = 16.dp)
            ) {
                if (isDownloading && downloadProgress != null && downloadProgress in 0f..1f) {
                    CircularProgressIndicator(
                        progress = { downloadProgress },
                        color = PlayerDarkColors.AccentOrange,
                        trackColor = PlayerDarkColors.InactiveTrack,
                        strokeWidth = 3.5.dp,
                        modifier = Modifier.size(44.dp)
                    )
                } else {
                    CircularProgressIndicator(
                        color = PlayerDarkColors.AccentOrange,
                        strokeWidth = 3.dp,
                        modifier = Modifier.size(40.dp)
                    )
                }
                if (!downloadLabel.isNullOrBlank()) {
                    Text(
                        text = downloadLabel,
                        color = PlayerDarkColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }

        // Error banner with Retry
        if (errorMessage != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(PlayerDarkColors.MenuSurface)
                    .padding(horizontal = 24.dp, vertical = 20.dp)
            ) {
                Text(
                    text = errorMessage,
                    color = PlayerDarkColors.ErrorRed,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(CircleShape)
                        .background(PlayerDarkColors.AccentOrange)
                        .clickable(onClick = onRetry)
                        .padding(horizontal = 22.dp, vertical = 10.dp)
                        .testTag("player_retry_button")
                ) {
                    Text(
                        text = "Retry",
                        color = PlayerDarkColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // Brief status pill (Aspect ratio, Background audio, Speed, etc.)
        AnimatedVisibility(
            visible = !statusToast.isNullOrBlank() && !isLocked,
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(200)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp)
        ) {
            Text(
                text = statusToast.orEmpty(),
                color = PlayerDarkColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(PlayerDarkColors.ChipSurface)
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            )
        }

        // LOCKED STATE: Hide ALL controls and leave ONLY the unlock button
        AnimatedVisibility(
            visible = isLocked && controlsVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier
                .align(Alignment.CenterStart)
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(start = 20.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(PlayerDarkColors.ChipSurface)
                    .clickable(onClick = onToggleLock)
                    .testTag("player_unlock_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.LockOpen,
                    contentDescription = "Unlock controls",
                    tint = PlayerDarkColors.AccentOrange,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        // UNLOCKED CONTROLS: Top fade bar, center playback controls, bottom fade bar with orange seek bar
        AnimatedVisibility(
            visible = controlsVisible && !isLocked,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top gradient bar: Back + Title + Headphone (BG audio) + Lock
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    PlayerDarkColors.ChromeEdge,
                                    PlayerDarkColors.ChromeMid,
                                    Color.Transparent
                                )
                            )
                        )
                        .statusBarsPadding()
                        .displayCutoutPadding()
                        .padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 24.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("player_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = PlayerDarkColors.IconPrimary,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                    Text(
                        text = title,
                        color = PlayerDarkColors.TextPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onOpenDetails,
                        modifier = Modifier.testTag("player_details_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = "Video details",
                            tint = if (showDetailsSheet) {
                                PlayerDarkColors.AccentOrange
                            } else {
                                PlayerDarkColors.IconPrimary
                            },
                            modifier = Modifier.size(23.dp)
                        )
                    }
                    IconButton(
                        onClick = onToggleBackgroundAudio,
                        modifier = Modifier.testTag("player_bg_audio_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = if (isBackgroundAudioEnabled) {
                                "Disable background audio"
                            } else {
                                "Enable background audio"
                            },
                            tint = if (isBackgroundAudioEnabled) {
                                PlayerDarkColors.AccentOrange
                            } else {
                                PlayerDarkColors.IconPrimary
                            },
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    IconButton(
                        onClick = onToggleLock,
                        modifier = Modifier.testTag("player_lock_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Lock,
                            contentDescription = "Lock controls",
                            tint = PlayerDarkColors.IconPrimary,
                            modifier = Modifier.size(23.dp)
                        )
                    }
                }

                // Center transport controls: -10s, Play/Pause, +10s
                if (errorMessage == null && !isDownloading) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(32.dp),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        IconButton(
                            onClick = { onSeekByMs(-10_000L) },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(PlayerDarkColors.ChipSurface)
                                .testTag("player_rewind_10s_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Replay10,
                                contentDescription = "Rewind 10 seconds",
                                tint = PlayerDarkColors.IconPrimary,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        if (!isBuffering) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(CircleShape)
                                    .background(PlayerDarkColors.ChipSurface)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = onTogglePlayPause
                                    )
                                    .testTag("player_play_pause_button")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play",
                                    tint = PlayerDarkColors.IconPrimary,
                                    modifier = Modifier.size(44.dp)
                                )
                            }
                        } else {
                            Spacer(Modifier.size(72.dp))
                        }

                        IconButton(
                            onClick = { onSeekByMs(10_000L) },
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(PlayerDarkColors.ChipSurface)
                                .testTag("player_forward_10s_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = "Forward 10 seconds",
                                tint = PlayerDarkColors.IconPrimary,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                    }
                }

                // Bottom gradient bar: Time + Orange seek bar + Quick control row
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    PlayerDarkColors.ChromeMid,
                                    PlayerDarkColors.ChromeEdge
                                )
                            )
                        )
                        .navigationBarsPadding()
                        .displayCutoutPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 12.dp)
                ) {
                    val safeDuration = durationMs.coerceAtLeast(1L)
                    val displayPosMs = if (isScrubbing) {
                        (scrubFraction * safeDuration).toLong()
                    } else {
                        positionMs.coerceIn(0L, safeDuration)
                    }
                    val sliderValue = if (isScrubbing) {
                        scrubFraction
                    } else {
                        (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
                    }
                    val bufferedFraction = (bufferedPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)

                    // Time labels
                    Row(
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp)
                    ) {
                        Text(
                            text = VideoPlayerMath.formatTimestamp(displayPosMs),
                            color = PlayerDarkColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.testTag("player_current_time")
                        )
                        Text(
                            text = VideoPlayerMath.formatTimestamp(durationMs),
                            color = PlayerDarkColors.TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.testTag("player_total_duration")
                        )
                    }

                    // Orange seek bar with buffered indicator overlay
                    Box(
                        contentAlignment = Alignment.CenterStart,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(PlayerDarkColors.InactiveTrack)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(bufferedFraction)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(PlayerDarkColors.BufferedTrack)
                            )
                        }
                        Slider(
                            value = sliderValue,
                            onValueChange = { fraction ->
                                isScrubbing = true
                                scrubFraction = fraction
                            },
                            onValueChangeFinished = {
                                val target = (scrubFraction * safeDuration).toLong()
                                onSeekToMs(target)
                                isScrubbing = false
                            },
                            enabled = durationMs > 0L,
                            colors = SliderDefaults.colors(
                                thumbColor = PlayerDarkColors.AccentOrange,
                                activeTrackColor = PlayerDarkColors.AccentOrange,
                                inactiveTrackColor = Color.Transparent,
                                disabledThumbColor = PlayerDarkColors.IconMuted,
                                disabledActiveTrackColor = PlayerDarkColors.InactiveTrack,
                                disabledInactiveTrackColor = Color.Transparent
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("player_seek_bar")
                        )
                    }

                    Spacer(Modifier.height(2.dp))

                    // Bottom control row: Aspect Ratio, Speed (0.25x-2x), Loop, PiP, Rotate
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        PlayerBarAction(
                            icon = Icons.Rounded.AspectRatio,
                            label = aspectRatioMode.label,
                            isActive = aspectRatioMode != VideoAspectRatioMode.FIT,
                            contentDescription = "Aspect ratio: ${aspectRatioMode.label}",
                            onClick = onCycleAspectRatio,
                            testTag = "player_aspect_ratio_button"
                        )

                        Box {
                            PlayerBarAction(
                                icon = Icons.Rounded.Speed,
                                label = VideoPlayerMath.formatSpeedLabel(playbackSpeed),
                                isActive = playbackSpeed != 1.0f,
                                contentDescription = "Playback speed",
                                onClick = { speedMenuExpanded = true },
                                testTag = "player_speed_button"
                            )
                            DropdownMenu(
                                expanded = speedMenuExpanded,
                                onDismissRequest = { speedMenuExpanded = false },
                                containerColor = PlayerDarkColors.MenuSurface
                            ) {
                                PLAYER_SPEED_OPTIONS.forEach { speed ->
                                    val selected = speed == playbackSpeed
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = VideoPlayerMath.formatSpeedLabel(speed),
                                                color = if (selected) {
                                                    PlayerDarkColors.AccentOrange
                                                } else {
                                                    PlayerDarkColors.TextPrimary
                                                },
                                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                                            )
                                        },
                                        trailingIcon = if (selected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Rounded.Check,
                                                    contentDescription = null,
                                                    tint = PlayerDarkColors.AccentOrange,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        } else null,
                                        onClick = {
                                            speedMenuExpanded = false
                                            onSelectSpeed(speed)
                                        }
                                    )
                                }
                            }
                        }

                        PlayerBarAction(
                            icon = if (isLooping) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                            label = "Loop",
                            isActive = isLooping,
                            contentDescription = if (isLooping) "Disable loop" else "Enable loop",
                            onClick = onToggleLoop,
                            testTag = "player_loop_button"
                        )

                        if (supportsPip) {
                            PlayerBarAction(
                                icon = Icons.Rounded.PictureInPictureAlt,
                                label = "PiP",
                                isActive = false,
                                contentDescription = "Picture in picture",
                                onClick = onTogglePip,
                                testTag = "player_pip_button"
                            )
                        }

                        PlayerBarAction(
                            icon = Icons.Rounded.ScreenRotation,
                            label = "Rotate",
                            isActive = false,
                            contentDescription = "Rotate screen",
                            onClick = onToggleRotation,
                            testTag = "player_rotate_button"
                        )
                    }
                }
            }
        }

        // Non-interruptive in-overlay Video Details sheet (does not pause or reset video window)
        AnimatedVisibility(
            visible = showDetailsSheet,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(160)),
            modifier = Modifier.fillMaxSize()
        ) {
            VideoDetailsOverlaySheet(
                metadata = detailsMetadata,
                isLoading = isLoadingDetails,
                onDismiss = onDismissDetails
            )
        }
    }
}

@Composable
private fun PlayerBarAction(
    icon: ImageVector,
    label: String,
    isActive: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    testTag: String
) {
    val tint = if (isActive) PlayerDarkColors.AccentOrange else PlayerDarkColors.IconPrimary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            color = tint,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}

@Composable
private fun VideoDetailsOverlaySheet(
    metadata: VideoDetailedMetadata,
    isLoading: Boolean,
    onDismiss: () -> Unit
) {
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(PlayerDarkColors.MenuSurface)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
                .navigationBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 20.dp, vertical = 18.dp)
                .testTag("player_details_sheet")
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = PlayerDarkColors.AccentOrange,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Video Details",
                        color = PlayerDarkColors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("player_details_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close details",
                        tint = PlayerDarkColors.IconPrimary
                    )
                }
            }

            if (isLoading) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(vertical = 8.dp)
                ) {
                    CircularProgressIndicator(
                        color = PlayerDarkColors.AccentOrange,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Reading video metadata...",
                        color = PlayerDarkColors.TextSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(color = PlayerDarkColors.InactiveTrack)
            Spacer(Modifier.height(10.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                metadata.asRows().forEach { (label, value) ->
                    Column(
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = label,
                            color = PlayerDarkColors.TextSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = value,
                            color = if (value == VideoDetailedMetadata.UNAVAILABLE) {
                                PlayerDarkColors.IconMuted
                            } else {
                                PlayerDarkColors.TextPrimary
                            },
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

