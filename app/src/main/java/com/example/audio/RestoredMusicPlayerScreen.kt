package com.example.audio

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.ThemePreference

/**
 * Restored previous Music Player host:
 * Opens directly into [MusicLibraryScreen] showing song name, artist, album, duration,
 * and cover artwork; tapping any track opens [NowPlayingContent] immediately with no
 * intermediate menus or selection steps.
 */
@Composable
fun RestoredMusicPlayerScreen(
    playbackState: AudioPlaybackState,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onPlayTrack: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onAddSongsFromUri: (List<android.net.Uri>) -> Unit,
    onShareTrack: (String) -> Unit,
    onKeepOffline: (String) -> Unit,
    onRemoveFromPlayer: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onSetQueueAndPlay: (List<String>, String) -> Unit,
    onSelectSortMode: (LibrarySortMode) -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onPickAiSong: () -> Unit,
    onToggleAiOnlineMode: (Boolean) -> Unit,
    onDismissAiReason: () -> Unit,
    onSetEqualizerEnabled: (Boolean) -> Unit,
    onSelectEqualizerPreset: (String) -> Unit,
    onSetEqualizerBandLevel: (Int, Int) -> Unit,
    initialShowNowPlaying: Boolean = false,
    onDownloadTrack: (String) -> Unit = {},
    onDownloadTracks: (List<String>) -> Unit = {},
    onDeleteTracks: (List<String>) -> Unit = {},
    onRescanMetadata: () -> Unit = {},
    onPlayNext: (String) -> Unit = {},
    onAddToQueue: (String) -> Unit = {},
    onSetFavoritesOnly: ((Boolean) -> Unit)? = null,
    themePreference: ThemePreference? = null,
    activeDownloadProgress: Float? = null,
    onOpenQueue: (() -> Unit)? = null,
    onMoveUpcoming: (trackId: String, targetTrackId: String) -> Unit = { _, _ -> },
    onRemoveUpcoming: (String) -> Unit = {},
    onClearUpcoming: () -> Unit = {},
    onUndoClearUpcoming: () -> Unit = {}
) {
    val context = LocalContext.current
    var askedNotificationOnce by remember { mutableStateOf(false) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onAddSongsFromUri(uris)
    }

    val ensureNotificationPermission = {
        if (!askedNotificationOnce && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            askedNotificationOnce = true
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    var showNowPlaying by rememberSaveable(initialShowNowPlaying) { mutableStateOf(initialShowNowPlaying) }
    LaunchedEffect(initialShowNowPlaying) {
        if (initialShowNowPlaying) {
            showNowPlaying = true
        }
    }
    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    var showQueueSheet by rememberSaveable { mutableStateOf(false) }
    var detailsTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var deleteConfirmTrack by remember { mutableStateOf<MusicTrack?>(null) }

    val animationsEnabled = LocalAnimationsEnabled.current
    val activeTrack = playbackState.activeMusicTrack
    val liveMetaMap = playbackState.trackMetadataMap

    MusicFlatTheme(themePreference = themePreference) {
        val flat = currentMusicFlatColors()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(flat.background)
        ) {
            AnimatedContent(
                targetState = showNowPlaying,
                transitionSpec = {
                    if (!animationsEnabled) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (targetState) {
                        (slideInHorizontally(tween(TeleVaultMotion.FolderSlideMs, easing = TeleVaultMotion.DefaultEasing)) { it / 3 } +
                            fadeIn(tween(TeleVaultMotion.FolderFadeMs, easing = TeleVaultMotion.DefaultEasing))) togetherWith
                            fadeOut(tween(140, easing = TeleVaultMotion.DefaultEasing))
                    } else {
                        fadeIn(tween(160, easing = TeleVaultMotion.DefaultEasing)) togetherWith
                            (slideOutHorizontally(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing)) { it / 3 } +
                                fadeOut(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing)))
                    }
                },
                label = "restored_music_player_host"
            ) { nowPlayingOpen ->
                if (!nowPlayingOpen) {
                    MusicLibraryScreen(
                        playbackState = playbackState,
                        onBackToNowPlaying = onBack,
                        onOpenNowPlaying = { showNowPlaying = true },
                        onPlayTrackFromList = { orderedIds, startId ->
                            ensureNotificationPermission()
                            onSetQueueAndPlay(orderedIds, startId)
                            showNowPlaying = true
                        },
                        onTogglePlayPause = {
                            ensureNotificationPermission()
                            onTogglePlayPause()
                        },
                        onToggleFavorite = onToggleFavorite,
                        onSelectSortMode = onSelectSortMode,
                        onToggleFavoritesOnly = onToggleFavoritesOnly,
                        onAddSongs = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                        onDownloadSelected = onDownloadTracks,
                        onDeleteSelected = onDeleteTracks,
                        onRescanMetadata = onRescanMetadata,
                        onNext = onNext,
                        onPlayNext = onPlayNext,
                        onAddToQueue = onAddToQueue,
                        onSetFavoritesOnly = onSetFavoritesOnly
                    )
                } else {
                BackHandler {
                    if (initialShowNowPlaying) onBack() else showNowPlaying = false
                }
                NowPlayingContent(
                    playbackState = playbackState,
                    isDarkTheme = isDarkTheme,
                    onBack = {
                        if (initialShowNowPlaying) onBack() else showNowPlaying = false
                    },
                    onOpenLibrary = { showNowPlaying = false },
                    onToggleTheme = onToggleTheme,
                    onTogglePlayPause = {
                        ensureNotificationPermission()
                        onTogglePlayPause()
                    },
                    onSeekTo = onSeekTo,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onToggleShuffle = onToggleShuffle,
                    onCycleRepeat = onCycleRepeat,
                    onOpenEqualizer = { showEqualizer = true },
                    onToggleFavorite = {
                        activeTrack?.let { onToggleFavorite(it.id) }
                    },
                    onAddSongs = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                    onShareTrack = {
                        activeTrack?.let { onShareTrack(it.id) }
                    },
                    onKeepOffline = {
                        activeTrack?.let { onKeepOffline(it.id) }
                    },
                    onOpenDetails = {
                        activeTrack?.let { detailsTrack = it }
                    },
                    onRequestDelete = { target -> deleteConfirmTrack = target },
                    onDismissBanner = onDismissBanner,
                    onRetryTrack = { id -> onPlayTrack(id) },
                    onPickAiSong = {
                        ensureNotificationPermission()
                        onPickAiSong()
                    },
                    onToggleAiOnlineMode = onToggleAiOnlineMode,
                    onDismissAiReason = onDismissAiReason,
                    onDownloadTrack = activeTrack?.let { target ->
                        { onDownloadTrack(target.id) }
                    },
                    downloadProgress = activeDownloadProgress,
                    onOpenQueue = onOpenQueue ?: { showQueueSheet = true }
                )
            }
        }

        if (showQueueSheet) {
            MusicQueueBottomSheet(
                playbackState = playbackState,
                onDismiss = { showQueueSheet = false },
                onPlayTrack = { id ->
                    ensureNotificationPermission()
                    onPlayTrack(id)
                    showQueueSheet = false
                },
                onMoveUpcoming = onMoveUpcoming,
                onRemoveUpcoming = onRemoveUpcoming,
                onClearUpcoming = onClearUpcoming,
                onUndoClearUpcoming = onUndoClearUpcoming
            )
        }

        if (showEqualizer) {
            MusicEqualizerDialog(
                state = playbackState.equalizerState,
                onToggleEnabled = onSetEqualizerEnabled,
                onSelectPreset = onSelectEqualizerPreset,
                onBandLevelChange = onSetEqualizerBandLevel,
                onDismiss = { showEqualizer = false }
            )
        }

        detailsTrack?.let { target ->
            val meta = liveMetaMap[target.id] ?: if (target.id == activeTrack?.id) playbackState.activeMeta else null
            val dur = if (target.id == activeTrack?.id && playbackState.durationMs > 0L) {
                playbackState.durationMs
            } else {
                meta?.durationMs?.takeIf { it > 0L } ?: target.durationMs
            }
            TrackDetailsDialog(
                track = target,
                meta = meta,
                durationMs = dur,
                onDismiss = { detailsTrack = null }
            )
        }

        deleteConfirmTrack?.let { target ->
            MusicFlatDialog(
                onDismissRequest = { deleteConfirmTrack = null },
                title = "Remove from Player?"
            ) {
                Text(
                    text = "Remove \"${target.displayTitle}\" from your music queue? Your device files and TeleVault cloud files will NOT be deleted.",
                    fontFamily = ManropeFontFamily,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                    fontSize = 14.sp,
                    color = flat.muted
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MusicFlatPillButton(
                        onClick = { deleteConfirmTrack = null },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "Cancel",
                            fontFamily = ManropeFontFamily,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = flat.text
                        )
                    }
                    MusicFlatPillButton(
                        onClick = {
                            onRemoveFromPlayer(target.id)
                            deleteConfirmTrack = null
                        },
                        containerColor = flat.danger,
                        borderColor = androidx.compose.ui.graphics.Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            "Remove",
                            fontFamily = ManropeFontFamily,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = androidx.compose.ui.graphics.Color.White
                        )
                    }
                }
            }
        }
    }
    }
}
