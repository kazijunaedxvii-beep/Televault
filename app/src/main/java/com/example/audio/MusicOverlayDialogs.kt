package com.example.audio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised

/**
 * Full-screen track list sub-view used for Album, Artist, Playlist, Collection
 * (History / Favorites / Most played / Recently added), Folder contents, and Playing queue.
 */
@Composable
fun MusicTrackListDetailOverlay(
    title: String,
    subtitle: String,
    tracks: List<MusicTrack>,
    liveMetaMap: Map<String, AudioTrackMeta>,
    activeTrackId: String?,
    bottomContentPadding: Dp,
    emptyMessage: String,
    removeLabel: String = "Remove from player",
    onBack: () -> Unit,
    onShufflePlay: () -> Unit,
    onPlayTrack: (orderedIds: List<String>, startId: String) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onAddToPlaylist: (MusicTrack) -> Unit,
    onKeepOffline: (String) -> Unit,
    onShareTrack: (String) -> Unit,
    onOpenDetails: (MusicTrack) -> Unit,
    onRemove: (MusicTrack) -> Unit
) {
    BackHandler(onBack = onBack)
    val colors = TeleVaultTheme.colors
    val orderedIds = remember(tracks) { tracks.map { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .testTag("music_detail_overlay")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            MusicSmallRaisedIconButton(
                onClick = onBack,
                contentDescription = "Back",
                modifier = Modifier.testTag("music_detail_back")
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = colors.text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 12.sp,
                    color = colors.mutedText,
                    maxLines = 1
                )
            }
            if (tracks.isNotEmpty()) {
                MusicSmallRaisedIconButton(
                    onClick = onShufflePlay,
                    contentDescription = "Shuffle play"
                ) {
                    Icon(Icons.Rounded.Shuffle, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                }
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 6.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (tracks.isEmpty()) {
                item(key = "detail_empty") {
                    MusicEmptyCenteredHint(
                        title = emptyMessage,
                        subtitle = "Songs will appear here automatically as you listen and organize.",
                        icon = Icons.Rounded.MusicNote
                    )
                }
            } else {
                items(tracks, key = { it.id }) { track ->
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
                        onRemove = { onRemove(track) },
                        removeLabel = removeLabel
                    )
                }
            }
        }
    }
}

@Composable
fun MusicFoldersOverlay(
    folders: List<MusicFolderGroup>,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onOpenFolder: (MusicFolderGroup) -> Unit
) {
    BackHandler(onBack = onBack)
    val colors = TeleVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .testTag("music_folders_overlay")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            MusicSmallRaisedIconButton(onClick = onBack, contentDescription = "Back") {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = colors.text, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Folders",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = colors.text
            )
        }
        LazyColumn(
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            if (folders.isEmpty()) {
                item(key = "folders_empty") {
                    MusicEmptyCenteredHint("No folders yet", "Add music files to browse by folder.", Icons.Outlined.Folder)
                }
            } else {
                items(folders, key = { it.key }) { folder ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .neuRaised(
                                shape = RoundedCornerShape(16.dp),
                                fillColor = colors.surface,
                                shadowOffset = MusicPlayerPalette.RaisedOffset,
                                blurRadius = MusicPlayerPalette.RaisedBlur
                            )
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onOpenFolder(folder) }
                            .padding(16.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .neuPressed(
                                    shape = RoundedCornerShape(12.dp),
                                    fillColor = colors.background,
                                    shadowOffset = 2.dp,
                                    blurRadius = 4.dp
                                )
                        ) {
                            Icon(Icons.Outlined.Folder, null, tint = colors.accent, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = folder.name,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${folder.tracks.size} song${if (folder.tracks.size == 1) "" else "s"}",
                                fontFamily = RobotoBoldFontFamily,
                                fontSize = 12.sp,
                                color = colors.mutedText
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MusicPlaylistNameDialog(
    dialogTitle: String,
    initialValue: String = "",
    confirmLabel: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    var text by remember(initialValue) { mutableStateOf(initialValue) }

    NeuDialog(onDismissRequest = onDismiss, title = dialogTitle) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                contentAlignment = Alignment.CenterStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .neuPressed(
                        shape = RoundedCornerShape(14.dp),
                        fillColor = colors.background,
                        shadowOffset = MusicPlayerPalette.PressedOffset,
                        blurRadius = MusicPlayerPalette.PressedBlur
                    )
                    .padding(horizontal = 16.dp)
            ) {
                if (text.isEmpty()) {
                    Text(
                        text = "Playlist name",
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 14.sp,
                        color = colors.mutedText
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 15.sp,
                        color = colors.text
                    ),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("music_playlist_name_input")
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                MusicNeuPillButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, color = colors.text)
                }
                MusicNeuPillButton(
                    onClick = { onConfirm(text.trim()) },
                    isAccent = true,
                    enabled = text.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(confirmLabel, fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
                }
            }
        }
    }
}

@Composable
fun MusicAddToPlaylistDialog(
    playlists: List<MusicPlaylist>,
    onSelectPlaylist: (MusicPlaylist) -> Unit,
    onCreateNew: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = TeleVaultTheme.colors
    NeuDialog(onDismissRequest = onDismiss, title = "Add to playlist") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onCreateNew)
                    .padding(horizontal = 8.dp)
            ) {
                Icon(Icons.Rounded.Add, null, tint = colors.accent, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text("New playlist", fontFamily = RobotoBoldFontFamily, fontSize = 14.sp, color = colors.accent)
            }
            playlists.forEach { pl ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(role = Role.Button, onClick = { onSelectPlaylist(pl) })
                        .padding(horizontal = 8.dp)
                ) {
                    Icon(Icons.Outlined.QueueMusic, null, tint = colors.mutedText, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = pl.name,
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 14.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${pl.trackIds.size}",
                        fontFamily = RobotoBoldFontFamily,
                        fontSize = 12.sp,
                        color = colors.mutedText
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            MusicNeuPillButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text("Close", fontFamily = RobotoBoldFontFamily, color = colors.text)
            }
        }
    }
}

@Composable
fun MusicAboutDialog(onDismiss: () -> Unit) {
    val colors = TeleVaultTheme.colors
    NeuDialog(onDismissRequest = onDismiss, title = "About TeleVault Music") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "TeleVault Music Player streams and plays audio directly from your TeleVault storage and device library with full equalizer, playlists, and offline caching.",
                fontFamily = RobotoBoldFontFamily,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Text(
                text = "All features are completely free — no subscriptions or locked tools.",
                fontFamily = RobotoBoldFontFamily,
                fontSize = 13.sp,
                color = colors.accent
            )
            Spacer(Modifier.height(6.dp))
            MusicNeuPillButton(onClick = onDismiss, isAccent = true, modifier = Modifier.fillMaxWidth()) {
                Text("Close", fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
            }
        }
    }
}

@Composable
fun MusicDonateDialog(onDismiss: () -> Unit) {
    val colors = TeleVaultTheme.colors
    NeuDialog(onDismissRequest = onDismiss, title = "Support TeleVault") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Every feature in TeleVault Music is 100% free for everyone. Thank you for listening and sharing feedback to help keep it fast and open.",
                fontFamily = RobotoBoldFontFamily,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Spacer(Modifier.height(6.dp))
            MusicNeuPillButton(onClick = onDismiss, isAccent = true, modifier = Modifier.fillMaxWidth()) {
                Text("Close", fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
            }
        }
    }
}
