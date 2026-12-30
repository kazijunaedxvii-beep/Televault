package com.example.cast

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cast
import androidx.compose.material.icons.outlined.CastConnected
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material.icons.outlined.SkipPrevious
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import java.util.Locale

/**
 * Flat 48.dp Cast trigger icon button usable inside any viewer top bar.
 */
@Composable
fun CastIconButton(
    connectionState: CastConnectionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val connected = connectionState == CastConnectionState.CONNECTED
    val tint = if (connected || connectionState == CastConnectionState.CONNECTING) {
        palette.accent
    } else {
        palette.text
    }
    IconButton(
        onClick = onClick,
        modifier = modifier
            .size(48.dp)
            .testTag("viewer_cast_button")
    ) {
        Icon(
            imageVector = if (connected) Icons.Outlined.CastConnected else Icons.Outlined.Cast,
            contentDescription = if (connected) "Connected to TV" else "Cast to TV",
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

/**
 * Flat, zero-neumorphic Cast to TV bottom sheet:
 * - Device picker (real MediaRouter discovery)
 * - Connect / Disconnect / Reconnect
 * - Playback controls (Play/Pause, Seek, Previous, Next)
 * - HEIC conversion status & clear unsupported-video warnings
 *
 * Uses theme tokens only across Pure Black, Midnight Dim, and Soft Light.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastControllerSheet(
    state: CastUiState,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onConnectDevice: (String) -> Unit,
    onDisconnect: () -> Unit,
    onReconnect: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    val borderColor = if (palette.borderSubtle.alpha > 0.05f) {
        palette.borderSubtle
    } else {
        palette.mutedText.copy(alpha = 0.24f)
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    DisposableEffect(Unit) {
        onStartDiscovery()
        onDispose { onStopDiscovery() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surface,
        contentColor = palette.text,
        tonalElevation = 0.dp
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp)
                .testTag("cast_controller_sheet")
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    imageVector = if (state.connectionState == CastConnectionState.CONNECTED) {
                        Icons.Outlined.CastConnected
                    } else {
                        Icons.Outlined.Cast
                    },
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when (state.connectionState) {
                            CastConnectionState.CONNECTED -> "Casting to ${state.connectedDeviceName ?: "TV"}"
                            CastConnectionState.CONNECTING -> "Connecting to ${state.connectedDeviceName ?: "TV"}…"
                            CastConnectionState.DISCONNECTED -> "Cast to TV"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Default Media Receiver • Local Wi-Fi stream",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.mutedText
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(Icons.Outlined.Close, contentDescription = "Close Cast panel", tint = palette.mutedText)
                }
            }

            if (state.isConvertingImage || state.isBuffering) {
                LinearProgressIndicator(
                    color = palette.accent,
                    trackColor = palette.surfaceMuted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
                if (state.isConvertingImage) {
                    Text(
                        text = "Converting HEIC/HEIF photo to JPEG for TV compatibility…",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.accent
                    )
                }
            }

            // Warning banner (e.g. HEIC notice or unsupported video container)
            if (!state.warningMessage.isNullOrBlank() && state.errorMessage != state.warningMessage) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.cardColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = state.warningMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.text
                        )
                    }
                }
            }

            // Error banner (e.g. unsupported video playback error, missing Wi-Fi, Cast error)
            if (!state.errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = palette.cardColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, palette.errorTint.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.WarningAmber,
                            contentDescription = null,
                            tint = palette.errorTint,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = state.errorMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.errorTint
                        )
                    }
                }
            }

            // Connected Playback Controls
            if (state.connectionState == CastConnectionState.CONNECTED) {
                Surface(
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                    color = palette.cardColor,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    border = BorderStroke(1.dp, borderColor),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(14.dp)
                    ) {
                        state.currentItem?.let { item ->
                            Text(
                                text = item.title,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleSmall,
                                color = palette.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (state.queueSize > 1) {
                                Text(
                                    text = "${state.currentIndex + 1} of ${state.queueSize}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.mutedText
                                )
                            }
                        }

                        // Seek bar (shown for video/audio with known duration)
                        if (state.currentItem?.isImage != true && state.durationMs > 0L) {
                            var isDragging by remember { mutableStateOf(false) }
                            var dragFraction by remember { mutableFloatStateOf(0f) }
                            val liveFraction = (state.positionMs.toFloat() / state.durationMs.toFloat()).coerceIn(0f, 1f)
                            val sliderValue = if (isDragging) dragFraction else liveFraction
                            Slider(
                                value = sliderValue,
                                onValueChange = {
                                    isDragging = true
                                    dragFraction = it
                                },
                                onValueChangeFinished = {
                                    isDragging = false
                                    onSeekTo((dragFraction * state.durationMs).toLong())
                                },
                                colors = SliderDefaults.colors(
                                    thumbColor = palette.accent,
                                    activeTrackColor = palette.accent,
                                    inactiveTrackColor = palette.surfaceMuted
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cast_seek_slider")
                            )
                            Row(
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = formatCastTimeMs(if (isDragging) (dragFraction * state.durationMs).toLong() else state.positionMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.mutedText
                                )
                                Text(
                                    text = formatCastTimeMs(state.durationMs),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.mutedText
                                )
                            }
                        }

                        // Prev / Play-Pause / Next row
                        Row(
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            IconButton(
                                onClick = onSkipPrevious,
                                enabled = state.currentIndex > 0,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("cast_prev_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SkipPrevious,
                                    contentDescription = "Previous item",
                                    tint = if (state.currentIndex > 0) palette.text else palette.mutedText.copy(alpha = 0.4f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                            if (state.currentItem?.isImage != true) {
                                Surface(
                                    shape = CircleShape,
                                    color = palette.accent,
                                    tonalElevation = 0.dp,
                                    shadowElevation = 0.dp,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .clickable(onClick = onTogglePlayPause)
                                        .testTag("cast_play_pause_button")
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (state.isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                            contentDescription = if (state.isPlaying) "Pause" else "Play",
                                            tint = palette.onAccent,
                                            modifier = Modifier.size(30.dp)
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = onSkipNext,
                                enabled = state.currentIndex < state.queueSize - 1,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("cast_next_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.SkipNext,
                                    contentDescription = "Next item",
                                    tint = if (state.currentIndex < state.queueSize - 1) palette.text else palette.mutedText.copy(alpha = 0.4f),
                                    modifier = Modifier.size(28.dp)
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = onDisconnect,
                            border = BorderStroke(1.dp, palette.errorTint.copy(alpha = 0.6f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.errorTint),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cast_disconnect_button")
                        ) {
                            Text("Stop Casting & Disconnect")
                        }
                    }
                }
            } else {
                // Device Picker List
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Available TVs & Displays",
                        style = MaterialTheme.typography.titleSmall,
                        color = palette.text
                    )
                    if (!state.lastDeviceName.isNullOrBlank()) {
                        OutlinedButton(
                            onClick = onReconnect,
                            border = BorderStroke(1.dp, palette.accent),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accent),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("cast_reconnect_button")
                        ) {
                            Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Reconnect", maxLines = 1)
                        }
                    }
                }

                if (state.availableDevices.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = palette.cardColor,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        border = BorderStroke(1.dp, borderColor),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(14.dp)
                        ) {
                            Text(
                                text = if (state.isDiscovering) {
                                    "Searching for Chromecast & Google TV devices…"
                                } else {
                                    "No Cast devices found"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.text
                            )
                            Text(
                                text = "Make sure your TV is powered on and connected to the same Wi-Fi network as this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.mutedText
                            )
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        state.availableDevices.forEach { device ->
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = palette.cardColor,
                                tonalElevation = 0.dp,
                                shadowElevation = 0.dp,
                                border = BorderStroke(
                                    1.dp,
                                    if (device.isSelected) palette.accent else borderColor
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 56.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable { onConnectDevice(device.routeId) }
                                    .testTag("cast_device_${device.routeId}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Outlined.Tv,
                                        contentDescription = null,
                                        tint = if (device.isSelected) palette.accent else palette.text,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = device.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!device.description.isNullOrBlank()) {
                                            Text(
                                                text = device.description,
                                                style = MaterialTheme.typography.bodySmall,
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
                }
            }
        }
    }
}

private fun formatCastTimeMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hrs = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hrs > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(Locale.US, "%d:%02d", mins, secs)
    }
}
