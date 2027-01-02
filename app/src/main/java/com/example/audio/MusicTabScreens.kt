package com.example.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.core.util.HashUtils
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import java.io.File

private const val SIDE_PAD = 20

@Composable
fun MusicHomeTabContent(
    allTracks: List<MusicTrack>,
    liveMetaMap: Map<String, AudioTrackMeta>,
    isDarkTheme: Boolean,
    bottomContentPadding: Dp,
    onOpenCollection: (MusicCollectionType) -> Unit,
    onShuffleAll: () -> Unit,
    onPlayTrack: (orderedIds: List<String>, startId: String) -> Unit,
    onOpenAlbum: (MusicAlbumGroup) -> Unit,
    onPlayAlbum: (MusicAlbumGroup) -> Unit,
    onAddAlbumToPlaylist: (MusicAlbumGroup) -> Unit,
    onAddSongs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val recentSongs = remember(allTracks) { MusicLibraryGrouper.recentlyAdded(allTracks).take(12) }
    val recentAlbums = remember(allTracks) {
        MusicLibraryGrouper.groupAlbums(allTracks, sort = MusicSortOption.RECENT).take(6)
    }

    LazyColumn(
        contentPadding = PaddingValues(top = 12.dp, bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = modifier
            .fillMaxSize()
            .testTag("music_tab_content_home")
    ) {
        // 4 round quick-action buttons: History, Favorites, Most played, Shuffle
        item(key = "home_quick_actions") {
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = SIDE_PAD.dp)
            ) {
                MusicQuickActionCircle(
                    label = "History",
                    icon = Icons.Rounded.History,
                    iconTint = if (isDarkTheme) MusicPlayerPalette.HistoryTintDark else MusicPlayerPalette.HistoryTintLight,
                    onClick = { onOpenCollection(MusicCollectionType.HISTORY) },
                    modifier = Modifier.testTag("music_quick_history")
                )
                MusicQuickActionCircle(
                    label = "Favorites",
                    icon = Icons.Rounded.FavoriteBorder,
                    iconTint = if (isDarkTheme) MusicPlayerPalette.FavoritesTintDark else MusicPlayerPalette.FavoritesTintLight,
                    onClick = { onOpenCollection(MusicCollectionType.FAVORITES) },
                    modifier = Modifier.testTag("music_quick_favorites")
                )
                MusicQuickActionCircle(
                    label = "Most played",
                    icon = Icons.AutoMirrored.Rounded.TrendingUp,
                    iconTint = if (isDarkTheme) MusicPlayerPalette.MostPlayedTintDark else MusicPlayerPalette.MostPlayedTintLight,
                    onClick = { onOpenCollection(MusicCollectionType.MOST_PLAYED) },
                    modifier = Modifier.testTag("music_quick_most_played")
                )
                MusicQuickActionCircle(
                    label = "Shuffle",
                    icon = Icons.Rounded.Shuffle,
                    iconTint = if (isDarkTheme) MusicPlayerPalette.ShuffleTintDark else MusicPlayerPalette.ShuffleTintLight,
                    onClick = onShuffleAll,
                    modifier = Modifier.testTag("music_quick_shuffle")
                )
            }
        }

        // Recently added songs section
        item(key = "home_recent_songs_section") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MusicSectionHeader(
                    title = "Recently added songs",
                    onSeeAll = { onOpenCollection(MusicCollectionType.RECENTLY_ADDED) },
                    modifier = Modifier.padding(horizontal = SIDE_PAD.dp)
                )
                if (recentSongs.isEmpty()) {
                    MusicEmptyInlineCard(
                        title = "No songs yet",
                        subtitle = "Tap to add audio files from your device or TeleVault library.",
                        actionLabel = "Add songs",
                        onAction = onAddSongs,
                        modifier = Modifier.padding(horizontal = SIDE_PAD.dp)
                    )
                } else {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = SIDE_PAD.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        items(
                            items = recentSongs,
                            key = { "audio_${it.sourceType.name}_${it.id}" },
                            contentType = { "audio_track" }
                        ) { track ->
                            val liveMeta = liveMetaMap[track.id]
                            val title = AudioMetadataNormalizer.cleanDisplayTitle(
                                liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
                                track.filename
                            )
                            MusicHomeFeaturedSongCard(
                                colorKey = track.id,
                                artworkPath = liveMeta?.artworkPath ?: track.artworkPath,
                                title = title,
                                storageSource = track.sourceType.name,
                                onClick = {
                                    onPlayTrack(recentSongs.map { it.id }, track.id)
                                }
                            )
                        }
                    }
                }
            }
        }

        // Recently played albums section
        if (recentAlbums.isNotEmpty()) {
            item(key = "home_recent_albums_header") {
                MusicSectionHeader(
                    title = "Recently played albums",
                    onSeeAll = { onOpenCollection(MusicCollectionType.RECENTLY_PLAYED_ALBUMS) },
                    modifier = Modifier.padding(horizontal = SIDE_PAD.dp)
                )
            }

            val rows = recentAlbums.chunked(2)
            items(rows.size, key = { "album_row_$it" }) { rowIdx ->
                val pair = rows[rowIdx]
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = SIDE_PAD.dp)
                ) {
                    pair.forEach { album ->
                        MusicAlbumGridCard(
                            album = album,
                            showArtist = false,
                            onOpen = { onOpenAlbum(album) },
                            onPlay = { onPlayAlbum(album) },
                            onShuffle = {
                                val shuffled = album.tracks.shuffled().map { it.id }
                                if (shuffled.isNotEmpty()) onPlayTrack(shuffled, shuffled.first())
                            },
                            onAddToPlaylist = { onAddAlbumToPlaylist(album) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (pair.size == 1) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicQuickActionCircle(
    label: String,
    icon: ImageVector,
    iconTint: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .sizeIn(minWidth = 64.dp)
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(62.dp)
                .neuRaised(
                    shape = CircleShape,
                    fillColor = colors.surface,
                    shadowOffset = MusicPlayerPalette.RaisedOffset,
                    blurRadius = MusicPlayerPalette.RaisedBlur
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = iconTint,
                modifier = Modifier.size(26.dp)
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 12.sp,
            color = colors.mutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MusicSectionHeader(
    title: String,
    onSeeAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.fillMaxWidth()
    ) {
        Text(
            text = title,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 18.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onSeeAll)
                .semantics { contentDescription = "See all $title" }
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun MusicHomeFeaturedSongCard(
    colorKey: String,
    artworkPath: String?,
    title: String,
    onClick: () -> Unit,
    storageSource: String = "AUDIO"
) {
    val context = LocalContext.current
    val gradient = remember(colorKey) { MusicPlayerPalette.gradientForKey(colorKey) }
    val shape = RoundedCornerShape(MusicPlayerPalette.CardRadius)
    val artFile = remember(artworkPath) {
        artworkPath?.takeIf {
            com.example.storage.ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it)
        }?.let(::File)?.takeIf { AudioMetadataNormalizer.isValidImageFile(it) }
    }
    val req = remember(storageSource, colorKey, artFile?.absolutePath, artFile?.lastModified(), artFile?.length(), context) {
        artFile?.let {
            val artKey = com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                storageSource = storageSource,
                stableUniqueIdOrHash = "${colorKey}_${it.length()}_${it.lastModified()}",
                sizeBucketPx = 640
            )
            ImageRequest.Builder(context)
                .data(it)
                .size(640, 360)
                .allowRgb565(false)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCacheKey(artKey)
                .diskCacheKey(artKey)
                .crossfade(false)
                .build()
        }
    }

    Box(
        modifier = Modifier
            .width(268.dp)
            .height(136.dp)
            .neuRaised(
                shape = shape,
                fillColor = Color.Transparent,
                shadowOffset = MusicPlayerPalette.RaisedOffset,
                blurRadius = MusicPlayerPalette.RaisedBlur
            )
            .clip(shape)
            .background(Brush.linearGradient(colors = listOf(gradient.first, gradient.second)))
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        if (req != null) {
            AsyncImage(
                model = req,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(Color(0x99000000), Color(0x44000000))
                        )
                    )
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 22.dp, vertical = 18.dp)
        ) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = Color(0xFFFFFFFF),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(12.dp))
            Icon(
                imageVector = Icons.Outlined.PlayArrow,
                contentDescription = "Play $title",
                tint = Color(0xFFFFFFFF),
                modifier = Modifier.size(30.dp)
            )
        }
    }
}

@Composable
fun MusicAlbumsTabContent(
    albums: List<MusicAlbumGroup>,
    sortOption: MusicSortOption,
    viewMode: MusicViewMode,
    bottomContentPadding: Dp,
    onCycleSort: () -> Unit,
    onToggleViewMode: () -> Unit,
    onShuffleAll: () -> Unit,
    onOpenAlbum: (MusicAlbumGroup) -> Unit,
    onPlayAlbum: (MusicAlbumGroup) -> Unit,
    onShuffleAlbum: (MusicAlbumGroup) -> Unit,
    onAddAlbumToPlaylist: (MusicAlbumGroup) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    if (viewMode == MusicViewMode.GRID) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_albums")
        ) {
            item(span = { GridItemSpan(2) }, key = "albums_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    onShuffle = onShuffleAll,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (albums.isEmpty()) {
                item(span = { GridItemSpan(2) }, key = "albums_empty") {
                    MusicEmptyCenteredHint("No albums found", "Songs with album metadata will appear here.", Icons.Rounded.MusicNote)
                }
            } else {
                items(albums, key = { it.key }) { album ->
                    MusicAlbumGridCard(
                        album = album,
                        showArtist = true,
                        onOpen = { onOpenAlbum(album) },
                        onPlay = { onPlayAlbum(album) },
                        onShuffle = { onShuffleAlbum(album) },
                        onAddToPlaylist = { onAddAlbumToPlaylist(album) }
                    )
                }
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_albums")
        ) {
            item(key = "albums_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    onShuffle = onShuffleAll,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (albums.isEmpty()) {
                item(key = "albums_empty") {
                    MusicEmptyCenteredHint("No albums found", "Songs with album metadata will appear here.", Icons.Rounded.MusicNote)
                }
            } else {
                items(albums, key = { it.key }) { album ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenAlbum(album) }
                            .padding(vertical = 4.dp)
                    ) {
                        MusicMockupCoverArt(
                            colorKey = album.key,
                            artworkPath = album.artworkPath,
                            contentDescription = album.name,
                            cornerRadius = MusicPlayerPalette.RowCoverRadius,
                            iconSize = 24.dp,
                            showRaisedShadow = true,
                            decodeMaxPx = 256,
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = album.name,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val displayAlbumArtist = AudioMetadataNormalizer.displayArtistOrNull(album.artist)
                            val albumMetaLine = listOfNotNull(
                                displayAlbumArtist,
                                "${album.tracks.size} song${if (album.tracks.size == 1) "" else "s"}"
                            ).joinToString(" • ")
                            Text(
                                text = albumMetaLine,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                                color = colors.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        var rowMenuExpanded by remember { mutableStateOf(false) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(role = Role.Button, onClick = { onPlayAlbum(album) })
                                    .semantics { contentDescription = "Play ${album.name}" }
                            ) {
                                Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
                            }
                            Box {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button, onClick = { rowMenuExpanded = true })
                                        .semantics { contentDescription = "More options for ${album.name}" }
                                ) {
                                    Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = colors.mutedText, modifier = Modifier.size(20.dp))
                                }
                                DropdownMenu(
                                    expanded = rowMenuExpanded,
                                    onDismissRequest = { rowMenuExpanded = false },
                                    containerColor = colors.background
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Play", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Outlined.PlayArrow, null, tint = colors.accent) },
                                        onClick = { rowMenuExpanded = false; onPlayAlbum(album) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Shuffle", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Rounded.Shuffle, null, tint = colors.text) },
                                        onClick = { rowMenuExpanded = false; onShuffleAlbum(album) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Add to playlist", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Outlined.PlaylistAdd, null, tint = colors.text) },
                                        onClick = { rowMenuExpanded = false; onAddAlbumToPlaylist(album) }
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

@Composable
private fun MusicAlbumGridCard(
    album: MusicAlbumGroup,
    showArtist: Boolean,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onAddToPlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(MusicPlayerPalette.CoverRadius))
            .clickable(onClick = onOpen)
    ) {
        MusicMockupCoverArt(
            colorKey = album.key,
            artworkPath = album.artworkPath,
            contentDescription = album.name,
            cornerRadius = MusicPlayerPalette.CoverRadius,
            iconSize = 36.dp,
            showRaisedShadow = true,
            decodeMaxPx = 512,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = album.name,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val displayAlbumArtist = AudioMetadataNormalizer.displayArtistOrNull(album.artist)
                if (showArtist && displayAlbumArtist != null) {
                    Text(
                        text = displayAlbumArtist,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onPlay)
                    .semantics { contentDescription = "Play ${album.name}" }
            ) {
                Icon(
                    imageVector = Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Box {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = { menuExpanded = true })
                        .semantics { contentDescription = "More options for ${album.name}" }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = null,
                        tint = colors.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.background
                ) {
                    DropdownMenuItem(
                        text = { Text("Play", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.PlayArrow, null, tint = colors.accent) },
                        onClick = { menuExpanded = false; onPlay() }
                    )
                    DropdownMenuItem(
                        text = { Text("Shuffle", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Rounded.Shuffle, null, tint = colors.text) },
                        onClick = { menuExpanded = false; onShuffle() }
                    )
                    DropdownMenuItem(
                        text = { Text("Add to playlist", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.PlaylistAdd, null, tint = colors.text) },
                        onClick = { menuExpanded = false; onAddToPlaylist() }
                    )
                }
            }
        }
    }
}

@Composable
fun MusicSongsTabContent(
    songs: List<MusicTrack>,
    liveMetaMap: Map<String, AudioTrackMeta>,
    activeTrackId: String?,
    sortOption: MusicSortOption,
    viewMode: MusicViewMode,
    bottomContentPadding: Dp,
    onCycleSort: () -> Unit,
    onToggleViewMode: () -> Unit,
    onShuffleAll: () -> Unit,
    onPlayTrack: (orderedIds: List<String>, startId: String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    onKeepOffline: (String) -> Unit,
    onShareTrack: (String) -> Unit,
    onOpenDetails: (MusicTrack) -> Unit,
    onRequestRemove: (MusicTrack) -> Unit,
    onAddSongs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val countText = "${songs.size} song${if (songs.size == 1) "" else "s"}"
    val orderedIds = remember(songs) { songs.map { it.id } }

    if (viewMode == MusicViewMode.LIST) {
        LazyColumn(
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_songs")
        ) {
            item(key = "songs_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    songCountLabel = countText,
                    onShuffle = onShuffleAll,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (songs.isEmpty()) {
                item(key = "songs_empty") {
                    MusicEmptyInlineCard(
                        title = "No songs in library",
                        subtitle = "Add songs from your device or TeleVault storage.",
                        actionLabel = "Add songs",
                        onAction = onAddSongs
                    )
                }
            } else {
                items(
                    items = songs,
                    key = { "audio_${it.sourceType.name}_${it.id}" },
                    contentType = { "audio_track" }
                ) { track ->
                    MusicMockupSongRow(
                        track = track,
                        liveMeta = liveMetaMap[track.id],
                        isActive = track.id == activeTrackId,
                        onClick = { onPlayTrack(orderedIds, track.id) },
                        onToggleFavorite = { onToggleFavorite(track.id) },
                        onAddToPlaylist = { onAddToPlaylist(track) },
                        onKeepOffline = { onKeepOffline(track.id) },
                        onShare = { onShareTrack(track.id) },
                        onDetails = { onOpenDetails(track) },
                        onRemove = { onRequestRemove(track) }
                    )
                }
            }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_songs")
        ) {
            item(span = { GridItemSpan(2) }, key = "songs_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    songCountLabel = countText,
                    onShuffle = onShuffleAll,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (songs.isEmpty()) {
                item(span = { GridItemSpan(2) }, key = "songs_empty") {
                    MusicEmptyInlineCard(
                        title = "No songs in library",
                        subtitle = "Add songs from your device or TeleVault storage.",
                        actionLabel = "Add songs",
                        onAction = onAddSongs
                    )
                }
            } else {
                items(
                    items = songs,
                    key = { "audio_${it.sourceType.name}_${it.id}" },
                    contentType = { "audio_track" }
                ) { track ->
                    val colors = TeleVaultTheme.colors
                    val liveMeta = liveMetaMap[track.id]
                    val title = AudioMetadataNormalizer.cleanDisplayTitle(
                        liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
                        track.filename
                    )
                    val artist = AudioMetadataNormalizer.displayArtistOrNull(
                        liveMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: track.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: liveMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                            ?: track.albumArtist
                    )
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(MusicPlayerPalette.CoverRadius))
                            .clickable { onPlayTrack(orderedIds, track.id) }
                    ) {
                        MusicMockupCoverArt(
                            colorKey = track.id,
                            artworkPath = liveMeta?.artworkPath ?: track.artworkPath,
                            contentDescription = title,
                            cornerRadius = MusicPlayerPalette.CoverRadius,
                            iconSize = 34.dp,
                            storageSource = track.sourceType.name,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = title,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = if (track.id == activeTrackId) colors.accent else colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (artist != null) {
                            Text(
                                text = artist,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 12.sp,
                                color = colors.mutedText,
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

@Composable
fun MusicMockupSongRow(
    track: MusicTrack,
    liveMeta: AudioTrackMeta?,
    isActive: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onKeepOffline: () -> Unit,
    onShare: () -> Unit,
    onDetails: () -> Unit,
    onRemove: () -> Unit,
    removeLabel: String = "Remove from player",
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    val title = AudioMetadataNormalizer.cleanDisplayTitle(
        liveMeta?.title?.takeIf { it.isNotBlank() } ?: track.title,
        track.filename
    )
    val artist = AudioMetadataNormalizer.displayArtistOrNull(
        liveMeta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: track.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: liveMeta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
            ?: track.albumArtist
    )
    val durationMs = liveMeta?.durationMs?.takeIf { it > 0L } ?: track.durationMs
    val durationText = if (durationMs > 0L) HashUtils.formatDuration((durationMs / 1000L).toInt()) else null
    val metaLine = listOfNotNull(artist, durationText).joinToString(" • ")

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp)
            .testTag("music_song_row_${track.id}")
    ) {
        MusicMockupCoverArt(
            colorKey = track.id,
            artworkPath = liveMeta?.artworkPath ?: track.artworkPath,
            contentDescription = title,
            cornerRadius = MusicPlayerPalette.RowCoverRadius,
            iconSize = 22.dp,
            showRaisedShadow = true,
            decodeMaxPx = 256,
            storageSource = track.sourceType.name,
            modifier = Modifier.size(52.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                color = if (isActive) colors.accent else colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!artist.isNullOrBlank() || durationText != null) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (!artist.isNullOrBlank()) {
                        Text(
                            text = artist,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    if (durationText != null) {
                        if (!artist.isNullOrBlank()) {
                            Text(
                                text = "•",
                                fontFamily = RobotoBoldFontFamily,
                                fontSize = 13.sp,
                                color = colors.mutedText
                            )
                        }
                        Text(
                            text = durationText,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            color = colors.mutedText,
                            maxLines = 1
                        )
                    }
                }
            }
        }
        Box {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = { menuExpanded = true })
                    .semantics { contentDescription = "Options for $title" }
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = null,
                    tint = colors.mutedText,
                    modifier = Modifier.size(20.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
                containerColor = colors.background
            ) {
                DropdownMenuItem(
                    text = {
                        Text(
                            if (track.isFavorite) "Remove favorite" else "Add to favorites",
                            fontFamily = RobotoBoldFontFamily,
                            color = colors.text
                        )
                    },
                    leadingIcon = {
                        Icon(
                            if (track.isFavorite) Icons.Rounded.Favorite else Icons.Outlined.FavoriteBorder,
                            null,
                            tint = colors.accent
                        )
                    },
                    onClick = { menuExpanded = false; onToggleFavorite() }
                )
                DropdownMenuItem(
                    text = { Text("Add to playlist", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                    leadingIcon = { Icon(Icons.Outlined.PlaylistAdd, null, tint = colors.text) },
                    onClick = { menuExpanded = false; onAddToPlaylist() }
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            if (track.isOffline) "Remove offline copy" else "Keep offline",
                            fontFamily = RobotoBoldFontFamily,
                            color = colors.text
                        )
                    },
                    leadingIcon = { Icon(Icons.Outlined.CloudDownload, null, tint = colors.text) },
                    onClick = { menuExpanded = false; onKeepOffline() }
                )
                DropdownMenuItem(
                    text = { Text("Share", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                    leadingIcon = { Icon(Icons.Outlined.Share, null, tint = colors.text) },
                    onClick = { menuExpanded = false; onShare() }
                )
                DropdownMenuItem(
                    text = { Text("Track details", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                    leadingIcon = { Icon(Icons.Outlined.Info, null, tint = colors.text) },
                    onClick = { menuExpanded = false; onDetails() }
                )
                DropdownMenuItem(
                    text = { Text(removeLabel, fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                    leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = colors.errorTint) },
                    onClick = { menuExpanded = false; onRemove() }
                )
            }
        }
    }
}

@Composable
fun MusicPlaylistsTabContent(
    playlists: List<MusicPlaylist>,
    tracksById: Map<String, MusicTrack>,
    sortOption: MusicSortOption,
    viewMode: MusicViewMode,
    bottomContentPadding: Dp,
    onCycleSort: () -> Unit,
    onToggleViewMode: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
    onPlayPlaylist: (MusicPlaylist) -> Unit,
    onRenamePlaylist: (MusicPlaylist) -> Unit,
    onDeletePlaylist: (MusicPlaylist) -> Unit,
    onCreatePlaylist: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Box(
        modifier = modifier
            .fillMaxSize()
            .testTag("music_tab_content_playlists")
    ) {
        if (viewMode == MusicViewMode.GRID) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 8.dp, bottom = bottomContentPadding + 76.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(span = { GridItemSpan(2) }, key = "playlists_shortcuts") {
                    MusicPlaylistShortcutsRow(
                        onOpenFavorites = onOpenFavorites,
                        onOpenHistory = onOpenHistory
                    )
                }
                item(span = { GridItemSpan(2) }, key = "playlists_toolbar") {
                    MusicSortToolbar(
                        sortOption = sortOption,
                        onCycleSort = onCycleSort,
                        viewMode = viewMode,
                        onToggleViewMode = onToggleViewMode
                    )
                }
                if (playlists.isEmpty()) {
                    item(span = { GridItemSpan(2) }, key = "playlists_empty") {
                        MusicEmptyCenteredHint(
                            title = "No playlists yet",
                            subtitle = "Tap + to create a custom playlist from your songs.",
                            icon = Icons.Rounded.MusicNote
                        )
                    }
                } else {
                    items(playlists, key = { it.id }) { pl ->
                        val firstArt = pl.trackIds.firstNotNullOfOrNull { tracksById[it]?.artworkPath }
                        val validCount = pl.trackIds.count { tracksById.containsKey(it) }
                        MusicPlaylistGridCard(
                            playlist = pl,
                            songCount = validCount,
                            artworkPath = firstArt,
                            onOpen = { onOpenPlaylist(pl) },
                            onPlay = { onPlayPlaylist(pl) },
                            onRename = { onRenamePlaylist(pl) },
                            onDelete = { onDeletePlaylist(pl) }
                        )
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 8.dp, bottom = bottomContentPadding + 76.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                item(key = "playlists_shortcuts") {
                    MusicPlaylistShortcutsRow(
                        onOpenFavorites = onOpenFavorites,
                        onOpenHistory = onOpenHistory
                    )
                }
                item(key = "playlists_toolbar") {
                    MusicSortToolbar(
                        sortOption = sortOption,
                        onCycleSort = onCycleSort,
                        viewMode = viewMode,
                        onToggleViewMode = onToggleViewMode
                    )
                }
                if (playlists.isEmpty()) {
                    item(key = "playlists_empty") {
                        MusicEmptyCenteredHint(
                            title = "No playlists yet",
                            subtitle = "Tap + to create a custom playlist from your songs.",
                            icon = Icons.Rounded.MusicNote
                        )
                    }
                } else {
                    items(playlists, key = { it.id }) { pl ->
                        val firstArt = pl.trackIds.firstNotNullOfOrNull { tracksById[it]?.artworkPath }
                        val validCount = pl.trackIds.count { tracksById.containsKey(it) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onOpenPlaylist(pl) }
                                .padding(vertical = 4.dp)
                        ) {
                            MusicMockupCoverArt(
                                colorKey = pl.id,
                                artworkPath = firstArt,
                                contentDescription = pl.name,
                                cornerRadius = MusicPlayerPalette.RowCoverRadius,
                                iconSize = 24.dp,
                                decodeMaxPx = 256,
                                modifier = Modifier.size(54.dp)
                            )
                            Spacer(Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.name,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$validCount song${if (validCount == 1) "" else "s"}",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Normal,
                                    fontSize = 13.sp,
                                    color = colors.mutedText,
                                    maxLines = 1
                                )
                            }
                            var plMenuExpanded by remember { mutableStateOf(false) }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(CircleShape)
                                        .clickable(role = Role.Button, onClick = { onPlayPlaylist(pl) })
                                        .semantics { contentDescription = "Play ${pl.name}" }
                                ) {
                                    Icon(Icons.Outlined.PlayArrow, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
                                }
                                Box {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable(role = Role.Button, onClick = { plMenuExpanded = true })
                                            .semantics { contentDescription = "More options for ${pl.name}" }
                                    ) {
                                        Icon(Icons.Rounded.MoreVert, contentDescription = null, tint = colors.mutedText, modifier = Modifier.size(20.dp))
                                    }
                                    DropdownMenu(
                                        expanded = plMenuExpanded,
                                        onDismissRequest = { plMenuExpanded = false },
                                        containerColor = colors.background
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Play", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Outlined.PlayArrow, null, tint = colors.accent) },
                                            onClick = { plMenuExpanded = false; onPlayPlaylist(pl) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.text) },
                                            onClick = { plMenuExpanded = false; onRenamePlaylist(pl) }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                                            leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = colors.errorTint) },
                                            onClick = { plMenuExpanded = false; onDeletePlaylist(pl) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Raised rounded-square "+" button matching mockup pages 4 & 10
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = SIDE_PAD.dp, bottom = bottomContentPadding)
                .size(56.dp)
                .neuRaised(
                    shape = RoundedCornerShape(16.dp),
                    fillColor = colors.surface,
                    shadowOffset = MusicPlayerPalette.RaisedOffset,
                    blurRadius = MusicPlayerPalette.RaisedBlur
                )
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onCreatePlaylist)
                .semantics { contentDescription = "Create playlist" }
                .testTag("music_create_playlist_fab")
        ) {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(28.dp)
            )
        }
    }
}

@Composable
private fun MusicPlaylistShortcutsRow(
    onOpenFavorites: () -> Unit,
    onOpenHistory: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    Row(
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(52.dp)
                .neuRaised(
                    shape = RoundedCornerShape(16.dp),
                    fillColor = colors.surface,
                    shadowOffset = MusicPlayerPalette.RaisedOffset,
                    blurRadius = MusicPlayerPalette.RaisedBlur
                )
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onOpenFavorites)
                .testTag("music_playlists_favorites_btn")
        ) {
            Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, tint = colors.accent, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "Favorites",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .height(52.dp)
                .neuRaised(
                    shape = RoundedCornerShape(16.dp),
                    fillColor = colors.surface,
                    shadowOffset = MusicPlayerPalette.RaisedOffset,
                    blurRadius = MusicPlayerPalette.RaisedBlur
                )
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onOpenHistory)
                .testTag("music_playlists_history_btn")
        ) {
            Icon(Icons.Outlined.History, contentDescription = null, tint = colors.accent, modifier = Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "History",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MusicPlaylistGridCard(
    playlist: MusicPlaylist,
    songCount: Int,
    artworkPath: String?,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(MusicPlayerPalette.CoverRadius))
            .clickable(onClick = onOpen)
    ) {
        MusicMockupCoverArt(
            colorKey = playlist.id,
            artworkPath = artworkPath,
            contentDescription = playlist.name,
            cornerRadius = MusicPlayerPalette.CoverRadius,
            iconSize = 36.dp,
            showRaisedShadow = true,
            decodeMaxPx = 512,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
        )
        Spacer(Modifier.height(8.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist.name,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$songCount song${if (songCount == 1) "" else "s"}",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 1
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onPlay)
                    .semantics { contentDescription = "Play ${playlist.name}" }
            ) {
                Icon(Icons.Outlined.PlayArrow, null, tint = colors.accent, modifier = Modifier.size(20.dp))
            }
            Box {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = { menuExpanded = true })
                        .semantics { contentDescription = "More options for ${playlist.name}" }
                ) {
                    Icon(Icons.Rounded.MoreVert, null, tint = colors.mutedText, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.background
                ) {
                    DropdownMenuItem(
                        text = { Text("Play", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.PlayArrow, null, tint = colors.accent) },
                        onClick = { menuExpanded = false; onPlay() }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                        leadingIcon = { Icon(Icons.Outlined.Edit, null, tint = colors.text) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = colors.errorTint) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}

@Composable
fun MusicArtistsTabContent(
    artists: List<MusicArtistGroup>,
    sortOption: MusicSortOption,
    viewMode: MusicViewMode,
    bottomContentPadding: Dp,
    onCycleSort: () -> Unit,
    onToggleViewMode: () -> Unit,
    onOpenArtist: (MusicArtistGroup) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    if (viewMode == MusicViewMode.GRID) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_artists")
        ) {
            item(span = { GridItemSpan(2) }, key = "artists_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (artists.isEmpty()) {
                item(span = { GridItemSpan(2) }, key = "artists_empty") {
                    MusicEmptyCenteredHint("No artists found", "Songs with artist metadata will appear here.", Icons.Rounded.MusicNote)
                }
            } else {
                items(artists, key = { it.key }) { artist ->
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onOpenArtist(artist) }
                    ) {
                        MusicMockupCoverArt(
                            colorKey = artist.key,
                            artworkPath = artist.artworkPath,
                            contentDescription = artist.name,
                            isCircular = true,
                            iconSize = 36.dp,
                            showRaisedShadow = true,
                            decodeMaxPx = 512,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = artist.name,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    } else {
        LazyColumn(
            contentPadding = PaddingValues(start = SIDE_PAD.dp, end = SIDE_PAD.dp, top = 4.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = modifier
                .fillMaxSize()
                .testTag("music_tab_content_artists")
        ) {
            item(key = "artists_toolbar") {
                MusicSortToolbar(
                    sortOption = sortOption,
                    onCycleSort = onCycleSort,
                    viewMode = viewMode,
                    onToggleViewMode = onToggleViewMode
                )
            }
            if (artists.isEmpty()) {
                item(key = "artists_empty") {
                    MusicEmptyCenteredHint("No artists found", "Songs with artist metadata will appear here.", Icons.Rounded.MusicNote)
                }
            } else {
                items(artists, key = { it.key }) { artist ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onOpenArtist(artist) }
                            .padding(vertical = 4.dp)
                    ) {
                        MusicMockupCoverArt(
                            colorKey = artist.key,
                            artworkPath = artist.artworkPath,
                            contentDescription = artist.name,
                            isCircular = true,
                            iconSize = 24.dp,
                            decodeMaxPx = 256,
                            modifier = Modifier.size(54.dp)
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = artist.name,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${artist.tracks.size} song${if (artist.tracks.size == 1) "" else "s"} • ${artist.albumCount} album${if (artist.albumCount == 1) "" else "s"}",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Normal,
                                fontSize = 13.sp,
                                color = colors.mutedText,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicEmptyInlineCard(
    title: String,
    subtitle: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(
                shape = RoundedCornerShape(MusicPlayerPalette.CardRadius),
                fillColor = colors.surface,
                shadowOffset = MusicPlayerPalette.RaisedOffset,
                blurRadius = MusicPlayerPalette.RaisedBlur
            )
            .padding(22.dp)
    ) {
        Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = colors.accent, modifier = Modifier.size(30.dp))
        Spacer(Modifier.height(8.dp))
        Text(title, fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = colors.text)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, fontFamily = RobotoBoldFontFamily, fontSize = 13.sp, color = colors.mutedText, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        MusicNeuPillButton(onClick = onAction, isAccent = true) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(actionLabel, fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
        }
    }
}

@Composable
internal fun MusicEmptyCenteredHint(
    title: String,
    subtitle: String,
    icon: ImageVector
) {
    val colors = TeleVaultTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(68.dp)
                .neuPressed(
                    shape = CircleShape,
                    fillColor = colors.background,
                    shadowOffset = MusicPlayerPalette.PressedOffset,
                    blurRadius = MusicPlayerPalette.PressedBlur
                )
        ) {
            Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(30.dp))
        }
        Text(title, fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, fontSize = 16.sp, color = colors.text)
        Text(subtitle, fontFamily = RobotoBoldFontFamily, fontSize = 13.sp, color = colors.mutedText, textAlign = TextAlign.Center)
    }
}
