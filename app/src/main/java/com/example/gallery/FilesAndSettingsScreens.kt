package com.example.gallery

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed as gridItemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.dragSelectForGrid
import com.example.ui.selection.dragSelectForList
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OfflinePin
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FolderZip
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import com.example.ui.transfer.LocalTransferOriginTracker
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.core.prefs.AppSettings
import com.example.core.util.FastDateFormatter
import com.example.core.util.HashUtils
import com.example.core.util.rememberVerifiedMediaFile
import kotlin.math.roundToInt
import com.example.database.CloudFileEntity
import com.example.database.PendingUploadEntity
import com.example.database.SyncStatus
import com.example.database.VirtualFolderEntity
import com.example.sync.SyncProgressState
import com.example.telegram.ConnectionStatus
import com.example.telegram.TelegramUserInfo
import com.example.ui.theme.FilesBottomNavBar
import com.example.ui.theme.FilesNavTab
import com.example.ui.theme.FolderColorPalette
import com.example.ui.theme.FolderColorPickerSheet
import com.example.ui.theme.NeuCard
import com.example.ui.theme.NeuChip
import com.example.ui.theme.NeuCircleButton
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuHeader
import com.example.ui.theme.CoverThumb
import com.example.ui.theme.NeuIconWell
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.NeuTextField
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.SyncProgressBanner
import com.example.ui.theme.TeleVaultMotion
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.neuPressed
import com.example.ui.theme.neuRaised
import com.example.ui.theme.rememberEntranceSession
import com.example.ui.theme.teleVaultEnter
import com.example.ui.theme.vaultPaletteFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(
    allFiles: List<CloudFileEntity>,
    folders: List<VirtualFolderEntity>,
    pendingUploads: List<PendingUploadEntity>,
    uploadProgressFlow: StateFlow<Map<String, Float>>? = null,
    syncState: SyncProgressState = SyncProgressState(),
    onRetrySync: () -> Unit = {},
    isGridView: Boolean = false,
    @Suppress("UNUSED_PARAMETER") storageUsedPercent: Int = 62,
    @Suppress("UNUSED_PARAMETER") storageDetailLabel: String? = null,
    onToggleGridView: () -> Unit = {},
    onBack: () -> Unit = {},
    onSwitchToPhotos: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenAlbums: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenVideos: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenSettings: () -> Unit,
    onOpenScanner: () -> Unit = {},
    onOpenDuplicates: () -> Unit = {},
    onOpenBackupDashboard: () -> Unit = {},
    onOpenTransfers: () -> Unit = {},
    onOpenUploadSheet: () -> Unit,
    onUploadDocuments: (List<Uri>, String?) -> Unit,
    onUploadFolder: (Uri, String?) -> Unit = { _, _ -> },
    onRetryUpload: (String) -> Unit = {},
    onCancelUpload: (String) -> Unit = {},
    onCreateFolder: (String, String?) -> Unit,
    onRenameFolder: (String, String) -> Unit = { _, _ -> },
    onChangeFolderColor: (String, String?) -> Unit = { _, _ -> },
    onDeleteFolder: (String) -> Unit,
    onMoveFolders: (List<String>, String?) -> Unit = { _, _ -> },
    onDeleteFolders: (List<String>) -> Unit = { ids -> ids.forEach(onDeleteFolder) },
    onDownloadFolderOffline: (String?) -> Unit = {},
    onOpenViewer: (String) -> Unit,
    onDownloadOffline: (List<String>) -> Unit,
    onRemoveLocalCopy: (String) -> Unit = {},
    onShareFile: (CloudFileEntity) -> Unit,
    onShareMultiple: (List<String>) -> Unit = {},
    onRenameFile: (String, String) -> Unit,
    onMoveFiles: (List<String>, String?) -> Unit,
    onCopyFiles: (List<String>, String?) -> Unit = { _, _ -> },
    onMoveToVault: (List<String>) -> Unit = {},
    onUploadNewVersion: (String, Uri) -> Unit = { _, _ -> },
    onDeleteFiles: (List<String>) -> Unit,
    onRequestThumb: (CloudFileEntity) -> Unit = {},
    onToggleFavorite: (String) -> Unit = {},
    onBackupLocalFile: (String) -> Unit = {},
    deviceMediaItems: List<DeviceMediaItem> = emptyList(),
    bulkTransferState: BulkFolderTransferState? = null,
    onAddCloudItemsToFolder: (List<String>, VirtualFolderEntity) -> Unit = { ids, folder ->
        onMoveFiles(ids, folder.folderId)
    },
    onCancelBulkTransfer: () -> Unit = {},
    onRetryFailedBulkTransfer: () -> Unit = {},
    onDismissBulkTransfer: () -> Unit = {},
    onOpenFolderViewer: (fileId: String, folderId: String, sortOption: FileSortOption) -> Unit = { id, _, _ ->
        onOpenViewer(id)
    },
    onDownloadSelectedInFolder: (folderId: String?, folderName: String, selectedIds: List<String>) -> Unit = { _, _, ids ->
        onDownloadOffline(ids)
    }
) {
    val colors = TeleVaultTheme.colors
    var activeNavTab by rememberSaveable { mutableStateOf(FilesNavTab.FOLDER) }
    var currentFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var isSearchOpen by rememberSaveable { mutableStateOf(false) }
    var sortOption by rememberSaveable { mutableStateOf(FileSortOption.NAME_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<String>()) }
    var selectedFolderIds by remember { mutableStateOf(setOf<String>()) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showMoveDialog by remember { mutableStateOf(false) }
    var showMoveConfirm by remember { mutableStateOf(false) }
    var pendingTargetFolderId by remember { mutableStateOf<String?>(null) }
    var folderDialogIsCopy by remember { mutableStateOf(false) }
    var moveIntoFolderTarget by remember { mutableStateOf<VirtualFolderEntity?>(null) }
    var openPickerCloudOnlyMode by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<CloudFileEntity?>(null) }
    var renameFolderTarget by remember { mutableStateOf<VirtualFolderEntity?>(null) }
    var colorFolderTarget by remember { mutableStateOf<VirtualFolderEntity?>(null) }
    var versionTargetId by remember { mutableStateOf<String?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var pendingSingleDeleteFolder by remember { mutableStateOf<VirtualFolderEntity?>(null) }
    var pendingSingleDeleteFile by remember { mutableStateOf<CloudFileEntity?>(null) }
    var showTopMenu by remember { mutableStateOf(false) }

    // Transfer queues render exclusively in TransfersQueueScreen.
    @Suppress("UNUSED_EXPRESSION")
    uploadProgressFlow
    @Suppress("UNUSED_EXPRESSION")
    onCancelUpload

    val foldersById = remember(folders) { folders.associateBy { it.folderId } }
    val pendingById = remember(pendingUploads) { pendingUploads.associateBy { it.uploadId } }
    val filesById = remember(allFiles) { allFiles.associateBy { it.internalId } }
    val selectedBackedUpIds = remember(selectedIds, filesById) {
        selectedIds.filter { id -> filesById[id]?.isCloudBackedUp == true }
    }
    val totalSelectedCount = selectedIds.size + selectedFolderIds.size
    val selectionMode = totalSelectedCount > 0

    BackHandler(enabled = currentFolderId != null || selectionMode || isSearchOpen || activeNavTab != FilesNavTab.FOLDER) {
        when {
            selectionMode -> {
                selectedIds = emptySet()
                selectedFolderIds = emptySet()
            }
            isSearchOpen -> {
                isSearchOpen = false
                searchQuery = ""
            }
            currentFolderId != null -> {
                currentFolderId = foldersById[currentFolderId]?.parentFolderId
            }
            activeNavTab != FilesNavTab.FOLDER -> {
                activeNavTab = FilesNavTab.FOLDER
            }
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            onUploadDocuments(uris, currentFolderId)
        }
    }

    val folderTreePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            onUploadFolder(uri, currentFolderId)
        }
    }

    val versionPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val targetId = versionTargetId
        if (uri != null && targetId != null) {
            onUploadNewVersion(targetId, uri)
        }
        versionTargetId = null
    }

    val visibleFolders = remember(folders, currentFolderId, searchQuery, sortOption, activeNavTab) {
        if (activeNavTab != FilesNavTab.FOLDER) {
            emptyList()
        } else {
            val base = if (searchQuery.isNotBlank()) {
                folders.filter { it.name.contains(searchQuery, ignoreCase = true) }
            } else {
                folders.filter { it.parentFolderId == currentFolderId }
            }
            when (sortOption) {
                FileSortOption.NAME_ASC -> base.sortedBy { it.name.lowercase() }
                FileSortOption.DATE_DESC -> base.sortedByDescending { it.createdAt }
                FileSortOption.SIZE_DESC -> base.sortedByDescending { it.createdAt }
                FileSortOption.TYPE_ASC -> base.sortedBy { it.name.lowercase() }
            }
        }
    }

    val visibleFiles = remember(allFiles, currentFolderId, searchQuery, sortOption, activeNavTab) {
        val scoped = when (activeNavTab) {
            FilesNavTab.FOLDER -> {
                when {
                    currentFolderId != null -> allFiles.filter { it.folderId == currentFolderId }
                    searchQuery.isNotBlank() -> allFiles
                    else -> emptyList()
                }
            }
            FilesNavTab.DOCUMENT -> allFiles.filter { it.isDedicatedDocument }
            FilesNavTab.ALL_FILES -> allFiles
            FilesNavTab.RECENT -> allFiles.sortedByDescending { maxOf(it.lastViewedAt, it.uploadTimestamp) }
        }
        val filtered = if (searchQuery.isNotBlank()) {
            scoped.filter {
                it.originalFilename.contains(searchQuery, ignoreCase = true) ||
                    it.relativePath?.contains(searchQuery, ignoreCase = true) == true ||
                    it.mimeType.contains(searchQuery, ignoreCase = true)
            }
        } else {
            scoped
        }
        if (activeNavTab == FilesNavTab.RECENT && sortOption == FileSortOption.NAME_ASC) {
            filtered
        } else {
            when (sortOption) {
                FileSortOption.DATE_DESC -> filtered.sortedByDescending { it.uploadTimestamp }
                FileSortOption.NAME_ASC -> filtered.sortedBy { it.originalFilename.lowercase() }
                FileSortOption.SIZE_DESC -> filtered.sortedByDescending { it.fileSize }
                FileSortOption.TYPE_ASC -> filtered.sortedBy { it.mimeType.lowercase() }
            }
        }
    }

    val folderStatsMap = remember(allFiles, folders) {
        val directCounts = HashMap<String, Int>()
        val directBytes = HashMap<String, Long>()
        for (file in allFiles) {
            val fid = file.folderId ?: continue
            directCounts[fid] = (directCounts[fid] ?: 0) + 1
            directBytes[fid] = (directBytes[fid] ?: 0L) + file.fileSize.coerceAtLeast(0L)
        }
        val childrenMap = folders.groupBy { it.parentFolderId }
        val resultCounts = HashMap<String, Int>()
        val resultBytes = HashMap<String, Long>()
        val visited = HashSet<String>()
        fun computeFolder(folderId: String): Pair<Int, Long> {
            if (folderId in resultCounts) {
                return (resultCounts[folderId] ?: 0) to (resultBytes[folderId] ?: 0L)
            }
            if (!visited.add(folderId)) return 0 to 0L
            var c = directCounts[folderId] ?: 0
            var b = directBytes[folderId] ?: 0L
            childrenMap[folderId].orEmpty().forEach { child ->
                val (cc, cb) = computeFolder(child.folderId)
                c += cc
                b += cb
            }
            resultCounts[folderId] = c
            resultBytes[folderId] = b
            return c to b
        }
        folders.forEach { computeFolder(it.folderId) }
        resultCounts to resultBytes
    }
    val fileCountsByFolderId = folderStatsMap.first
    val fileBytesByFolderId = folderStatsMap.second

    val folderChildIdsMap = remember(allFiles, folders) {
        val filesByFolder = allFiles.groupBy { it.folderId }
        val childrenByParent = folders.groupBy { it.parentFolderId }
        fun collectFileIds(folderId: String, visited: MutableSet<String> = mutableSetOf()): List<String> {
            if (!visited.add(folderId)) return emptyList()
            val list = ArrayList<String>()
            filesByFolder[folderId].orEmpty().forEach { list.add(it.internalId) }
            childrenByParent[folderId].orEmpty().forEach { list.addAll(collectFileIds(it.folderId, visited)) }
            return list
        }
        folders.associate { it.folderId to collectFileIds(it.folderId) }
    }


    val allVisibleSelected = (visibleFiles.isNotEmpty() || visibleFolders.isNotEmpty()) &&
        visibleFiles.all { it.internalId in selectedIds } &&
        visibleFolders.all { it.folderId in selectedFolderIds }

    val breadcrumbs = remember(currentFolderId, foldersById) {
        val chain = mutableListOf<VirtualFolderEntity>()
        var cursor = currentFolderId?.let { foldersById[it] }
        while (cursor != null) {
            chain.add(0, cursor)
            cursor = cursor.parentFolderId?.let { foldersById[it] }
        }
        chain
    }

    val currentFolderName = currentFolderId?.let { foldersById[it]?.name } ?: when (activeNavTab) {
        FilesNavTab.FOLDER -> "Files"
        FilesNavTab.DOCUMENT -> "Documents"
        FilesNavTab.ALL_FILES -> "All files"
        FilesNavTab.RECENT -> "Recent"
    }
    val isFolderRootTab = activeNavTab == FilesNavTab.FOLDER && currentFolderId == null

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .testTag("my_files_root")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
        if (selectionMode) {
            MultiSelectTopBar(
                selectedCount = totalSelectedCount,
                allSelected = allVisibleSelected,
                onToggleSelectAll = {
                    if (allVisibleSelected) {
                        selectedIds = emptySet()
                        selectedFolderIds = emptySet()
                    } else {
                        selectedIds = visibleFiles.map { it.internalId }.toSet()
                        selectedFolderIds = visibleFolders.map { it.folderId }.toSet()
                    }
                },
                onClearSelection = {
                    selectedIds = emptySet()
                    selectedFolderIds = emptySet()
                },
                onMoveToFolder = {
                    folderDialogIsCopy = false
                    showMoveDialog = true
                },
                onCopyToFolder = if (selectedBackedUpIds.isNotEmpty()) {
                    {
                        folderDialogIsCopy = true
                        showMoveDialog = true
                    }
                } else null,
                onShareSelected = if (selectedIds.isNotEmpty()) {
                    {
                        onShareMultiple(selectedIds.toList())
                        selectedIds = emptySet()
                        selectedFolderIds = emptySet()
                    }
                } else null,
                onMoveToVault = if (selectedBackedUpIds.isNotEmpty()) {
                    {
                        onMoveToVault(selectedBackedUpIds)
                        selectedIds = emptySet()
                        selectedFolderIds = emptySet()
                    }
                } else null,
                onDownloadSelected = if (currentFolderId != null && selectedIds.isNotEmpty()) {
                    val activeFolderId = currentFolderId
                    val folderScopedSelected = visibleFiles
                        .filter { it.folderId == activeFolderId && it.internalId in selectedIds }
                        .map { it.internalId }
                    if (folderScopedSelected.isNotEmpty()) {
                        {
                            onDownloadSelectedInFolder(activeFolderId, currentFolderName, folderScopedSelected)
                            selectedIds = emptySet()
                            selectedFolderIds = emptySet()
                        }
                    } else null
                } else null,
                onDownloadOffline = if (selectedBackedUpIds.isNotEmpty() && currentFolderId == null) {
                    {
                        onDownloadOffline(selectedBackedUpIds)
                        selectedIds = emptySet()
                        selectedFolderIds = emptySet()
                    }
                } else null,
                onDelete = { showDeleteConfirm = true }
            )
        } else if (currentFolderId != null) {
            val filesHeaderSession = rememberEntranceSession("files_header")
            NeuHeader(
                title = currentFolderName,
                isSubScreen = true,
                modifier = Modifier.teleVaultEnter(
                    entranceKey = "files_header_$currentFolderId",
                    offsetX = TeleVaultMotion.FolderHeaderSlideDp,
                    durationMs = TeleVaultMotion.FolderFadeMs,
                    sessionTracker = filesHeaderSession
                ),
                onMenuOrBackClick = {
                    currentFolderId = foldersById[currentFolderId]?.parentFolderId
                },
                onSearchClick = {
                    isSearchOpen = !isSearchOpen
                    if (!isSearchOpen) searchQuery = ""
                },
                isSearchActive = isSearchOpen,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                extraActions = {
                    NeuPillButton(
                        onClick = {
                            openPickerCloudOnlyMode = false
                            moveIntoFolderTarget = currentFolderId?.let { foldersById[it] }
                        },
                        isAccent = true,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("folder_add_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = "Add files to folder",
                            tint = colors.onAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Add",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = colors.onAccent,
                            maxLines = 1
                        )
                    }
                    NeuCircleButton(
                        onClick = onToggleGridView,
                        contentDescription = if (isGridView) "Switch to list view" else "Switch to grid view",
                        isSelected = isGridView,
                        size = 48.dp,
                        modifier = Modifier.testTag("files_view_mode_toggle")
                    ) {
                        Icon(
                            imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                            contentDescription = null,
                            tint = if (isGridView) colors.accent else colors.text,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Box {
                        NeuCircleButton(
                            onClick = { showTopMenu = true },
                            contentDescription = "More tools",
                            size = 48.dp,
                            modifier = Modifier.testTag("files_top_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = null,
                                tint = colors.text,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = showTopMenu,
                            onDismissRequest = { showTopMenu = false },
                            containerColor = colors.surface
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add file", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.UploadFile, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    documentPickerLauncher.launch(arrayOf("*/*"))
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Upload Folder (Subfolders)", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.CloudUpload, contentDescription = null, tint = colors.accent) },
                                modifier = Modifier.testTag("files_upload_folder_action"),
                                onClick = {
                                    showTopMenu = false
                                    folderTreePickerLauncher.launch(null)
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Move files here", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    openPickerCloudOnlyMode = false
                                    moveIntoFolderTarget = currentFolderId?.let { foldersById[it] }
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Scan PDF", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.DocumentScanner, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    onOpenScanner()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Duplicates", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.FilterNone, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    onOpenDuplicates()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Auto Backup", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.Backup, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    onOpenBackupDashboard()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Transfers", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                leadingIcon = { Icon(Icons.Default.SwapVert, contentDescription = null, tint = colors.accent) },
                                onClick = {
                                    showTopMenu = false
                                    onOpenTransfers()
                                }
                            )
                        }
                    }
                }
            )
        } else {
            // Root Files tab top bar matching attached Files mockups: inset Search pill + raised Sort pill + raised circular view toggle
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(top = 14.dp, bottom = 6.dp)
            ) {
                NeuTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = "Search files",
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "Search files",
                            tint = colors.mutedText,
                            modifier = Modifier.size(20.dp)
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("files_search_input")
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box {
                        NeuPillButton(
                            onClick = { showSortMenu = true },
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("files_sort_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FilterList,
                                contentDescription = null,
                                tint = colors.text,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Sort",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.text
                            )
                        }
                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false },
                            containerColor = colors.surface
                        ) {
                            FileSortOption.entries.forEach { option ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = option.label,
                                            fontFamily = RobotoBoldFontFamily,
                                            fontWeight = if (sortOption == option) FontWeight.Bold else FontWeight.Medium,
                                            color = if (sortOption == option) colors.accent else colors.text
                                        )
                                    },
                                    onClick = {
                                        sortOption = option
                                        showSortMenu = false
                                    },
                                    modifier = Modifier.testTag("files_sort_${option.name.lowercase()}")
                                )
                            }
                        }
                    }

                    NeuCircleButton(
                        onClick = onToggleGridView,
                        contentDescription = if (isGridView) "Switch to list view" else "Switch to grid view",
                        isSelected = isGridView,
                        size = 48.dp,
                        modifier = Modifier.testTag("files_view_mode_toggle")
                    ) {
                        Icon(
                            imageVector = if (isGridView) Icons.AutoMirrored.Filled.ViewList else Icons.Default.GridView,
                            contentDescription = null,
                            tint = if (isGridView) colors.accent else colors.text,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        SyncProgressBanner(
            syncState = syncState,
            onRetrySync = onRetrySync,
            tagPrefix = "files_sync",
            showUpToDateConfirmation = false
        )

        if (bulkTransferState != null) {
            BulkFolderTransferBanner(
                state = bulkTransferState,
                onCancel = onCancelBulkTransfer,
                onRetryFailed = onRetryFailedBulkTransfer,
                onDismiss = onDismissBulkTransfer
            )
        }

        // Breadcrumbs & quick actions when inside a subfolder
        if (currentFolderId != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 6.dp)
            ) {
                NeuChip(
                    label = "Folders",
                    selected = false,
                    leadingIcon = Icons.Outlined.Folder,
                    onClick = { currentFolderId = null },
                    modifier = Modifier.testTag("files_breadcrumb_root")
                )
                breadcrumbs.forEach { folder ->
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = colors.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                    NeuChip(
                        label = folder.name,
                        selected = currentFolderId == folder.folderId,
                        leadingIcon = FolderColorPalette.resolveFolderIcon(folder.colorId),
                        leadingIconTint = FolderColorPalette.resolveIconColor(
                            colorId = folder.colorId,
                            defaultColor = colors.accent,
                            isDarkTheme = colors.isDark
                        ),
                        onClick = { currentFolderId = folder.folderId }
                    )
                }
                if (visibleFiles.isNotEmpty()) {
                    NeuChip(
                        label = "Save Folder Offline",
                        selected = false,
                        leadingIcon = Icons.Default.CloudDownload,
                        onClick = { onDownloadFolderOffline(currentFolderId) }
                    )
                }
            }
        }

        if (visibleFolders.isEmpty() && visibleFiles.isEmpty()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp)
                    .padding(bottom = 120.dp)
                    .testTag("files_empty_state")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(104.dp)
                            .neuRaised(
                                shape = CircleShape,
                                fillColor = colors.surface,
                                shadowOffset = TeleVaultTheme.Shadows.RaisedOffset,
                                blurRadius = TeleVaultTheme.Shadows.RaisedBlur
                            )
                    ) {
                        Icon(
                            imageVector = when {
                                activeNavTab == FilesNavTab.DOCUMENT -> Icons.Outlined.Description
                                activeNavTab == FilesNavTab.FOLDER -> Icons.Outlined.Folder
                                else -> Icons.Outlined.FolderOpen
                            },
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                    Spacer(Modifier.height(22.dp))
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "No matching files"
                            isFolderRootTab -> "No folders yet"
                            activeNavTab == FilesNavTab.DOCUMENT -> "No documents yet"
                            activeNavTab == FilesNavTab.RECENT -> "No recent files"
                            else -> "No files yet"
                        },
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = colors.text,
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = when {
                            searchQuery.isNotBlank() -> "Try a different search term"
                            isFolderRootTab -> "Tap + to create a folder"
                            activeNavTab == FilesNavTab.DOCUMENT -> "Upload documents to see them here"
                            activeNavTab == FilesNavTab.RECENT -> "Recently opened files appear here"
                            else -> "Files you upload will appear here"
                        },
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 14.sp,
                        color = colors.mutedText,
                        textAlign = TextAlign.Center
                    )
                    if (currentFolderId != null && searchQuery.isBlank()) {
                        Spacer(Modifier.height(20.dp))
                        NeuPillButton(
                            onClick = {
                                openPickerCloudOnlyMode = false
                                moveIntoFolderTarget = currentFolderId?.let { foldersById[it] }
                            },
                            isAccent = true,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("folder_empty_add_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                tint = colors.onAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Add files",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = colors.onAccent
                            )
                        }
                    }
                }
            }
        } else if (isGridView) {
            val gridFolderSession = rememberEntranceSession("files_grid_${currentFolderId ?: "root"}")
            val filesGridState = rememberLazyGridState()
            val filesGridDragActive = remember { BooleanArray(1) }
            val orderedCombinedKeys = remember(visibleFolders, visibleFiles) {
                visibleFolders.map { "folder_${it.folderId}" } + visibleFiles.map { it.internalId }
            }
            val combinedSelectedKeys = remember(selectedFolderIds, selectedIds) {
                if (selectedFolderIds.isEmpty()) selectedIds
                else selectedFolderIds.mapTo(HashSet(selectedFolderIds.size + selectedIds.size)) { "folder_$it" }.apply { addAll(selectedIds) }
            }
            LazyVerticalGrid(
                state = filesGridState,
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 140.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .dragSelectForGrid(
                        gridState = filesGridState,
                        orderedSelectableKeysProvider = { orderedCombinedKeys },
                        selectedKeysProvider = { combinedSelectedKeys },
                        isSelectionModeProvider = { selectionMode },
                        onSelectionChanged = { nextKeys ->
                            val nextFolders = HashSet<String>()
                            val nextFiles = HashSet<String>()
                            for (k in nextKeys) {
                                if (k.startsWith("folder_")) nextFolders.add(k.removePrefix("folder_"))
                                else nextFiles.add(k)
                            }
                            selectedFolderIds = nextFolders
                            selectedIds = nextFiles
                        },
                        onDragSelectActiveChanged = { filesGridDragActive[0] = it },
                        isSelectableKey = { k -> k != "created_folders_header_grid" },
                        resetKey = "${currentFolderId ?: "root"}_${activeNavTab.name}_grid",
                        bottomInsetDp = 120.dp,
                        checkboxCorner = DragSelectCheckboxCorner.TOP_START,
                        checkboxHitZoneDp = 56.dp,
                        enableHorizontalSwipeInSelectionMode = true
                    )
            ) {
                if (isFolderRootTab && visibleFolders.isNotEmpty()) {
                    item(
                        key = "created_folders_header_grid",
                        span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
                    ) {
                        Text(
                            text = "Created folders",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            color = colors.text,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                }
                gridItemsIndexed(
                    items = visibleFolders,
                    key = { _, it -> "folder_${it.folderId}" },
                    contentType = { _, _ -> "drive_folder_grid" }
                ) { idx, folder ->
                    val isFolderSelected = folder.folderId in selectedFolderIds
                    val itemCount = fileCountsByFolderId[folder.folderId] ?: 0
                    val folderBytes = fileBytesByFolderId[folder.folderId] ?: 0L
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "gf_${folder.folderId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = gridFolderSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        pressed = isFolderSelected,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedFolderIds = if (isFolderSelected) {
                                            selectedFolderIds - folder.folderId
                                        } else {
                                            selectedFolderIds + folder.folderId
                                        }
                                    } else {
                                        currentFolderId = folder.folderId
                                    }
                                },
                                onLongClick = {
                                    if (!filesGridDragActive[0]) {
                                        selectedFolderIds = selectedFolderIds + folder.folderId
                                    }
                                }
                            )
                    ) {
                        var gridFolderMenu by remember { mutableStateOf(false) }
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 46.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = FolderColorPalette.resolveFolderIcon(
                                        colorId = folder.colorId,
                                        isSelected = isFolderSelected
                                    ),
                                    contentDescription = if (isFolderSelected) "Folder selected" else null,
                                    tint = if (isFolderSelected) {
                                        colors.accent
                                    } else {
                                        FolderColorPalette.resolveIconColor(
                                            colorId = folder.colorId,
                                            defaultColor = colors.accent,
                                            isDarkTheme = colors.isDark
                                        )
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { gridFolderMenu = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = "Folder options",
                                        tint = colors.mutedText
                                    )
                                }
                                DropdownMenu(
                                    expanded = gridFolderMenu,
                                    onDismissRequest = { gridFolderMenu = false },
                                    containerColor = colors.surface
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Open", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, tint = colors.accent) },
                                        onClick = {
                                            gridFolderMenu = false
                                            currentFolderId = folder.folderId
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Default.Edit, null, tint = colors.accent) },
                                        onClick = {
                                            gridFolderMenu = false
                                            renameFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Change color", fontFamily = RobotoBoldFontFamily, color = colors.accent) },
                                        leadingIcon = { Icon(Icons.Default.Palette, null, tint = colors.accent) },
                                        modifier = Modifier.testTag("grid_folder_change_color_${folder.folderId}"),
                                        onClick = {
                                            gridFolderMenu = false
                                            colorFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move files here", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null, tint = colors.accent) },
                                        onClick = {
                                            gridFolderMenu = false
                                            moveIntoFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = colors.errorTint) },
                                        onClick = {
                                            gridFolderMenu = false
                                            pendingSingleDeleteFolder = folder
                                        }
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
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
                            text = "$itemCount ${if (itemCount == 1) "file" else "files"}",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Medium,
                            fontSize = 12.sp,
                            color = colors.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                gridItemsIndexed(
                    items = visibleFiles,
                    key = { _, it -> it.internalId },
                    contentType = { _, _ -> "drive_file_grid" }
                ) { idx, file ->
                    val isSelected = file.internalId in selectedIds
                    val itemContext = LocalContext.current
                    val thumbFile = rememberVerifiedMediaFile(
                        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}|${file.isClientEncrypted}",
                        file.thumbnailLocalPath,
                        if (!file.isClientEncrypted && (file.isImage || file.isVideo)) file.localCachedPath else null
                    )
                    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbFile?.absolutePath) {
                        if (thumbFile == null && (file.isImage || file.isVideo) && !file.isClientEncrypted) {
                            kotlinx.coroutines.delay(60L)
                            onRequestThumb(file)
                        }
                    }
                    val globalIdx = visibleFolders.size + idx
                    val enterMod = if (globalIdx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "gfile_${file.internalId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(globalIdx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = gridFolderSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        pressed = isSelected,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) selectedIds - file.internalId else selectedIds + file.internalId
                                    } else {
                                        val activeFid = currentFolderId
                                        if (activeFid != null && file.folderId == activeFid) {
                                            onOpenFolderViewer(file.internalId, activeFid, sortOption)
                                        } else {
                                            onOpenViewer(file.internalId)
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (!filesGridDragActive[0]) {
                                        selectedIds = selectedIds + file.internalId
                                    }
                                }
                            )
                    ) {
                        val gridThumbKey = remember(
                            file.internalId,
                            file.telegramChannelId,
                            file.telegramMessageId,
                            file.versionNumber,
                            file.fileSize,
                            file.sha256Hash,
                            thumbFile?.absolutePath,
                            thumbFile?.lastModified(),
                            thumbFile?.length()
                        ) {
                            if (thumbFile != null) {
                                com.example.core.util.MediaIdentityUtils.coilCacheKey("files_grid", file, thumbFile)
                            } else null
                        }
                        val gridThumbReq = remember(gridThumbKey, thumbFile, itemContext) {
                            if (thumbFile != null && gridThumbKey != null) {
                                ImageRequest.Builder(itemContext)
                                    .data(thumbFile)
                                    .size(256, 256)
                                    .memoryCacheKey(gridThumbKey)
                                    .diskCacheKey(gridThumbKey)
                                    .placeholder(null)
                                    .error(null)
                                    .crossfade(false)
                                    .build()
                            } else null
                        }
                        CoverThumb(
                            model = gridThumbReq,
                            cacheKey = gridThumbKey,
                            contentDescription = file.originalFilename,
                            outerRadius = TeleVaultTheme.Radii.Thumbnail,
                            gap = 2.dp,
                            showShadow = gridThumbReq != null && !isSelected,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(16f / 10f)
                                .then(
                                    if (gridThumbReq == null) {
                                        Modifier.neuPressed(shape = RoundedCornerShape(TeleVaultTheme.Radii.IconWell))
                                    } else Modifier
                                ),
                            placeholder = {
                                Icon(
                                    imageVector = fileTypeIcon(file.mimeType),
                                    contentDescription = file.originalFilename,
                                    tint = colors.accent,
                                    modifier = Modifier.size(30.dp)
                                )
                            },
                            badge = {
                                if (file.isVideo && !isSelected) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(colors.accent)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = "Video",
                                            tint = colors.onAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(colors.surface)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = colors.accent,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        )
                        val pendingEntry = pendingById[file.internalId]
                        val gridStatusLabel = when {
                            file.isCloudBackedUp && file.isOfflinePinned -> "Offline"
                            file.isCloudBackedUp -> "Cloud"
                            pendingEntry?.status == SyncStatus.UPLOADING.name -> "Uploading"
                            pendingEntry?.status == SyncStatus.FAILED.name ||
                                file.syncStatus == SyncStatus.FAILED.name -> "Failed"
                            pendingEntry?.status == SyncStatus.PENDING.name ||
                                file.syncStatus == SyncStatus.PENDING.name -> "Queued"
                            else -> "Local only"
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = file.originalFilename,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${HashUtils.formatBytes(file.fileSize)} • $gridStatusLabel",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = if (gridStatusLabel == "Failed") colors.errorTint else colors.mutedText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (file.isCloudBackedUp && file.isOfflinePinned) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.DownloadDone,
                                    contentDescription = "Offline pinned",
                                    tint = colors.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                            } else if (file.isCloudBackedUp) {
                                Spacer(Modifier.width(4.dp))
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = "Backed up to Telegram",
                                    tint = colors.accent,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }
        } else {
            val listFolderSession = rememberEntranceSession("files_list_${currentFolderId ?: "root"}")
            val filesListState = rememberLazyListState()
            val filesListDragActive = remember { BooleanArray(1) }
            val orderedCombinedKeys = remember(visibleFolders, visibleFiles) {
                visibleFolders.map { "folder_${it.folderId}" } + visibleFiles.map { it.internalId }
            }
            val combinedSelectedKeys = remember(selectedFolderIds, selectedIds) {
                if (selectedFolderIds.isEmpty()) selectedIds
                else selectedFolderIds.mapTo(HashSet(selectedFolderIds.size + selectedIds.size)) { "folder_$it" }.apply { addAll(selectedIds) }
            }
            LazyColumn(
                state = filesListState,
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 140.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .dragSelectForList(
                        listState = filesListState,
                        orderedSelectableKeysProvider = { orderedCombinedKeys },
                        selectedKeysProvider = { combinedSelectedKeys },
                        isSelectionModeProvider = { selectionMode },
                        onSelectionChanged = { nextKeys ->
                            val nextFolders = HashSet<String>()
                            val nextFiles = HashSet<String>()
                            for (k in nextKeys) {
                                if (k.startsWith("folder_")) nextFolders.add(k.removePrefix("folder_"))
                                else nextFiles.add(k)
                            }
                            selectedFolderIds = nextFolders
                            selectedIds = nextFiles
                        },
                        onDragSelectActiveChanged = { filesListDragActive[0] = it },
                        isSelectableKey = { k -> k != "created_folders_header" },
                        resetKey = "${currentFolderId ?: "root"}_${activeNavTab.name}_list",
                        bottomInsetDp = 120.dp,
                        checkboxCorner = DragSelectCheckboxCorner.CENTER_START,
                        checkboxHitZoneDp = 64.dp
                    )
            ) {
                if (isFolderRootTab && visibleFolders.isNotEmpty()) {
                    item(key = "created_folders_header") {
                        Text(
                            text = "Created folders",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp,
                            color = colors.text,
                            modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                        )
                    }
                }
                itemsIndexed(
                    items = visibleFolders,
                    key = { _, it -> "folder_${it.folderId}" },
                    contentType = { _, _ -> "drive_folder_row" }
                ) { idx, folder ->
                    var folderMenu by remember { mutableStateOf(false) }
                    val isFolderSelected = folder.folderId in selectedFolderIds
                    val count = fileCountsByFolderId[folder.folderId] ?: 0
                    val folderBytes = fileBytesByFolderId[folder.folderId] ?: 0L
                    val enterMod = if (idx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "lf_${folder.folderId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(idx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = listFolderSession
                        )
                    } else Modifier
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        pressed = isFolderSelected,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .testTag("folder_row_${folder.folderId}")
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedFolderIds = if (isFolderSelected) {
                                            selectedFolderIds - folder.folderId
                                        } else {
                                            selectedFolderIds + folder.folderId
                                        }
                                    } else {
                                        currentFolderId = folder.folderId
                                    }
                                },
                                onLongClick = {
                                    if (!filesListDragActive[0]) {
                                        selectedFolderIds = selectedFolderIds + folder.folderId
                                    }
                                }
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            NeuIconWell(size = 48.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                Icon(
                                    imageVector = FolderColorPalette.resolveFolderIcon(
                                        colorId = folder.colorId,
                                        isSelected = isFolderSelected
                                    ),
                                    contentDescription = if (isFolderSelected) "Folder selected" else null,
                                    tint = if (isFolderSelected) {
                                        colors.accent
                                    } else {
                                        FolderColorPalette.resolveIconColor(
                                            colorId = folder.colorId,
                                            defaultColor = colors.accent,
                                            isDarkTheme = colors.isDark
                                        )
                                    },
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(Modifier.width(12.dp))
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
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "$count ${if (count == 1) "file" else "files"}",
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 12.5.sp,
                                    color = colors.mutedText,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { folderMenu = true },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("folder_menu_${folder.folderId}")
                                ) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = "Folder options",
                                        tint = colors.mutedText
                                    )
                                }
                                DropdownMenu(
                                    expanded = folderMenu,
                                    onDismissRequest = { folderMenu = false },
                                    containerColor = colors.surface
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Open", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Outlined.FolderOpen, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            currentFolderId = folder.folderId
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Default.Edit, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            renameFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Change color", fontFamily = RobotoBoldFontFamily, color = colors.accent) },
                                        leadingIcon = { Icon(Icons.Default.Palette, null, tint = colors.accent) },
                                        modifier = Modifier.testTag("folder_change_color_${folder.folderId}"),
                                        onClick = {
                                            folderMenu = false
                                            colorFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move files into folder", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            moveIntoFolderTarget = folder
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            folderDialogIsCopy = false
                                            selectedIds = emptySet()
                                            selectedFolderIds = setOf(folder.folderId)
                                            showMoveDialog = true
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Share", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Default.Share, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            val shareIds = folderChildIdsMap[folder.folderId].orEmpty()
                                            if (shareIds.isNotEmpty()) {
                                                onShareMultiple(shareIds)
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Download Offline", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Default.CloudDownload, null, tint = colors.accent) },
                                        onClick = {
                                            folderMenu = false
                                            onDownloadFolderOffline(folder.folderId)
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = colors.errorTint) },
                                        onClick = {
                                            folderMenu = false
                                            pendingSingleDeleteFolder = folder
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                itemsIndexed(
                    items = visibleFiles,
                    key = { _, it -> it.internalId },
                    contentType = { _, _ -> "drive_file_row" }
                ) { idx, file ->
                    val isSelected = file.internalId in selectedIds
                    var menuExpanded by remember { mutableStateOf(false) }
                    val rowContext = LocalContext.current
                    val thumbFile = rememberVerifiedMediaFile(
                        identityKey = "${file.internalId}|${file.telegramChannelId}|${file.telegramMessageId}|${file.versionNumber}|${file.fileSize}|${file.isClientEncrypted}",
                        file.thumbnailLocalPath,
                        if (!file.isClientEncrypted && (file.isImage || file.isVideo)) file.localCachedPath else null
                    )
                    LaunchedEffect(file.internalId, file.telegramMessageId, file.versionNumber, thumbFile?.absolutePath) {
                        if (thumbFile == null && (file.isImage || file.isVideo) && !file.isClientEncrypted) {
                            kotlinx.coroutines.delay(60L)
                            onRequestThumb(file)
                        }
                    }
                    val globalIdx = visibleFolders.size + idx
                    val enterMod = if (globalIdx < TeleVaultMotion.MaxStaggeredItems) {
                        Modifier.teleVaultEnter(
                            entranceKey = "lfile_${file.internalId}",
                            offsetX = TeleVaultMotion.FolderRowSlideDp,
                            delayMs = TeleVaultMotion.staggerDelay(globalIdx, TeleVaultMotion.FolderRowStaggerMs),
                            sessionTracker = listFolderSession
                        )
                    } else Modifier

                    val originTracker = LocalTransferOriginTracker.current
                    var rowOriginCenter by remember { mutableStateOf(Offset.Zero) }
                    NeuCard(
                        cornerRadius = TeleVaultTheme.Radii.Card,
                        pressed = isSelected,
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(enterMod)
                            .onGloballyPositioned { rowOriginCenter = it.boundsInWindow().center }
                            .clip(RoundedCornerShape(TeleVaultTheme.Radii.Card))
                            .testTag("file_row_${file.internalId}")
                            .combinedClickable(
                                onClick = {
                                    if (selectionMode) {
                                        selectedIds = if (isSelected) {
                                            selectedIds - file.internalId
                                        } else {
                                            selectedIds + file.internalId
                                        }
                                    } else {
                                        val activeFid = currentFolderId
                                        if (activeFid != null && file.folderId == activeFid) {
                                            onOpenFolderViewer(file.internalId, activeFid, sortOption)
                                        } else {
                                            onOpenViewer(file.internalId)
                                        }
                                    }
                                },
                                onLongClick = {
                                    if (!filesListDragActive[0]) {
                                        selectedIds = selectedIds + file.internalId
                                    }
                                }
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            if (isSelected) {
                                NeuIconWell(size = 48.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected",
                                        tint = colors.accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            } else if (thumbFile != null) {
                                val thumbKey = remember(
                                    file.internalId,
                                    file.telegramChannelId,
                                    file.telegramMessageId,
                                    file.versionNumber,
                                    file.fileSize,
                                    file.sha256Hash,
                                    thumbFile.absolutePath,
                                    thumbFile.lastModified(),
                                    thumbFile.length()
                                ) {
                                    com.example.core.util.MediaIdentityUtils.coilCacheKey("files_list", file, thumbFile)
                                }
                                val thumbRequest = remember(thumbKey, rowContext) {
                                    ImageRequest.Builder(rowContext)
                                        .data(thumbFile)
                                        .size(192, 192)
                                        .memoryCacheKey(thumbKey)
                                        .diskCacheKey(thumbKey)
                                        .placeholder(null)
                                        .error(null)
                                        .crossfade(false)
                                        .build()
                                }
                                CoverThumb(
                                    model = thumbRequest,
                                    cacheKey = thumbKey,
                                    contentDescription = file.originalFilename,
                                    outerRadius = TeleVaultTheme.Radii.Thumbnail,
                                    gap = 2.dp,
                                    showShadow = true,
                                    modifier = Modifier.size(50.dp),
                                    placeholder = {
                                        Icon(
                                            imageVector = fileTypeIcon(file.mimeType),
                                            contentDescription = null,
                                            tint = colors.accent,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    },
                                    badge = if (file.isVideo) {
                                        {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier
                                                    .align(Alignment.BottomEnd)
                                                    .padding(4.dp)
                                                    .size(20.dp)
                                                    .clip(CircleShape)
                                                    .background(colors.accent)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = "Video",
                                                    tint = colors.onAccent,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                    } else null
                                )
                            } else {
                                NeuIconWell(size = 50.dp, cornerRadius = TeleVaultTheme.Radii.IconWell) {
                                    Icon(
                                        imageVector = fileTypeIcon(file.mimeType),
                                        contentDescription = null,
                                        tint = colors.accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                            val pendingEntry = pendingById[file.internalId]
                            val isBackedUp = file.isCloudBackedUp
                            val isUploadFailed = !isBackedUp && (
                                pendingEntry?.status == SyncStatus.FAILED.name ||
                                    file.syncStatus == SyncStatus.FAILED.name
                                )
                            val isUploadQueuedOrActive = !isBackedUp && (
                                pendingEntry?.status == SyncStatus.PENDING.name ||
                                    pendingEntry?.status == SyncStatus.UPLOADING.name ||
                                    file.syncStatus == SyncStatus.PENDING.name
                                )
                            val rowStatusLabel = when {
                                isBackedUp && file.isOfflinePinned -> "Offline"
                                isBackedUp -> null
                                pendingEntry?.status == SyncStatus.UPLOADING.name -> "Uploading"
                                isUploadFailed -> "Failed"
                                isUploadQueuedOrActive -> "Queued"
                                else -> "Local only"
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = file.originalFilename,
                                    fontFamily = RobotoBoldFontFamily,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 15.sp,
                                    color = colors.text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(Modifier.height(2.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = buildString {
                                            append(HashUtils.formatBytes(file.fileSize))
                                            append(" • ")
                                            append(FastDateFormatter.formatShortFileDate(file.uploadTimestamp))
                                            if (file.versionNumber > 1) append(" • v${file.versionNumber}")
                                            if (rowStatusLabel != null) append(" • $rowStatusLabel")
                                        },
                                        fontFamily = RobotoBoldFontFamily,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        color = if (isUploadFailed) colors.errorTint else colors.mutedText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isBackedUp && file.isOfflinePinned) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            Icons.Default.DownloadDone,
                                            contentDescription = "Offline pinned",
                                            tint = colors.accent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    } else if (isBackedUp) {
                                        Spacer(Modifier.width(6.dp))
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = "Backed up to Telegram",
                                            tint = colors.accent,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                            Box {
                                IconButton(
                                    onClick = { menuExpanded = true },
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        Icons.Default.MoreVert,
                                        contentDescription = "File options",
                                        tint = colors.mutedText
                                    )
                                }
                                DropdownMenu(
                                    expanded = menuExpanded,
                                    onDismissRequest = { menuExpanded = false },
                                    containerColor = colors.surface
                                ) {
                                    if (!isBackedUp) {
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (isUploadFailed) "Retry Upload" else "Back Up Now",
                                                    fontFamily = RobotoBoldFontFamily,
                                                    color = colors.accent
                                                )
                                            },
                                            leadingIcon = {
                                                Icon(
                                                    if (isUploadFailed) Icons.Default.Refresh else Icons.Default.CloudUpload,
                                                    null,
                                                    tint = colors.accent
                                                )
                                            },
                                            onClick = {
                                                menuExpanded = false
                                                if (rowOriginCenter != Offset.Zero) {
                                                    originTracker.record(rowOriginCenter.x, rowOriginCenter.y, thumbFile)
                                                }
                                                if (isUploadFailed) onRetryUpload(file.internalId)
                                                else onBackupLocalFile(file.internalId)
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (file.isFavorite) "Remove Star" else "Star",
                                                fontFamily = RobotoBoldFontFamily,
                                                color = colors.text
                                            )
                                        },
                                        leadingIcon = {
                                            Icon(
                                                if (file.isFavorite) Icons.Rounded.Star else Icons.Outlined.StarOutline,
                                                null,
                                                tint = colors.accent
                                            )
                                        },
                                        onClick = {
                                            menuExpanded = false
                                            onToggleFavorite(file.internalId)
                                        }
                                    )
                                    if (isBackedUp) {
                                        DropdownMenuItem(
                                            text = { Text("Save Offline", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Default.CloudDownload, null, tint = colors.accent) },
                                            onClick = {
                                                menuExpanded = false
                                                if (rowOriginCenter != Offset.Zero) {
                                                    originTracker.record(rowOriginCenter.x, rowOriginCenter.y, thumbFile)
                                                }
                                                onDownloadOffline(listOf(file.internalId))
                                            }
                                        )
                                        if (file.localCachedPath != null || file.isOfflinePinned) {
                                            DropdownMenuItem(
                                                text = { Text("Remove Device Copy Only", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                                leadingIcon = { Icon(Icons.Default.CloudOff, null, tint = colors.accent) },
                                                onClick = {
                                                    menuExpanded = false
                                                    onRemoveLocalCopy(file.internalId)
                                                }
                                            )
                                        }
                                    }
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                if (isBackedUp) "Share / Telegram Link" else "Share File",
                                                fontFamily = RobotoBoldFontFamily,
                                                color = colors.text
                                            )
                                        },
                                        leadingIcon = { Icon(Icons.Default.Share, null, tint = colors.accent) },
                                        onClick = {
                                            menuExpanded = false
                                            onShareFile(file)
                                        }
                                    )
                                    if (isBackedUp) {
                                        DropdownMenuItem(
                                            text = { Text("Upload New Version", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Default.UploadFile, null, tint = colors.accent) },
                                            onClick = {
                                                menuExpanded = false
                                                versionTargetId = file.internalId
                                                versionPickerLauncher.launch(arrayOf("*/*"))
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Rename", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.Default.Edit, null, tint = colors.accent) },
                                        onClick = {
                                            menuExpanded = false
                                            renameTarget = file
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text("Move to Folder", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.DriveFileMove, null, tint = colors.accent) },
                                        onClick = {
                                            menuExpanded = false
                                            folderDialogIsCopy = false
                                            selectedIds = setOf(file.internalId)
                                            showMoveDialog = true
                                        }
                                    )
                                    if (isBackedUp) {
                                        DropdownMenuItem(
                                            text = { Text("Copy to Folder", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Default.ContentCopy, null, tint = colors.accent) },
                                            onClick = {
                                                menuExpanded = false
                                                folderDialogIsCopy = true
                                                selectedIds = setOf(file.internalId)
                                                showMoveDialog = true
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Move to Private Vault", fontFamily = RobotoBoldFontFamily, color = colors.text) },
                                            leadingIcon = { Icon(Icons.Default.Lock, null, tint = colors.accent) },
                                            onClick = {
                                                menuExpanded = false
                                                onMoveToVault(listOf(file.internalId))
                                            }
                                        )
                                    }
                                    DropdownMenuItem(
                                        text = { Text("Delete", fontFamily = RobotoBoldFontFamily, color = colors.errorTint) },
                                        leadingIcon = { Icon(Icons.Default.Delete, null, tint = colors.errorTint) },
                                        onClick = {
                                            menuExpanded = false
                                            pendingSingleDeleteFile = file
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        } // end Column

        if (!selectionMode) {
            if (activeNavTab == FilesNavTab.FOLDER) {
                var showFabMenu by remember { mutableStateOf(false) }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 22.dp, bottom = 104.dp)
                ) {
                    NeuCircleButton(
                        onClick = { showFabMenu = true },
                        contentDescription = "Create folder or add file",
                        isAccent = true,
                        size = 56.dp,
                        modifier = Modifier.testTag("files_fab_create_folder")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = colors.onAccent,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showFabMenu,
                        onDismissRequest = { showFabMenu = false },
                        containerColor = colors.surface
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Create Folder",
                                    fontFamily = RobotoBoldFontFamily,
                                    color = colors.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.CreateNewFolder,
                                    contentDescription = null,
                                    tint = colors.accent
                                )
                            },
                            onClick = {
                                showFabMenu = false
                                showCreateFolderDialog = true
                            },
                            modifier = Modifier.testTag("files_menu_create_folder")
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Add File",
                                    fontFamily = RobotoBoldFontFamily,
                                    color = colors.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.UploadFile,
                                    contentDescription = null,
                                    tint = colors.accent
                                )
                            },
                            onClick = {
                                showFabMenu = false
                                documentPickerLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.testTag("files_menu_add_file")
                        )
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = "Select from cloud",
                                    fontFamily = RobotoBoldFontFamily,
                                    color = colors.text
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.CloudDone,
                                    contentDescription = null,
                                    tint = colors.accent
                                )
                            },
                            onClick = {
                                showFabMenu = false
                                val target = currentFolderId?.let { foldersById[it] }
                                    ?: folders.firstOrNull()
                                if (target != null) {
                                    openPickerCloudOnlyMode = true
                                    moveIntoFolderTarget = target
                                } else {
                                    showCreateFolderDialog = true
                                }
                            },
                            modifier = Modifier.testTag("files_menu_select_from_cloud")
                        )
                    }
                }
            }

            FilesBottomNavBar(
                selectedTab = activeNavTab,
                onSelectTab = { tab ->
                    activeNavTab = tab
                    currentFolderId = null
                    selectedIds = emptySet()
                    selectedFolderIds = emptySet()
                },
                modifier = Modifier.align(Alignment.BottomCenter)
            )
        }
    } // end Box

    if (showCreateFolderDialog) {
        var folderName by remember { mutableStateOf("") }
        var folderError by remember { mutableStateOf<String?>(null) }
        val siblingFolders = remember(folders, currentFolderId) {
            folders.filter { it.parentFolderId == currentFolderId }
        }
        NeuDialog(
            onDismissRequest = { showCreateFolderDialog = false },
            title = "New folder"
        ) {
            NeuTextField(
                value = folderName,
                onValueChange = {
                    folderName = it
                    folderError = null
                },
                placeholder = "Folder name",
                modifier = Modifier.testTag("new_folder_name_input")
            )
            if (folderError != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = folderError.orEmpty(),
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    color = colors.errorTint,
                    modifier = Modifier.testTag("new_folder_error_text")
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                NeuPillButton(
                    onClick = { showCreateFolderDialog = false },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.text)
                }
                NeuPillButton(
                    onClick = {
                        val trimmed = folderName.trim()
                        when {
                            trimmed.isEmpty() -> {
                                folderError = "Folder name cannot be empty."
                            }
                            siblingFolders.any { it.name.equals(trimmed, ignoreCase = true) } -> {
                                folderError = "A folder named \"$trimmed\" already exists."
                            }
                            else -> {
                                onCreateFolder(trimmed, currentFolderId)
                                showCreateFolderDialog = false
                            }
                        }
                    },
                    isAccent = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("confirm_create_folder_button")
                ) {
                    Text("Create", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.onAccent)
                }
            }
        }
    }

    if (showMoveDialog) {
        val excluded = if (!folderDialogIsCopy) {
            collectDescendantFolderIds(folders, selectedFolderIds)
        } else {
            emptySet()
        }
        FolderPickerDialog(
            folders = folders,
            title = if (folderDialogIsCopy) "Copy to Folder" else "Move to Folder",
            excludedFolderIds = excluded,
            onSelectFolder = { folderId ->
                pendingTargetFolderId = folderId
                showMoveDialog = false
                showMoveConfirm = true
            },
            onCreateFolder = { name -> onCreateFolder(name, currentFolderId) },
            onDismiss = { showMoveDialog = false }
        )
    }

    if (showMoveConfirm) {
        val destName = pendingTargetFolderId?.let { foldersById[it]?.name } ?: "Root Cloud Drive"
        val verb = if (folderDialogIsCopy) "Copy" else "Move"
        val summaryParts = buildList {
            if (selectedIds.isNotEmpty()) add("${selectedIds.size} file(s)")
            if (!folderDialogIsCopy && selectedFolderIds.isNotEmpty()) add("${selectedFolderIds.size} folder(s)")
        }.joinToString(" and ").ifBlank { "selected items" }
        BulkActionConfirmDialog(
            title = "$verb $summaryParts?",
            message = "$verb $summaryParts into '$destName'?",
            confirmLabel = verb,
            onConfirm = {
                if (folderDialogIsCopy) {
                    if (selectedIds.isNotEmpty()) onCopyFiles(selectedIds.toList(), pendingTargetFolderId)
                } else {
                    if (selectedIds.isNotEmpty()) onMoveFiles(selectedIds.toList(), pendingTargetFolderId)
                    if (selectedFolderIds.isNotEmpty()) onMoveFolders(selectedFolderIds.toList(), pendingTargetFolderId)
                }
                selectedIds = emptySet()
                selectedFolderIds = emptySet()
                showMoveConfirm = false
            },
            onDismiss = { showMoveConfirm = false }
        )
    }

    renameTarget?.let { target ->
        RenameDialog(
            currentName = target.originalFilename,
            onConfirm = { newName ->
                onRenameFile(target.internalId, newName)
                renameTarget = null
            },
            onDismiss = { renameTarget = null }
        )
    }

    renameFolderTarget?.let { folder ->
        RenameDialog(
            currentName = folder.name,
            onConfirm = { newName ->
                onRenameFolder(folder.folderId, newName)
                renameFolderTarget = null
            },
            onDismiss = { renameFolderTarget = null }
        )
    }

    colorFolderTarget?.let { folder ->
        FolderColorPickerSheet(
            folderName = folder.name,
            currentColorId = folder.colorId,
            onSelectColor = { newColorId ->
                onChangeFolderColor(folder.folderId, newColorId)
                colorFolderTarget = null
            },
            onDismiss = { colorFolderTarget = null }
        )
    }

    pendingSingleDeleteFile?.let { file ->
        BulkActionConfirmDialog(
            title = "Delete '${file.originalFilename}'?",
            message = "This file will move to Recycle Bin and stay recoverable until permanently emptied.",
            confirmLabel = "Delete",
            isDestructive = true,
            onConfirm = {
                onDeleteFiles(listOf(file.internalId))
                pendingSingleDeleteFile = null
            },
            onDismiss = { pendingSingleDeleteFile = null }
        )
    }

    if (showDeleteConfirm) {
        val summaryParts = buildList {
            if (selectedIds.isNotEmpty()) add("${selectedIds.size} vault file(s)")
            if (selectedFolderIds.isNotEmpty()) add("${selectedFolderIds.size} folder(s)")
        }.joinToString(" and ")
        BulkActionConfirmDialog(
            title = "Move $summaryParts to Trash?",
            message = buildString {
                if (selectedIds.isNotEmpty()) append("Selected vault/cloud files move to Trash and remain recoverable. Local device copies are not deleted. ")
                if (selectedFolderIds.isNotEmpty()) append("Selected folders are deleted while moving nested files cleanly out of them.")
            }.trim(),
            confirmLabel = "Move to Trash",
            isDestructive = true,
            onConfirm = {
                if (selectedIds.isNotEmpty()) onDeleteFiles(selectedIds.toList())
                if (selectedFolderIds.isNotEmpty()) onDeleteFolders(selectedFolderIds.toList())
                selectedIds = emptySet()
                selectedFolderIds = emptySet()
                showDeleteConfirm = false
            },
            onDismiss = { showDeleteConfirm = false }
        )
    }

    pendingSingleDeleteFolder?.let { folder ->
        val containedCount = fileCountsByFolderId[folder.folderId] ?: 0
        BulkActionConfirmDialog(
            title = "Delete folder '${folder.name}'?",
            message = if (containedCount > 0) {
                "$containedCount file(s) inside will be moved to Trash and can be restored later."
            } else {
                "This empty folder will be deleted."
            },
            confirmLabel = "Delete Folder",
            isDestructive = true,
            onConfirm = {
                onDeleteFolders(listOf(folder.folderId))
                pendingSingleDeleteFolder = null
            },
            onDismiss = { pendingSingleDeleteFolder = null }
        )
    }

    moveIntoFolderTarget?.let { targetFolder ->
        AddFilesToFolderPickerSheet(
            folderId = targetFolder.folderId,
            folderName = targetFolder.name,
            cloudFiles = allFiles,
            deviceMediaItems = deviceMediaItems,
            onRequestCloudThumb = onRequestThumb,
            initialSourceFilter = if (openPickerCloudOnlyMode) {
                FolderPickerSourceFilter.CLOUD
            } else {
                FolderPickerSourceFilter.ALL
            },
            cloudMediaOnlyMode = openPickerCloudOnlyMode,
            onAddSelected = { existingCloudIds, deviceUris ->
                if (existingCloudIds.isNotEmpty()) {
                    onAddCloudItemsToFolder(existingCloudIds, targetFolder)
                }
                if (deviceUris.isNotEmpty()) {
                    onUploadDocuments(deviceUris, targetFolder.folderId)
                }
                moveIntoFolderTarget = null
                openPickerCloudOnlyMode = false
            },
            onDismiss = {
                moveIntoFolderTarget = null
                openPickerCloudOnlyMode = false
            }
        )
    }
}

@Composable
fun SettingsScreen(
    user: TelegramUserInfo?,
    connectionStatus: ConnectionStatus,
    settings: AppSettings,
    cacheSizeBytes: Long,
    installedVersionName: String? = null,
    onBack: () -> Unit,
    onSetThemePreference: (ThemePreference) -> Unit = {},
    onSetMaxCacheMb: (Int) -> Unit,
    onSetMaxConcurrentTransfers: (Int) -> Unit = {},
    onClearCache: () -> Unit,
    onShowMessage: (String) -> Unit = {},
    onOpenTakeoutImport: () -> Unit = {},
    onDisconnectTelegram: () -> Unit
) {
    val context = LocalContext.current
    val colors = TeleVaultTheme.colors
    var showGuide by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var emailCopiedFeedback by remember { mutableStateOf(false) }

    val resolvedVersionName = remember(installedVersionName, context) {
        installedVersionName?.takeIf { it.isNotBlank() } ?: runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: com.example.BuildConfig.VERSION_NAME
        }.getOrDefault(com.example.BuildConfig.VERSION_NAME)
    }

    val cardShape = remember { RoundedCornerShape(TeleVaultTheme.Radii.Card) }
    val cardBorder = if (colors.borderSubtle.alpha > 0.05f) {
        BorderStroke(1.dp, colors.borderSubtle)
    } else {
        null
    }

    LaunchedEffect(emailCopiedFeedback) {
        if (emailCopiedFeedback) {
            kotlinx.coroutines.delay(2_200L)
            emailCopiedFeedback = false
        }
    }

    val settingsSession = rememberEntranceSession("settings_screen")
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
    ) {
        NeuHeader(
            title = "Settings",
            isSubScreen = true,
            modifier = Modifier.teleVaultEnter(
                entranceKey = "settings_header",
                offsetX = TeleVaultMotion.FolderHeaderSlideDp,
                durationMs = TeleVaultMotion.FolderFadeMs,
                sessionTracker = settingsSession
            ),
            onMenuOrBackClick = onBack,
            extraActions = {
                NeuCircleButton(
                    onClick = { showGuide = true },
                    contentDescription = "Beginner setup guide",
                    size = 48.dp
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        )

        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 128.dp)
        ) {
            // 1. Profile card with gradient, initials avatar, name, username, live status
            SettingsProfileCard(
                user = user,
                connectionStatus = connectionStatus,
                cardBorder = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "settings_card_0",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(0, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = settingsSession
                    )
            )

            // 2. Appearance: three theme previews in one row
            SettingsAppearanceCard(
                selectedTheme = settings.themePreference,
                onSelectTheme = onSetThemePreference,
                cardBorder = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "settings_card_theme",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(1, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = settingsSession
                    )
                    .testTag("settings_appearance_card")
            )

            // 3. Local Cache: ring gauge with real usage & %, limit slider, Clear Non-Pinned Cache
            SettingsLocalCacheCard(
                cacheSizeBytes = cacheSizeBytes,
                maxCacheSizeMb = settings.maxCacheSizeMb,
                onSetMaxCacheMb = onSetMaxCacheMb,
                onClearCache = onClearCache,
                cardBorder = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "settings_card_1",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(2, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = settingsSession
                    )
                    .testTag("settings_local_cache_card")
            )

            // 4. Simultaneous Uploads: 1-5 segmented control
            SettingsSimultaneousUploadsCard(
                selectedCount = settings.maxConcurrentTransfers,
                onSelectCount = onSetMaxConcurrentTransfers,
                cardBorder = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "settings_card_uploads",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(3, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = settingsSession
                    )
            )

            // 5. Google Takeout Import row
            Surface(
                shape = cardShape,
                color = colors.cardColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = cardBorder ?: BorderStroke(1.dp, colors.mutedText.copy(alpha = 0.14f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(cardShape)
                    .clickable(onClick = onOpenTakeoutImport)
                    .sizeIn(minHeight = 64.dp)
                    .testTag("settings_takeout_import_card")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(colors.accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.FolderZip,
                            contentDescription = null,
                            tint = colors.accent,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Text(
                        text = "Google Takeout Import",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Open Google Takeout Import",
                        tint = colors.mutedText
                    )
                }
            }

            // 6. About TeleVault: Developer, Version, email with copy button
            val developerName = "Kazi Junaed"
            val developerEmail = "kazijunaedxvii@gmail.com"
            Surface(
                shape = cardShape,
                color = colors.cardColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                border = cardBorder,
                modifier = Modifier
                    .fillMaxWidth()
                    .teleVaultEnter(
                        entranceKey = "settings_card_about",
                        offsetY = TeleVaultMotion.HomeCardRiseDp,
                        startScale = TeleVaultMotion.HomeCardStartScale,
                        delayMs = TeleVaultMotion.staggerDelay(4, TeleVaultMotion.HomeCardStaggerMs, 40),
                        sessionTracker = settingsSession
                    )
                    .testTag("settings_build_info_card")
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(16.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "About TeleVault",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = colors.text,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    SelectionContainer {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            SettingsInfoRow(label = "Developer", value = developerName)
                            SettingsInfoRow(label = "Version", value = resolvedVersionName)
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.surfaceMuted)
                            .clickable {
                                val mailIntent = Intent(Intent.ACTION_SENDTO).apply {
                                    data = Uri.parse("mailto:$developerEmail")
                                    putExtra(Intent.EXTRA_SUBJECT, "TeleVault Android v$resolvedVersionName")
                                }
                                val launched = runCatching {
                                    context.startActivity(Intent.createChooser(mailIntent, "Email Developer"))
                                    true
                                }.getOrDefault(false)
                                if (!launched) {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    cm?.setPrimaryClip(ClipData.newPlainText("Developer Email", developerEmail))
                                    emailCopiedFeedback = true
                                    onShowMessage("No email app found — copied $developerEmail")
                                }
                            }
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp)
                            .testTag("developer_email_row")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Email,
                            contentDescription = "Email developer",
                            tint = colors.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Email",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.sp,
                                color = colors.mutedText
                            )
                            Text(
                                text = developerEmail,
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = colors.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        IconButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(ClipData.newPlainText("Developer Email", developerEmail))
                                emailCopiedFeedback = true
                                onShowMessage("Copied $developerEmail")
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("copy_developer_email_button")
                        ) {
                            Icon(
                                imageVector = if (emailCopiedFeedback) Icons.Default.CheckCircle else Icons.Default.ContentCopy,
                                contentDescription = "Copy developer email",
                                tint = if (emailCopiedFeedback) colors.accent else colors.mutedText,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // 7. Disconnect Telegram Account
            Surface(
                shape = RoundedCornerShape(TeleVaultTheme.Radii.Pill),
                color = colors.errorContainer.copy(alpha = if (colors.isDark) 0.72f else 0.90f),
                border = BorderStroke(1.dp, colors.errorTint.copy(alpha = 0.32f)),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = 52.dp)
                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                    .clickable { showDisconnectConfirm = true }
                    .testTag("disconnect_telegram_button")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        tint = colors.errorTint,
                        modifier = Modifier.size(19.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Disconnect Telegram Account",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = colors.errorTint,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (showGuide) {
        BeginnerSetupGuideDialog(onDismiss = { showGuide = false })
    }

    if (showDisconnectConfirm) {
        NeuDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            title = "Disconnect Telegram?"
        ) {
            Text(
                text = "This signs out of TDLib on this device and wipes local encryption keys. Your files remain safely stored in your Telegram channel.",
                fontFamily = RobotoBoldFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                color = colors.mutedText
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                NeuPillButton(onClick = { showDisconnectConfirm = false }, modifier = Modifier.weight(1f)) {
                    Text("Cancel", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.text)
                }
                NeuPillButton(
                    onClick = {
                        showDisconnectConfirm = false
                        onDisconnectTelegram()
                    },
                    isAccent = true,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Disconnect", fontFamily = RobotoBoldFontFamily, fontWeight = FontWeight.Bold, color = colors.onAccent)
                }
            }
        }
    }
}

@Composable
private fun SettingsProfileCard(
    user: TelegramUserInfo?,
    connectionStatus: ConnectionStatus,
    cardBorder: BorderStroke?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val cardShape = remember { RoundedCornerShape(22.dp) }
    val displayName = user?.displayName ?: "Telegram Account"
    val initials = remember(user?.firstName, user?.lastName, user?.username, displayName) {
        val parts = listOfNotNull(
            user?.firstName?.trim()?.takeIf { it.isNotEmpty() },
            user?.lastName?.trim()?.takeIf { it.isNotEmpty() }
        )
        when {
            parts.size >= 2 -> "${parts[0].first()}${parts[1].first()}".uppercase()
            parts.size == 1 -> parts[0].take(2).uppercase()
            else -> displayName
                .split(' ')
                .filter { it.isNotBlank() }
                .take(2)
                .map { it.first() }
                .joinToString("")
                .uppercase()
                .ifBlank { "TV" }
        }
    }
    val usernameText = user?.username?.trim()?.takeIf { it.isNotEmpty() }?.let { "@$it" }
    val statusText = when (connectionStatus) {
        ConnectionStatus.READY -> "Online"
        ConnectionStatus.WAITING_FOR_NETWORK -> "Offline"
        ConnectionStatus.UPDATING -> "Updating"
        ConnectionStatus.CONNECTING, ConnectionStatus.CONNECTING_TO_PROXY -> "Connecting"
    }
    val statusColor = when (connectionStatus) {
        ConnectionStatus.READY -> colors.successDot
        ConnectionStatus.WAITING_FOR_NETWORK -> colors.errorTint
        ConnectionStatus.UPDATING, ConnectionStatus.CONNECTING, ConnectionStatus.CONNECTING_TO_PROXY -> colors.accent
    }
    val headerBrush = remember(colors.accent, colors.cardColor, colors.isDark) {
        Brush.linearGradient(
            colors = listOf(
                colors.accent.copy(alpha = if (colors.isDark) 0.24f else 0.16f),
                colors.cardColor,
                colors.cardColor
            )
        )
    }
    val avatarBrush = remember(colors.accent, colors.activeNavColor) {
        Brush.linearGradient(
            colors = listOf(colors.accent, colors.activeNavColor)
        )
    }

    Surface(
        shape = cardShape,
        color = Color.Transparent,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = modifier
            .clip(cardShape)
            .background(brush = headerBrush, shape = cardShape)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 18.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(avatarBrush)
                    .border(2.dp, colors.cardColor, CircleShape)
            ) {
                Text(
                    text = initials,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = colors.onAccent,
                    maxLines = 1
                )
            }

            Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = displayName,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (usernameText != null) {
                    Text(
                        text = usernameText,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 13.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Text(
                        text = connectionStatus.name.replace('_', ' '),
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                    .background(statusColor.copy(alpha = if (colors.isDark) 0.16f else 0.14f))
                    .border(1.dp, statusColor.copy(alpha = 0.35f), RoundedCornerShape(TeleVaultTheme.Radii.Pill))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = statusText,
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp,
                    color = colors.text,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun SettingsLocalCacheCard(
    cacheSizeBytes: Long,
    maxCacheSizeMb: Int,
    onSetMaxCacheMb: (Int) -> Unit,
    onClearCache: () -> Unit,
    cardBorder: BorderStroke?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val cardShape = remember { RoundedCornerShape(TeleVaultTheme.Radii.Card) }
    var sliderCacheMb by remember(maxCacheSizeMb) {
        mutableFloatStateOf(maxCacheSizeMb.toFloat().coerceIn(128f, 2048f))
    }
    val displayedLimitMb = sliderCacheMb.roundToInt().coerceIn(128, 2048)
    val cacheCapBytes = (displayedLimitMb.toLong() * 1024L * 1024L).coerceAtLeast(1L)
    val rawFraction = (cacheSizeBytes.toFloat() / cacheCapBytes.toFloat()).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = rawFraction,
        animationSpec = tween(durationMillis = 280),
        label = "cache_ring_progress"
    )
    val percentLabel = "${(rawFraction * 100f).roundToInt()}%"
    val formattedUsed = remember(cacheSizeBytes) { HashUtils.formatBytes(cacheSizeBytes) }

    Surface(
        shape = cardShape,
        color = colors.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
                ) {
                    Icon(
                        imageVector = Icons.Default.CleaningServices,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "Local Cache",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = colors.text,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(84.dp)
                ) {
                    val trackColor = colors.surfaceMuted
                    val arcColor = colors.accent
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokeWidthPx = 9.dp.toPx()
                        val inset = strokeWidthPx / 2f
                        val arcSize = androidx.compose.ui.geometry.Size(
                            width = (size.width - strokeWidthPx).coerceAtLeast(1f),
                            height = (size.height - strokeWidthPx).coerceAtLeast(1f)
                        )
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(inset, inset),
                            size = arcSize,
                            style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                        )
                        val sweep = (animatedFraction * 360f).coerceIn(0f, 360f)
                        if (sweep > 0.5f) {
                            drawArc(
                                color = arcColor,
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Text(
                        text = percentLabel,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = colors.text,
                        maxLines = 1
                    )
                }

                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "$formattedUsed / $displayedLimitMb MB",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = colors.text,
                        modifier = Modifier.testTag("local_cache_summary_text")
                    )
                    Text(
                        text = "Limit: $displayedLimitMb MB",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Slider(
                    value = sliderCacheMb,
                    onValueChange = { next ->
                        sliderCacheMb = next.coerceIn(128f, 2048f)
                    },
                    onValueChangeFinished = {
                        onSetMaxCacheMb(sliderCacheMb.roundToInt().coerceIn(128, 2048))
                    },
                    valueRange = 128f..2048f,
                    colors = SliderDefaults.colors(
                        thumbColor = colors.accent,
                        activeTrackColor = colors.accent,
                        inactiveTrackColor = colors.surfaceMuted
                    ),
                    modifier = Modifier.testTag("local_cache_slider")
                )
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp)
                ) {
                    Text(
                        text = "128 MB",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = colors.mutedText
                    )
                    Text(
                        text = "2 GB",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        color = colors.mutedText
                    )
                }
            }

            NeuPillButton(
                onClick = onClearCache,
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = 48.dp)
            ) {
                Text(
                    text = "Clear Non-Pinned Cache",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
            }
        }
    }
}

@Composable
private fun SettingsSimultaneousUploadsCard(
    selectedCount: Int,
    onSelectCount: (Int) -> Unit,
    cardBorder: BorderStroke?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val cardShape = remember { RoundedCornerShape(TeleVaultTheme.Radii.Card) }
    val trackShape = remember { RoundedCornerShape(14.dp) }
    val segmentShape = remember { RoundedCornerShape(10.dp) }

    Surface(
        shape = cardShape,
        color = colors.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "Simultaneous Uploads ($selectedCount)",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = colors.text
                )
                Text(
                    text = "Parallel workers for batch & folder uploads",
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    color = colors.mutedText
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(trackShape)
                    .background(colors.surfaceMuted)
                    .padding(4.dp)
            ) {
                (1..5).forEach { count ->
                    val selected = selectedCount == count
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .minimumInteractiveComponentSize()
                            .sizeIn(minHeight = 48.dp)
                            .clip(segmentShape)
                            .background(if (selected) colors.accent else Color.Transparent)
                            .clickable(role = Role.RadioButton) { onSelectCount(count) }
                            .semantics {
                                contentDescription = "$count simultaneous upload${if (count == 1) "" else "s"}${if (selected) ", selected" else ""}"
                            }
                            .testTag("concurrent_transfers_pill_$count")
                    ) {
                        Text(
                            text = count.toString(),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = if (selected) colors.onAccent else colors.text,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsInfoRow(label: String, value: String) {
    val colors = TeleVaultTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            text = label,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            color = colors.mutedText
        )
        Text(
            text = value,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            color = colors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SettingsAppearanceCard(
    selectedTheme: ThemePreference,
    onSelectTheme: (ThemePreference) -> Unit,
    cardBorder: BorderStroke?,
    modifier: Modifier = Modifier
) {
    val colors = TeleVaultTheme.colors
    val cardShape = remember { RoundedCornerShape(TeleVaultTheme.Radii.Card) }
    val systemIsDark = isSystemInDarkTheme()
    val themes = remember {
        listOf(
            ThemePreference.PURE_BLACK,
            ThemePreference.MIDNIGHT_DIM,
            ThemePreference.SOFT_LIGHT
        )
    }

    Surface(
        shape = cardShape,
        color = colors.cardColor,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
        border = cardBorder,
        modifier = modifier
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(colors.accent.copy(alpha = if (colors.isDark) 0.16f else 0.12f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Palette,
                        contentDescription = null,
                        tint = colors.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Appearance",
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp,
                        color = colors.text
                    )
                    Text(
                        text = selectedTheme.displayName,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 12.sp,
                        color = colors.mutedText
                    )
                }
            }

            // All three theme previews in a single row
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                themes.forEach { pref ->
                    ThemePreviewOptionCard(
                        preference = pref,
                        selected = selectedTheme == pref,
                        systemIsDark = systemIsDark,
                        onClick = { onSelectTheme(pref) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewOptionCard(
    preference: ThemePreference,
    selected: Boolean,
    systemIsDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeColors = TeleVaultTheme.colors
    val previewPalette = remember(preference, systemIsDark) {
        vaultPaletteFor(preference, systemIsDark)
    }
    val cardShape = remember { RoundedCornerShape(14.dp) }
    val previewShape = remember { RoundedCornerShape(10.dp) }
    val borderColor = if (selected) activeColors.accent else activeColors.mutedText.copy(alpha = 0.22f)
    val borderWidth = if (selected) 2.dp else 1.dp

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .clip(cardShape)
            .background(
                if (selected) activeColors.accent.copy(alpha = 0.12f)
                else activeColors.surfaceMuted.copy(alpha = if (activeColors.isFlat) 0.55f else 0.45f)
            )
            .border(width = borderWidth, color = borderColor, shape = cardShape)
            .clickable(role = Role.RadioButton, onClick = onClick)
            .semantics {
                contentDescription = "${preference.displayName} theme, ${if (selected) "selected" else "not selected"}"
            }
            .padding(7.dp)
            .testTag("theme_option_${preference.name.lowercase()}")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp)
                .clip(previewShape)
                .background(previewPalette.background)
                .border(
                    width = 1.dp,
                    color = previewPalette.mutedText.copy(alpha = 0.18f),
                    shape = previewShape
                )
        ) {
            Column(
                verticalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(previewPalette.text)
                    )
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(previewPalette.accent)
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(previewPalette.cardColor)
                        .padding(horizontal = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(previewPalette.photosColor)
                    )
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(previewPalette.videosColor)
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(previewPalette.mutedText.copy(alpha = 0.65f))
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                        .clip(CircleShape)
                        .background(previewPalette.bottomNavColor)
                        .padding(horizontal = 4.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(7.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(previewPalette.mutedText.copy(alpha = 0.45f))
                    )
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(previewPalette.accent)
                    )
                    Box(
                        modifier = Modifier
                            .width(7.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(previewPalette.activeNavColor)
                    )
                }
            }

            if (selected) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(3.dp)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(activeColors.accent)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        tint = activeColors.onAccent,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }

        Text(
            text = preference.displayName,
            fontFamily = RobotoBoldFontFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 11.5.sp,
            color = if (selected) activeColors.accent else activeColors.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Preview(showBackground = true)
@Composable
fun DriveScreenPreview() {
    val now = System.currentTimeMillis()
    val sampleFolders = listOf(VirtualFolderEntity("f1", "Taxes & Legal", createdAt = now))
    val sampleFiles = listOf(
        CloudFileEntity("d1", -1001L, 10L, 10, null, "Contract_Signed_2026.pdf", "application/pdf", 2_450_000L, "h1", now, isOfflinePinned = true)
    )
    TeleVaultTheme {
        FilesScreen(
            allFiles = sampleFiles,
            folders = sampleFolders,
            pendingUploads = emptyList(),
            onSwitchToPhotos = {},
            onOpenAlbums = {},
            onOpenVideos = {},
            onOpenSettings = {},
            onOpenUploadSheet = {},
            onUploadDocuments = { _, _ -> },
            onCreateFolder = { _, _ -> },
            onDeleteFolder = {},
            onOpenViewer = {},
            onDownloadOffline = {},
            onShareFile = {},
            onRenameFile = { _, _ -> },
            onMoveFiles = { _, _ -> },
            onDeleteFiles = {}
        )
    }
}
