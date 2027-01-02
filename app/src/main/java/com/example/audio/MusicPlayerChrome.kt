package com.example.audio

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DocumentScanner
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import java.io.File

/**
 * Pure rounded-square or circular cover art matching the mockups:
 * real artwork fills edge-to-edge cleanly with zero shadows, gradients, or borders laid on top.
 * When no artwork exists, renders a rich mockup-matched gradient with a crisp centered note icon.
 */
@Composable
fun MusicMockupCoverArt(
    colorKey: String,
    artworkPath: String?,
    contentDescription: String,
    cornerRadius: Dp = MusicPlayerPalette.CoverRadius,
    isCircular: Boolean = false,
    iconSize: Dp = 32.dp,
    showRaisedShadow: Boolean = true,
    decodeMaxPx: Int = 512,
    modifier: Modifier = Modifier,
    storageSource: String = "AUDIO"
) {
    val context = LocalContext.current
    val shape = if (isCircular) CircleShape else RoundedCornerShape(cornerRadius)
    val gradient = remember(colorKey) { MusicPlayerPalette.gradientForKey(colorKey) }
    val artFile = remember(artworkPath) {
        artworkPath?.takeIf {
            com.example.storage.ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it)
        }?.let(::File)?.takeIf {
            AudioMetadataNormalizer.isValidImageFile(it)
        }
    }
    val request = remember(storageSource, colorKey, artFile?.absolutePath, artFile?.lastModified(), artFile?.length(), decodeMaxPx, context) {
        artFile?.let {
            val artKey = com.example.storage.ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
                storageSource = storageSource,
                stableUniqueIdOrHash = "${colorKey}_${it.length()}_${it.lastModified()}",
                sizeBucketPx = decodeMaxPx
            )
            ImageRequest.Builder(context)
                .data(it)
                .size(decodeMaxPx, decodeMaxPx)
                .allowRgb565(false)
                .memoryCachePolicy(CachePolicy.ENABLED)
                .diskCachePolicy(CachePolicy.ENABLED)
                .memoryCacheKey(artKey)
                .diskCacheKey(artKey)
                .crossfade(false)
                .build()
        }
    }

    val shadowMod = if (showRaisedShadow) {
        Modifier.neuRaised(
            shape = shape,
            fillColor = Color.Transparent,
            shadowOffset = MusicPlayerPalette.RaisedOffset,
            blurRadius = MusicPlayerPalette.RaisedBlur
        )
    } else {
        Modifier
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .then(shadowMod)
            .clip(shape)
            .background(Brush.linearGradient(colors = listOf(gradient.first, gradient.second)))
    ) {
        Icon(
            imageVector = Icons.Rounded.MusicNote,
            contentDescription = if (request == null) contentDescription else null,
            tint = Color(0xFFF1F4F8),
            modifier = Modifier.size(iconSize)
        )
        if (request != null) {
            AsyncImage(
                model = request,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/**
 * Pill inset search bar matching the mockups: hamburger menu icon on left,
 * "Search your music" placeholder, optional clear button on right.
 */
@Composable
fun MusicMockupSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onOpenMenu: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "Search your music"
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .height(54.dp)
            .neuPressed(
                shape = RoundedCornerShape(MusicPlayerPalette.PillRadius),
                fillColor = colors.background,
                shadowOffset = MusicPlayerPalette.PressedOffset,
                blurRadius = MusicPlayerPalette.PressedBlur
            )
            .padding(start = 4.dp, end = 8.dp)
            .testTag("music_search_bar")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = onOpenMenu)
                .semantics { contentDescription = "Open music menu" }
                .testTag("music_drawer_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Menu,
                contentDescription = null,
                tint = colors.mutedText,
                modifier = Modifier.size(22.dp)
            )
        }

        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp)
        ) {
            if (query.isEmpty()) {
                Text(
                    text = placeholder,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 15.sp,
                    color = colors.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                textStyle = TextStyle(
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 15.sp,
                    color = colors.text
                ),
                cursorBrush = SolidColor(colors.accent),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("music_search_input")
            )
        }

        if (query.isNotEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = { onQueryChange("") })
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

/**
 * Floating raised mini player matching the mockups:
 * rounded-square cover art, bold title, secondary artist, play/pause icon,
 * and a thin inset progress track with accent fill at the bottom.
 */
@Composable
fun MusicMockupMiniPlayer(
    track: MusicTrack,
    liveMeta: AudioTrackMeta?,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val shape = RoundedCornerShape(MusicPlayerPalette.CardRadius)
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
    val total = durationMs.takeIf { it > 0L } ?: track.durationMs
    val progress = if (total > 0L) (positionMs.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f

    Column(
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(
                shape = shape,
                fillColor = colors.surface,
                shadowOffset = MusicPlayerPalette.RaisedOffset,
                blurRadius = MusicPlayerPalette.RaisedBlur
            )
            .clip(shape)
            .clickable(onClick = onOpenNowPlaying)
            .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 10.dp)
            .testTag("music_mini_player")
    ) {
        CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                MusicMockupCoverArt(
                    colorKey = track.id,
                    artworkPath = liveMeta?.artworkPath ?: track.artworkPath,
                    contentDescription = title,
                    cornerRadius = MusicPlayerPalette.MiniCoverRadius,
                    iconSize = 22.dp,
                    showRaisedShadow = false,
                    decodeMaxPx = 256,
                    modifier = Modifier.size(46.dp)
                )

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!artist.isNullOrBlank()) {
                        Text(
                            text = artist,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            color = colors.mutedText,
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
                        .testTag("music_mini_player_toggle")
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Spacer(Modifier.height(9.dp))

            // Inset progress track with rounded accent fill
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = 4.dp)
                    .height(4.dp)
                    .neuPressed(
                        shape = RoundedCornerShape(999.dp),
                        fillColor = colors.background,
                        shadowOffset = 1.dp,
                        blurRadius = 2.dp
                    )
                    .clip(RoundedCornerShape(999.dp))
                    .testTag("music_mini_progress_track")
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(progress)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.accent)
                )
            }
        }
    }
}

/**
 * Bottom 5-tab bar matching the mockups:
 * Home, Albums, Songs, Playlists, Artists.
 * Selected tab sits in a soft inset pill and is the ONLY tab showing its label below.
 */
@Composable
fun MusicMockupBottomTabs(
    selectedTab: MusicPlayerTab,
    onSelectTab: (MusicPlayerTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.Top,
        modifier = modifier
            .fillMaxWidth()
            .background(colors.background)
            .navigationBarsPadding()
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("music_bottom_tabs")
    ) {
        MusicPlayerTab.entries.forEach { tab ->
            val selected = tab == selectedTab
            val icon: ImageVector = when (tab) {
                MusicPlayerTab.HOME -> if (selected) Icons.Rounded.Home else Icons.Outlined.Home
                MusicPlayerTab.ALBUMS -> if (selected) Icons.Rounded.Album else Icons.Outlined.Album
                MusicPlayerTab.SONGS -> if (selected) Icons.Rounded.MusicNote else Icons.Outlined.MusicNote
                MusicPlayerTab.PLAYLISTS -> if (selected) Icons.Rounded.QueueMusic else Icons.Outlined.QueueMusic
                MusicPlayerTab.ARTISTS -> if (selected) Icons.Rounded.Person else Icons.Outlined.PersonOutline
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minWidth = 48.dp, minHeight = 52.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(
                        role = Role.Tab,
                        onClick = { onSelectTab(tab) }
                    )
                    .padding(vertical = 2.dp)
                    .testTag("music_tab_${tab.name.lowercase()}")
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(56.dp)
                        .height(34.dp)
                        .then(
                            if (selected) {
                                Modifier.neuPressed(
                                    shape = RoundedCornerShape(MusicPlayerPalette.PillRadius),
                                    fillColor = colors.background,
                                    shadowOffset = 2.dp,
                                    blurRadius = 5.dp
                                )
                            } else {
                                Modifier
                            }
                        )
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = tab.label,
                        tint = if (selected) colors.accent else colors.mutedText,
                        modifier = Modifier.size(22.dp)
                    )
                }
                if (selected) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = tab.label,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Shared sort / shuffle / count / grid-list toolbar matching pages 2-5 and 8-11.
 */
@Composable
fun MusicSortToolbar(
    sortOption: MusicSortOption,
    onCycleSort: () -> Unit,
    modifier: Modifier = Modifier,
    songCountLabel: String? = null,
    onShuffle: (() -> Unit)? = null,
    viewMode: MusicViewMode? = null,
    onToggleViewMode: (() -> Unit)? = null
) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .height(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onCycleSort)
                .padding(horizontal = 4.dp)
                .testTag("music_sort_button")
        ) {
            Text(
                text = sortOption.label,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = colors.text,
                maxLines = 1
            )
        }

        Spacer(Modifier.weight(1f))

        if (onShuffle != null) {
            MusicSmallRaisedIconButton(
                onClick = onShuffle,
                contentDescription = "Shuffle",
                modifier = Modifier.testTag("music_toolbar_shuffle")
            ) {
                Icon(
                    imageVector = Icons.Rounded.Shuffle,
                    contentDescription = null,
                    tint = colors.mutedText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        if (!songCountLabel.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = songCountLabel,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = colors.mutedText,
                maxLines = 1
            )
        }

        if (viewMode != null && onToggleViewMode != null) {
            Spacer(Modifier.width(10.dp))
            MusicSmallRaisedIconButton(
                onClick = onToggleViewMode,
                contentDescription = if (viewMode == MusicViewMode.GRID) "Switch to list view" else "Switch to grid view",
                modifier = Modifier.testTag("music_toolbar_view_toggle")
            ) {
                Icon(
                    imageVector = if (viewMode == MusicViewMode.GRID) Icons.Rounded.FormatListBulleted else Icons.Rounded.GridView,
                    contentDescription = null,
                    tint = colors.mutedText,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun MusicSmallRaisedIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    isPressed: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = TeleVaultTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val touched by interactionSource.collectIsPressedAsState()
    val shape = RoundedCornerShape(12.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick
            )
            .semantics { this.contentDescription = contentDescription }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .then(
                    if (touched || isPressed) {
                        Modifier.neuPressed(
                            shape = shape,
                            fillColor = colors.background,
                            shadowOffset = 2.dp,
                            blurRadius = 5.dp
                        )
                    } else {
                        Modifier.neuRaised(
                            shape = shape,
                            fillColor = colors.surface,
                            shadowOffset = MusicPlayerPalette.SmallRaisedOffset,
                            blurRadius = MusicPlayerPalette.SmallRaisedBlur
                        )
                    }
                )
        ) {
            content()
        }
    }
}

/**
 * Side navigation drawer adapting smoothly to Black, Midnight Dim, and Soft Light themes:
 * Top: circular cover art + current song title & artist.
 * Items: Library (inset pill when selected), Folders, Playing queue, Equalizer, Scan media, Settings, About, Donate.
 * No TeleVault+ upgrade banner, no premium or locked features.
 */
@Composable
fun MusicSideDrawer(
    activeTrack: MusicTrack?,
    activeMeta: AudioTrackMeta?,
    selectedItem: MusicDrawerItem,
    onSelectItem: (MusicDrawerItem) -> Unit,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val title = activeTrack?.let {
        AudioMetadataNormalizer.cleanDisplayTitle(activeMeta?.title ?: it.title, it.filename)
    } ?: "TeleVault Music"
    val artist = if (activeTrack != null) {
        AudioMetadataNormalizer.displayArtistOrNull(
            activeMeta?.artist?.takeUnless { a -> AudioMetadataNormalizer.isInternalOrTechnicalCode(a) }
                ?: activeTrack.artist?.takeUnless { a -> AudioMetadataNormalizer.isInternalOrTechnicalCode(a) }
                ?: activeMeta?.albumArtist?.takeUnless { a -> AudioMetadataNormalizer.isInternalOrTechnicalCode(a) }
                ?: activeTrack.albumArtist
        )
    } else {
        "Free • All features unlocked"
    }

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(292.dp)
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 20.dp)
            .testTag("music_side_drawer")
    ) {
        // Current song header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(enabled = activeTrack != null, onClick = onOpenNowPlaying)
                .padding(vertical = 8.dp, horizontal = 4.dp)
        ) {
            MusicMockupCoverArt(
                colorKey = activeTrack?.id ?: "televault_drawer",
                artworkPath = activeMeta?.artworkPath ?: activeTrack?.artworkPath,
                contentDescription = title,
                isCircular = true,
                iconSize = 26.dp,
                decodeMaxPx = 256,
                modifier = Modifier.size(62.dp)
            )
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!artist.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = artist,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Normal,
                        fontSize = 13.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        MusicDrawerItem.entries.forEach { item ->
            val selected = item == selectedItem
            val icon = when (item) {
                MusicDrawerItem.LIBRARY -> Icons.Outlined.LibraryMusic
                MusicDrawerItem.FOLDERS -> Icons.Outlined.Folder
                MusicDrawerItem.PLAYING_QUEUE -> Icons.Outlined.QueueMusic
                MusicDrawerItem.EQUALIZER -> Icons.Outlined.GraphicEq
                MusicDrawerItem.SCAN_MEDIA -> Icons.Rounded.DocumentScanner
                MusicDrawerItem.SETTINGS -> Icons.Outlined.Settings
                MusicDrawerItem.ABOUT -> Icons.Outlined.Info
                MusicDrawerItem.DONATE -> Icons.Outlined.CardGiftcard
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .then(
                        if (selected) {
                            Modifier.neuPressed(
                                shape = RoundedCornerShape(MusicPlayerPalette.PillRadius),
                                fillColor = colors.background,
                                shadowOffset = MusicPlayerPalette.PressedOffset,
                                blurRadius = MusicPlayerPalette.PressedBlur
                            )
                        } else {
                            Modifier
                        }
                    )
                    .clip(RoundedCornerShape(MusicPlayerPalette.PillRadius))
                    .clickable(role = Role.Button, onClick = { onSelectItem(item) })
                    .padding(horizontal = 16.dp)
                    .testTag("music_drawer_item_${item.name.lowercase()}")
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) colors.accent else colors.mutedText,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(16.dp))
                Text(
                    text = item.label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 15.sp,
                    color = if (selected) colors.accent else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
