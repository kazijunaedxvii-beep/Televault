package com.example.audio

import androidx.activity.compose.BackHandler
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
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
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.util.HashUtils
import com.example.ui.theme.RobotoFontFamily
import com.example.ui.transfer.LocalTransferOriginTracker
import kotlinx.coroutines.delay

private enum class LibraryFilterChip(val label: String, val testTag: String) {
    RECENT("Recent", "library_sort_recent"),
    TITLE("Title", "library_sort_title"),
    FAVORITES("Favorites", "library_filter_favorites"),
    MOST_PLAYED("Most played", "library_sort_most_played")
}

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
    onNext: () -> Unit = {},
    onPlayNext: (String) -> Unit = {},
    onAddToQueue: (String) -> Unit = {},
    onSetFavoritesOnly: ((Boolean) -> Unit)? = null,
    permissionDenied: Boolean = false,
    onRequestPermission: () -> Unit = onAddSongs,
    modifier: Modifier = Modifier
) {
    val flat = currentMusicFlatColors()

    var searchInput by rememberSaveable { mutableStateOf("") }
    var debouncedQuery by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(searchInput) {
        if (searchInput.isEmpty()) {
            debouncedQuery = ""
        } else {
            delay(150L)
            debouncedQuery = searchInput
        }
    }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var showBulkDeleteConfirm by remember { mutableStateOf(false) }
    var pendingDeleteTrack by remember { mutableStateOf<MusicTrack?>(null) }

    val applyFavoritesOnly: (Boolean) -> Unit = { desired ->
        if (onSetFavoritesOnly != null) {
            onSetFavoritesOnly(desired)
        } else if (playbackState.favoritesOnlyFilter != desired) {
            onToggleFavoritesOnly()
        }
    }

    val activeChip = when {
        playbackState.favoritesOnlyFilter -> LibraryFilterChip.FAVORITES
        playbackState.sortMode == LibrarySortMode.TITLE -> LibraryFilterChip.TITLE
        playbackState.sortMode == LibrarySortMode.MOST_PLAYED -> LibraryFilterChip.MOST_PLAYED
        else -> LibraryFilterChip.RECENT
    }

    val visibleTracks = remember(
        playbackState.musicQueue,
        playbackState.trackMetadataMap,
        debouncedQuery,
        playbackState.sortMode,
        playbackState.favoritesOnlyFilter
    ) {
        MusicQueueEngine.filterAndSortLibrary(
            tracks = playbackState.musicQueue,
            query = debouncedQuery,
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
            .background(flat.background)
            .testTag("music_library_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 600.dp)
                .align(Alignment.TopCenter)
                .statusBarsPadding()
        ) {
            // Header: Back · Music / TeleVault · Rescan · Multi-select · Add
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                MusicFlatIconButton(
                    onClick = { if (selectionMode) exitSelection() else onBackToNowPlaying() },
                    contentDescription = if (selectionMode) "Cancel selection" else "Back",
                    modifier = Modifier.testTag("library_back_button")
                ) {
                    Icon(
                        imageVector = if (selectionMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = null,
                        tint = flat.text,
                        modifier = Modifier.size(22.dp)
                    )
                }

                if (selectionMode) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${selectedIds.size} selected",
                        fontFamily = RobotoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = flat.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }

                if (selectionMode) {
                    MusicFlatIconButton(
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
                            tint = if (allVisibleSelected) flat.accentText else flat.text,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    val musicOriginTracker = LocalTransferOriginTracker.current
                    var downloadActionCenter by remember { mutableStateOf(Offset.Zero) }
                    MusicFlatIconButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            if (ids.isNotEmpty()) {
                                val firstArt = playbackState.musicQueue.firstOrNull { it.id in ids }?.artworkPath?.takeIf { it.isNotBlank() }
                                if (downloadActionCenter != Offset.Zero) {
                                    musicOriginTracker.record(downloadActionCenter.x, downloadActionCenter.y, firstArt)
                                }
                                onDownloadSelected(ids)
                                exitSelection()
                            }
                        },
                        contentDescription = "Download selected tracks",
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier
                            .onGloballyPositioned { downloadActionCenter = it.boundsInWindow().center }
                            .testTag("library_download_selected_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.CloudDownload,
                            contentDescription = null,
                            tint = if (selectedIds.isNotEmpty()) flat.accentText else flat.muted,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                    MusicFlatIconButton(
                        onClick = {
                            if (selectedIds.isNotEmpty()) showBulkDeleteConfirm = true
                        },
                        contentDescription = "Delete selected tracks",
                        enabled = selectedIds.isNotEmpty(),
                        modifier = Modifier.testTag("library_delete_selected_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = null,
                            tint = if (selectedIds.isNotEmpty()) flat.danger else flat.muted,
                            modifier = Modifier.size(21.dp)
                        )
                    }
                } else {
                    MusicFlatIconButton(
                        onClick = onRescanMetadata,
                        contentDescription = "Rescan library metadata",
                        enabled = !playbackState.isScanningLibrary,
                        modifier = Modifier.testTag("library_rescan_button")
                    ) {
                        if (playbackState.isScanningLibrary) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = flat.accentText,
                                modifier = Modifier.size(18.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = null,
                                tint = flat.text,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }

                    MusicFlatIconButton(
                        onClick = { selectionMode = true },
                        contentDescription = "Select multiple songs",
                        enabled = visibleTracks.isNotEmpty(),
                        modifier = Modifier.testTag("library_select_mode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = null,
                            tint = if (visibleTracks.isNotEmpty()) flat.text else flat.muted.copy(alpha = 0.5f),
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    MusicFlatIconButton(
                        onClick = onAddSongs,
                        contentDescription = "Add songs from device",
                        isAccent = true,
                        visualSize = 36.dp,
                        modifier = Modifier.testTag("library_add_songs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = flat.onAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // Flat Search Bar (150ms debounce + clear button)
            FlatSearchBar(
                value = searchInput,
                onValueChange = { searchInput = it },
                placeholder = "Search title, artist, album",
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("library_search_field")
            )

            // Filter / Sort Chips in exact spec order: Recent, Title, Favorites, Most played
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                LibraryFilterChip.entries.forEach { chip ->
                    val selected = activeChip == chip
                    MusicFlatPillButton(
                        onClick = {
                            when (chip) {
                                LibraryFilterChip.RECENT -> {
                                    applyFavoritesOnly(false)
                                    onSelectSortMode(LibrarySortMode.RECENT)
                                }
                                LibraryFilterChip.TITLE -> {
                                    applyFavoritesOnly(false)
                                    onSelectSortMode(LibrarySortMode.TITLE)
                                }
                                LibraryFilterChip.FAVORITES -> {
                                    applyFavoritesOnly(true)
                                }
                                LibraryFilterChip.MOST_PLAYED -> {
                                    applyFavoritesOnly(false)
                                    onSelectSortMode(LibrarySortMode.MOST_PLAYED)
                                }
                            }
                        },
                        isSelected = selected,
                        containerColor = if (selected) flat.accentFill else flat.surface,
                        borderColor = if (selected) Color.Transparent else flat.divider,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag(chip.testTag)
                    ) {
                        if (chip == LibraryFilterChip.FAVORITES) {
                            Icon(
                                imageVector = if (selected) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = null,
                                tint = if (selected) flat.onAccent else flat.muted,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = chip.label,
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = if (selected) flat.onAccent else flat.text,
                            maxLines = 1
                        )
                    }
                }
            }

            // Song count + Shuffle all action bar
            if (visibleTracks.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 4.dp)
                ) {
                    Text(
                        text = "${visibleTracks.size} ${if (visibleTracks.size == 1) "song" else "songs"}",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = flat.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    MusicFlatPillButton(
                        onClick = {
                            val shuffledIds = visibleTracks.map { it.id }.shuffled()
                            if (shuffledIds.isNotEmpty()) {
                                onPlayTrackFromList(shuffledIds, shuffledIds.first())
                            }
                        },
                        containerColor = flat.surface,
                        borderColor = flat.divider,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("library_shuffle_all_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shuffle,
                            contentDescription = null,
                            tint = flat.accentText,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "Shuffle all",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                            color = flat.accentText,
                            maxLines = 1
                        )
                    }
                }
            }

            // Inline scanning banner when rescanning an already-populated library
            androidx.compose.animation.AnimatedVisibility(
                visible = playbackState.isScanningLibrary && visibleTracks.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(flat.surface)
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = flat.accentText,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Scanning library metadata…",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = flat.muted
                    )
                }
            }

            HorizontalDivider(thickness = 1.dp, color = flat.divider)

            // Main Content: Edge States or Flat LazyColumn
            when {
                permissionDenied -> {
                    FlatLibraryStateView(
                        icon = Icons.Rounded.Lock,
                        title = "Permission needed",
                        message = "Allow audio access to browse and add music from your device.",
                        actionLabel = "Grant access",
                        onAction = onRequestPermission,
                        testTag = "library_permission_denied_state",
                        modifier = Modifier.weight(1f)
                    )
                }
                playbackState.isScanningLibrary && visibleTracks.isEmpty() -> {
                    FlatLibraryStateView(
                        icon = null,
                        showProgress = true,
                        title = "Scanning your music",
                        message = "Reading track titles, artists, and covers from your library.",
                        actionLabel = "Add songs",
                        onAction = onAddSongs,
                        testTag = "library_scanning_state",
                        modifier = Modifier.weight(1f)
                    )
                }
                visibleTracks.isEmpty() && debouncedQuery.isNotBlank() -> {
                    FlatLibraryStateView(
                        icon = Icons.Rounded.SearchOff,
                        title = "No matching songs",
                        message = "Nothing matched \"$debouncedQuery\". Try another title, artist, or album.",
                        actionLabel = "Clear search",
                        onAction = {
                            searchInput = ""
                            debouncedQuery = ""
                        },
                        testTag = "library_no_results_state",
                        modifier = Modifier.weight(1f)
                    )
                }
                visibleTracks.isEmpty() && playbackState.favoritesOnlyFilter -> {
                    FlatLibraryStateView(
                        icon = Icons.Rounded.FavoriteBorder,
                        title = "No favorite songs yet",
                        message = "Mark songs as favorites from the row menu or Now Playing.",
                        actionLabel = "Show all songs",
                        onAction = { applyFavoritesOnly(false) },
                        testTag = "library_empty_favorites_state",
                        modifier = Modifier.weight(1f)
                    )
                }
                visibleTracks.isEmpty() -> {
                    FlatLibraryStateView(
                        icon = Icons.Rounded.MusicNote,
                        title = "Your library is empty",
                        message = "Upload audio to TeleVault or add songs from your device.",
                        actionLabel = "Add songs",
                        onAction = onAddSongs,
                        testTag = "library_empty_state",
                        modifier = Modifier.weight(1f)
                    )
                }
                else -> {
                    val navBarBottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val libraryListState = rememberLazyListState()
                    val libraryDragActive = remember { BooleanArray(1) }
                    val orderedDragKeys = remember(visibleTracks) { visibleTracks.map { "audio_${it.sourceType.name}_${it.id}" } }
                    val dragKeyToTrackId = remember(visibleTracks) {
                        visibleTracks.associate { "audio_${it.sourceType.name}_${it.id}" to it.id }
                    }
                    val selectedDragKeys = remember(visibleTracks, selectedIds) {
                        visibleTracks.asSequence()
                            .filter { it.id in selectedIds }
                            .map { "audio_${it.sourceType.name}_${it.id}" }
                            .toSet()
                    }
                    val listBottomInset = (if (activeTrack != null) 88.dp else 20.dp) + navBarBottomInset
                    LazyColumn(
                        state = libraryListState,
                        contentPadding = PaddingValues(
                            top = 4.dp,
                            bottom = listBottomInset
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .dragSelectForList(
                                listState = libraryListState,
                                orderedSelectableKeysProvider = { orderedDragKeys },
                                selectedKeysProvider = { selectedDragKeys },
                                isSelectionModeProvider = { selectionMode },
                                onSelectionChanged = { nextKeys ->
                                    val nextIds = nextKeys.mapNotNull { dragKeyToTrackId[it] }.toSet()
                                    if (nextIds.isNotEmpty() && !selectionMode) selectionMode = true
                                    selectedIds = nextIds
                                },
                                onDragSelectActiveChanged = { libraryDragActive[0] = it },
                                resetKey = "${debouncedQuery}_${activeChip.name}",
                                bottomInsetDp = listBottomInset,
                                checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                                checkboxHitZoneDp = 56.dp
                            )
                            .testTag("library_song_list")
                    ) {
                        items(
                            items = visibleTracks,
                            key = { "audio_${it.sourceType.name}_${it.id}" },
                            contentType = { "audio_track" }
                        ) { track ->
                            val isActive = track.id == activeTrack?.id
                            val isSelected = track.id in selectedIds
                            val liveMeta = playbackState.trackMetadataMap[track.id]
                            FlatLibrarySongRow(
                                track = track,
                                liveMeta = liveMeta,
                                isActive = isActive,
                                isPlaying = isActive && playbackState.isPlaying,
                                selectionMode = selectionMode,
                                isSelected = isSelected,
                                onRowClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) selectedIds - track.id else selectedIds + track.id
                                    } else {
                                        val orderedIds = visibleTracks.map { it.id }
                                        onPlayTrackFromList(orderedIds, track.id)
                                    }
                                },
                                onRowLongClick = {
                                    if (!libraryDragActive[0]) {
                                        if (!selectionMode) selectionMode = true
                                        selectedIds = selectedIds + track.id
                                    }
                                },
                                onPlayNext = { onPlayNext(track.id) },
                                onAddToQueue = { onAddToQueue(track.id) },
                                onToggleFavorite = { onToggleFavorite(track.id) },
                                onRequestDelete = { pendingDeleteTrack = track }
                            )
                            HorizontalDivider(
                                thickness = 1.dp,
                                color = flat.divider.copy(alpha = 0.65f),
                                modifier = Modifier.padding(start = 76.dp, end = 16.dp)
                            )
                        }
                    }
                }
            }
        }

        // Flat Mini Player (hidden when nothing is loaded)
        androidx.compose.animation.AnimatedVisibility(
            visible = activeTrack != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .widthIn(max = 600.dp)
                .fillMaxWidth()
        ) {
            if (activeTrack != null) {
                FlatMiniPlayer(
                    trackId = activeTrack.id,
                    title = AudioMetadataNormalizer.cleanDisplayTitle(
                        activeMeta?.title?.takeIf { it.isNotBlank() } ?: activeTrack.title,
                        activeTrack.filename
                    ),
                    artist = AudioMetadataNormalizer.displayArtistOrDefault(
                        activeMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeTrack.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: activeTrack.albumArtist
                    ),
                    artworkPath = activeMeta?.artworkPath?.takeIf { it.isNotBlank() } ?: activeTrack.artworkPath,
                    isPlaying = playbackState.isPlaying,
                    onOpenNowPlaying = onOpenNowPlaying,
                    onTogglePlayPause = onTogglePlayPause,
                    onNext = onNext
                )
            }
        }

        // Single-track Delete Confirmation
        pendingDeleteTrack?.let { target ->
            MusicFlatDialog(
                onDismissRequest = { pendingDeleteTrack = null },
                title = "Delete song?"
            ) {
                Text(
                    text = "Remove \"${target.displayTitle}\" from TeleVault?",
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = flat.muted
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MusicFlatPillButton(
                        onClick = { pendingDeleteTrack = null },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Cancel",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = flat.text
                        )
                    }
                    MusicFlatPillButton(
                        onClick = {
                            val id = target.id
                            pendingDeleteTrack = null
                            onDeleteSelected(listOf(id))
                        },
                        containerColor = flat.danger,
                        borderColor = Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_single_delete_confirm_button")
                    ) {
                        Text(
                            text = "Delete",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // Bulk Delete Confirmation
        if (showBulkDeleteConfirm) {
            val count = selectedIds.size
            MusicFlatDialog(
                onDismissRequest = { showBulkDeleteConfirm = false },
                title = "Delete $count ${if (count == 1) "song" else "songs"}?"
            ) {
                Text(
                    text = "Only the selected ${if (count == 1) "song" else "$count songs"} will be deleted from TeleVault.",
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = flat.muted
                )
                Spacer(Modifier.height(18.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    MusicFlatPillButton(
                        onClick = { showBulkDeleteConfirm = false },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Cancel",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = flat.text
                        )
                    }
                    MusicFlatPillButton(
                        onClick = {
                            val ids = selectedIds.toList()
                            showBulkDeleteConfirm = false
                            exitSelection()
                            onDeleteSelected(ids)
                        },
                        containerColor = flat.danger,
                        borderColor = Color.Transparent,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("library_delete_confirm_button")
                    ) {
                        Text(
                            text = "Delete",
                            fontFamily = ManropeFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlatSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier
) {
    val flat = currentMusicFlatColors()
    val shape = RoundedCornerShape(14.dp)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(flat.surface)
            .border(1.dp, flat.divider, shape)
            .padding(start = 14.dp, end = if (value.isNotEmpty()) 4.dp else 14.dp)
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = "Search",
            tint = flat.muted,
            modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(10.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = flat.muted,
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
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    color = flat.text
                ),
                cursorBrush = SolidColor(flat.accentText),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            MusicFlatIconButton(
                onClick = { onValueChange("") },
                contentDescription = "Clear search",
                visualSize = 36.dp,
                modifier = Modifier.testTag("library_search_clear_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = null,
                    tint = flat.muted,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlatLibrarySongRow(
    track: MusicTrack,
    liveMeta: AudioTrackMeta?,
    isActive: Boolean,
    isPlaying: Boolean,
    selectionMode: Boolean,
    isSelected: Boolean,
    onRowClick: () -> Unit,
    onRowLongClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val flat = currentMusicFlatColors()
    val interactionSource = remember { MutableInteractionSource() }
    var menuExpanded by remember { mutableStateOf(false) }

    val resolvedTitle = AudioMetadataNormalizer.cleanDisplayTitle(
        liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
        track.filename
    )
    val resolvedArtist = AudioMetadataNormalizer.displayArtistOrDefault(
        liveMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: track.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: liveMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: track.albumArtist
    )
    val resolvedArtwork = liveMeta?.artworkPath?.takeIf { it.isNotBlank() } ?: track.artworkPath
    val resolvedDurationMs = liveMeta?.durationMs?.takeIf { it > 0L } ?: track.durationMs
    val formatLabel = track.formatLabel.takeIf { it.isNotBlank() }?.uppercase()
    val durationLabel = if (resolvedDurationMs > 0L) {
        HashUtils.formatDuration((resolvedDurationMs / 1000L).toInt())
    } else {
        null
    }

    val rowBg = when {
        isSelected -> flat.activeRowTint
        isActive -> flat.activeRowTint
        else -> Color.Transparent
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(rowBg)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = true, color = flat.accentText),
                onClick = onRowClick,
                onLongClick = onRowLongClick
            )
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp)
            .testTag("library_song_card_${track.id}")
    ) {
        if (selectionMode) {
            Icon(
                imageVector = if (isSelected) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                contentDescription = if (isSelected) "Selected" else "Not selected",
                tint = if (isSelected) flat.accentText else flat.muted,
                modifier = Modifier
                    .size(22.dp)
                    .testTag("library_checkbox_${track.id}")
            )
            Spacer(Modifier.width(12.dp))
        }

        MusicCoverArtwork(
            trackId = track.id,
            artworkPath = resolvedArtwork,
            contentDescription = resolvedTitle,
            cornerRadius = 10.dp,
            gap = 0.dp,
            showShadow = false,
            surfaceColor = flat.divider,
            iconSize = 22.dp,
            decodeMaxPx = 256,
            modifier = Modifier.size(48.dp)
        )

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = resolvedTitle,
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                color = if (isActive) flat.accentText else flat.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(2.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val tailMeta = listOfNotNull(formatLabel, durationLabel).joinToString(" · ")
                Text(
                    text = resolvedArtist,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 13.sp,
                    color = flat.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (tailMeta.isNotEmpty()) {
                    Text(
                        text = "· $tailMeta",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = flat.muted,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (track.isOffline) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Downloaded offline",
                        tint = flat.offlineGreen,
                        modifier = Modifier.size(13.dp)
                    )
                }
                if (isActive && isPlaying) {
                    Text(
                        text = "Playing",
                        fontFamily = ManropeFontFamily,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp,
                        color = flat.accentText,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        if (!selectionMode) {
            Box {
                MusicFlatIconButton(
                    onClick = { menuExpanded = true },
                    contentDescription = "Options for $resolvedTitle",
                    visualSize = 36.dp,
                    modifier = Modifier.testTag("library_options_${track.id}")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = null,
                        tint = flat.muted,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = flat.surface,
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp,
                    modifier = Modifier.border(1.dp, flat.divider, RoundedCornerShape(12.dp))
                ) {
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Play next",
                                fontFamily = ManropeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = flat.text
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                                contentDescription = null,
                                tint = flat.text
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onPlayNext()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Add to queue",
                                fontFamily = ManropeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = flat.text
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                                contentDescription = null,
                                tint = flat.text
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onAddToQueue()
                        }
                    )
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (track.isFavorite) "Remove favorite" else "Favorite",
                                fontFamily = ManropeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = flat.text
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = if (track.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = null,
                                tint = if (track.isFavorite) flat.accentText else flat.text
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onToggleFavorite()
                        },
                        modifier = Modifier.testTag("library_favorite_${track.id}")
                    )
                    HorizontalDivider(thickness = 1.dp, color = flat.divider)
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "Delete",
                                fontFamily = ManropeFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                color = flat.danger
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.DeleteOutline,
                                contentDescription = null,
                                tint = flat.danger
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRequestDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun FlatMiniPlayer(
    trackId: String,
    title: String,
    artist: String,
    artworkPath: String?,
    isPlaying: Boolean,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier
) {
    val flat = currentMusicFlatColors()
    val interactionSource = remember { MutableInteractionSource() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(flat.surface)
            .navigationBarsPadding()
            .testTag("library_mini_player")
    ) {
        HorizontalDivider(thickness = 1.dp, color = flat.divider)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true, color = flat.accentText),
                    onClick = onOpenNowPlaying
                )
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp)
        ) {
            MusicCoverArtwork(
                trackId = trackId,
                artworkPath = artworkPath,
                contentDescription = title,
                cornerRadius = 10.dp,
                gap = 0.dp,
                showShadow = false,
                surfaceColor = flat.divider,
                iconSize = 20.dp,
                decodeMaxPx = 256,
                modifier = Modifier.size(44.dp)
            )
            Spacer(Modifier.width(12.dp))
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
                    text = artist,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    color = flat.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            MusicFlatIconButton(
                onClick = onTogglePlayPause,
                contentDescription = if (isPlaying) "Pause" else "Play",
                isAccent = true,
                visualSize = 38.dp,
                modifier = Modifier.testTag("library_mini_player_toggle")
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = null,
                    tint = flat.onAccent,
                    modifier = Modifier.size(22.dp)
                )
            }
            MusicFlatIconButton(
                onClick = onNext,
                contentDescription = "Next track",
                visualSize = 38.dp,
                modifier = Modifier.testTag("library_mini_player_next")
            ) {
                Icon(
                    imageVector = Icons.Rounded.SkipNext,
                    contentDescription = null,
                    tint = flat.text,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
    }
}

@Composable
private fun FlatLibraryStateView(
    icon: ImageVector?,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    showProgress: Boolean = false
) {
    val flat = currentMusicFlatColors()
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp)
            .testTag(testTag)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(flat.surface)
                    .border(1.dp, flat.divider, CircleShape)
            ) {
                if (showProgress) {
                    CircularProgressIndicator(
                        strokeWidth = 2.5.dp,
                        color = flat.accentText,
                        modifier = Modifier.size(26.dp)
                    )
                } else if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = flat.accentText,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Text(
                text = title,
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 17.sp,
                color = flat.text,
                textAlign = TextAlign.Center
            )
            Text(
                text = message,
                fontFamily = ManropeFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                color = flat.muted,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(4.dp))
            MusicFlatPillButton(
                onClick = onAction,
                isAccent = true,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
            ) {
                Text(
                    text = actionLabel,
                    fontFamily = ManropeFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 14.sp,
                    color = flat.onAccent
                )
            }
        }
    }
}
