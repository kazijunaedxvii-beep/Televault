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
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.core.util.HashUtils
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.MusicNeumorphicTokens
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.VaultGlassColors
import com.example.ui.theme.VaultShapes
import com.example.ui.theme.VaultTypography
import com.example.ui.theme.neuRaised
import kotlinx.coroutines.launch

// Preserved for global theme token tests.
val MusicDayPalette: VaultGlassColors get() = MusicNeumorphicTokens.LightPalette
val MusicNightPalette: VaultGlassColors get() = MusicNeumorphicTokens.DarkPalette

fun musicMaterialColorScheme(isDark: Boolean): ColorScheme =
    MusicNeumorphicTokens.colorScheme(isDark)

@Composable
fun MusicPlayerScreen(
    playbackState: AudioPlaybackState,
    isDarkTheme: Boolean,
    onBack: () -> Unit,
    onToggleTheme: () -> Unit,
    onPlayTrack: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSeekBy: (Long) -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onSelectSpeed: (Float) -> Unit,
    onSelectSleepTimer: (SleepTimerOption) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onAddSongsFromUri: (List<android.net.Uri>) -> Unit,
    onShareTrack: (String) -> Unit,
    onKeepOffline: (String) -> Unit,
    onRemoveFromPlayer: (String) -> Unit,
    onDismissBanner: () -> Unit,
    onSetQueueAndPlay: (List<String>, String) -> Unit = { _, startId -> onPlayTrack(startId) },
    onSelectSortMode: (LibrarySortMode) -> Unit = {},
    onToggleFavoritesOnly: () -> Unit = {},
    onPickAiSong: () -> Unit = {},
    onToggleAiOnlineMode: (Boolean) -> Unit = {},
    onDismissAiReason: () -> Unit = {},
    onSetEqualizerEnabled: (Boolean) -> Unit = {},
    onSelectEqualizerPreset: (String) -> Unit = {},
    onSetEqualizerBandLevel: (Int, Int) -> Unit = { _, _ -> },
    @Suppress("UNUSED_PARAMETER") extractGlowColors: suspend (String?) -> Pair<Color, Color>? = { null },
    initialShowNowPlaying: Boolean = false,
    onOpenAppSettings: () -> Unit = onBack,
    onCreatePlaylist: (String) -> Unit = {},
    onRenamePlaylist: (String, String) -> Unit = { _, _ -> },
    onDeletePlaylist: (String) -> Unit = {},
    onAddTrackToPlaylist: (String, String) -> Unit = { _, _ -> },
    onRemoveTrackFromPlaylist: (String, String) -> Unit = { _, _ -> },
    onScanMedia: () -> Unit = {}
) {
    // Inherit the active central TeleVault theme so all 4 themes apply seamlessly.
    val activeColors = TeleVaultTheme.colors
    val playerPalette = activeColors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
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

    var selectedTab by rememberSaveable { mutableStateOf(MusicPlayerTab.HOME) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedDrawerItem by rememberSaveable { mutableStateOf(MusicDrawerItem.LIBRARY) }

    // Per-tab sort and view-mode preferences
    var albumsSort by rememberSaveable { mutableStateOf(MusicSortOption.NAME_ASC) }
    var albumsViewMode by rememberSaveable { mutableStateOf(MusicViewMode.GRID) }
    var songsSort by rememberSaveable { mutableStateOf(MusicSortOption.NAME_ASC) }
    var songsViewMode by rememberSaveable { mutableStateOf(MusicViewMode.LIST) }
    var playlistsSort by rememberSaveable { mutableStateOf(MusicSortOption.NAME_ASC) }
    var playlistsViewMode by rememberSaveable { mutableStateOf(MusicViewMode.GRID) }
    var artistsSort by rememberSaveable { mutableStateOf(MusicSortOption.NAME_ASC) }
    var artistsViewMode by rememberSaveable { mutableStateOf(MusicViewMode.GRID) }

    // Overlay / drill-down navigation states
    var showNowPlaying by rememberSaveable { mutableStateOf(initialShowNowPlaying) }
    var selectedAlbumKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedArtistKey by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedCollection by rememberSaveable { mutableStateOf<MusicCollectionType?>(null) }
    var showFoldersOverlay by rememberSaveable { mutableStateOf(false) }
    var selectedFolderKey by rememberSaveable { mutableStateOf<String?>(null) }
    var showQueueOverlay by rememberSaveable { mutableStateOf(false) }

    // Dialog states
    var showEqualizer by rememberSaveable { mutableStateOf(false) }
    var showAboutDialog by rememberSaveable { mutableStateOf(false) }
    var showDonateDialog by rememberSaveable { mutableStateOf(false) }
    var showCreatePlaylistDialog by rememberSaveable { mutableStateOf(false) }
    var renamingPlaylist by remember { mutableStateOf<MusicPlaylist?>(null) }
    var addToPlaylistTracks by remember { mutableStateOf<List<MusicTrack>?>(null) }
    var pendingTracksAfterCreatePlaylist by remember { mutableStateOf<List<MusicTrack>?>(null) }
    var knownPlaylistIdsBeforeCreate by remember { mutableStateOf<Set<String>>(emptySet()) }
    var detailsTrack by remember { mutableStateOf<MusicTrack?>(null) }
    var deleteConfirmTrack by remember { mutableStateOf<MusicTrack?>(null) }

    LaunchedEffect(playbackState.playlists, pendingTracksAfterCreatePlaylist) {
        val pending = pendingTracksAfterCreatePlaylist ?: return@LaunchedEffect
        val created = playbackState.playlists.firstOrNull { it.id !in knownPlaylistIdsBeforeCreate }
        if (created != null) {
            pending.forEach { t -> onAddTrackToPlaylist(created.id, t.id) }
            pendingTracksAfterCreatePlaylist = null
            knownPlaylistIdsBeforeCreate = emptySet()
        }
    }

    val allTracks = playbackState.musicQueue
    val liveMetaMap = playbackState.trackMetadataMap
    val tracksById = remember(allTracks) { allTracks.associateBy { it.id } }

    val filteredSongs = remember(allTracks, searchQuery, songsSort) {
        MusicLibraryGrouper.sortTracks(MusicLibraryGrouper.filterTracks(allTracks, searchQuery), songsSort)
    }
    val filteredAlbums = remember(allTracks, searchQuery, albumsSort) {
        MusicLibraryGrouper.groupAlbums(allTracks, searchQuery, albumsSort)
    }
    val filteredArtists = remember(allTracks, searchQuery, artistsSort) {
        MusicLibraryGrouper.groupArtists(allTracks, searchQuery, artistsSort)
    }
    val filteredPlaylists = remember(playbackState.playlists, searchQuery, playlistsSort) {
        MusicLibraryGrouper.sortPlaylists(playbackState.playlists, searchQuery, playlistsSort)
    }
    val homeFilteredTracks = remember(allTracks, searchQuery) {
        MusicLibraryGrouper.filterTracks(allTracks, searchQuery)
    }
    val allAlbums = remember(allTracks) { MusicLibraryGrouper.groupAlbums(allTracks, sort = MusicSortOption.RECENT) }
    val allArtists = remember(allTracks) { MusicLibraryGrouper.groupArtists(allTracks, sort = MusicSortOption.NAME_ASC) }
    val allFolders = remember(allTracks) { MusicLibraryGrouper.groupFolders(allTracks) }

    val selectedAlbum = selectedAlbumKey?.let { key -> allAlbums.firstOrNull { it.key == key } }
    val selectedArtist = selectedArtistKey?.let { key -> allArtists.firstOrNull { it.key == key } }
    val selectedPlaylist = selectedPlaylistId?.let { id -> playbackState.playlists.firstOrNull { it.id == id } }
    val selectedFolder = selectedFolderKey?.let { key -> allFolders.firstOrNull { it.key == key } }

    val clearSubOverlays = {
        selectedAlbumKey = null
        selectedArtistKey = null
        selectedPlaylistId = null
        selectedCollection = null
        selectedFolderKey = null
        showFoldersOverlay = false
        showQueueOverlay = false
    }

    val shufflePlayList: (List<MusicTrack>) -> Unit = { list ->
        if (list.isNotEmpty()) {
            ensureNotificationPermission()
            val shuffled = list.shuffled().map { it.id }
            onSetQueueAndPlay(shuffled, shuffled.first())
        }
    }

    // Back press precedence: drawer -> overlays -> now playing -> exit Music Player
    BackHandler(enabled = drawerState.isOpen) {
        scope.launch { drawerState.close() }
    }

    CompositionLocalProvider(LocalVaultColors provides playerPalette) {
        MaterialTheme(
            colorScheme = androidx.compose.material3.MaterialTheme.colorScheme,
            typography = VaultTypography,
            shapes = VaultShapes
        ) {
            val colors = TeleVaultTheme.colors
            val activeTrack = playbackState.activeMusicTrack
            val miniBottomPadding = if (activeTrack != null) 96.dp else 20.dp

            ModalNavigationDrawer(
                drawerState = drawerState,
                scrimColor = Color(0x66000000),
                drawerContent = {
                    MusicSideDrawer(
                        activeTrack = activeTrack,
                        activeMeta = playbackState.activeMeta,
                        selectedItem = selectedDrawerItem,
                        onSelectItem = { item ->
                            scope.launch { drawerState.close() }
                            when (item) {
                                MusicDrawerItem.LIBRARY -> {
                                    selectedDrawerItem = MusicDrawerItem.LIBRARY
                                    clearSubOverlays()
                                    showNowPlaying = false
                                }
                                MusicDrawerItem.FOLDERS -> {
                                    selectedDrawerItem = MusicDrawerItem.FOLDERS
                                    clearSubOverlays()
                                    showFoldersOverlay = true
                                }
                                MusicDrawerItem.PLAYING_QUEUE -> {
                                    selectedDrawerItem = MusicDrawerItem.PLAYING_QUEUE
                                    clearSubOverlays()
                                    showQueueOverlay = true
                                }
                                MusicDrawerItem.EQUALIZER -> showEqualizer = true
                                MusicDrawerItem.SCAN_MEDIA -> onScanMedia()
                                MusicDrawerItem.SETTINGS -> onOpenAppSettings()
                                MusicDrawerItem.ABOUT -> showAboutDialog = true
                                MusicDrawerItem.DONATE -> showDonateDialog = true
                            }
                        },
                        onOpenNowPlaying = {
                            scope.launch { drawerState.close() }
                            if (activeTrack != null) showNowPlaying = true
                        }
                    )
                }
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(colors.background)
                        .testTag("music_player_screen")
                ) {
                    // Main 5-tab hub
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                    ) {
                        // Persistent top pill search bar with menu button
                        MusicMockupSearchBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            onOpenMenu = { scope.launch { drawerState.open() } },
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp)
                        )

                        // Quiet dismissible status banner when present
                        playbackState.statusBanner?.let { banner ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 4.dp)
                                    .neuRaised(
                                        shape = RoundedCornerShape(14.dp),
                                        fillColor = colors.surface,
                                        shadowOffset = MusicPlayerPalette.SmallRaisedOffset,
                                        blurRadius = MusicPlayerPalette.SmallRaisedBlur
                                    )
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(onClick = onDismissBanner)
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("music_status_banner")
                            ) {
                                Text(
                                    text = banner,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontSize = 12.sp,
                                    color = colors.text,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "OK",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontSize = 12.sp,
                                    color = colors.accent
                                )
                            }
                        }

                        // Tab content + floating mini player
                        Box(modifier = Modifier.weight(1f)) {
                            val animationsEnabled = LocalAnimationsEnabled.current
                            AnimatedContent(
                                targetState = selectedTab,
                                transitionSpec = {
                                    if (!animationsEnabled) {
                                        EnterTransition.None togetherWith ExitTransition.None
                                    } else {
                                        fadeIn(tween(180, easing = TeleVaultMotion.DefaultEasing)) togetherWith
                                            fadeOut(tween(140, easing = TeleVaultMotion.DefaultEasing))
                                    }
                                },
                                label = "music_tab_content"
                            ) { tab ->
                                when (tab) {
                                    MusicPlayerTab.HOME -> MusicHomeTabContent(
                                        allTracks = homeFilteredTracks,
                                        liveMetaMap = liveMetaMap,
                                        isDarkTheme = isDarkTheme,
                                        bottomContentPadding = miniBottomPadding,
                                        onOpenCollection = { collection ->
                                            if (collection == MusicCollectionType.RECENTLY_PLAYED_ALBUMS) {
                                                albumsSort = MusicSortOption.RECENT
                                                selectedTab = MusicPlayerTab.ALBUMS
                                            } else {
                                                selectedCollection = collection
                                            }
                                        },
                                        onShuffleAll = { shufflePlayList(homeFilteredTracks) },
                                        onPlayTrack = { orderedIds, startId ->
                                            ensureNotificationPermission()
                                            onSetQueueAndPlay(orderedIds, startId)
                                        },
                                        onOpenAlbum = { album -> selectedAlbumKey = album.key },
                                        onPlayAlbum = { album ->
                                            if (album.tracks.isNotEmpty()) {
                                                ensureNotificationPermission()
                                                onSetQueueAndPlay(album.tracks.map { it.id }, album.tracks.first().id)
                                            }
                                        },
                                        onAddAlbumToPlaylist = { album ->
                                            addToPlaylistTracks = album.tracks
                                        },
                                        onAddSongs = { audioPickerLauncher.launch(arrayOf("audio/*")) }
                                    )

                                    MusicPlayerTab.ALBUMS -> MusicAlbumsTabContent(
                                        albums = filteredAlbums,
                                        sortOption = albumsSort,
                                        viewMode = albumsViewMode,
                                        bottomContentPadding = miniBottomPadding,
                                        onCycleSort = { albumsSort = albumsSort.next() },
                                        onToggleViewMode = {
                                            albumsViewMode = if (albumsViewMode == MusicViewMode.GRID) MusicViewMode.LIST else MusicViewMode.GRID
                                        },
                                        onShuffleAll = { shufflePlayList(homeFilteredTracks) },
                                        onOpenAlbum = { album -> selectedAlbumKey = album.key },
                                        onPlayAlbum = { album ->
                                            if (album.tracks.isNotEmpty()) {
                                                ensureNotificationPermission()
                                                onSetQueueAndPlay(album.tracks.map { it.id }, album.tracks.first().id)
                                            }
                                        },
                                        onShuffleAlbum = { album -> shufflePlayList(album.tracks) },
                                        onAddAlbumToPlaylist = { album -> addToPlaylistTracks = album.tracks }
                                    )

                                    MusicPlayerTab.SONGS -> MusicSongsTabContent(
                                        songs = filteredSongs,
                                        liveMetaMap = liveMetaMap,
                                        activeTrackId = activeTrack?.id,
                                        sortOption = songsSort,
                                        viewMode = songsViewMode,
                                        bottomContentPadding = miniBottomPadding,
                                        onCycleSort = { songsSort = songsSort.next() },
                                        onToggleViewMode = {
                                            songsViewMode = if (songsViewMode == MusicViewMode.LIST) MusicViewMode.GRID else MusicViewMode.LIST
                                        },
                                        onShuffleAll = { shufflePlayList(filteredSongs) },
                                        onPlayTrack = { orderedIds, startId ->
                                            ensureNotificationPermission()
                                            onSetQueueAndPlay(orderedIds, startId)
                                        },
                                        onToggleFavorite = onToggleFavorite,
                                        onAddToPlaylist = { track -> addToPlaylistTracks = listOf(track) },
                                        onKeepOffline = onKeepOffline,
                                        onShareTrack = onShareTrack,
                                        onOpenDetails = { track -> detailsTrack = track },
                                        onRequestRemove = { track -> deleteConfirmTrack = track },
                                        onAddSongs = { audioPickerLauncher.launch(arrayOf("audio/*")) }
                                    )

                                    MusicPlayerTab.PLAYLISTS -> MusicPlaylistsTabContent(
                                        playlists = filteredPlaylists,
                                        tracksById = tracksById,
                                        sortOption = playlistsSort,
                                        viewMode = playlistsViewMode,
                                        bottomContentPadding = miniBottomPadding,
                                        onCycleSort = { playlistsSort = playlistsSort.next() },
                                        onToggleViewMode = {
                                            playlistsViewMode = if (playlistsViewMode == MusicViewMode.GRID) MusicViewMode.LIST else MusicViewMode.GRID
                                        },
                                        onOpenFavorites = { selectedCollection = MusicCollectionType.FAVORITES },
                                        onOpenHistory = { selectedCollection = MusicCollectionType.HISTORY },
                                        onOpenPlaylist = { pl -> selectedPlaylistId = pl.id },
                                        onPlayPlaylist = { pl ->
                                            val resolved = pl.trackIds.mapNotNull { tracksById[it] }
                                            if (resolved.isNotEmpty()) {
                                                ensureNotificationPermission()
                                                onSetQueueAndPlay(resolved.map { it.id }, resolved.first().id)
                                            }
                                        },
                                        onRenamePlaylist = { pl -> renamingPlaylist = pl },
                                        onDeletePlaylist = { pl ->
                                            if (selectedPlaylistId == pl.id) selectedPlaylistId = null
                                            onDeletePlaylist(pl.id)
                                        },
                                        onCreatePlaylist = {
                                            pendingTracksAfterCreatePlaylist = null
                                            showCreatePlaylistDialog = true
                                        }
                                    )

                                    MusicPlayerTab.ARTISTS -> MusicArtistsTabContent(
                                        artists = filteredArtists,
                                        sortOption = artistsSort,
                                        viewMode = artistsViewMode,
                                        bottomContentPadding = miniBottomPadding,
                                        onCycleSort = { artistsSort = artistsSort.next() },
                                        onToggleViewMode = {
                                            artistsViewMode = if (artistsViewMode == MusicViewMode.GRID) MusicViewMode.LIST else MusicViewMode.GRID
                                        },
                                        onOpenArtist = { artist -> selectedArtistKey = artist.key }
                                    )
                                }
                            }

                            // Floating raised mini player
                            if (activeTrack != null) {
                                MusicMockupMiniPlayer(
                                    track = activeTrack,
                                    liveMeta = playbackState.activeMeta,
                                    isPlaying = playbackState.isPlaying,
                                    positionMs = playbackState.positionMs,
                                    durationMs = playbackState.durationMs,
                                    onOpenNowPlaying = { showNowPlaying = true },
                                    onTogglePlayPause = {
                                        ensureNotificationPermission()
                                        onTogglePlayPause()
                                    },
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 16.dp, vertical = 8.dp)
                                )
                            }
                        }

                        // Persistent 5-tab bar (only selected tab displays its label)
                        MusicMockupBottomTabs(
                            selectedTab = selectedTab,
                            onSelectTab = { selectedTab = it }
                        )
                    }

                    // Full-screen drill-down overlays (Album / Artist / Playlist / Collection / Folder / Queue)
                    selectedAlbum?.let { album ->
                        val albumArtistLabel = AudioMetadataNormalizer.displayArtistOrNull(album.artist)
                        val albumSubtitle = listOfNotNull(
                            albumArtistLabel,
                            "${album.tracks.size} song${if (album.tracks.size == 1) "" else "s"}"
                        ).joinToString(" • ")
                        MusicTrackListDetailOverlay(
                            title = album.name,
                            subtitle = albumSubtitle,
                            tracks = album.tracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = "No songs in this album",
                            onBack = { selectedAlbumKey = null },
                            onShufflePlay = { shufflePlayList(album.tracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { deleteConfirmTrack = it }
                        )
                    }

                    selectedArtist?.let { artist ->
                        MusicTrackListDetailOverlay(
                            title = artist.name,
                            subtitle = "${artist.tracks.size} song${if (artist.tracks.size == 1) "" else "s"} • ${artist.albumCount} album${if (artist.albumCount == 1) "" else "s"}",
                            tracks = artist.tracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = "No songs for this artist",
                            onBack = { selectedArtistKey = null },
                            onShufflePlay = { shufflePlayList(artist.tracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { deleteConfirmTrack = it }
                        )
                    }

                    selectedPlaylist?.let { pl ->
                        val plTracks = remember(pl, tracksById) { pl.trackIds.mapNotNull { tracksById[it] } }
                        MusicTrackListDetailOverlay(
                            title = pl.name,
                            subtitle = "${plTracks.size} song${if (plTracks.size == 1) "" else "s"}",
                            tracks = plTracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = "This playlist is empty",
                            removeLabel = "Remove from playlist",
                            onBack = { selectedPlaylistId = null },
                            onShufflePlay = { shufflePlayList(plTracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { track -> onRemoveTrackFromPlaylist(pl.id, track.id) }
                        )
                    }

                    selectedCollection?.let { collection ->
                        val colTracks = remember(collection, allTracks) {
                            when (collection) {
                                MusicCollectionType.HISTORY -> MusicLibraryGrouper.history(allTracks)
                                MusicCollectionType.FAVORITES -> MusicLibraryGrouper.favorites(allTracks)
                                MusicCollectionType.MOST_PLAYED -> MusicLibraryGrouper.mostPlayed(allTracks)
                                MusicCollectionType.RECENTLY_ADDED -> MusicLibraryGrouper.recentlyAdded(allTracks)
                                MusicCollectionType.RECENTLY_PLAYED_ALBUMS -> MusicLibraryGrouper.history(allTracks)
                            }
                        }
                        val emptyMsg = when (collection) {
                            MusicCollectionType.HISTORY -> "No listening history yet"
                            MusicCollectionType.FAVORITES -> "No favorite songs yet"
                            MusicCollectionType.MOST_PLAYED -> "No played songs yet"
                            else -> "No songs yet"
                        }
                        MusicTrackListDetailOverlay(
                            title = collection.title,
                            subtitle = "${colTracks.size} song${if (colTracks.size == 1) "" else "s"}",
                            tracks = colTracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = emptyMsg,
                            onBack = { selectedCollection = null },
                            onShufflePlay = { shufflePlayList(colTracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { deleteConfirmTrack = it }
                        )
                    }

                    if (showFoldersOverlay) {
                        MusicFoldersOverlay(
                            folders = allFolders,
                            bottomContentPadding = 24.dp,
                            onBack = {
                                showFoldersOverlay = false
                                selectedDrawerItem = MusicDrawerItem.LIBRARY
                            },
                            onOpenFolder = { folder -> selectedFolderKey = folder.key }
                        )
                    }

                    selectedFolder?.let { folder ->
                        MusicTrackListDetailOverlay(
                            title = folder.name,
                            subtitle = "${folder.tracks.size} song${if (folder.tracks.size == 1) "" else "s"}",
                            tracks = folder.tracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = "No songs in this folder",
                            onBack = { selectedFolderKey = null },
                            onShufflePlay = { shufflePlayList(folder.tracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { deleteConfirmTrack = it }
                        )
                    }

                    if (showQueueOverlay) {
                        MusicTrackListDetailOverlay(
                            title = "Playing queue",
                            subtitle = "${allTracks.size} song${if (allTracks.size == 1) "" else "s"}",
                            tracks = allTracks,
                            liveMetaMap = liveMetaMap,
                            activeTrackId = activeTrack?.id,
                            bottomContentPadding = 24.dp,
                            emptyMessage = "Your queue is empty",
                            onBack = {
                                showQueueOverlay = false
                                selectedDrawerItem = MusicDrawerItem.LIBRARY
                            },
                            onShufflePlay = { shufflePlayList(allTracks) },
                            onPlayTrack = { ids, startId -> ensureNotificationPermission(); onSetQueueAndPlay(ids, startId) },
                            onToggleFavorite = onToggleFavorite,
                            onAddToPlaylist = { addToPlaylistTracks = listOf(it) },
                            onKeepOffline = onKeepOffline,
                            onShareTrack = onShareTrack,
                            onOpenDetails = { detailsTrack = it },
                            onRemove = { deleteConfirmTrack = it }
                        )
                    }

                    // Full-screen Now Playing overlay (opened by tapping mini player)
                    val animationsEnabled = LocalAnimationsEnabled.current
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
                        label = "music_now_playing_overlay"
                    ) { nowPlayingOpen ->
                        if (nowPlayingOpen) {
                            BackHandler { showNowPlaying = false }
                            NowPlayingContent(
                                playbackState = playbackState,
                                isDarkTheme = isDarkTheme,
                                onBack = { showNowPlaying = false },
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
                                    playbackState.activeMusicTrack?.let { onToggleFavorite(it.id) }
                                },
                                onAddSongs = { audioPickerLauncher.launch(arrayOf("audio/*")) },
                                onShareTrack = {
                                    playbackState.activeMusicTrack?.let { onShareTrack(it.id) }
                                },
                                onKeepOffline = {
                                    playbackState.activeMusicTrack?.let { onKeepOffline(it.id) }
                                },
                                onOpenDetails = {
                                    playbackState.activeMusicTrack?.let { detailsTrack = it }
                                },
                                onRequestDelete = { target -> deleteConfirmTrack = target },
                                onDismissBanner = onDismissBanner,
                                onRetryTrack = { id -> onPlayTrack(id) },
                                onPickAiSong = {
                                    ensureNotificationPermission()
                                    onPickAiSong()
                                },
                                onToggleAiOnlineMode = onToggleAiOnlineMode,
                                onDismissAiReason = onDismissAiReason
                            )
                        }
                    }

                    // Dialogs
                    if (showEqualizer) {
                        MusicEqualizerDialog(
                            state = playbackState.equalizerState,
                            onToggleEnabled = onSetEqualizerEnabled,
                            onSelectPreset = onSelectEqualizerPreset,
                            onBandLevelChange = onSetEqualizerBandLevel,
                            onDismiss = { showEqualizer = false }
                        )
                    }

                    if (showAboutDialog) {
                        MusicAboutDialog(onDismiss = { showAboutDialog = false })
                    }

                    if (showDonateDialog) {
                        MusicDonateDialog(onDismiss = { showDonateDialog = false })
                    }

                    if (showCreatePlaylistDialog) {
                        MusicPlaylistNameDialog(
                            dialogTitle = "New playlist",
                            confirmLabel = "Create",
                            onConfirm = { name ->
                                onCreatePlaylist(name)
                                showCreatePlaylistDialog = false
                            },
                            onDismiss = {
                                showCreatePlaylistDialog = false
                                pendingTracksAfterCreatePlaylist = null
                                knownPlaylistIdsBeforeCreate = emptySet()
                            }
                        )
                    }

                    renamingPlaylist?.let { pl ->
                        MusicPlaylistNameDialog(
                            dialogTitle = "Rename playlist",
                            initialValue = pl.name,
                            confirmLabel = "Save",
                            onConfirm = { name ->
                                onRenamePlaylist(pl.id, name)
                                renamingPlaylist = null
                            },
                            onDismiss = { renamingPlaylist = null }
                        )
                    }

                    addToPlaylistTracks?.let { targets ->
                        MusicAddToPlaylistDialog(
                            playlists = playbackState.playlists,
                            onSelectPlaylist = { pl ->
                                targets.forEach { t -> onAddTrackToPlaylist(pl.id, t.id) }
                                addToPlaylistTracks = null
                            },
                            onCreateNew = {
                                knownPlaylistIdsBeforeCreate = playbackState.playlists.map { it.id }.toSet()
                                pendingTracksAfterCreatePlaylist = targets
                                addToPlaylistTracks = null
                                showCreatePlaylistDialog = true
                            },
                            onDismiss = { addToPlaylistTracks = null }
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
                        NeuDialog(
                            onDismissRequest = { deleteConfirmTrack = null },
                            title = "Remove from Player?"
                        ) {
                            Text(
                                text = "Remove \"${target.title}\" from your music queue? Your device files and TeleVault cloud files will NOT be deleted.",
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
                                    onClick = { deleteConfirmTrack = null },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = colors.text)
                                }
                                MusicNeuPillButton(
                                    onClick = {
                                        onRemoveFromPlayer(target.id)
                                        deleteConfirmTrack = null
                                    },
                                    isAccent = false,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("music_delete_confirm")
                                ) {
                                    Text("Remove", fontFamily = RobotoBoldFontFamily, color = colors.errorTint)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun NowPlayingContent(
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
    FlatNowPlayingScreen(
        playbackState = playbackState,
        isDarkTheme = isDarkTheme,
        onBack = onBack,
        onOpenLibrary = onOpenLibrary,
        onToggleTheme = onToggleTheme,
        onTogglePlayPause = onTogglePlayPause,
        onSeekTo = onSeekTo,
        onNext = onNext,
        onPrevious = onPrevious,
        onToggleShuffle = onToggleShuffle,
        onCycleRepeat = onCycleRepeat,
        onOpenEqualizer = onOpenEqualizer,
        onToggleFavorite = onToggleFavorite,
        onAddSongs = onAddSongs,
        onShareTrack = onShareTrack,
        onKeepOffline = onKeepOffline,
        onOpenDetails = onOpenDetails,
        onRequestDelete = onRequestDelete,
        onDismissBanner = onDismissBanner,
        onRetryTrack = onRetryTrack,
        onPickAiSong = onPickAiSong,
        onToggleAiOnlineMode = onToggleAiOnlineMode,
        onDismissAiReason = onDismissAiReason,
        onDownloadTrack = onDownloadTrack,
        downloadProgress = downloadProgress,
        onOpenQueue = onOpenQueue
    )
}

@Composable
internal fun TrackDetailsDialog(
    track: MusicTrack,
    meta: AudioTrackMeta?,
    durationMs: Long,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val resolvedDur = if (durationMs > 0L) {
        HashUtils.formatDuration((durationMs / 1000L).toInt())
    } else "Unknown"
    val sourceLabel = when (track.sourceType) {
        MusicSourceType.APP_OFFLINE -> "Saved Offline"
        MusicSourceType.VAULT_CLOUD -> "TeleVault Cloud"
        MusicSourceType.DEVICE_URI -> "Phone Storage"
    }

    NeuDialog(onDismissRequest = onDismiss, title = "Track Details") {
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.testTag("music_details_dialog")
        ) {
            val normalizedTitle = AudioMetadataNormalizer.cleanDisplayTitle(meta?.title ?: track.title, track.filename)
            val normalizedArtist = AudioMetadataNormalizer.displayArtistOrDefault(
                meta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: track.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: meta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: track.albumArtist
            )
            val effectiveDetailsBitrate = meta?.bitrateKbps?.takeIf { it > 0 } ?: track.bitrateKbps
            val effectiveDetailsEstimated = if (meta != null && meta.bitrateKbps > 0) {
                meta.isBitrateEstimated
            } else {
                track.isBitrateEstimated
            }
            val qualityLine = AudioMetadataNormalizer.formatAudioQualityLine(
                formatLabel = track.formatLabel,
                sampleRateHz = meta?.sampleRateHz?.takeIf { it > 0 } ?: track.sampleRateHz,
                bitDepth = meta?.bitDepth?.takeIf { it > 0 } ?: track.bitDepth,
                bitrateKbps = effectiveDetailsBitrate,
                isEstimatedBitrate = effectiveDetailsEstimated
            )
            DetailRow("Title", normalizedTitle)
            DetailRow("Artist", normalizedArtist)
            (meta?.album ?: track.album)?.takeIf { it.isNotBlank() }?.let { DetailRow("Album", it) }
            (meta?.albumArtist ?: track.albumArtist)
                ?.takeIf { it.isNotBlank() && !it.equals(normalizedArtist, ignoreCase = true) }
                ?.let { DetailRow("Album Artist", it) }
            (meta?.year ?: track.year)?.takeIf { it > 0 }?.let { DetailRow("Year", it.toString()) }
            (meta?.genre ?: track.genre)?.takeIf { it.isNotBlank() }?.let { DetailRow("Genre", it) }
            (meta?.trackNumber ?: track.trackNumber)?.takeIf { it > 0 }?.let { DetailRow("Track", it.toString()) }
            DetailRow("Duration", resolvedDur)
            DetailRow("Format", qualityLine)
            DetailRow("Size", if (track.fileSizeBytes > 0L) HashUtils.formatBytes(track.fileSizeBytes) else "Unknown")
            DetailRow("Plays", track.playCount.toString())
            DetailRow("Source", sourceLabel)
            Spacer(Modifier.height(10.dp))
            MusicNeuPillButton(
                onClick = onDismiss,
                isAccent = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Close", fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    val colors = TeleVaultTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontSize = 13.sp,
            color = colors.mutedText,
            modifier = Modifier.width(68.dp)
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontSize = 13.sp,
            color = colors.text,
            modifier = Modifier.weight(1f)
        )
    }
}
