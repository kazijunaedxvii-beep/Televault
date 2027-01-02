package com.example.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.util.HashUtils
import com.example.core.util.pressScale
import com.example.core.util.rememberVerifiedMediaFile
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.PhotoAlbumEntity
import com.example.database.SyncStatus
import com.example.database.TransferDirection
import com.example.database.TransferRecordEntity
import com.example.database.TransferStatus
import com.example.database.VirtualFolderEntity
import com.example.ui.theme.FolderColorPalette
import com.example.sharing.QrCodeEncoder
import com.example.storage.OverallTransferStats
import com.example.storage.TransferMetricsFormatter
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.DialButton
import com.example.ui.theme.LocalInsideRaisedSurface
import com.example.ui.theme.LocalVaultColors
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuProgressBar
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import java.io.File
import kotlin.math.roundToInt

enum class PrimaryCloudTab(val label: String) {
    PHOTOS("Photos"),
    FILES("Files"),
    VAULT("Private Vault"),
    SETTINGS("Settings")
}

@Composable
fun SmokyTopHeader(
    title: String,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    isSearchOpen: Boolean,
    onToggleSearch: () -> Unit,
    onOpenSettings: () -> Unit,
    trailingActions: @Composable () -> Unit = {}
) {
    val colors = TeleVaultTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.background)
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            trailingActions()
            NeuCircleButton(
                onClick = onToggleSearch,
                contentDescription = if (isSearchOpen) "Close search" else "Search",
                isSelected = isSearchOpen,
                size = 48.dp,
                modifier = Modifier.testTag("top_search_toggle")
            ) {
                Icon(
                    imageVector = if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                    contentDescription = null,
                    tint = if (isSearchOpen) colors.accent else colors.text
                )
            }
            NeuCircleButton(
                onClick = onOpenSettings,
                contentDescription = "Settings",
                size = 48.dp,
                modifier = Modifier.testTag("top_settings_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = colors.accent
                )
            }
        }

        if (isSearchOpen) {
            Spacer(Modifier.height(10.dp))
            NeuTextField(
                value = searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = "Search Telegram cloud...",
                leadingIcon = {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = null,
                        tint = colors.mutedText
                    )
                },
                modifier = Modifier.testTag("global_search_input")
            )
        }
    }
}

@Composable
fun StorageUsagePill(
    usedPercent: Int = 62,
    usedLabel: String = "62% used",
    detailLabel: String? = null,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val clamped = usedPercent.coerceIn(0, 100)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = usedLabel,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = colors.text
        )
        Spacer(Modifier.width(12.dp))
        NeuProgressBar(
            progress = clamped / 100f,
            height = 8.dp,
            modifier = Modifier.weight(1f)
        )
        if (!detailLabel.isNullOrBlank()) {
            Spacer(Modifier.width(10.dp))
            Text(
                text = detailLabel,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = colors.mutedText
            )
        }
    }
}

@Composable
fun PhotosDriveTabSwitcher(
    activeTab: PrimaryCloudTab,
    onSelectTab: (PrimaryCloudTab) -> Unit,
    onOpenAlbums: () -> Unit,
    onOpenVideos: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        listOf(PrimaryCloudTab.PHOTOS, PrimaryCloudTab.FILES).forEach { tab ->
            val selected = tab == activeTab
            val label = if (tab == PrimaryCloudTab.FILES) "Drive" else tab.label
            NeuPillButton(
                onClick = { onSelectTab(tab) },
                isSelected = selected,
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("tab_${tab.name.lowercase()}")
            ) {
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = if (selected) colors.accent else colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        NeuPillButton(
            onClick = onOpenAlbums,
            cornerRadius = 18.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.testTag("tab_albums_pill")
        ) {
            Text(
                text = "Albums",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.mutedText,
                maxLines = 1
            )
        }
        NeuPillButton(
            onClick = onOpenVideos,
            cornerRadius = 18.dp,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            modifier = Modifier.testTag("tab_videos_pill")
        ) {
            Text(
                text = "Videos",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = colors.mutedText,
                maxLines = 1
            )
        }
    }
}

@Composable
fun FloatingGlassBottomNav(
    activeTab: PrimaryCloudTab,
    onSelectTab: (PrimaryCloudTab) -> Unit,
    onUploadClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val barShape = RoundedCornerShape(TeleVaultTheme.Radii.NavBar)
    Box(
        contentAlignment = Alignment.BottomCenter,
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(72.dp)
                .neuRaised(
                    shape = barShape,
                    fillColor = colors.surface
                )
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            CompositionLocalProvider(LocalInsideRaisedSurface provides true) {
                listOf(PrimaryCloudTab.PHOTOS, PrimaryCloudTab.FILES).forEach { tab ->
                    val selected = tab == activeTab
                    val icon = when (tab) {
                        PrimaryCloudTab.PHOTOS -> if (selected) Icons.Filled.PhotoLibrary else Icons.Outlined.PhotoLibrary
                        PrimaryCloudTab.FILES -> if (selected) Icons.Filled.Folder else Icons.Outlined.Folder
                        else -> Icons.Outlined.PhotoLibrary
                    }
                    FloatingNavItem(
                        label = tab.label,
                        selected = selected,
                        icon = icon,
                        onClick = { onSelectTab(tab) },
                        testTag = "nav_${tab.name.lowercase()}",
                        modifier = Modifier.weight(1f)
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.width(72.dp)
                ) {
                    DialButton(
                        onClick = onUploadClick,
                        contentDescription = "Upload",
                        modifier = Modifier.testTag("nav_upload_dial")
                    )
                }

                listOf(PrimaryCloudTab.VAULT, PrimaryCloudTab.SETTINGS).forEach { tab ->
                    val selected = tab == activeTab
                    val icon = when (tab) {
                        PrimaryCloudTab.VAULT -> if (selected) Icons.Filled.Lock else Icons.Outlined.Lock
                        PrimaryCloudTab.SETTINGS -> if (selected) Icons.Filled.Settings else Icons.Outlined.Settings
                        else -> Icons.Outlined.Settings
                    }
                    FloatingNavItem(
                        label = tab.label,
                        selected = selected,
                        icon = icon,
                        onClick = { onSelectTab(tab) },
                        testTag = "nav_${tab.name.lowercase()}",
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun FloatingNavItem(
    label: String,
    selected: Boolean,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val itemShape = RoundedCornerShape(18.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .fillMaxHeight()
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .then(
                if (selected) {
                    Modifier.neuPressed(shape = itemShape)
                } else {
                    Modifier
                }
            )
            .clip(itemShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag(testTag)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) colors.accent else colors.mutedText,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = if (selected) colors.accent else colors.mutedText,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CloudMediaThumbnail(
    file: CloudFileEntity,
    tileVariantIndex: Int = 0,
    isSelected: Boolean,
    selectionMode: Boolean,
    onRequestThumb: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val thumbSource = rememberVerifiedMediaFile(
        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}|${file.isClientEncrypted}",
        if (!file.isClientEncrypted) file.localCachedPath else null,
        file.thumbnailLocalPath
    )

    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbSource?.absolutePath) {
        if (thumbSource == null && !file.isClientEncrypted &&
            (file.thumbnailFileId != null || file.thumbnailRemoteFileId != null || file.telegramMessageId > 0L)
        ) {
            onRequestThumb()
        }
    }

    val colors = TeleVaultTheme.colors
    val thumbKey = remember(
        file.internalId,
        file.telegramChannelId,
        file.telegramMessageId,
        file.versionNumber,
        file.fileSize,
        file.sha256Hash,
        thumbSource?.absolutePath,
        thumbSource?.lastModified(),
        thumbSource?.length()
    ) {
        if (thumbSource != null) {
            com.example.core.util.MediaIdentityUtils.coilCacheKey("grid_thumb", file, thumbSource)
        } else null
    }
    val thumbRequest = remember(thumbKey, thumbSource, context) {
        if (thumbSource != null && thumbKey != null) {
            coil.request.ImageRequest.Builder(context)
                .data(thumbSource)
                .size(360, 360)
                .memoryCacheKey(thumbKey)
                .diskCacheKey(thumbKey)
                .placeholder(null)
                .error(null)
                .crossfade(false)
                .build()
        } else null
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .pressScale()
            .clickable(onClick = onClick)
    ) {
        CoverThumb(
            model = thumbRequest,
            cacheKey = thumbKey,
            contentDescription = file.originalFilename,
            outerRadius = TeleVaultTheme.Radii.Thumbnail,
            gap = 2.dp,
            showShadow = thumbRequest != null,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (thumbRequest == null) {
                        Modifier.neuPressed(
                            shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell),
                            fillColor = colors.surface
                        )
                    } else Modifier
                ),
            placeholder = {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                ) {
                    Icon(
                        imageVector = when {
                            file.isClientEncrypted -> Icons.Default.Lock
                            file.isVideo -> Icons.Default.VideoFile
                            else -> Icons.Default.Image
                        },
                        contentDescription = file.originalFilename,
                        tint = colors.accent.copy(alpha = 0.85f),
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = file.originalFilename,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        )

        if (file.isFavorite) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(colors.background.copy(alpha = 0.86f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Favorite,
                    contentDescription = "Favorite",
                    tint = colors.accent,
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        if (file.isVideo) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(5.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.background.copy(alpha = 0.85f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = colors.text,
                    modifier = Modifier.size(11.dp)
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    text = if (file.durationSeconds > 0) {
                        HashUtils.formatDuration(file.durationSeconds)
                    } else "0:00",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    color = colors.text
                )
            }
        }

        if (file.isCloudBackedUp && file.isOfflinePinned && !selectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(colors.background.copy(alpha = 0.85f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.DownloadDone,
                    contentDescription = "Available offline",
                    tint = colors.accent,
                    modifier = Modifier.size(13.dp)
                )
            }
        }

        if (selectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Outlined.Circle,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = colors.accent,
                    modifier = Modifier
                        .size(24.dp)
                        .background(
                            color = colors.background.copy(alpha = 0.82f),
                            shape = CircleShape
                        )
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UploadQueueBottomSheet(
    pendingUploads: List<PendingUploadEntity>,
    transferRecords: List<TransferRecordEntity> = emptyList(),
    onPickPhotosOrVideos: (List<Uri>) -> Unit,
    onPickAnyFiles: (List<Uri>) -> Unit,
    onPickFolder: (Uri) -> Unit = {},
    onRetryUpload: (String) -> Unit,
    onCancelUpload: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(50)
    ) { uris ->
        if (uris.isNotEmpty()) onPickPhotosOrVideos(uris)
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) onPickAnyFiles(uris)
    }

    val folderPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) onPickFolder(uri)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.Transparent,
        dragHandle = null
    ) {
        UploadQueueSheetContent(
            pendingUploads = pendingUploads,
            transferRecords = transferRecords,
            onPickMedia = {
                mediaPicker.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                )
            },
            onPickFiles = { filePicker.launch(arrayOf("*/*")) },
            onPickFolder = { folderPicker.launch(null) },
            onRetryUpload = onRetryUpload,
            onCancelUpload = onCancelUpload,
            onClose = onDismiss
        )
    }
}

@Composable
fun UploadQueueSheetContent(
    pendingUploads: List<PendingUploadEntity>,
    transferRecords: List<TransferRecordEntity> = emptyList(),
    onPickMedia: () -> Unit,
    onPickFiles: () -> Unit,
    onPickFolder: (() -> Unit)? = null,
    onRetryUpload: (String) -> Unit,
    onCancelUpload: (String) -> Unit,
    onClose: () -> Unit
) {
    val palette = LocalVaultColors.current
    val recordByTransferId = remember(transferRecords) {
        transferRecords.associateBy { it.transferId }
    }
    val overallStats = remember(pendingUploads, transferRecords) {
        TransferMetricsFormatter.computeOverallStats(pendingUploads, transferRecords)
    }

    NeuCard(
        cornerRadius = TeleVaultTheme.Radii.Card,
        contentPadding = PaddingValues(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuIconWell(size = 44.dp) {
                Icon(
                    Icons.Default.CloudUpload,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Telegram Upload Queue",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = palette.text
                )
                Text(
                    text = "${pendingUploads.size} active or queued item(s)",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = palette.mutedText
                )
            }
            NeuCircleButton(
                onClick = onClose,
                contentDescription = "Close upload sheet",
                size = 48.dp
            ) {
                Icon(Icons.Default.Close, contentDescription = null, tint = palette.text)
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = onPickMedia,
                isAccent = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("sheet_pick_media_button")
            ) {
                Icon(Icons.Default.AddPhotoAlternate, contentDescription = null, tint = palette.onAccent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Photos / Videos",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            NeuPillButton(
                onClick = onPickFiles,
                modifier = Modifier
                    .weight(1f)
                    .testTag("sheet_pick_files_button")
            ) {
                Icon(Icons.Default.UploadFile, contentDescription = null, tint = palette.text, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Any File",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (onPickFolder != null) {
            Spacer(Modifier.height(10.dp))
            NeuPillButton(
                onClick = onPickFolder,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_pick_folder_button")
            ) {
                Icon(Icons.Default.CreateNewFolder, contentDescription = null, tint = palette.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    "Upload Folder (Keep Subfolders)",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.text
                )
            }
        }

        if (overallStats.hasInFlightTransfers) {
            Spacer(Modifier.height(12.dp))
            OverallTransferProgressCard(stats = overallStats)
        }

        Spacer(Modifier.height(14.dp))

        if (pendingUploads.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
                    .padding(24.dp)
            ) {
                Text(
                    text = "Queue is clear. Pick photos, videos, files, or entire folders to upload at original quality.",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    color = palette.mutedText
                )
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
            ) {
                items(pendingUploads, key = { it.uploadId }) { item ->
                    val rec = recordByTransferId["up_${item.uploadId}"]
                    UploadProgressCard(
                        item = item,
                        speedBytesPerSec = rec?.speedBytesPerSec ?: 0L,
                        onRetry = { onRetryUpload(item.uploadId) },
                        onCancel = { onCancelUpload(item.uploadId) }
                    )
                }
            }
        }
    }
}

@Composable
fun OverallTransferProgressCard(
    stats: OverallTransferStats,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val etaText = if (stats.activeCount > 0) {
        TransferMetricsFormatter.formatEstimatedRemaining(stats.remainingBytes, stats.combinedSpeedBytesPerSec)
    } else if (stats.queuedCount > 0) {
        "Waiting in queue (${stats.queuedCount} pending)"
    } else {
        "All active transfers finished"
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .padding(16.dp)
            .testTag("overall_transfer_progress_card")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "Overall Progress (${stats.progressPercent}%)",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp,
                color = palette.text,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "${stats.activeCount} active • ${stats.queuedCount} queued",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.accent
            )
        }
        NeuProgressBar(
            progress = stats.progressFraction,
            height = 8.dp
        )
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = "${TransferMetricsFormatter.formatByteSize(stats.transferredActiveBytes)} / ${TransferMetricsFormatter.formatByteSize(stats.totalActiveBytes)}",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.mutedText
            )
            Text(
                text = "Speed: ${TransferMetricsFormatter.formatSpeed(stats.combinedSpeedBytesPerSec)}",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = palette.accent
            )
        }
        Text(
            text = etaText,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.sp,
            color = palette.mutedText
        )
    }
}

@Composable
fun UploadProgressCard(
    item: PendingUploadEntity,
    speedBytesPerSec: Long = 0L,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val palette = LocalVaultColors.current
    val isFailed = item.status == SyncStatus.FAILED.name
    val isUploading = item.status == SyncStatus.UPLOADING.name
    val safeTotal = item.fileSize.coerceAtLeast(0L)
    val safeUploaded = item.bytesUploaded.coerceIn(0L, safeTotal.coerceAtLeast(item.bytesUploaded))
    val progress = if (safeTotal > 0L) {
        (safeUploaded.toDouble() / safeTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    } else 0f
    val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
    val remainingBytes = (safeTotal - safeUploaded).coerceAtLeast(0L)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .padding(16.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuIconWell(size = 44.dp) {
                Icon(
                    imageVector = if (item.isClientEncrypted) Icons.Default.Lock else fileTypeIcon(item.mimeType),
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.originalFilename,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val statusLabel = when (item.status) {
                    SyncStatus.UPLOADING.name -> "Uploading $percent%"
                    SyncStatus.PENDING.name -> "Queued"
                    SyncStatus.FAILED.name -> "Failed"
                    else -> item.status
                }
                Text(
                    text = if (isFailed) {
                        "$statusLabel • ${item.lastError ?: "Upload interrupted"}"
                    } else {
                        "$statusLabel • ${TransferMetricsFormatter.formatByteSize(safeUploaded)} / ${TransferMetricsFormatter.formatByteSize(safeTotal)}"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isFailed) palette.errorTint else palette.mutedText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isFailed) {
                IconButton(onClick = onRetry) {
                    Icon(Icons.Default.Refresh, contentDescription = "Retry upload", tint = palette.accent)
                }
            }
            IconButton(onClick = onCancel) {
                Icon(Icons.Default.Close, contentDescription = "Cancel upload", tint = palette.mutedText)
            }
        }

        if (!isFailed) {
            Spacer(Modifier.height(10.dp))
            NeuProgressBar(
                progress = if (progress > 0f || isUploading) progress else 0.15f,
                height = 7.dp
            )
            Spacer(Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isUploading) {
                        "Speed: ${TransferMetricsFormatter.formatSpeed(speedBytesPerSec)}"
                    } else {
                        "Size: ${TransferMetricsFormatter.formatByteSize(safeTotal)}"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isUploading) palette.accent else palette.mutedText
                )
                if (isUploading) {
                    Text(
                        text = TransferMetricsFormatter.formatEstimatedRemaining(remainingBytes, speedBytesPerSec),
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.mutedText
                    )
                }
            }
        }
    }
}

@Composable
fun TransferItemCard(
    record: TransferRecordEntity,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    val isUpload = record.direction == TransferDirection.UPLOAD.name
    val isActive = record.status == TransferStatus.ACTIVE.name
    val isQueued = record.status == TransferStatus.PENDING.name || record.status == TransferStatus.PAUSED.name
    val isFailed = record.status == TransferStatus.FAILED.name
    val isCancelled = record.status == TransferStatus.CANCELLED.name
    val isCompleted = record.status == TransferStatus.COMPLETED.name

    val safeTotal = record.totalBytes.coerceAtLeast(0L)
    val safeTransferred = if (isCompleted && safeTotal > 0L) {
        safeTotal
    } else {
        record.transferredBytes.coerceIn(0L, safeTotal.coerceAtLeast(record.transferredBytes))
    }
    val progress = if (safeTotal > 0L) {
        (safeTransferred.toDouble() / safeTotal.toDouble()).toFloat().coerceIn(0f, 1f)
    } else if (isCompleted) 1f else 0f
    val percent = (progress * 100f).roundToInt().coerceIn(0, 100)
    val remainingBytes = (safeTotal - safeTransferred).coerceAtLeast(0L)
    val verb = if (isUpload) "Uploading" else "Downloading"

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .padding(16.dp)
            .testTag("transfer_card_${record.transferId}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuIconWell(size = 44.dp) {
                Icon(
                    imageVector = when {
                        isFailed -> Icons.Default.ErrorOutline
                        isUpload -> Icons.Default.Upload
                        else -> Icons.Default.Download
                    },
                    contentDescription = null,
                    tint = if (isFailed) palette.errorTint else palette.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (isActive) "$verb: ${record.fileName}" else record.fileName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = palette.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(
                            when (record.status) {
                                TransferStatus.ACTIVE.name -> "Progress $percent%"
                                TransferStatus.PENDING.name -> "Queued"
                                TransferStatus.PAUSED.name -> "Paused"
                                TransferStatus.COMPLETED.name -> "Completed"
                                TransferStatus.FAILED.name -> "Failed"
                                TransferStatus.CANCELLED.name -> "Cancelled"
                                else -> record.status
                            }
                        )
                        if (safeTotal > 0L) {
                            append(" • ${TransferMetricsFormatter.formatByteSize(safeTransferred)} / ${TransferMetricsFormatter.formatByteSize(safeTotal)}")
                        }
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isFailed) palette.errorTint else palette.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isFailed || isCancelled) {
                IconButton(
                    onClick = onRetry,
                    modifier = Modifier.testTag("transfer_retry_${record.transferId}")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Retry transfer", tint = palette.accent)
                }
            }
            if (isActive || isQueued) {
                IconButton(
                    onClick = onCancel,
                    modifier = Modifier.testTag("transfer_cancel_${record.transferId}")
                ) {
                    Icon(Icons.Default.Close, contentDescription = "Cancel transfer", tint = palette.mutedText)
                }
            }
        }

        if (isActive || isQueued) {
            NeuProgressBar(
                progress = progress,
                height = 7.dp
            )
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (isActive) {
                        "Speed: ${TransferMetricsFormatter.formatSpeed(record.speedBytesPerSec)}"
                    } else {
                        "Waiting in queue"
                    },
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = if (isActive) palette.accent else palette.mutedText
                )
                if (isActive) {
                    Text(
                        text = TransferMetricsFormatter.formatEstimatedRemaining(remainingBytes, record.speedBytesPerSec),
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 11.sp,
                        color = palette.mutedText
                    )
                }
            }
        }

        if (!record.errorMessage.isNullOrBlank() && (isFailed || isCancelled)) {
            Text(
                text = record.errorMessage,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                color = if (isFailed) palette.errorTint else palette.mutedText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun EmptyCloudState(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val palette = LocalVaultColors.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
                .padding(20.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_cloud),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .aspectRatio(4f / 3f)
                    .clip(RoundedCornerShape(14.dp))
            )
            Spacer(Modifier.height(18.dp))
            Text(
                text = title,
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = palette.text,
                textAlign = TextAlign.Center
            )
            if (subtitle.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = subtitle,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = palette.mutedText,
                    textAlign = TextAlign.Center
                )
            }
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(18.dp))
                NeuPillButton(
                    onClick = onAction,
                    isAccent = true
                ) {
                    Icon(Icons.Default.CloudUpload, contentDescription = null, tint = palette.onAccent)
                    Spacer(Modifier.width(8.dp))
                    Text(actionLabel, color = palette.onAccent)
                }
            }
        }
    }
}

@Composable
fun MultiSelectTopBar(
    selectedCount: Int,
    allSelected: Boolean = false,
    onToggleSelectAll: (() -> Unit)? = null,
    onClearSelection: () -> Unit,
    onMoveToFolder: () -> Unit,
    onAddToAlbum: (() -> Unit)? = null,
    onCopyToFolder: (() -> Unit)? = null,
    onShareSelected: (() -> Unit)? = null,
    onMoveToVault: (() -> Unit)? = null,
    onDownloadSelected: (() -> Unit)? = null,
    onDownloadOffline: (() -> Unit)? = null,
    onDelete: () -> Unit
) {
    val palette = LocalVaultColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 20.dp, vertical = 10.dp)
            .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.Card))
            .padding(horizontal = 6.dp, vertical = 6.dp)
    ) {
        IconButton(
            onClick = onClearSelection,
            modifier = Modifier.testTag("multi_select_clear")
        ) {
            Icon(Icons.Default.Close, contentDescription = "Clear selection", tint = palette.text)
        }
        Text(
            text = "$selectedCount",
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 16.sp,
            color = palette.text,
            modifier = Modifier.weight(1f)
        )
        if (onToggleSelectAll != null) {
            IconButton(
                onClick = onToggleSelectAll,
                modifier = Modifier.testTag("multi_select_toggle_all")
            ) {
                Icon(
                    imageVector = if (allSelected) Icons.Default.Deselect else Icons.Default.SelectAll,
                    contentDescription = if (allSelected) "Deselect all" else "Select all",
                    tint = palette.accent
                )
            }
        }
        if (onShareSelected != null) {
            IconButton(onClick = onShareSelected) {
                Icon(Icons.Default.Share, contentDescription = "Share selected", tint = palette.text)
            }
        }
        IconButton(
            onClick = onMoveToFolder,
            modifier = Modifier.testTag("multi_select_move")
        ) {
            Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = "Move to folder", tint = palette.text)
        }
        if (onCopyToFolder != null) {
            IconButton(onClick = onCopyToFolder) {
                Icon(Icons.Default.ContentCopy, contentDescription = "Copy to folder", tint = palette.text)
            }
        }
        if (onAddToAlbum != null) {
            IconButton(onClick = onAddToAlbum) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Add to album", tint = palette.text)
            }
        }
        if (onMoveToVault != null) {
            IconButton(onClick = onMoveToVault) {
                Icon(Icons.Default.Lock, contentDescription = "Move to Private Vault", tint = palette.text)
            }
        }
        if (onDownloadSelected != null) {
            IconButton(
                onClick = onDownloadSelected,
                modifier = Modifier.testTag("multi_select_download")
            ) {
                Icon(Icons.Default.Download, contentDescription = "Download selected", tint = palette.accent)
            }
        }
        if (onDownloadOffline != null) {
            IconButton(onClick = onDownloadOffline) {
                Icon(Icons.Default.DownloadDone, contentDescription = "Save offline", tint = palette.text)
            }
        }
        IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("multi_select_delete")
        ) {
            Icon(
                Icons.Default.Delete,
                contentDescription = "Move to Recycle Bin",
                tint = palette.errorTint
            )
        }
    }
}

@Composable
fun BulkActionConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    isDestructive: Boolean = false,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        Text(
            text = message,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = palette.mutedText
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier
                    .weight(1f)
                    .testTag("bulk_cancel_button")
            ) {
                Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.mutedText)
            }
            NeuPillButton(
                onClick = onConfirm,
                isAccent = !isDestructive,
                modifier = Modifier
                    .weight(1f)
                    .testTag("bulk_confirm_button")
            ) {
                Text(
                    text = confirmLabel,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = if (isDestructive) palette.errorTint else palette.onAccent
                )
            }
        }
    }
}

fun collectDescendantFolderIds(
    folders: List<VirtualFolderEntity>,
    roots: Set<String>
): Set<String> {
    if (roots.isEmpty()) return emptySet()
    val childrenByParent = folders.groupBy { it.parentFolderId }
    val excluded = roots.toMutableSet()
    val queue = ArrayDeque(roots)
    while (queue.isNotEmpty()) {
        val current = queue.removeFirst()
        childrenByParent[current].orEmpty().forEach { child ->
            if (excluded.add(child.folderId)) {
                queue.addLast(child.folderId)
            }
        }
    }
    return excluded
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareOptionsBottomSheet(
    file: CloudFileEntity,
    onRequestShareLink: suspend (String) -> Result<String>,
    onShareFileIntent: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val palette = LocalVaultColors.current
    var shareLink by remember(file.internalId) { mutableStateOf<String?>(null) }
    var linkError by remember(file.internalId) { mutableStateOf<String?>(null) }
    var isLoadingLink by remember(file.internalId) { mutableStateOf(file.isCloudBackedUp) }

    LaunchedEffect(file.internalId, file.isCloudBackedUp) {
        if (!file.isCloudBackedUp) {
            isLoadingLink = false
            shareLink = null
            linkError = "Upload to Telegram to unlock a message link"
            return@LaunchedEffect
        }
        isLoadingLink = true
        onRequestShareLink(file.internalId)
            .onSuccess {
                shareLink = it
                linkError = null
            }
            .onFailure {
                shareLink = null
                linkError = it.message ?: "Link unavailable for this channel message"
            }
        isLoadingLink = false
    }

    val qrMatrix = remember(shareLink) {
        shareLink?.let { QrCodeEncoder.encode(it) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = Color.Transparent,
        dragHandle = null
    ) {
        NeuCard(
            cornerRadius = TeleVaultTheme.Radii.Card,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = "Share File & Link",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 19.sp,
                color = palette.text
            )
            Text(
                text = "${file.originalFilename} • ${HashUtils.formatBytes(file.fileSize)}",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp,
                color = palette.mutedText
            )

            NeuPillButton(
                onClick = {
                    onDismiss()
                    onShareFileIntent(file.internalId)
                },
                isAccent = true,
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Default.Share, contentDescription = null, tint = palette.onAccent)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (file.isClientEncrypted) "Decrypt & Share File via Android" else "Share File via Android Sheet",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = palette.onAccent
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .neuPressed(shape = RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Link, contentDescription = null, tint = palette.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Telegram Message Link & QR",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = palette.text
                    )
                }

                when {
                    isLoadingLink -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accent)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Fetching message link from Telegram...",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                color = palette.mutedText
                            )
                        }
                    }
                    shareLink != null -> {
                        Text(
                            text = shareLink.orEmpty(),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            color = palette.accent
                        )
                        Text(
                            text = "Note: Private Telegram channel links open only for members of your private channel.",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText
                        )
                        if (qrMatrix != null) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(156.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(palette.text)
                                        .padding(10.dp)
                                ) {
                                    QrCodeCanvas(matrix = qrMatrix, modifier = Modifier.fillMaxSize())
                                }
                            }
                        }
                        NeuPillButton(
                            onClick = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("Telegram Link", shareLink))
                                onDismiss()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = palette.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Copy Telegram Link", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
                        }
                    }
                    else -> {
                        Text(
                            text = linkError ?: "Link unavailable",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.mutedText
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@Composable
fun QrCodeCanvas(
    matrix: QrCodeEncoder.QrMatrix,
    modifier: Modifier = Modifier
) {
    val moduleColor = LocalVaultColors.current.background
    Canvas(modifier = modifier) {
        val count = matrix.size
        if (count <= 0) return@Canvas
        val cellW = size.width / count
        val cellH = size.height / count
        for (y in 0 until count) {
            for (x in 0 until count) {
                if (matrix.modules[y][x]) {
                    drawRect(
                        color = moduleColor,
                        topLeft = Offset(x * cellW, y * cellH),
                        size = Size(cellW + 0.5f, cellH + 0.5f)
                    )
                }
            }
        }
    }
}

@Composable
fun fileTypeIcon(mimeType: String) = when {
    mimeType.startsWith("image/", true) -> Icons.Default.Image
    mimeType.startsWith("video/", true) -> Icons.Default.VideoFile
    mimeType.startsWith("audio/", true) -> Icons.Default.AudioFile
    mimeType.contains("pdf", true) || mimeType.startsWith("text/", true) -> Icons.Default.Description
    else -> Icons.Default.InsertDriveFile
}

@Composable
fun FolderPickerDialog(
    folders: List<VirtualFolderEntity>,
    title: String = "Move to Folder",
    excludedFolderIds: Set<String> = emptySet(),
    onSelectFolder: (String?) -> Unit,
    onCreateFolder: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    var newFolderName by remember { mutableStateOf("") }
    val selectableFolders = remember(folders, excludedFolderIds) {
        if (excludedFolderIds.isEmpty()) folders
        else folders.filterNot { it.folderId in excludedFolderIds }
    }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        NeuTextField(
            value = newFolderName,
            onValueChange = { newFolderName = it },
            placeholder = "New folder name",
            trailingIcon = {
                IconButton(
                    onClick = {
                        if (newFolderName.isNotBlank()) {
                            onCreateFolder(newFolderName.trim())
                            newFolderName = ""
                        }
                    }
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = "Create folder", tint = palette.accent)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.height(220.dp)
        ) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clickable { onSelectFolder(null) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = palette.accent)
                    Spacer(Modifier.width(12.dp))
                    Text("Root Cloud Drive", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
                }
            }
            items(selectableFolders, key = { it.folderId }) { folder ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clickable { onSelectFolder(folder.folderId) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Folder,
                        contentDescription = null,
                        tint = FolderColorPalette.resolveIconColor(
                            colorId = folder.colorId,
                            defaultColor = palette.accent,
                            isDarkTheme = palette.isDark
                        )
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(folder.name, fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        NeuPillButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Close", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
        }
    }
}

@Composable
fun AlbumPickerDialog(
    albums: List<PhotoAlbumEntity>,
    onSelectAlbum: (String) -> Unit,
    onCreateAlbum: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    var newAlbumName by remember { mutableStateOf("") }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = "Add to Album"
    ) {
        NeuTextField(
            value = newAlbumName,
            onValueChange = { newAlbumName = it },
            placeholder = "New album name",
            trailingIcon = {
                IconButton(
                    onClick = {
                        if (newAlbumName.isNotBlank()) {
                            onCreateAlbum(newAlbumName.trim())
                            newAlbumName = ""
                        }
                    }
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Add album", tint = palette.accent)
                }
            }
        )
        Spacer(Modifier.height(12.dp))
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.height(200.dp)
        ) {
            items(albums, key = { it.albumId }) { album ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sizeIn(minHeight = 48.dp)
                        .neuRaised(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clip(RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                        .clickable { onSelectAlbum(album.albumId) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        tint = palette.accent
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(album.name, fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        NeuPillButton(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Close", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.text)
        }
    }
}

@Composable
fun RenameDialog(
    currentName: String,
    title: String = "Rename File",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalVaultColors.current
    var text by remember(currentName) { mutableStateOf(currentName) }
    NeuDialog(
        onDismissRequest = onDismiss,
        title = title
    ) {
        NeuTextField(
            value = text,
            onValueChange = { text = it },
            placeholder = "Name"
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            NeuPillButton(
                onClick = onDismiss,
                modifier = Modifier.weight(1f)
            ) {
                Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.mutedText)
            }
            NeuPillButton(
                onClick = {
                    if (text.isNotBlank()) {
                        onConfirm(text.trim())
                    }
                },
                isAccent = true,
                enabled = text.isNotBlank(),
                modifier = Modifier.weight(1f)
            ) {
                Text("Save", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = palette.onAccent)
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFFE6EBF2)
@Composable
fun UploadQueueSheetPreview() {
    TeleVaultTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(TeleVaultTheme.colors.background)
        ) {
            Box(modifier = Modifier.align(Alignment.BottomCenter)) {
                UploadQueueSheetContent(
                    pendingUploads = listOf(
                        PendingUploadEntity(
                            uploadId = "1",
                            sourceUri = "",
                            stagedFilePath = "",
                            originalFilename = "IMG_2026_ALPS.RAW",
                            mimeType = "image/jpeg",
                            fileSize = 24_000_000L,
                            sha256Hash = "abc",
                            status = SyncStatus.UPLOADING.name,
                            bytesUploaded = 15_600_000L
                        )
                    ),
                    onPickMedia = {},
                    onPickFiles = {},
                    onRetryUpload = {},
                    onCancelUpload = {},
                    onClose = {}
                )
            }
        }
    }
}
