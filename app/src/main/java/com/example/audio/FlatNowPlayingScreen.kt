package com.example.audio

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.transfer.LocalTransferOriginTracker
import kotlinx.coroutines.isActive

/**
 * Flat, zero-shadow Now Playing screen using exact TeleVault music theme tokens,
 * Manrope typography, 260dp artwork with a 240dp vinyl record (12s/rev, resumes exact angle),
 * frame-isolated Flight-Path Canvas scrubber, and Palette artwork accent colors.
 */
@Composable
internal fun FlatNowPlayingScreen(
    playbackState: AudioPlaybackState,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onOpenLibrary: () -> Unit,
    onToggleTheme: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onOpenEqualizer: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddSongs: () -> Unit,
    onShareTrack: () -> Unit,
    onKeepOffline: () -> Unit,
    onOpenDetails: () -> Unit,
    onRequestDelete: (MusicTrack) -> Unit,
    onDismissBanner: () -> Unit,
    onRetryTrack: (String) -> Unit,
    onPickAiSong: () -> Unit,
    onToggleAiOnlineMode: (Boolean) -> Unit,
    onDismissAiReason: () -> Unit,
    onDownloadTrack: (() -> Unit)? = null,
    downloadProgress: Float? = null,
    onOpenQueue: () -> Unit = {}
) {
    val flat = currentMusicFlatColors()
    val activeTrack = playbackState.activeMusicTrack
    val activeMeta = playbackState.activeMeta
    val hasTrack = activeTrack != null

    val totalMs = playbackState.durationMs.takeIf { it > 0L } ?: activeTrack?.durationMs ?: 0L
    val isSpinning = playbackState.isPlaying && !playbackState.isLoadingFile && !playbackState.isBuffering
    val latestPositionMs = rememberUpdatedState(playbackState.positionMs)

    val resolvedArtworkPath = activeMeta?.artworkPath?.takeIf { it.isNotBlank() } ?: activeTrack?.artworkPath
    val accentColors = rememberArtworkAccentColors(
        trackId = activeTrack?.id,
        artworkPath = resolvedArtworkPath,
        background = flat.background,
        isLightTheme = !flat.isDark
    )

    var showMenu by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(flat.background)
            .testTag("music_now_playing_screen")
    ) {
        val compactHeight = maxHeight < 740.dp
        val veryShortHeight = maxHeight < 640.dp
        val compactWidth = maxWidth < 360.dp

        // Shrink artwork first on short/narrow screens; scroll rather than clip
        val artSize = when {
            veryShortHeight -> 164.dp
            compactHeight -> 210.dp
            compactWidth -> 216.dp
            else -> 260.dp
        }
        val recordSize = artSize * (240f / 260f)
        val recordPeek = artSize * 0.28f

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            // Header: Back · Queue Position · Favorite · Download · More
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("music_now_playing_header")
            ) {
                MusicFlatIconButton(
                    onClick = onOpenLibrary,
                    contentDescription = "Back to music library",
                    visualSize = 40.dp,
                    modifier = Modifier.testTag("music_open_library_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = flat.text,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = if (playbackState.musicQueue.isNotEmpty()) {
                            val pos = (playbackState.activeIndex.coerceAtLeast(0)) + 1
                            "$pos of ${playbackState.musicQueue.size}"
                        } else {
                            "Now playing"
                        },
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        color = flat.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                MusicFlatIconButton(
                    onClick = onToggleFavorite,
                    contentDescription = if (activeTrack?.isFavorite == true) "Remove from favorites" else "Add to favorites",
                    enabled = hasTrack,
                    visualSize = 40.dp,
                    modifier = Modifier.testTag("music_favorite_button")
                ) {
                    Icon(
                        imageVector = if (activeTrack?.isFavorite == true) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (activeTrack?.isFavorite == true) flat.accentText else flat.text,
                        modifier = Modifier.size(21.dp)
                    )
                }

                if (onDownloadTrack != null) {
                    val isDownloaded = activeTrack?.isOffline == true
                    val isDownloading = (activeTrack?.isDownloadingOffline == true) || downloadProgress != null
                    val downloadDesc = when {
                        isDownloaded -> "Downloaded offline"
                        isDownloading && downloadProgress != null -> "Downloading ${(downloadProgress * 100).toInt()}%"
                        isDownloading -> "Downloading"
                        else -> "Download track"
                    }
                    val originTracker = LocalTransferOriginTracker.current
                    var downloadCenter by remember { mutableStateOf(Offset.Zero) }
                    MusicFlatIconButton(
                        onClick = {
                            if (downloadCenter != Offset.Zero) {
                                originTracker.record(
                                    downloadCenter.x,
                                    downloadCenter.y,
                                    activeTrack?.artworkPath?.takeIf { it.isNotBlank() }
                                )
                            }
                            onDownloadTrack()
                        },
                        contentDescription = downloadDesc,
                        enabled = hasTrack && !isDownloading,
                        visualSize = 40.dp,
                        modifier = Modifier
                            .onGloballyPositioned { downloadCenter = it.boundsInWindow().center }
                            .testTag("music_download_button")
                    ) {
                        when {
                            isDownloaded -> {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = flat.offlineGreen,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            isDownloading -> {
                                Box(contentAlignment = Alignment.Center) {
                                    if (downloadProgress != null && downloadProgress in 0f..1f) {
                                        CircularProgressIndicator(
                                            progress = { downloadProgress },
                                            strokeWidth = 2.5.dp,
                                            color = flat.accentText,
                                            trackColor = flat.divider,
                                            modifier = Modifier.size(24.dp)
                                        )
                                        Text(
                                            text = "${(downloadProgress * 100).toInt()}",
                                            fontFamily = ManropeFontFamily,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = 8.sp,
                                            color = flat.accentText
                                        )
                                    } else {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.5.dp,
                                            color = flat.accentText,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Outlined.CloudDownload,
                                    contentDescription = null,
                                    tint = if (hasTrack) flat.text else flat.muted,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
                    }
                }

                Box {
                    MusicFlatIconButton(
                        onClick = { showMenu = true },
                        contentDescription = "More options",
                        visualSize = 40.dp,
                        modifier = Modifier.testTag("music_menu_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.MoreVert,
                            contentDescription = null,
                            tint = flat.text,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        containerColor = flat.surface,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        modifier = Modifier.border(1.dp, flat.divider, RoundedCornerShape(12.dp))
                    ) {
                        DropdownMenuItem(
                            text = { Text("Your Library", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.text) },
                            leadingIcon = { Icon(Icons.Outlined.LibraryMusic, contentDescription = null, tint = flat.accentText) },
                            onClick = { showMenu = false; onOpenLibrary() }
                        )
                        DropdownMenuItem(
                            text = { Text("Add songs from device", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.text) },
                            leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null, tint = flat.accentText) },
                            onClick = { showMenu = false; onAddSongs() }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (playbackState.shuffleEnabled) "Shuffle: On" else "Shuffle: Off",
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (playbackState.shuffleEnabled) flat.accentText else flat.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Shuffle,
                                    contentDescription = null,
                                    tint = if (playbackState.shuffleEnabled) flat.accentText else flat.muted
                                )
                            },
                            onClick = { showMenu = false; onToggleShuffle() }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (playbackState.aiOnlineModeEnabled) "AI Pick: Online Gemini" else "AI Pick: Offline Taste",
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = flat.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    contentDescription = null,
                                    tint = if (playbackState.aiOnlineModeEnabled) flat.accentText else flat.muted
                                )
                            },
                            onClick = {
                                showMenu = false
                                onToggleAiOnlineMode(!playbackState.aiOnlineModeEnabled)
                            }
                        )
                        if (activeTrack != null) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        if (activeTrack.isOffline) "Remove offline copy" else "Keep offline",
                                        fontFamily = ManropeFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        color = flat.text
                                    )
                                },
                                leadingIcon = { Icon(Icons.Outlined.CloudDownload, contentDescription = null, tint = flat.accentText) },
                                onClick = { showMenu = false; onKeepOffline() }
                            )
                            DropdownMenuItem(
                                text = { Text("Share song", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.text) },
                                leadingIcon = { Icon(Icons.Outlined.Share, contentDescription = null, tint = flat.text) },
                                onClick = { showMenu = false; onShareTrack() }
                            )
                            DropdownMenuItem(
                                text = { Text("Track details", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.text) },
                                leadingIcon = { Icon(Icons.Outlined.Info, contentDescription = null, tint = flat.text) },
                                onClick = { showMenu = false; onOpenDetails() }
                            )
                            DropdownMenuItem(
                                text = { Text("Remove from queue", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.danger) },
                                leadingIcon = { Icon(Icons.Outlined.DeleteOutline, contentDescription = null, tint = flat.danger) },
                                onClick = { showMenu = false; onRequestDelete(activeTrack) }
                            )
                        }
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (isDarkTheme) "Switch to Soft Light" else "Switch to Midnight Dim",
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    color = flat.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
                                    contentDescription = null,
                                    tint = flat.text
                                )
                            },
                            onClick = { showMenu = false; onToggleTheme() }
                        )
                        DropdownMenuItem(
                            text = { Text("Back", fontFamily = ManropeFontFamily, fontWeight = FontWeight.SemiBold, color = flat.muted) },
                            leadingIcon = { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = flat.muted) },
                            onClick = { showMenu = false; onBack() }
                        )
                    }
                }
            }

            // Status Banner (flat, zero shadow)
            playbackState.statusBanner?.let { banner ->
                Spacer(Modifier.height(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(flat.surface)
                        .border(1.dp, flat.divider, RoundedCornerShape(14.dp))
                        .clickable(onClick = onDismissBanner)
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("music_status_banner")
                ) {
                    Text(
                        text = banner,
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = flat.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "OK",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 12.sp,
                        color = flat.accentText
                    )
                }
            }

            Spacer(Modifier.height(if (compactHeight) 14.dp else 28.dp))

            // 260dp Album Art + 240dp Vinyl Record peeking behind (12s/rev, resumes exact angle)
            val displayTitle = activeTrack?.let {
                AudioMetadataNormalizer.cleanDisplayTitle(
                    activeMeta?.title?.takeIf { t -> t.isNotBlank() } ?: it.title,
                    it.filename
                )
            } ?: "No Track Selected"

            FlatVinylArtworkShowcase(
                trackId = activeTrack?.id,
                artworkPath = resolvedArtworkPath,
                title = displayTitle,
                isSpinning = isSpinning,
                artSize = artSize,
                recordSize = recordSize,
                recordPeek = recordPeek,
                accentColor = accentColors.primary
            )

            Spacer(Modifier.height(if (compactHeight) 18.dp else 28.dp))

            // Title (max 2 lines + ellipsis)
            Text(
                text = displayTitle,
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 22.sp,
                lineHeight = 28.sp,
                color = flat.text,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .testTag("music_track_title")
            )

            val artistText = remember(activeTrack, activeMeta) {
                if (activeTrack == null) {
                    "Go back to browse your songs"
                } else {
                    AudioMetadataNormalizer.displayArtistOrDefault(
                        activeMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeTrack.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeTrack.albumArtist
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = artistText,
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                color = flat.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .testTag("music_artist_album")
            )

            if (activeTrack != null) {
                val effectiveBitrate = activeMeta?.bitrateKbps?.takeIf { it > 0 } ?: activeTrack.bitrateKbps
                val effectiveEstimated = if (activeMeta != null && activeMeta.bitrateKbps > 0) {
                    activeMeta.isBitrateEstimated
                } else {
                    activeTrack.isBitrateEstimated
                }
                val qualityLine = AudioMetadataNormalizer.formatAudioQualityLine(
                    formatLabel = activeTrack.formatLabel,
                    sampleRateHz = activeMeta?.sampleRateHz?.takeIf { it > 0 } ?: activeTrack.sampleRateHz,
                    bitDepth = activeMeta?.bitDepth?.takeIf { it > 0 } ?: activeTrack.bitDepth,
                    bitrateKbps = effectiveBitrate,
                    isEstimatedBitrate = effectiveEstimated
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = qualityLine,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    letterSpacing = 0.6.sp,
                    color = flat.accentText,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(flat.surface)
                        .border(1.dp, flat.divider, RoundedCornerShape(999.dp))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                        .testTag("music_audio_quality_badge")
                )
            }

            if (!playbackState.errorMessage.isNullOrBlank() && activeTrack != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(flat.surface)
                        .border(1.dp, flat.danger.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("music_error_banner")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = flat.danger,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = playbackState.errorMessage,
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = flat.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    MusicFlatPillButton(
                        onClick = { onRetryTrack(activeTrack.id) },
                        containerColor = flat.activeRowTint,
                        borderColor = Color.Transparent,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = "Retry",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.sp,
                            color = flat.accentText
                        )
                    }
                }
            }

            Spacer(Modifier.height(if (compactHeight) 14.dp else 22.dp))

            // Flight-Path Progress Bar (Canvas 350×72, frame-isolated position reads)
            FlightPathProgressBar(
                positionMsProvider = { latestPositionMs.value },
                durationMs = totalMs,
                accentColors = accentColors,
                canSeek = hasTrack && totalMs > 0L,
                isBuffering = playbackState.isBuffering || playbackState.isLoadingFile,
                onSeekToMs = onSeekTo
            )

            Spacer(Modifier.height(if (compactHeight) 16.dp else 24.dp))

            // Controls: Repeat (off/all/one distinct) · Previous · Play/Pause · Next · Equalizer
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                val repeatMode = playbackState.repeatMode
                val repeatIcon = if (repeatMode == RepeatMode.ONE) {
                    Icons.Rounded.RepeatOne
                } else {
                    Icons.Rounded.Repeat
                }
                val repeatContainer = when (repeatMode) {
                    RepeatMode.OFF -> Color.Transparent
                    RepeatMode.ALL -> flat.activeRowTint
                    RepeatMode.ONE -> flat.accentFill
                }
                val repeatTint = when (repeatMode) {
                    RepeatMode.OFF -> flat.muted
                    RepeatMode.ALL -> flat.accentText
                    RepeatMode.ONE -> flat.onAccent
                }
                val repeatBorder = when (repeatMode) {
                    RepeatMode.ALL -> flat.accentFill.copy(alpha = 0.5f)
                    else -> null
                }
                MusicFlatIconButton(
                    onClick = onCycleRepeat,
                    contentDescription = "Repeat mode: ${repeatMode.name.lowercase()}",
                    enabled = hasTrack,
                    visualSize = 42.dp,
                    containerColor = repeatContainer,
                    borderColor = repeatBorder,
                    modifier = Modifier.testTag("music_repeat_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = repeatIcon,
                            contentDescription = null,
                            tint = repeatTint,
                            modifier = Modifier.size(21.dp)
                        )
                        if (repeatMode == RepeatMode.ALL) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .offset(y = 10.dp)
                                    .size(4.dp)
                                    .clip(CircleShape)
                                    .background(flat.accentText)
                            )
                        }
                    }
                }

                MusicFlatIconButton(
                    onClick = onPrevious,
                    contentDescription = "Previous track",
                    enabled = playbackState.canSkipPrevious,
                    visualSize = 48.dp,
                    containerColor = flat.surface,
                    borderColor = flat.divider,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("music_previous_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipPrevious,
                        contentDescription = null,
                        tint = if (playbackState.canSkipPrevious) flat.text else flat.muted.copy(alpha = 0.45f),
                        modifier = Modifier.size(28.dp)
                    )
                }

                MusicFlatIconButton(
                    onClick = onTogglePlayPause,
                    contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                    enabled = hasTrack,
                    isAccent = true,
                    visualSize = if (compactWidth) 64.dp else 72.dp,
                    modifier = Modifier
                        .size(if (compactWidth) 68.dp else 76.dp)
                        .testTag("music_play_pause_button")
                ) {
                    if (playbackState.isLoadingFile || playbackState.isBuffering) {
                        CircularProgressIndicator(
                            color = flat.onAccent,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(28.dp)
                        )
                    } else {
                        Icon(
                            imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = flat.onAccent,
                            modifier = Modifier.size(if (compactWidth) 32.dp else 36.dp)
                        )
                    }
                }

                MusicFlatIconButton(
                    onClick = onNext,
                    contentDescription = "Next track",
                    enabled = playbackState.canSkipNext,
                    visualSize = 48.dp,
                    containerColor = flat.surface,
                    borderColor = flat.divider,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("music_next_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.SkipNext,
                        contentDescription = null,
                        tint = if (playbackState.canSkipNext) flat.text else flat.muted.copy(alpha = 0.45f),
                        modifier = Modifier.size(28.dp)
                    )
                }

                MusicFlatIconButton(
                    onClick = onOpenEqualizer,
                    contentDescription = "Equalizer",
                    visualSize = 42.dp,
                    containerColor = if (playbackState.equalizerState.enabled) flat.activeRowTint else Color.Transparent,
                    borderColor = if (playbackState.equalizerState.enabled) flat.accentFill.copy(alpha = 0.5f) else null,
                    modifier = Modifier.testTag("music_equalizer_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.GraphicEq,
                        contentDescription = null,
                        tint = if (playbackState.equalizerState.enabled) flat.accentText else flat.muted,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            Spacer(Modifier.height(if (compactHeight) 16.dp else 24.dp))

            // AI reason badge when present
            androidx.compose.animation.AnimatedVisibility(
                visible = !playbackState.aiPickReason.isNullOrBlank() && !playbackState.isPickingAiSong,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(flat.surface)
                        .border(1.dp, flat.divider, RoundedCornerShape(999.dp))
                        .clickable(onClick = onDismissAiReason)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("music_ai_reason_badge")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        tint = flat.accentText,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = playbackState.aiPickReason.orEmpty(),
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = flat.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Bottom Row: Queue · AI Pick For Me
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp)
            ) {
                MusicFlatPillButton(
                    onClick = onOpenQueue,
                    containerColor = flat.surface,
                    borderColor = flat.divider,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("music_queue_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                        contentDescription = null,
                        tint = flat.text,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Queue",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = flat.text,
                        maxLines = 1
                    )
                }

                MusicFlatPillButton(
                    onClick = onPickAiSong,
                    enabled = playbackState.musicQueue.isNotEmpty() && !playbackState.isPickingAiSong,
                    containerColor = flat.surface,
                    borderColor = flat.accentFill.copy(alpha = 0.45f),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .testTag("music_ai_pick_button")
                ) {
                    if (playbackState.isPickingAiSong) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = flat.accentText,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = flat.accentText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (playbackState.isPickingAiSong) "Picking…" else "AI Pick For Me",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = flat.accentText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (!hasTrack) {
                Spacer(Modifier.height(10.dp))
                MusicFlatPillButton(
                    onClick = onAddSongs,
                    isAccent = true,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = flat.onAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Add songs from device",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        color = flat.onAccent
                    )
                }
            }
        }
    }
}

@Composable
private fun FlatVinylArtworkShowcase(
    trackId: String?,
    artworkPath: String?,
    title: String,
    isSpinning: Boolean,
    artSize: Dp,
    recordSize: Dp,
    recordPeek: Dp,
    accentColor: Color
) {
    val flat = currentMusicFlatColors()
    val animationsEnabled = LocalAnimationsEnabled.current
    var vinylAngle by remember { mutableFloatStateOf(0f) }

    // Turn once per 12 s ONLY while audio plays; pause & resume from exact same angle
    LaunchedEffect(isSpinning, animationsEnabled) {
        if (isSpinning && animationsEnabled) {
            var lastFrameNs = withFrameNanos { it }
            while (isActive) {
                val frameNs = withFrameNanos { it }
                val dtSec = ((frameNs - lastFrameNs).coerceIn(0L, 100_000_000L)) / 1_000_000_000f
                lastFrameNs = frameNs
                vinylAngle = (vinylAngle + dtSec * 30f) % 360f
            }
        }
    }

    val totalWidth = (artSize + recordPeek).coerceAtLeast(artSize)
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier
            .width(totalWidth)
            .height(artSize)
    ) {
        // 240dp Vinyl record behind artwork
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .size(recordSize)
                .graphicsLayer { rotationZ = vinylAngle }
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                // Flat vinyl disc body
                drawCircle(
                    color = if (flat.isDark) Color(0xFF0D0E11) else Color(0xFF1D1E22),
                    radius = r,
                    center = center
                )
                // Subtle flat grooves
                val grooveColor = Color.White.copy(alpha = if (flat.isDark) 0.08f else 0.11f)
                listOf(0.86f, 0.72f, 0.58f, 0.44f).forEach { factor ->
                    drawCircle(
                        color = grooveColor,
                        radius = r * factor,
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }
                // Highlight wedge so rotation is clearly legible
                drawLine(
                    color = accentColor.copy(alpha = 0.65f),
                    start = Offset(center.x, center.y - r * 0.24f),
                    end = Offset(center.x, center.y - r * 0.90f),
                    strokeWidth = 2.dp.toPx()
                )
                // Center label
                drawCircle(
                    color = accentColor,
                    radius = r * 0.24f,
                    center = center
                )
                // Spindle hole
                drawCircle(
                    color = flat.background,
                    radius = r * 0.06f,
                    center = center
                )
            }
        }

        // 260dp Album artwork (radius 22dp, zero shadow)
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(artSize)
                .clip(RoundedCornerShape(22.dp))
                .border(1.dp, flat.divider, RoundedCornerShape(22.dp))
        ) {
            MusicCoverArtwork(
                trackId = trackId,
                artworkPath = artworkPath,
                contentDescription = title,
                cornerRadius = 22.dp,
                gap = 0.dp,
                showShadow = false,
                surfaceColor = flat.surface,
                iconSize = 54.dp,
                decodeMaxPx = 768,
                enableCrossfade = true,
                useDiskCacheKey = true,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}
