package com.example.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.HashUtils
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MusicLibraryScreen(
    playbackState: AudioPlaybackState,
    onBackToNowPlaying: () -> Unit,
    onOpenNowPlaying: () -> Unit = onBackToNowPlaying,
    onPlayTrackFromList: (orderedTrackIds: List<String>, startTrackId: String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onSelectSortMode: (LibrarySortMode) -> Unit,
    onToggleFavoritesOnly: () -> Unit,
    onAddSongs: () -> Unit,
    onDownloadSelected: (List<String>) -> Unit = {},
    onDeleteSelected: (List<String>) -> Unit = {},
    onRescanMetadata: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val visibleTracks = remember(
        playbackState.musicQueue,
        searchQuery,
        playbackState.sortMode,
        playbackState.favoritesOnlyFilter
    ) {
        MusicQueueEngine.filterAndSortLibrary(
            tracks = playbackState.musicQueue,
            query = searchQuery,
            sortMode = playbackState.sortMode,
            favoritesOnly = playbackState.favoritesOnlyFilter
        )
    }

    val visibleIds = remember(visibleTracks) { visibleTracks.map { it.id }.toSet() }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

    val exitSelection = {
        selectionMode = false
        selectedIds = emptySet()
    }

    BackHandler {
        if (selectionMode) exitSelection() else onBackToNowPlaying()
    }

    val activeTrack = playbackState.activeMusicTrack
    val activeMeta = playbackState.activeMeta

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("music_library_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                MusicNeuCircleButton(
                    onClick = { if (selectionMode) exitSelection() else onBackToNowPlaying() },
                    contentDescription = if (selectionMode) "Cancel selection" else "Back to Now Playing",
                    modifier = Modifier.testTag("library_back_button")
                ) {
                    Icon(
                        imageVector = if (selectionMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = colors.text,
                        modifier = Modifier.size(21.dp)
                    )
                }

                Text(
                    text = if (selectionMode) "${selectedIds.size} selected" else "Your Library",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = if (selectionMode) 19.sp else 22.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (selectionMode) {
                    MusicNeuCircleButton(
                        onClick = {
                            selectedIds = if (allVisibleSelected) {
                                selectedIds - visibleIds
                            } else {
                                selectedIds + visibleIds
                            }
                        },
                        contentDescription = if (allVisibleSelected) "Deselect all" else "Select all",
                        modifier = Modifier.testTag("library_select_all_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SelectAll,
                            contentDescription = null,
                            tint = if (allVisibleSelected) colors.accent else colors.text,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    MusicNeuCircleButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            if (ids.isNotEmpty()) {
                                onDownloadSelected(ids)
                                exitSelection()
                            }
                        },
                        contentDescription = "Download selected tracks",
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier.testTag("library_download_selected_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            tint = if (selectedIds.isNotEmpty()) colors.accent else colors.mutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    MusicNeuCircleButton(
                        onClick = {
                            if (selectedIds.isNotEmpty()) showDeleteConfirm = true
                        },
                        contentDescription = "Delete selected tracks",
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier.testTag("library_delete_selected_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = if (selectedIds.isNotEmpty()) colors.errorTint else colors.mutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    if (visibleTracks.isNotEmpty()) {
                        MusicNeuCircleButton(
                            onClick = { selectionMode = true },
                            contentDescription = "Select songs",
                            modifier = Modifier.testTag("library_select_mode_button")
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Checklist,
                                contentDescription = null,
                                tint = colors.text,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    MusicNeuCircleButton(
                        onClick = onAddSongs,
                        contentDescription = "Add songs from device",
                        isAccent = true,
                        modifier = Modifier.testTag("library_add_songs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Inset Search Field
            MusicInsetSearchField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = "Search songs, artists, albums",
                modifier = Modifier
                    .padding(horizontal = 20.dp)
                    .testTag("library_search_field")
            )

            Spacer(Modifier.height(14.dp))

            // Sort & Favorites Filter Chips
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 4.dp)
            ) {
                if (visibleTracks.isNotEmpty() && !selectionMode) {
                    MusicNeuPillButton(
                        onClick = onRescanMetadata,
                        isSelected = false,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("library_rescan_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            tint = colors.text,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Rescan",
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 13.sp,
                            color = colors.text,
                            maxLines = 1
                        )
                    }
                }

                MusicNeuPillButton(
                    onClick = onToggleFavoritesOnly,
                    isSelected = playbackState.favoritesOnlyFilter,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier.testTag("library_filter_favorites")
                ) {
                    Icon(
                        imageVector = if (playbackState.favoritesOnlyFilter) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (playbackState.favoritesOnlyFilter) colors.accent else colors.mutedText,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Favorites",
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 13.sp,
                        color = if (playbackState.favoritesOnlyFilter) colors.accent else colors.text,
                        maxLines = 1
                    )
                }

                LibrarySortMode.entries.forEach { mode ->
                    val selected = playbackState.sortMode == mode
                    MusicNeuPillButton(
                        onClick = { onSelectSortMode(mode) },
                        isSelected = selected,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("library_sort_${mode.name.lowercase()}")
                    ) {
                        Text(
                            text = mode.label,
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 13.sp,
                            color = if (selected) colors.accent else colors.text,
                            maxLines = 1
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (visibleTracks.isEmpty()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 28.dp, vertical = 24.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(68.dp)
                                .neuPressed(
                                    shape = CircleShape,
                                    fillColor = colors.surface,
                                    shadowOffset = MusicNeumorphicTokens.PressedOffset,
                                    blurRadius = MusicNeumorphicTokens.PressedBlur
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(30.dp)
                            )
                        }
                        Text(
                            text = when {
                                searchQuery.isNotBlank() -> "No songs match \"$searchQuery\""
                                playbackState.favoritesOnlyFilter -> "No favorite songs yet"
                                else -> "Your library is empty"
                            },
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 16.sp,
                            color = colors.text,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = when {
                                playbackState.favoritesOnlyFilter -> "Tap the heart on a song to save it here."
                                else -> "Upload audio to TeleVault or tap + to add music from your device."
                            },
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 13.sp,
                            color = colors.mutedText,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val librarySession = rememberEntranceSession("music_library_tracks")
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = 20.dp,
                        end = 20.dp,
                        top = 10.dp,
                        bottom = (if (activeTrack != null) 118.dp else 32.dp) + navBarBottomInset
                    ),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag("library_song_list")
                ) {
                    itemsIndexed(
                        items = visibleTracks,
                        key = { _, it -> it.id }
                    ) { idx, track ->
                        val isActive = track.id == activeTrack?.id
                        val isPlaying = isActive && playbackState.isPlaying
                        val liveMeta = playbackState.trackMetadataMap[track.id]
                        val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                            Modifier.teleVaultEnter(
                                entranceKey = "ml_${track.id}",
                                offsetX = TeleVaultMotion.FolderRowSlideDp,
                                delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                                sessionTracker = librarySession
                            )
                        } else Modifier
                        val isSelected = track.id in selectedIds
                        Box(modifier = enterMod) {
                            MusicLibrarySongCard(
                                track = track,
                                liveMeta = liveMeta,
                                isActive = isActive,
                                isPlaying = isPlaying,
                                selectionMode = selectionMode,
                                isSelected = isSelected,
                                onCardClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) selectedIds - track.id else selectedIds + track.id
                                    } else {
                                        val orderedIds = visibleTracks.map { it.id }
                                        onPlayTrackFromList(orderedIds, track.id)
                                    }
                                },
                                onCardLongClick = {
                                    if (!selectionMode) {
                                        selectionMode = true
                                    }
                                    selectedIds = selectedIds + track.id
                                },
                                onPlayPauseClick = {
                                    if (isActive) {
                                        onTogglePlayPause()
                                    } else {
                                        val orderedIds = visibleTracks.map { it.id }
                                        onPlayTrackFromList(orderedIds, track.id)
                                    }
                                },
                                onFavoriteClick = { onToggleFavorite(track.id) }
                            )
                        }
                    }
                }
            }
        }

        // Bottom Indigo Pill Mini Player
        if (activeTrack != null) {
            MusicLibraryMiniPlayer(
                title = AudioMetadataNormalizer.cleanDisplayTitle(activeMeta?.title ?: activeTrack.title, activeTrack.filename),
                artist = AudioMetadataNormalizer.displayArtistOrNull(
                    activeMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: activeTrack.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: activeMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                        ?: activeTrack.albumArtist
                ),
                formatLabel = activeTrack.formatLabel,
                trackId = activeTrack.id,
                artworkPath = activeMeta?.artworkPath ?: activeTrack.artworkPath,
                isPlaying = playbackState.isPlaying,
                onOpenNowPlaying = onOpenNowPlaying,
                onTogglePlayPause = onTogglePlayPause,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 600.dp)
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            )
        }

        if (showDeleteConfirm) {
            val count = selectedIds.size
            NeuDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = "Delete $count ${if (count == 1) "song" else "songs"}?"
            ) {
                Text(
                    text = "Only the selected ${if (count == 1) "song" else "$count songs"} will be deleted from TeleVault.",
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 13.sp,
                    color = colors.mutedText
                )
                Spacer(Modifier.height(16.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MusicNeuPillButton(
                        onClick = { showDeleteConfirm = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Cancel", fontFamily = RobotoBoldFontFamily, color = colors.text)
                    }
                    MusicNeuPillButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            showDeleteConfirm = false
                            exitSelection()
                            onDeleteSelected(ids)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_delete_confirm_button")
                    ) {
                        Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint)
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicInsetSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .neuPressed(
                shape = RoundedCornerShape(999.dp),
                fillColor = colors.surface,
                shadowOffset = MusicNeumorphicTokens.PressedOffset,
                blurRadius = MusicNeumorphicTokens.PressedBlur
            )
            .padding(horizontal = 18.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = "Search",
            tint = colors.mutedText,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 14.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                textStyle = TextStyle(
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 14.sp,
                    color = colors.text
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = { onValueChange("") }
                    )
                    .semantics { contentDescription = "Clear search" }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = colors.mutedText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicLibrarySongCard(
    track: MusicTrack,
    liveMeta: AudioTrackMeta?,
    isActive: Boolean,
    isPlaying: Boolean,
    selectionMode: Boolean = false,
    isSelected: Boolean = false,
    onCardClick: () -> Unit,
    onCardLongClick: () -> Unit = {},
    onPlayPauseClick: () -> Unit,
    onFavoriteClick: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val shape = RoundedCornerShape(MusicNeumorphicTokens.CardRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val isTouched by interactionSource.collectIsPressedAsState()

    val resolvedTitle = AudioMetadataNormalizer.cleanDisplayTitle(
        liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
        track.filename
    )
    val resolvedArtist = AudioMetadataNormalizer.cleanDisplayArtist(
        liveMeta?.artist ?: track.artist ?: liveMeta?.albumArtist ?: track.albumArtist,
        track.filename
    )
    val resolvedAlbum = (liveMeta?.album?.takeIf { it.isNotBlank() } ?: track.album?.takeIf { it.isNotBlank() })
        ?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) || it.equals("<unknown>", ignoreCase = true) }
    val resolvedArtistAlbumLine = listOfNotNull(resolvedArtist, resolvedAlbum)
        .joinToString(" • ")
        .takeIf { it.isNotBlank() }
    val resolvedArtwork = liveMeta?.artworkPath?.takeIf { it.isNotBlank() } ?: track.artworkPath
    val resolvedDurationMs = liveMeta?.durationMs?.takeIf { it > 0L } ?: track.durationMs
    val resolvedBitrateKbps = liveMeta?.bitrateKbps?.takeIf { it > 0 } ?: track.bitrateKbps
    val isEstimatedBitrate = if (liveMeta != null && liveMeta.bitrateKbps > 0) {
        liveMeta.isBitrateEstimated
    } else {
        track.isBitrateEstimated
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isTouched || isSelected) {
                    Modifier.neuPressed(
                        shape = shape,
                        fillColor = colors.surface,
                        shadowOffset = MusicNeumorphicTokens.PressedOffset,
                        blurRadius = MusicNeumorphicTokens.PressedBlur
                    )
                } else {
                    Modifier.neuRaised(
                        shape = shape,
                        fillColor = colors.surface,
                        shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                        blurRadius = MusicNeumorphicTokens.RaisedBlur
                    )
                }
            )
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onCardClick,
                onLongClick = onCardLongClick
            )
            .padding(16.dp)
            .testTag("library_song_card_${track.id}")
    ) {
        CompositionLocalProvider(LocalInsideRaisedSurface provides (!isTouched && !isSelected)) {
        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) colors.accent else colors.mutedText,
                modifier = Modifier
                    .size(24.dp)
                    .testTag("library_checkbox_${track.id}")
            )
            Spacer(Modifier.width(10.dp))
        }
        MusicCoverArtwork(
            trackId = track.id,
            artworkPath = resolvedArtwork,
            contentDescription = resolvedTitle,
            cornerRadius = MusicNeumorphicTokens.ThumbnailRadius,
            gap = 2.dp,
            showShadow = false,
            iconSize = 24.dp,
            decodeMaxPx = 256,
            modifier = Modifier.size(54.dp)
        )

        Spacer(Modifier.width(12.dp))

        // Strict order: 1) Title (top, bold, larger), 2) Artist/Album when present, 3) Format + bitrate + duration/plays
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = resolvedTitle,
                fontFamily = RobotoBoldFontFamily,
                fontSize = 15.sp,
                color = if (isActive) colors.accent else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!resolvedArtistAlbumLine.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = resolvedArtistAlbumLine,
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 13.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val formatBitrateLine = listOfNotNull(
                    track.formatLabel.takeIf { it.isNotBlank() },
                    if (resolvedBitrateKbps > 0) AudioBitrateEstimator.formatKbps(resolvedBitrateKbps, isEstimatedBitrate) else null,
                    if (track.playCount > 0) "${track.playCount} plays" else null
                ).joinToString(" • ")

                if (formatBitrateLine.isNotBlank()) {
                    Text(
                        text = formatBitrateLine,
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }

                if (resolvedDurationMs > 0L) {
                    if (formatBitrateLine.isNotBlank()) {
                        Text(
                            text = "•",
                            fontFamily = RobotoBoldFontFamily,
                            fontSize = 12.sp,
                            color = colors.mutedText
                        )
                    }
                    Text(
                        text = HashUtils.formatDuration((resolvedDurationMs / 1000L).toInt()),
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1
                    )
                }

                if (track.isOffline) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Saved offline",
                        tint = colors.docsColor,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        // Favorite toggle with full 48dp touch target
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onFavoriteClick)
                .semantics {
                    contentDescription = if (track.isFavorite) "Remove ${track.title} from favorites" else "Add ${track.title} to favorites"
                }
                .testTag("library_favorite_${track.id}")
        ) {
            Icon(
                imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = null,
                tint = if (track.isFavorite) colors.accent else colors.mutedText,
                modifier = Modifier.size(20.dp)
            )
        }

        // Round play/pause button with full 48dp touch target
        MusicNeuCircleButton(
            onClick = onPlayPauseClick,
            contentDescription = if (isPlaying) "Pause ${track.title}" else "Play ${track.title}",
            isAccent = isActive,
            size = 42.dp,
            modifier = Modifier.testTag("library_play_${track.id}")
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = if (isActive) colors.onAccent else colors.accent,
                modifier = Modifier.size(22.dp)
            )
        }
        }
    }
}

@Composable
private fun MusicLibraryMiniPlayer(
    title: String,
    artist: String?,
    formatLabel: String,
    trackId: String,
    artworkPath: String?,
    isPlaying: Boolean,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val pillShape = RoundedCornerShape(999.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(
                shape = pillShape,
                fillColor = colors.accent,
                shadowOffset = MusicNeumorphicTokens.RaisedOffset,
                blurRadius = MusicNeumorphicTokens.RaisedBlur
            )
            .clip(pillShape)
            .clickable(onClick = onOpenNowPlaying)
            .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp)
            .testTag("library_mini_player")
    ) {
        MusicCoverArtwork(
            trackId = trackId,
            artworkPath = artworkPath,
            contentDescription = title,
            cornerRadius = 999.dp,
            gap = 1.5.dp,
            showShadow = false,
            surfaceColor = colors.onAccent.copy(alpha = 0.22f),
            iconSize = 20.dp,
            decodeMaxPx = 256,
            modifier = Modifier.size(44.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontSize = 14.sp,
                color = colors.onAccent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!artist.isNullOrBlank()) {
                Text(
                    text = artist,
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 12.sp,
                    color = colors.onAccent.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (formatLabel.isNotBlank()) {
                Text(
                    text = formatLabel.uppercase(),
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 10.sp,
                    color = colors.onAccent.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onTogglePlayPause)
                .semantics { contentDescription = if (isPlaying) "Pause" else "Play" }
                .testTag("library_mini_player_toggle")
        ) {
            Icon(
                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = colors.onAccent,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}
