package com.example.audio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.storage.ThumbnailCacheKeyBuilder
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuRaised
import java.io.File

/**
 * Tracks whether the global floating mini-player bar has been explicitly dismissed with X
 * for the current active playback session.
 *
 * Rules:
 * - Visible ONLY while playback is actively playing (`isPlaying == true`) on a non-excluded route.
 * - Pressing X dismisses the bar without stopping/pausing playback or deleting the song.
 * - Automatically resets dismissal when playback pauses & resumes (`!wasPlaying && isPlaying`)
 *   or when a different track starts (`activeTrackId != lastTrackId`).
 */
class MiniPlayerVisibilityTracker {
    var dismissed: Boolean = false
        private set

    private var lastTrackId: String? = null
    private var wasPlaying: Boolean = false

    fun onPlaybackUpdated(isPlaying: Boolean, activeTrackId: String?) {
        if (!isPlaying || activeTrackId == null) {
            dismissed = false
        } else if (activeTrackId != lastTrackId || !wasPlaying) {
            dismissed = false
        }
        wasPlaying = isPlaying
        lastTrackId = activeTrackId
    }

    fun dismiss() {
        dismissed = true
    }

    fun shouldShow(
        isPlaying: Boolean,
        hasActiveTrack: Boolean,
        isHiddenRoute: Boolean
    ): Boolean {
        return isPlaying && hasActiveTrack && !dismissed && !isHiddenRoute
    }
}

@Composable
fun FloatingMusicMiniPlayerBar(
    playbackState: AudioPlaybackState,
    visible: Boolean,
    bottomClearance: Dp,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val context = LocalContext.current
    val activeTrack = playbackState.activeMusicTrack
    val activeCloud = playbackState.activeTrack
    val trackId = activeTrack?.id ?: activeCloud?.internalId
    val liveMeta = trackId?.let { playbackState.trackMetadataMap[it] } ?: playbackState.activeMeta

    val displayTitle = remember(trackId, liveMeta?.title, activeTrack?.title, activeCloud?.originalFilename) {
        val rawTitle = liveMeta?.title?.takeIf { it.isNotBlank() }
            ?: activeTrack?.title?.takeIf { it.isNotBlank() }
            ?: activeCloud?.originalFilename
            ?: "Playing Audio"
        val filename = activeTrack?.filename ?: activeCloud?.originalFilename ?: rawTitle
        AudioMetadataNormalizer.cleanDisplayTitle(rawTitle, filename)
    }

    val displayArtist = remember(trackId, liveMeta?.artist, activeTrack?.artist, liveMeta?.albumArtist, activeTrack?.albumArtist) {
        val filename = activeTrack?.filename ?: activeCloud?.originalFilename ?: ""
        AudioMetadataNormalizer.cleanDisplayArtist(
            liveMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: activeTrack?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: liveMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: activeTrack?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
            filename
        )
    }

    val artworkFile = remember(liveMeta?.artworkPath, activeTrack?.artworkPath, activeCloud?.thumbnailLocalPath) {
        val explicitArt = listOfNotNull(
            liveMeta?.artworkPath,
            activeTrack?.artworkPath
        ).firstNotNullOfOrNull { path ->
            path.takeIf { ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = false) }
                ?.let(::File)
                ?.takeIf { it.exists() && it.length() > 0L }
        }
        explicitArt ?: activeCloud?.thumbnailLocalPath
            ?.takeIf { ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = true) }
            ?.let(::File)
            ?.takeIf { it.exists() && it.length() > 0L }
    }

    val durationMs = playbackState.durationMs.takeIf { it > 0L }
        ?: liveMeta?.durationMs?.takeIf { it > 0L }
        ?: activeTrack?.durationMs
        ?: 0L
    val progress = if (durationMs > 0L) {
        (playbackState.positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    AnimatedVisibility(
        visible = visible && (activeTrack != null || activeCloud != null),
        enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
        exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = bottomClearance)
    ) {
        val shape = RoundedCornerShape(20.dp)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .neuRaised(
                        shape = shape,
                        fillColor = colors.surface,
                        shadowOffset = 6.dp,
                        blurRadius = 14.dp
                    )
                    .clip(shape)
                    .clickable(onClick = onOpenNowPlaying)
                    .testTag("floating_mini_player_bar")
            ) {
                CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 7.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.surfaceMuted)
                        ) {
                            if (artworkFile != null) {
                                val miniStorageSource = activeTrack?.sourceType?.name ?: "CLOUD"
                                val miniArtKey = remember(miniStorageSource, trackId, artworkFile.lastModified(), artworkFile.length()) {
                                    ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                                        storageSource = miniStorageSource,
                                        stableUniqueIdOrHash = "${trackId?.takeIf { it.isNotBlank() } ?: artworkFile.name}_${artworkFile.length()}_${artworkFile.lastModified()}",
                                        sizeBucketPx = 144
                                    )
                                }
                                val thumbReq = remember(artworkFile.absolutePath, miniArtKey) {
                                    ImageRequest.Builder(context)
                                        .data(artworkFile)
                                        .size(144, 144)
                                        .memoryCachePolicy(CachePolicy.ENABLED)
                                        .diskCachePolicy(CachePolicy.ENABLED)
                                        .memoryCacheKey(miniArtKey)
                                        .diskCacheKey(miniArtKey)
                                        .crossfade(false)
                                        .build()
                                }
                                CoverThumb(
                                    model = thumbReq,
                                    cacheKey = miniArtKey,
                                    contentDescription = displayTitle,
                                    outerRadius = 12.dp,
                                    gap = 0.dp,
                                    showShadow = false,
                                    modifier = Modifier.size(44.dp),
                                    placeholder = {
                                        Icon(
                                            imageVector = Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = displayTitle,
                                    tint = colors.accent,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Column(
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = displayTitle,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.5.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("mini_player_title")
                            )
                            if (!displayArtist.isNullOrBlank()) {
                                Text(
                                    text = displayArtist,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    color = colors.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.testTag("mini_player_artist")
                                )
                            }
                        }

                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("mini_player_play_pause_button")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent.copy(alpha = 0.14f))
                            ) {
                                Icon(
                                    imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (playbackState.isPlaying) "Pause music" else "Play music",
                                    tint = colors.accent,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("mini_player_close_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Hide mini player",
                                tint = colors.mutedText,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }

                    if (durationMs > 0L) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp)
                                .padding(bottom = 6.dp)
                                .height(2.5.dp)
                                .clip(CircleShape)
                                .background(colors.mutedText.copy(alpha = 0.18f))
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(progress.coerceAtLeast(0.02f))
                                    .height(2.5.dp)
                                    .clip(CircleShape)
                                    .background(colors.accent)
                            )
                        }
                    }
                }
            }
        }
    }
}
