package com.example.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.HashUtils

/**
 * Pure helper functions for splitting the active queue into current and upcoming tracks
 * and computing safe drag reorder targets.
 */
object QueueSheetMath {
    fun splitCurrentAndUpcoming(
        effectiveQueue: List<MusicTrack>,
        activeTrackId: String?
    ): Pair<MusicTrack?, List<MusicTrack>> {
        if (effectiveQueue.isEmpty()) return null to emptyList()
        val activeIdx = if (activeTrackId != null) {
            effectiveQueue.indexOfFirst { it.id == activeTrackId }
        } else {
            -1
        }
        return if (activeIdx >= 0) {
            val current = effectiveQueue[activeIdx]
            val upcoming = if (activeIdx + 1 < effectiveQueue.size) {
                effectiveQueue.subList(activeIdx + 1, effectiveQueue.size)
            } else {
                emptyList()
            }
            current to upcoming
        } else {
            null to effectiveQueue
        }
    }

    fun moveIndexForDelta(
        currentIndex: Int,
        dragOffsetPx: Float,
        rowHeightPx: Float,
        listSize: Int
    ): Int? {
        if (listSize <= 1 || rowHeightPx <= 1f) return null
        val steps = when {
            dragOffsetPx > rowHeightPx * 0.65f -> 1
            dragOffsetPx < -rowHeightPx * 0.65f -> -1
            else -> 0
        }
        if (steps == 0) return null
        val target = (currentIndex + steps).coerceIn(0, listSize - 1)
        return if (target != currentIndex) target else null
    }
}

/**
 * Flat "Up next" bottom sheet backed by real Media3 playlist operations
 * (`moveMediaItem`, `removeMediaItems`, and Clear + Undo).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicQueueBottomSheet(
    playbackState: AudioPlaybackState,
    onDismiss: () -> Unit,
    onPlayTrack: (String) -> Unit,
    onMoveUpcoming: (trackId: String, targetTrackId: String) -> Unit,
    onRemoveUpcoming: (String) -> Unit,
    onClearUpcoming: () -> Unit,
    onUndoClearUpcoming: () -> Unit
) {
    val flat = currentMusicFlatColors()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val density = LocalDensity.current
    val rowHeightPx = remember(density) { with(density) { 64.dp.toPx() } }

    val effectiveQueue = remember(
        playbackState.musicQueue,
        playbackState.activeMusicTrack?.id,
        playbackState.clearedUpcomingIds
    ) {
        playbackState.effectiveQueue
    }
    val (currentTrack, upcomingTracks) = remember(effectiveQueue, playbackState.activeMusicTrack?.id) {
        QueueSheetMath.splitCurrentAndUpcoming(effectiveQueue, playbackState.activeMusicTrack?.id)
    }
    val latestUpcoming by rememberUpdatedState(upcomingTracks)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = flat.surface,
        tonalElevation = 0.dp,
        scrimColor = Color.Black.copy(alpha = 0.45f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(flat.divider)
                )
            }
        },
        modifier = Modifier.testTag("queue_bottom_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            // Header: "Up next" · count · Clear · Close
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 8.dp, top = 4.dp, bottom = 8.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Up next",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                        color = flat.text,
                        maxLines = 1
                    )
                    Text(
                        text = "${upcomingTracks.size} upcoming",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = flat.muted,
                        maxLines = 1
                    )
                }

                if (upcomingTracks.isNotEmpty()) {
                    MusicFlatPillButton(
                        onClick = onClearUpcoming,
                        containerColor = Color.Transparent,
                        borderColor = flat.divider,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("queue_clear_button")
                    ) {
                        Text(
                            text = "Clear",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = flat.danger
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }

                MusicFlatIconButton(
                    onClick = onDismiss,
                    contentDescription = "Close queue",
                    visualSize = 36.dp,
                    modifier = Modifier.testTag("queue_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = flat.text,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Inline Undo bar after Clear (upcoming only)
            androidx.compose.animation.AnimatedVisibility(visible = playbackState.canUndoClearUpcoming) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(flat.background)
                        .border(1.dp, flat.divider, RoundedCornerShape(12.dp))
                        .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    Text(
                        text = "Upcoming queue cleared",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = flat.text,
                        modifier = Modifier.weight(1f)
                    )
                    MusicFlatPillButton(
                        onClick = onUndoClearUpcoming,
                        containerColor = flat.activeRowTint,
                        borderColor = Color.Transparent,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("queue_undo_clear_button")
                    ) {
                        Text(
                            text = "Undo",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = flat.accentText
                        )
                    }
                }
            }

            // Current Song Card
            if (currentTrack != null) {
                val meta = playbackState.trackMetadataMap[currentTrack.id] ?: playbackState.activeMeta
                val title = AudioMetadataNormalizer.cleanDisplayTitle(
                    meta?.title?.takeIf { it.isNotBlank() } ?: currentTrack.title,
                    currentTrack.filename
                )
                val artist = AudioMetadataNormalizer.displayArtistOrDefault(
                    meta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: currentTrack.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: meta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: currentTrack.albumArtist
                )
                val durMs = meta?.durationMs?.takeIf { it > 0L } ?: currentTrack.durationMs
                val tail = listOfNotNull(
                    currentTrack.formatLabel.takeIf { it.isNotBlank() }?.uppercase(),
                    if (durMs > 0L) HashUtils.formatDuration((durMs / 1000L).toInt()) else null
                ).joinToString(" · ")

                Text(
                    text = "Now playing",
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = flat.accentText,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(flat.activeRowTint)
                        .border(1.dp, flat.accentFill.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("queue_current_track")
                ) {
                    MusicCoverArtwork(
                        trackId = currentTrack.id,
                        artworkPath = meta?.artworkPath?.takeIf { it.isNotBlank() } ?: currentTrack.artworkPath,
                        contentDescription = title,
                        cornerRadius = 8.dp,
                        gap = 0.dp,
                        showShadow = false,
                        surfaceColor = flat.divider,
                        iconSize = 18.dp,
                        decodeMaxPx = 256,
                        storageSource = currentTrack.sourceType.name,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = flat.accentText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (tail.isNotEmpty()) "$artist · $tail" else artist,
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = flat.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            HorizontalDivider(thickness = 1.dp, color = flat.divider)

            // Upcoming List or Empty State
            if (upcomingTracks.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 32.dp, vertical = 36.dp)
                        .testTag("queue_empty_state")
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(flat.background)
                                .border(1.dp, flat.divider, CircleShape)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                                contentDescription = null,
                                tint = flat.muted,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Text(
                            text = "No upcoming songs",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 15.sp,
                            color = flat.text
                        )
                        Text(
                            text = if (playbackState.canUndoClearUpcoming) {
                                "Tap Undo above to restore the cleared songs."
                            } else {
                                "Use Add to queue or Play next from your library."
                            },
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            color = flat.muted,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp)
                        .testTag("queue_upcoming_list")
                ) {
                    itemsIndexed(
                        items = upcomingTracks,
                        key = { _, item -> "audio_${item.sourceType.name}_${item.id}" },
                        contentType = { _, _ -> "audio_track" }
                    ) { idx, track ->
                        val liveMeta = playbackState.trackMetadataMap[track.id]
                        var dragOffsetY by remember(track.id) { mutableFloatStateOf(0f) }
                        var isDragging by remember(track.id) { mutableStateOf(false) }

                        val title = AudioMetadataNormalizer.cleanDisplayTitle(
                            liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
                            track.filename
                        )
                        val artist = AudioMetadataNormalizer.displayArtistOrDefault(
                            liveMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                ?: track.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                ?: liveMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                ?: track.albumArtist
                        )
                        val durMs = liveMeta?.durationMs?.takeIf { it > 0L } ?: track.durationMs
                        val tail = listOfNotNull(
                            track.formatLabel.takeIf { it.isNotBlank() }?.uppercase(),
                            if (durMs > 0L) HashUtils.formatDuration((durMs / 1000L).toInt()) else null
                        ).joinToString(" · ")

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer { translationY = dragOffsetY }
                                .background(if (isDragging) flat.background else Color.Transparent)
                                .clickable { onPlayTrack(track.id) }
                                .padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
                                .testTag("queue_item_${track.id}")
                        ) {
                            // Drag handle (48dp touch target)
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .semantics { contentDescription = "Drag to reorder $title" }
                                    .pointerInput(track.id, rowHeightPx) {
                                        detectDragGestures(
                                            onDragStart = { isDragging = true },
                                            onDragEnd = {
                                                isDragging = false
                                                dragOffsetY = 0f
                                            },
                                            onDragCancel = {
                                                isDragging = false
                                                dragOffsetY = 0f
                                            },
                                            onDrag = { change, dragAmount ->
                                                change.consume()
                                                dragOffsetY += dragAmount.y
                                                val list = latestUpcoming
                                                val liveIdx = list.indexOfFirst { it.id == track.id }
                                                if (liveIdx >= 0) {
                                                    val targetIdx = QueueSheetMath.moveIndexForDelta(
                                                        currentIndex = liveIdx,
                                                        dragOffsetPx = dragOffsetY,
                                                        rowHeightPx = rowHeightPx,
                                                        listSize = list.size
                                                    )
                                                    if (targetIdx != null) {
                                                        val targetTrack = list[targetIdx]
                                                        dragOffsetY -= (targetIdx - liveIdx) * rowHeightPx
                                                        onMoveUpcoming(track.id, targetTrack.id)
                                                    }
                                                }
                                            }
                                        )
                                    }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DragHandle,
                                    contentDescription = null,
                                    tint = flat.muted,
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            MusicCoverArtwork(
                                trackId = track.id,
                                artworkPath = liveMeta?.artworkPath?.takeIf { it.isNotBlank() } ?: track.artworkPath,
                                contentDescription = title,
                                cornerRadius = 8.dp,
                                gap = 0.dp,
                                showShadow = false,
                                surfaceColor = flat.divider,
                                iconSize = 18.dp,
                                decodeMaxPx = 256,
                                storageSource = track.sourceType.name,
                                modifier = Modifier.size(42.dp)
                            )

                            Spacer(Modifier.width(10.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = title,
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    color = flat.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = if (tail.isNotEmpty()) "$artist · $tail" else artist,
                                    fontFamily = ManropeFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.sp,
                                    color = flat.muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // Move up button (48dp touch target)
                            MusicFlatIconButton(
                                onClick = {
                                    if (idx > 0) {
                                        onMoveUpcoming(track.id, upcomingTracks[idx - 1].id)
                                    }
                                },
                                contentDescription = "Move $title up",
                                enabled = idx > 0,
                                visualSize = 34.dp,
                                modifier = Modifier.testTag("queue_move_up_${track.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowUp,
                                    contentDescription = null,
                                    tint = if (idx > 0) flat.text else flat.muted.copy(alpha = 0.35f),
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            // Remove button (48dp touch target)
                            MusicFlatIconButton(
                                onClick = { onRemoveUpcoming(track.id) },
                                contentDescription = "Remove $title from queue",
                                visualSize = 34.dp,
                                modifier = Modifier.testTag("queue_remove_${track.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    tint = flat.muted,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }

                        HorizontalDivider(
                            thickness = 1.dp,
                            color = flat.divider.copy(alpha = 0.55f),
                            modifier = Modifier.padding(start = 104.dp, end = 16.dp)
                        )
                    }
                }
            }
        }
    }
}
