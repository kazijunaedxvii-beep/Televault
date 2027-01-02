package com.example

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.core.display.DisplayRefreshRateOptimizer
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.gallery.AddToFolderHelper
import com.example.gallery.AlbumDetailRoute
import com.example.gallery.AlbumDetailScreen
import com.example.gallery.AlbumsRoute
import com.example.gallery.AlbumsScreen
import com.example.gallery.AnalyticsRoute
import com.example.gallery.AnalyticsScreen
import com.example.gallery.AutoBackupScreen
import com.example.gallery.BackupDashboardRoute
import com.example.gallery.ChannelsScreen
import com.example.gallery.FirstScanScreen
import com.example.gallery.CloudCategoryFilesScreen
import com.example.gallery.CloudCategoryRoute
import com.example.gallery.DefaultMediaComparator
import com.example.gallery.DeviceMediaViewerRoute
import com.example.gallery.DeviceMediaViewerScreen
import com.example.gallery.DocumentScannerRoute
import com.example.gallery.DocumentScannerScreen
import com.example.gallery.DuplicatesRoute
import com.example.gallery.CloudDuplicatesScreen
import com.example.gallery.FileSortOption
import com.example.gallery.FilesRoute
import com.example.gallery.FilesScreen
import com.example.gallery.HomeRoute
import com.example.gallery.HomeScreen
import com.example.gallery.HomeStorageCategory
import com.example.audio.FloatingMusicMiniPlayerBar
import com.example.audio.MiniPlayerVisibilityTracker
import com.example.audio.RestoredMusicPlayerScreen
import com.example.audio.configureAppCheck
import com.example.core.util.CloudFileClassifier
import com.example.gallery.MediaViewerRoute
import com.example.gallery.MediaViewerScreen
import com.example.gallery.MusicPlayerRoute
import com.example.gallery.OfflineManagerRoute
import com.example.gallery.OfflineManagerScreen
import com.example.gallery.PhotosRoute
import com.example.gallery.PhotosScreen
import com.example.gallery.PrivateVaultRoute
import com.example.gallery.PrivateVaultScreen
import com.example.gallery.RecycleBinRoute
import com.example.gallery.RecycleBinScreen
import com.example.gallery.SearchRoute
import com.example.gallery.SettingsRoute
import com.example.gallery.TakeoutImportRoute
import com.example.gallery.SettingsScreen
import com.example.gallery.ShareOptionsBottomSheet
import com.example.gallery.SmartSearchScreen
import com.example.gallery.TelegramAuthScreen
import com.example.gallery.TransfersQueueScreen
import com.example.gallery.TransfersRoute
import com.example.gallery.TransfersScreen
import com.example.gallery.UploadQueueBottomSheet
import com.example.gallery.VaultViewModel
import com.example.gallery.VideosRoute
import com.example.gallery.VideosScreen
import com.example.gallery.ViewerScope
import com.example.telegram.TelegramAuthState
import com.example.ui.theme.LocalAnimationsEnabled
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultBrandColors
import com.example.sync.FirstScanUiState
import com.example.ui.theme.TeleVaultMotion
import androidx.compose.foundation.isSystemInDarkTheme
import com.example.ui.theme.TeleVaultTheme
import com.example.ui.theme.ThemePreference
import com.example.ui.theme.VaultBackdrop
import com.example.ui.theme.isDarkResolved
import com.example.core.prefs.AppSettingsRepository
import com.example.ui.theme.vaultPaletteFor
import com.example.ui.transfer.LocalTransferOriginTracker
import com.example.ui.transfer.PaperPlaneTransferOverlay
import com.example.ui.transfer.SharedFileConfirmBottomSheet
import com.example.ui.transfer.TransferLaunchEvent
import com.example.ui.transfer.TransferOriginTracker
import androidx.compose.ui.platform.LocalContext
import com.example.player.PlayerActivity
import com.example.viewer.LocalTeleVaultPipController
import com.example.viewer.TeleVaultPhotoViewerRouteHost
import com.example.viewer.TeleVaultPipController
import com.example.viewer.TeleVaultVideoPlayerRouteHost
import com.example.viewer.UnifiedMediaEntityMapper
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.flowOf

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    private val pipController = TeleVaultPipController()
    private val vaultViewModel: VaultViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        val persistedTheme = AppSettingsRepository.readPersistedThemeSync(this)
        val systemNightNow = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val initialPalette = vaultPaletteFor(persistedTheme, systemNightNow)
        val initialDark = initialPalette.isDark
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(initialPalette.background.toArgb()))
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        installSplashScreen()
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = if (initialDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            },
            navigationBarStyle = if (initialDark) {
                SystemBarStyle.dark(AndroidColor.TRANSPARENT)
            } else {
                SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
            }
        )
        DisplayRefreshRateOptimizer.applyHighRefreshRate(this)
        if (savedInstanceState == null) {
            vaultViewModel.handleIncomingShareIntent(intent)
        }
        setContent {
            val viewModel: VaultViewModel = vaultViewModel
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            val systemIsDark = isSystemInDarkTheme()
            var hasHydratedTheme by remember { mutableStateOf(false) }
            LaunchedEffect(settings.themePreference) {
                hasHydratedTheme = true
            }
            val effectiveThemePref = if (hasHydratedTheme) settings.themePreference else persistedTheme
            val resolvedPalette = vaultPaletteFor(effectiveThemePref, systemIsDark)
            val originTracker = remember { TransferOriginTracker() }

            LaunchedEffect(Unit) {
                viewModel.migrateLegacyThemeIfNeeded()
            }

            DisposableEffect(Unit) {
                val disposeRefreshRate = DisplayRefreshRateOptimizer.registerRefreshRateListener(this@MainActivity)
                onDispose { disposeRefreshRate() }
            }

            DisposableEffect(resolvedPalette) {
                val useDarkBars = resolvedPalette.isDark
                val bgArgb = resolvedPalette.background.toArgb()
                this@MainActivity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bgArgb))
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                    this@MainActivity.window.isNavigationBarContrastEnforced = false
                }
                enableEdgeToEdge(
                    statusBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (useDarkBars) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            CompositionLocalProvider(
                LocalTeleVaultPipController provides pipController,
                LocalTransferOriginTracker provides originTracker
            ) {
                TeleVaultTheme(themePreference = effectiveThemePref) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        VaultBackdrop {
                            TeleVaultRoot(viewModel = viewModel)
                        }
                    }
                }
            }
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (pipController.canAutoEnterPip()) {
            pipController.onRequestEnterPip()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        pipController.updatePipMode(isInPictureInPictureMode)
    }

    override fun onResume() {
        super.onResume()
        DisplayRefreshRateOptimizer.applyHighRefreshRate(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        vaultViewModel.handleIncomingShareIntent(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            DisplayRefreshRateOptimizer.applyHighRefreshRate(this)
        }
    }
}

private const val SOFT_CLOUD_QUOTA_BYTES = 15L * 1024L * 1024L * 1024L
private const val NAV_TRANSITION_MS = 190
private const val NAV_POP_MS = 175

private fun computeStorageSummary(files: List<CloudFileEntity>): Triple<Long, Int, String> {
    val totalBytes = files.sumOf { it.fileSize }
    val percent = if (totalBytes <= 0L) 0
    else ((totalBytes * 100L) / SOFT_CLOUD_QUOTA_BYTES).toInt().coerceIn(1, 100)
    val detail = "${HashUtils.formatBytes(totalBytes)} • ${files.size} items"
    return Triple(totalBytes, percent, detail)
}

@Composable
fun TeleVaultRoot(viewModel: VaultViewModel) {
    // Only collect lightweight root auth/settings flows here so destination updates and audio ticks
    // never fan out recompositions across the entire app shell.
    val authState by viewModel.authState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val switchChannelRequested by viewModel.switchChannelRequested.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onAppForegrounded()
                Lifecycle.Event.ON_STOP -> viewModel.onAppBackgrounded()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        viewModel.snackbarEvents.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val rootContext = LocalContext.current

    Box(modifier = Modifier.fillMaxSize()) {
        when (val currentAuth = authState) {
            is TelegramAuthState.Ready -> {
                val selectedChannelId = settings.selectedChannelId

                if (selectedChannelId == null || switchChannelRequested) {
                    val channelsUiState by viewModel.channelsUiState.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) {
                        if (!channelsUiState.hasLoaded && !channelsUiState.isLoading) {
                            viewModel.refreshChannels()
                        }
                    }
                    ChannelsScreen(
                        state = channelsUiState,
                        canCancel = selectedChannelId != null && switchChannelRequested,
                        onRetry = viewModel::refreshChannels,
                        onSelectChannel = viewModel::selectChannel,
                        onCancel = viewModel::cancelSwitchChannel
                    )
                } else {
                    val channelScanEntity by remember(selectedChannelId) {
                        viewModel.observeChannelScanState(selectedChannelId)
                    }.collectAsStateWithLifecycle(initialValue = null)

                    val isSelectedChannelScanCompleted =
                        channelScanEntity?.isCompleted == true ||
                            AppSettingsRepository.isChannelScanCompletedSync(rootContext, selectedChannelId)

                    if (!isSelectedChannelScanCompleted) {
                        val liveScanState by viewModel.firstScanState.collectAsStateWithLifecycle()
                        LaunchedEffect(selectedChannelId) {
                            viewModel.startOrResumeInitialScan(selectedChannelId)
                        }
                        val displayScanState = liveScanState?.takeIf { it.channelId == selectedChannelId }
                            ?: channelScanEntity?.let { entity ->
                                FirstScanUiState.fromEntity(
                                    entity = entity,
                                    isScanning = entity.lastError == null,
                                    errorMessage = entity.lastError
                                )
                            }
                            ?: FirstScanUiState(
                                channelId = selectedChannelId,
                                isScanning = true
                            )
                        FirstScanScreen(
                            state = displayScanState,
                            onRetry = viewModel::retryInitialScan
                        )
                    } else {
                    val navController = rememberNavController()
                    var showUploadSheet by rememberSaveable { mutableStateOf(false) }
                    var shareTargetFile by remember { mutableStateOf<CloudFileEntity?>(null) }
                    var isHomeBottomNavVisible by remember { mutableStateOf(true) }
                    val isDarkTheme = settings.themePreference.isDarkResolved()

                    LaunchedEffect(Unit) {
                        viewModel.prewarmAudioController()
                    }

                    val navigateTopLevel: (Any) -> Unit = { targetRoute ->
                        navController.navigate(targetRoute) {
                            popUpTo(navController.graph.findStartDestination().id) {
                                saveState = true
                            }
                            launchSingleTop = true
                            restoreState = true
                        }
                    }

                    val appContext = LocalContext.current

                    fun openMediaViewer(
                        id: String,
                        scope: ViewerScope,
                        albumId: String? = null,
                        folderId: String? = null,
                        sortOption: FileSortOption? = null,
                        initialPage: Int = 0
                    ) {
                        val candidate = viewModel.allFiles.value.find { it.internalId == id }
                            ?: viewModel.vaultFiles.value.find { it.internalId == id }
                        if (scope != ViewerScope.VAULT && candidate != null && candidate.isAudio && !candidate.isVaultLocked) {
                            val audioQueue = viewModel.allFiles.value
                                .filter { it.isAudio && !it.isVaultLocked }
                                .ifEmpty { listOf(candidate) }
                            viewModel.playAudioTrack(candidate, audioQueue)
                            navController.navigate(MusicPlayerRoute(openNowPlaying = true)) {
                                launchSingleTop = true
                            }
                            return
                        }
                        if (candidate != null && candidate.isVideo) {
                            PlayerActivity.launchCloudVideo(
                                context = appContext,
                                internalId = candidate.internalId,
                                title = candidate.originalFilename,
                                mimeType = candidate.mimeType,
                                isVault = (scope == ViewerScope.VAULT || candidate.isVaultLocked)
                            )
                            return
                        }
                        val targetRoute = MediaViewerRoute(
                            internalId = id,
                            scope = scope.name,
                            albumId = albumId,
                            folderId = folderId,
                            sortOption = sortOption?.name,
                            initialPage = initialPage
                        )
                        navController.navigate(targetRoute) {
                            launchSingleTop = true
                        }
                    }

                    val animationsEnabled = LocalAnimationsEnabled.current
                    Box(modifier = Modifier.fillMaxSize()) {
                        NavHost(
                            navController = navController,
                            startDestination = HomeRoute,
                            enterTransition = {
                                if (!animationsEnabled) {
                                    EnterTransition.None
                                } else if (targetState.destination.hasRoute<DeviceMediaViewerRoute>() ||
                                    targetState.destination.hasRoute<MediaViewerRoute>()
                                ) {
                                    fadeIn(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.FolderFadeMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    )
                                } else {
                                    fadeIn(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.FolderFadeMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    ) + slideInHorizontally(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.FolderSlideMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        ),
                                        initialOffsetX = { fullWidth -> fullWidth }
                                    )
                                }
                            },
                            exitTransition = {
                                if (!animationsEnabled) {
                                    ExitTransition.None
                                } else if (targetState.destination.hasRoute<DeviceMediaViewerRoute>() ||
                                    targetState.destination.hasRoute<MediaViewerRoute>()
                                ) {
                                    fadeOut(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.FolderFadeMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    )
                                } else {
                                    fadeOut(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.FolderFadeMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    )
                                }
                            },
                            popEnterTransition = {
                                if (!animationsEnabled) {
                                    EnterTransition.None
                                } else {
                                    fadeIn(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.BackSlideOutMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    )
                                }
                            },
                            popExitTransition = {
                                if (!animationsEnabled) {
                                    ExitTransition.None
                                } else if (initialState.destination.hasRoute<DeviceMediaViewerRoute>() ||
                                    initialState.destination.hasRoute<MediaViewerRoute>()
                                ) {
                                    fadeOut(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.BackSlideOutMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    )
                                } else {
                                    fadeOut(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.BackSlideOutMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        )
                                    ) + slideOutHorizontally(
                                        animationSpec = tween(
                                            durationMillis = TeleVaultMotion.BackSlideOutMs,
                                            easing = TeleVaultMotion.DefaultEasing
                                        ),
                                        targetOffsetX = { fullWidth -> fullWidth }
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable<HomeRoute> {
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val albums by viewModel.albums.collectAsStateWithLifecycle()
                                val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                                val syncState by viewModel.syncState.collectAsStateWithLifecycle()
                                val newGalleryItemKeys by viewModel.newGalleryItemKeys.collectAsStateWithLifecycle()
                                val audioListStatus by viewModel.audioListStatus.collectAsStateWithLifecycle()
                                val audioTrackMetaMap by viewModel.audioTrackMetaMap.collectAsStateWithLifecycle()
                                val deviceMediaItems by viewModel.deviceMediaItems.collectAsStateWithLifecycle()
                                val deviceMediaAlbums by viewModel.deviceMediaAlbums.collectAsStateWithLifecycle()
                                val galleryPermissionState by viewModel.galleryPermissionState.collectAsStateWithLifecycle()
                                val isDeviceMediaLoading by viewModel.isDeviceMediaLoading.collectAsStateWithLifecycle()
                                val unifiedGalleryItems by viewModel.unifiedGalleryItems.collectAsStateWithLifecycle()
                                val unifiedGalleryTimeline by viewModel.unifiedGalleryTimeline.collectAsStateWithLifecycle()
                                val galleryBackupOverlays by viewModel.galleryBackupOverlays.collectAsStateWithLifecycle()
                                val vaultFiles by viewModel.vaultFiles.collectAsStateWithLifecycle()
                                val isVaultUnlocked by viewModel.isVaultUnlocked.collectAsStateWithLifecycle()
                                val backupFolders by viewModel.backupFolders.collectAsStateWithLifecycle()
                                val revokedFolderUris by viewModel.revokedFolderUris.collectAsStateWithLifecycle()
                                val trackedBackupFiles by viewModel.trackedBackupFiles.collectAsStateWithLifecycle()
                                val backupScanProgress by viewModel.backupScanProgress.collectAsStateWithLifecycle()
                                val freeSpaceSummary by viewModel.freeSpaceSummary.collectAsStateWithLifecycle()
                                val duplicateScanState by viewModel.deviceDuplicateScanState.collectAsStateWithLifecycle()
                                val profilePhotoPath by viewModel.profilePhotoPath.collectAsStateWithLifecycle()

                                HomeScreen(
                                    allFiles = allFiles,
                                    folders = folders,
                                    pendingUploads = pendingUploads,
                                    user = currentAuth.user,
                                    profilePhotoPath = profilePhotoPath,
                                    selectedChannelTitle = settings.selectedChannelTitle,
                                    isDarkTheme = isDarkTheme,
                                    isInitialSyncing = syncState.isSyncing,
                                    onToggleTheme = {
                                        viewModel.setThemePreference(
                                            if (isDarkTheme) ThemePreference.SOFT_LIGHT else ThemePreference.PURE_BLACK
                                        )
                                    },
                                    onOpenViewer = { id ->
                                        openMediaViewer(id, ViewerScope.DRIVE)
                                    },
                                    onOpenCloudPhotoViewer = { id ->
                                        openMediaViewer(id, ViewerScope.PHOTOS)
                                    },
                                    onDownloadFile = { id ->
                                        viewModel.downloadFile(id, pinOffline = true)
                                    },
                                    onDownloadFilesOffline = { ids ->
                                        viewModel.downloadFiles(ids, pinOffline = true)
                                    },
                                    onShareFile = { file -> shareTargetFile = file },
                                    onShareMultiple = viewModel::shareMultipleFiles,
                                    onRenameFile = viewModel::renameFile,
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onBackupLocalFile = viewModel::backupLocalFile,
                                    onDeleteFile = { id -> viewModel.deleteFiles(listOf(id)) },
                                    onDeleteFiles = viewModel::deleteFiles,
                                    onMoveFiles = viewModel::moveFilesToFolder,
                                    onUploadUris = { uris -> viewModel.uploadUris(uris) },
                                    onUploadFolder = { uri -> viewModel.uploadFolderTree(uri) },
                                    onCreateFolder = { name -> viewModel.createFolder(name, null) },
                                    onOpenMyFiles = {
                                        navController.navigate(FilesRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenVault = { navController.navigate(PrivateVaultRoute) },
                                    onOpenTrash = { navController.navigate(RecycleBinRoute) },
                                    onOpenSettings = { navController.navigate(SettingsRoute) },
                                    onOpenBackupDashboard = { navController.navigate(BackupDashboardRoute) },
                                    onOpenTransfers = { navController.navigate(TransfersRoute) },
                                    onOpenMusicPlayer = {
                                        navController.navigate(MusicPlayerRoute(openNowPlaying = false)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenNowPlaying = {
                                        navController.navigate(MusicPlayerRoute(openNowPlaying = true)) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onBottomNavVisibleChanged = { visible ->
                                        isHomeBottomNavVisible = visible
                                    },
                                    onSwitchChannel = viewModel::requestSwitchChannel,
                                    onOpenSearch = {
                                        navController.navigate(SearchRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onOpenUploadSheet = { showUploadSheet = true },
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    onRequestThumbWithPriority = viewModel::ensureThumbnail,
                                    onCancelLookaheadCloudThumbs = viewModel::cancelLookaheadThumbnails,
                                    onCancelCloudThumb = viewModel::cancelThumbnail,
                                    onRetainCloudThumbKeys = viewModel::retainOnlyThumbnailKeys,
                                    onGalleryScrollingChanged = viewModel::setGalleryScrolling,
                                    onGallerySelectionModeChanged = viewModel::setGallerySelectionActive,
                                    thumbnailReadyEvents = viewModel.thumbnailReadyEvents,
                                    peekReadyThumbnailPath = viewModel::peekReadyThumbnailPath,
                                    peekMicroThumbnailBytes = viewModel::peekMicroThumbnailBytes,
                                    isThumbnailPermanentlyMissing = viewModel::isThumbnailPermanentlyMissing,
                                    audioListStatus = audioListStatus,
                                    audioTrackMetaMap = audioTrackMetaMap,
                                    onPlayAudioTrack = viewModel::playAudioTrack,
                                    onPrefetchAudioMetadata = viewModel::prefetchAudioMetadata,
                                    deviceMediaItems = deviceMediaItems,
                                    deviceAlbums = deviceMediaAlbums,
                                    galleryPermissionState = galleryPermissionState,
                                    isDeviceMediaLoading = isDeviceMediaLoading,
                                    cloudAlbums = albums,
                                    unifiedGalleryItems = unifiedGalleryItems,
                                    unifiedGalleryTimeline = unifiedGalleryTimeline,
                                    galleryBackupOverlays = galleryBackupOverlays,
                                    uploadProgressFlow = viewModel.uploadProgress,
                                    syncState = syncState,
                                    autoBackupEnabled = settings.autoBackupEnabled,
                                    backupPaused = settings.backupPaused,
                                    onRefreshGallery = viewModel::refreshDeviceGallery,
                                    onOpenDeviceViewer = { item, bucketName ->
                                        if (item.isVideo) {
                                            PlayerActivity.launchLocalVideo(
                                                context = appContext,
                                                uriString = item.contentUriString,
                                                title = item.displayName,
                                                mimeType = item.mimeType
                                            )
                                        } else {
                                            navController.navigate(
                                                DeviceMediaViewerRoute(item.uniqueKey, bucketName)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    onOpenCloudAlbum = { albumId ->
                                        navController.navigate(AlbumDetailRoute(albumId))
                                    },
                                    onCreateCloudAlbum = { name -> viewModel.createAlbum(name) },
                                    onDeleteCloudAlbum = viewModel::deleteAlbum,
                                    onShareDeviceItems = viewModel::shareDeviceMediaUris,
                                    onShareUnifiedItems = viewModel::shareUnifiedGalleryItems,
                                    onDownloadSelectedGalleryItems = viewModel::downloadSelectedGalleryItems,
                                    onOptimisticallyDeleteDeviceItems = viewModel::optimisticallyDeleteDeviceMedia,
                                    onRollbackDeletedDeviceItems = viewModel::rollbackDeletedDeviceMedia,
                                    onOptimisticallyHideCloudFiles = viewModel::optimisticallyHideCloudFiles,
                                    onRollbackHiddenCloudFiles = viewModel::rollbackHiddenCloudFiles,
                                    onReportBrokenDeviceUri = viewModel::reportBrokenDeviceMediaUri,
                                    onSyncCloudNow = viewModel::syncChannelHistory,
                                    newGalleryItemKeys = newGalleryItemKeys,
                                    onRetryGallerySync = viewModel::retryGallerySync,
                                    onNotifyUser = viewModel::emitGalleryMessage,
                                    onAddItemsToFolder = viewModel::addGalleryItemsToFolder,
                                    onCreateFolderAndAddItems = viewModel::createFolderAndAddGalleryItems,
                                    settings = settings,
                                    vaultFilesCount = vaultFiles.size,
                                    isVaultUnlocked = isVaultUnlocked,
                                    backupFolders = backupFolders,
                                    revokedFolderUris = revokedFolderUris,
                                    trackedBackupFiles = trackedBackupFiles,
                                    backupScanProgress = backupScanProgress,
                                    freeSpaceSummary = freeSpaceSummary,
                                    onOpenStorage = { navController.navigate(AnalyticsRoute) },
                                    onOpenStorageCategory = { category ->
                                        navController.navigate(CloudCategoryRoute(category.name))
                                    },
                                    duplicateScanState = duplicateScanState,
                                    onOpenDuplicates = {
                                        viewModel.startDeviceDuplicateScan(force = false)
                                        navController.navigate(DuplicatesRoute)
                                    },
                                    onSetAutoBackup = viewModel::setAutoBackup,
                                    onToggleMediaBucket = viewModel::toggleMediaBucketSelection,
                                    onAddBackupFolder = viewModel::addBackupFolder,
                                    onRemoveBackupFolder = viewModel::removeBackupFolder,
                                    onFreeSpaceMediaStoreDeleted = viewModel::onMediaStoreFreeSpaceCompleted,
                                    onFreeSpaceSafDelete = viewModel::executeSafFreeSpaceCleanup,
                                    onSetPhotoGridColumns = viewModel::setPhotoGridColumns
                                )
                            }

                            composable<PhotosRoute> {
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                val images by viewModel.images.collectAsStateWithLifecycle()
                                val recentlyViewedFiles by viewModel.recentlyViewedFiles.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val albums by viewModel.albums.collectAsStateWithLifecycle()
                                val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                                val syncState by viewModel.syncState.collectAsStateWithLifecycle()
                                val backupFolders by viewModel.backupFolders.collectAsStateWithLifecycle()
                                val trackedBackupFiles by viewModel.trackedBackupFiles.collectAsStateWithLifecycle()
                                val revokedFolderUris by viewModel.revokedFolderUris.collectAsStateWithLifecycle()
                                val backupScanProgress by viewModel.backupScanProgress.collectAsStateWithLifecycle()
                                val deviceMediaItems by viewModel.deviceMediaItems.collectAsStateWithLifecycle()
                                val deviceMediaAlbums by viewModel.deviceMediaAlbums.collectAsStateWithLifecycle()
                                val galleryPermissionState by viewModel.galleryPermissionState.collectAsStateWithLifecycle()
                                val isDeviceMediaLoading by viewModel.isDeviceMediaLoading.collectAsStateWithLifecycle()
                                val unifiedGalleryItems by viewModel.unifiedGalleryItems.collectAsStateWithLifecycle()
                                val unifiedGalleryTimeline by viewModel.unifiedGalleryTimeline.collectAsStateWithLifecycle()
                                val galleryBackupOverlays by viewModel.galleryBackupOverlays.collectAsStateWithLifecycle()
                                val (_, storagePercent, storageDetail) = remember(allFiles) { computeStorageSummary(allFiles) }
                                val photosFolderCounts = remember(folders, allFiles) {
                                    AddToFolderHelper.computeFolderItemCounts(folders, allFiles)
                                }

                                PhotosScreen(
                                    photos = images,
                                    recentlyViewed = recentlyViewedFiles,
                                    folders = folders,
                                    albums = albums,
                                    pendingUploads = pendingUploads,
                                    syncState = syncState,
                                    backupFolders = backupFolders,
                                    trackedBackupFiles = trackedBackupFiles,
                                    revokedFolderUris = revokedFolderUris,
                                    backupScanProgress = backupScanProgress,
                                    autoBackupEnabled = settings.autoBackupEnabled,
                                    backupPaused = settings.backupPaused,
                                    gridColumns = settings.photoGridColumns,
                                    storageUsedPercent = storagePercent,
                                    storageDetailLabel = storageDetail,
                                    onCycleGridColumns = {
                                        val next = if (settings.photoGridColumns >= 5) 2 else settings.photoGridColumns + 1
                                        viewModel.setPhotoGridColumns(next)
                                    },
                                    onSetGridColumns = viewModel::setPhotoGridColumns,
                                    onSyncNow = viewModel::syncChannelHistory,
                                    onSelectPhotoFolder = viewModel::addBackupFolder,
                                    onOpenBackupDashboard = { navigateTopLevel(BackupDashboardRoute) },
                                    onSwitchToDrive = { navigateTopLevel(FilesRoute) },
                                    onOpenAlbums = { navController.navigate(AlbumsRoute) },
                                    onOpenVideos = { navController.navigate(VideosRoute) },
                                    onOpenSettings = { navigateTopLevel(SettingsRoute) },
                                    onOpenUploadSheet = { showUploadSheet = true },
                                    onOpenSearch = {
                                        navController.navigate(SearchRoute) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onUploadMedia = { uris -> viewModel.uploadUris(uris) },
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    onRequestThumbWithPriority = viewModel::ensureThumbnail,
                                    onCancelLookaheadCloudThumbs = viewModel::cancelLookaheadThumbnails,
                                    onCancelCloudThumb = viewModel::cancelThumbnail,
                                    onRetainCloudThumbKeys = viewModel::retainOnlyThumbnailKeys,
                                    onGalleryScrollingChanged = viewModel::setGalleryScrolling,
                                    onGallerySelectionModeChanged = viewModel::setGallerySelectionActive,
                                    thumbnailReadyEvents = viewModel.thumbnailReadyEvents,
                                    peekReadyThumbnailPath = viewModel::peekReadyThumbnailPath,
                                    peekMicroThumbnailBytes = viewModel::peekMicroThumbnailBytes,
                                    isThumbnailPermanentlyMissing = viewModel::isThumbnailPermanentlyMissing,
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.PHOTOS) },
                                    onMoveFiles = viewModel::moveFilesToFolder,
                                    onCopyFiles = viewModel::copyFilesToFolder,
                                    onCreateFolder = { name -> viewModel.createFolder(name, null) },
                                    onAssignAlbum = viewModel::assignFilesToAlbum,
                                    onCreateAlbumAndAssign = { name, ids -> viewModel.createAlbum(name, ids) },
                                    onDownloadOffline = { ids -> viewModel.downloadFiles(ids, pinOffline = true) },
                                    onShareMultiple = viewModel::shareMultipleFiles,
                                    onMoveToVault = { ids -> viewModel.moveFilesToVault(ids, true) },
                                    onDeleteFiles = viewModel::deleteFiles,
                                    deviceMediaItems = deviceMediaItems,
                                    deviceAlbums = deviceMediaAlbums,
                                    galleryPermissionState = galleryPermissionState,
                                    isDeviceMediaLoading = isDeviceMediaLoading,
                                    unifiedGalleryItems = unifiedGalleryItems,
                                    unifiedGalleryTimeline = unifiedGalleryTimeline,
                                    galleryBackupOverlays = galleryBackupOverlays,
                                    uploadProgressFlow = viewModel.uploadProgress,
                                    onRefreshGallery = viewModel::refreshDeviceGallery,
                                    onOpenDeviceViewer = { item, bucketName ->
                                        if (item.isVideo) {
                                            PlayerActivity.launchLocalVideo(
                                                context = appContext,
                                                uriString = item.contentUriString,
                                                title = item.displayName,
                                                mimeType = item.mimeType
                                            )
                                        } else {
                                            navController.navigate(
                                                DeviceMediaViewerRoute(item.uniqueKey, bucketName)
                                            ) {
                                                launchSingleTop = true
                                            }
                                        }
                                    },
                                    onOpenCloudAlbum = { albumId -> navController.navigate(AlbumDetailRoute(albumId)) },
                                    onCreateCloudAlbum = { name -> viewModel.createAlbum(name) },
                                    onDeleteCloudAlbum = viewModel::deleteAlbum,
                                    onShareDeviceItems = viewModel::shareDeviceMediaUris,
                                    onShareUnifiedItems = viewModel::shareUnifiedGalleryItems,
                                    onOptimisticallyDeleteDeviceItems = viewModel::optimisticallyDeleteDeviceMedia,
                                    onRollbackDeletedDeviceItems = viewModel::rollbackDeletedDeviceMedia,
                                    onOptimisticallyHideCloudFiles = viewModel::optimisticallyHideCloudFiles,
                                    onRollbackHiddenCloudFiles = viewModel::rollbackHiddenCloudFiles,
                                    onReportBrokenDeviceUri = viewModel::reportBrokenDeviceMediaUri,
                                    onNotifyUser = viewModel::emitGalleryMessage,
                                    folderItemCounts = photosFolderCounts,
                                    onAddItemsToFolder = viewModel::addGalleryItemsToFolder,
                                    onCreateFolderAndAddItems = viewModel::createFolderAndAddGalleryItems,
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable<AlbumsRoute> {
                                val albums by viewModel.albums.collectAsStateWithLifecycle()
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                AlbumsScreen(
                                    albums = albums,
                                    allFiles = allFiles,
                                    onBack = { navController.popBackStack() },
                                    onCreateAlbum = { name -> viewModel.createAlbum(name) },
                                    onDeleteAlbum = viewModel::deleteAlbum,
                                    onOpenAlbum = { albumId -> navController.navigate(AlbumDetailRoute(albumId)) }
                                )
                            }

                            composable<AlbumDetailRoute> { entry ->
                                val route = entry.toRoute<AlbumDetailRoute>()
                                val albums by viewModel.albums.collectAsStateWithLifecycle()
                                val album = albums.find { it.albumId == route.albumId }
                                val albumFiles by viewModel.observeAlbumFiles(route.albumId)
                                    .collectAsStateWithLifecycle(initialValue = emptyList())
                                AlbumDetailScreen(
                                    album = album,
                                    files = albumFiles,
                                    onBack = { navController.popBackStack() },
                                    onUploadToAlbum = { uris -> viewModel.uploadUris(uris, albumId = route.albumId) },
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    onOpenViewer = { id ->
                                        openMediaViewer(id, ViewerScope.ALBUM, albumId = route.albumId)
                                    }
                                )
                            }

                            composable<VideosRoute> {
                                val videos by viewModel.videos.collectAsStateWithLifecycle()
                                val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val backupFolders by viewModel.backupFolders.collectAsStateWithLifecycle()
                                val trackedBackupFiles by viewModel.trackedBackupFiles.collectAsStateWithLifecycle()
                                val revokedFolderUris by viewModel.revokedFolderUris.collectAsStateWithLifecycle()
                                val backupScanProgress by viewModel.backupScanProgress.collectAsStateWithLifecycle()

                                VideosScreen(
                                    videos = videos,
                                    pendingUploads = pendingUploads,
                                    settings = settings,
                                    folders = folders,
                                    backupFolders = backupFolders,
                                    trackedFiles = trackedBackupFiles,
                                    revokedFolderUris = revokedFolderUris,
                                    scanProgress = backupScanProgress,
                                    onBack = { navController.popBackStack() },
                                    onUploadVideos = { uris -> viewModel.uploadUris(uris) },
                                    onOpenUploadSheet = { showUploadSheet = true },
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.VIDEOS) },
                                    onToggleOffline = viewModel::toggleOfflinePin,
                                    onDownloadOffline = { ids -> ids.forEach { viewModel.downloadFile(it, true) } },
                                    onMoveFiles = viewModel::moveFilesToFolder,
                                    onDeleteFiles = viewModel::deleteFiles,
                                    onCreateFolder = { name -> viewModel.createFolder(name, null) },
                                    onSetAutoVideoBackup = viewModel::setAutoVideoBackup,
                                    onPauseBackup = viewModel::pauseBackup,
                                    onResumeBackup = viewModel::resumeBackup,
                                    onSelectVideoFolder = viewModel::addBackupFolder,
                                    onSyncNow = viewModel::runBackupNow,
                                    onRetryUpload = viewModel::retryUpload,
                                    onRetryFailed = viewModel::retryFailedBackups
                                )
                            }

                            composable<FilesRoute> {
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                                val syncState by viewModel.syncState.collectAsStateWithLifecycle()
                                val deviceMediaItems by viewModel.deviceMediaItems.collectAsStateWithLifecycle()
                                val bulkTransferState by viewModel.bulkFolderTransferState.collectAsStateWithLifecycle()
                                val (_, storagePercent, storageDetail) = remember(allFiles) { computeStorageSummary(allFiles) }

                                FilesScreen(
                                    allFiles = allFiles,
                                    folders = folders,
                                    pendingUploads = pendingUploads,
                                    uploadProgressFlow = viewModel.uploadProgress,
                                    syncState = syncState,
                                    onRetrySync = viewModel::retryGallerySync,
                                    isGridView = settings.driveGridView,
                                    storageUsedPercent = storagePercent,
                                    storageDetailLabel = storageDetail,
                                    onToggleGridView = { viewModel.setDriveGridView(!settings.driveGridView) },
                                    onBack = {
                                        if (!navController.popBackStack()) {
                                            navigateTopLevel(HomeRoute)
                                        }
                                    },
                                    onSwitchToPhotos = { navigateTopLevel(HomeRoute) },
                                    onOpenAlbums = { navController.navigate(AlbumsRoute) },
                                    onOpenVideos = { navController.navigate(VideosRoute) },
                                    onOpenSettings = { navigateTopLevel(SettingsRoute) },
                                    onOpenScanner = { navController.navigate(DocumentScannerRoute) },
                                    onOpenDuplicates = { navController.navigate(DuplicatesRoute) },
                                    onOpenBackupDashboard = { navController.navigate(BackupDashboardRoute) },
                                    onOpenTransfers = { navController.navigate(TransfersRoute) },
                                    onOpenUploadSheet = { showUploadSheet = true },
                                    onUploadDocuments = { uris, folderId ->
                                        viewModel.uploadUris(uris, folderId = folderId)
                                    },
                                    onUploadFolder = { uri, folderId ->
                                        viewModel.uploadFolderTree(uri, targetParentFolderId = folderId)
                                    },
                                    onRetryUpload = viewModel::retryUpload,
                                    onCancelUpload = viewModel::cancelUpload,
                                    onCreateFolder = viewModel::createFolder,
                                    onRenameFolder = viewModel::renameFolder,
                                    onChangeFolderColor = viewModel::setFolderColor,
                                    onDeleteFolder = viewModel::deleteFolder,
                                    onMoveFolders = viewModel::moveFoldersToFolder,
                                    onDeleteFolders = viewModel::deleteFolders,
                                    onDownloadFolderOffline = viewModel::downloadFolderOffline,
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.DRIVE) },
                                    onOpenFolderViewer = { id, folderId, sortOption ->
                                        openMediaViewer(
                                            id = id,
                                            scope = ViewerScope.FOLDER,
                                            folderId = folderId,
                                            sortOption = sortOption
                                        )
                                    },
                                    onDownloadSelectedInFolder = { folderId, folderName, ids ->
                                        viewModel.downloadSelectedFolderFiles(folderId, folderName, ids)
                                    },
                                    onDownloadOffline = { ids -> ids.forEach { viewModel.downloadFile(it, true) } },
                                    onRemoveLocalCopy = viewModel::removeLocalCopyOnly,
                                    onShareFile = { file -> shareTargetFile = file },
                                    onShareMultiple = viewModel::shareMultipleFiles,
                                    onRenameFile = viewModel::renameFile,
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onMoveFiles = viewModel::moveFilesToFolder,
                                    onCopyFiles = viewModel::copyFilesToFolder,
                                    onMoveToVault = { ids -> viewModel.moveFilesToVault(ids, true) },
                                    onUploadNewVersion = viewModel::uploadNewFileVersion,
                                    onDeleteFiles = viewModel::deleteFiles,
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    onBackupLocalFile = viewModel::backupLocalFile,
                                    deviceMediaItems = deviceMediaItems,
                                    bulkTransferState = bulkTransferState,
                                    onAddCloudItemsToFolder = viewModel::startBulkAddToFolder,
                                    onCancelBulkTransfer = viewModel::cancelBulkFolderTransfer,
                                    onRetryFailedBulkTransfer = viewModel::retryFailedBulkFolderTransfer,
                                    onDismissBulkTransfer = viewModel::dismissBulkFolderTransferBanner
                                )
                            }

                            composable<SettingsRoute> {
                                val connectionStatus by viewModel.connectionStatus.collectAsStateWithLifecycle()
                                val cacheSizeBytes by viewModel.cacheSizeBytes.collectAsStateWithLifecycle()

                                LaunchedEffect(Unit) {
                                    viewModel.refreshCacheSize(force = true)
                                }

                                SettingsScreen(
                                    user = currentAuth.user,
                                    connectionStatus = connectionStatus,
                                    settings = settings,
                                    cacheSizeBytes = cacheSizeBytes,
                                    onBack = {
                                        if (!navController.popBackStack()) navigateTopLevel(HomeRoute)
                                    },
                                    onSetThemePreference = viewModel::setThemePreference,
                                    onSetMaxCacheMb = viewModel::setMaxCacheSizeMb,
                                    onSetMaxConcurrentTransfers = viewModel::setMaxConcurrentTransfers,
                                    onClearCache = viewModel::clearNonPinnedCache,
                                    onShowMessage = viewModel::emitGalleryMessage,
                                    onOpenTakeoutImport = { navController.navigate(TakeoutImportRoute) },
                                    onDisconnectTelegram = viewModel::disconnectTelegram
                                )
                            }

                            composable<TakeoutImportRoute> {
                                val takeoutJob by viewModel.takeoutImportJob.collectAsStateWithLifecycle()
                                val takeoutEntries by viewModel.takeoutImportEntries.collectAsStateWithLifecycle()
                                val takeoutActive by viewModel.takeoutImportActive.collectAsStateWithLifecycle()
                                val takeoutSources by viewModel.takeoutSelectedSources.collectAsStateWithLifecycle()
                                val takeoutQueueCloudBackup by viewModel.takeoutQueueCloudBackup.collectAsStateWithLifecycle()
                                com.example.takeout.TakeoutImportScreen(
                                    job = takeoutJob,
                                    entries = takeoutEntries,
                                    isWorkActive = takeoutActive,
                                    selectedSources = takeoutSources,
                                    onAddSources = viewModel::addTakeoutSources,
                                    onRemoveSource = viewModel::removeTakeoutSource,
                                    onStartOrResume = viewModel::startOrResumeTakeoutImport,
                                    onPause = viewModel::pauseTakeoutImport,
                                    onRetryFailed = viewModel::retryFailedTakeoutEntries,
                                    onResetReport = viewModel::resetTakeoutReport,
                                    onBack = {
                                        if (!navController.popBackStack()) navigateTopLevel(SettingsRoute)
                                    },
                                    queueForCloudBackup = takeoutQueueCloudBackup,
                                    onToggleQueueForCloudBackup = viewModel::setTakeoutQueueCloudBackup,
                                    onCancel = viewModel::cancelTakeoutImport,
                                    onViewLibrary = { navigateTopLevel(HomeRoute) }
                                )
                            }

                            composable<BackupDashboardRoute> {
                                val autoBackupFolders by viewModel.autoBackupFolders.collectAsStateWithLifecycle()

                                AutoBackupScreen(
                                    settings = settings,
                                    folders = autoBackupFolders,
                                    onBack = {
                                        if (!navController.popBackStack()) navigateTopLevel(HomeRoute)
                                    },
                                    onSetWifiOnly = viewModel::setWifiOnlyBackup,
                                    onTogglePresetFolder = viewModel::togglePresetBackupFolder,
                                    onToggleCustomFolder = viewModel::toggleCustomBackupFolder,
                                    onAddFolder = viewModel::addBackupFolder,
                                    onRemoveCustomFolder = viewModel::removeBackupFolder,
                                    onRefreshFolders = { viewModel.refreshAutoBackupFolders(showLoading = false) }
                                )
                            }

                            composable<MediaViewerRoute>(
                                enterTransition = {
                                    if (!animationsEnabled) EnterTransition.None
                                    else fadeIn(tween(TeleVaultMotion.FolderFadeMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                exitTransition = {
                                    if (!animationsEnabled) ExitTransition.None
                                    else fadeOut(tween(TeleVaultMotion.TabCrossfadeMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                popEnterTransition = {
                                    if (!animationsEnabled) EnterTransition.None
                                    else fadeIn(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                popExitTransition = {
                                    if (!animationsEnabled) ExitTransition.None
                                    else fadeOut(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing))
                                }
                            ) { entry ->
                                val route = entry.toRoute<MediaViewerRoute>()
                                LaunchedEffect(route.internalId, route.scope) {
                                    Log.i(
                                        "TV_VIEWER_PERF",
                                        "routeEnter=CLOUD_ROUTE scope=${route.scope} key=${route.internalId.hashCode().toUInt().toString(16)}"
                                    )
                                }
                                var activeViewerId by rememberSaveable(route.internalId) { mutableStateOf(route.internalId) }
                                val file by viewModel.observeFile(activeViewerId)
                                    .collectAsStateWithLifecycle(initialValue = null)
                                val versions by viewModel.observeFileVersions(activeViewerId)
                                    .collectAsStateWithLifecycle(initialValue = emptyList())
                                val scopeEnum = remember(route.scope) {
                                    runCatching { ViewerScope.valueOf(route.scope) }.getOrDefault(ViewerScope.PHOTOS)
                                }
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val downloadProgress by viewModel.downloadProgress.collectAsStateWithLifecycle()
                                val audioListStatus by viewModel.audioListStatus.collectAsStateWithLifecycle()
                                val scopedFiles by remember(scopeEnum, route.albumId, route.folderId, route.sortOption) {
                                    when (scopeEnum) {
                                        ViewerScope.MEDIA -> {
                                            viewModel.allFiles.let { flow ->
                                                kotlinx.coroutines.flow.flow {
                                                    flow.collect { list ->
                                                        emit(
                                                            list.filter { it.isImage || it.isVideo }
                                                                .sortedWith(DefaultMediaComparator)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        ViewerScope.PHOTOS -> viewModel.images
                                        ViewerScope.FAVORITES -> viewModel.favoriteFiles
                                        ViewerScope.SCREENSHOTS -> {
                                            kotlinx.coroutines.flow.flow {
                                                viewModel.images.collect { list ->
                                                    emit(list.filter { it.isScreenshot })
                                                }
                                            }
                                        }
                                        ViewerScope.RECENT -> viewModel.recentlyViewedFiles
                                        ViewerScope.ALBUM -> if (route.albumId != null) {
                                            viewModel.observeAlbumFiles(route.albumId)
                                        } else {
                                            flowOf(emptyList())
                                        }
                                        ViewerScope.FOLDER -> if (route.folderId != null) {
                                            val sort = runCatching {
                                                route.sortOption?.let { FileSortOption.valueOf(it) }
                                            }.getOrNull() ?: FileSortOption.NAME_ASC
                                            viewModel.observeFolderFiles(route.folderId, sort)
                                        } else {
                                            flowOf(emptyList())
                                        }
                                        ViewerScope.VIDEOS -> viewModel.videos
                                        ViewerScope.DRIVE -> viewModel.allFiles
                                        ViewerScope.VAULT -> viewModel.vaultFiles
                                    }
                                }.collectAsStateWithLifecycle(initialValue = emptyList())

                                val activePlaybackState = if (file?.isAudio == true || audioListStatus.hasActiveTrack) {
                                    viewModel.audioPlaybackState.collectAsStateWithLifecycle().value
                                } else {
                                    com.example.audio.AudioPlaybackState()
                                }
                                val castUiState by viewModel.castUiState.collectAsStateWithLifecycle()

                                val targetCloudFile = remember(file, scopedFiles, route.internalId) {
                                    file ?: scopedFiles.find { it.internalId == route.internalId }
                                }
                                if (targetCloudFile != null && (targetCloudFile.isImage || targetCloudFile.isVideo)) {
                                    val roomMediaItems by viewModel.mediaItems.collectAsStateWithLifecycle()
                                    val roomById = remember(roomMediaItems) {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val map = roomMediaItems.associateBy { it.id }
                                        Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE roomById size=${roomMediaItems.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        map
                                    }
                                    val cloudMap = remember(scopedFiles) {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val map = scopedFiles.associateBy { it.internalId }
                                        Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE cloudMap size=${map.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        map
                                    }
                                    if (targetCloudFile.isVideo) {
                                        LaunchedEffect(targetCloudFile.internalId) {
                                            PlayerActivity.launchCloudVideo(
                                                context = appContext,
                                                internalId = targetCloudFile.internalId,
                                                title = targetCloudFile.originalFilename,
                                                mimeType = targetCloudFile.mimeType,
                                                isVault = (scopeEnum == ViewerScope.VAULT || targetCloudFile.isVaultLocked)
                                            )
                                            navController.popBackStack()
                                        }
                                    } else {
                                        val allUnifiedPhotos by viewModel.allPhotos.collectAsStateWithLifecycle()
                                        val useUnifiedPhotos = scopeEnum == ViewerScope.PHOTOS && allUnifiedPhotos.isNotEmpty()
                                        val unifiedPhotoEntities = remember(useUnifiedPhotos, allUnifiedPhotos, roomById) {
                                            if (!useUnifiedPhotos) {
                                                emptyList()
                                            } else {
                                                val t0 = SystemClock.elapsedRealtime()
                                                val res = UnifiedMediaEntityMapper.fromUnifiedGalleryItems(allUnifiedPhotos, roomById)
                                                Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE unifiedPhotoEntities in=${allUnifiedPhotos.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                                res
                                            }
                                        }
                                        val roomByCloudId = remember(useUnifiedPhotos, roomMediaItems) {
                                            if (useUnifiedPhotos) {
                                                emptyMap()
                                            } else {
                                                val t0 = SystemClock.elapsedRealtime()
                                                val map = roomMediaItems.mapNotNull { m -> m.cloudInternalId?.let { it to m } }.toMap()
                                                Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE roomByCloudId size=${map.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                                map
                                            }
                                        }
                                        val mappedCloudMedia = remember(useUnifiedPhotos, scopedFiles, roomById, roomByCloudId) {
                                            if (useUnifiedPhotos) {
                                                emptyList()
                                            } else {
                                                val t0 = SystemClock.elapsedRealtime()
                                                val res = UnifiedMediaEntityMapper.fromCloudFiles(scopedFiles, roomById, roomByCloudId)
                                                Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE mappedCloudMedia in=${scopedFiles.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                                res
                                            }
                                        }
                                        val photoMediaItems = remember(useUnifiedPhotos, unifiedPhotoEntities, mappedCloudMedia) {
                                            val res = if (useUnifiedPhotos) unifiedPhotoEntities else mappedCloudMedia.filter { !it.isVideo }
                                            Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE photoMediaItems usedUnified=$useUnifiedPhotos size=${res.size}")
                                            res
                                        }
                                        val mergedCloudMap = remember(useUnifiedPhotos, allUnifiedPhotos, cloudMap) {
                                            val t0 = SystemClock.elapsedRealtime()
                                            val map = if (useUnifiedPhotos) {
                                                val m = LinkedHashMap<String, CloudFileEntity>(cloudMap.size + allUnifiedPhotos.size)
                                                m.putAll(cloudMap)
                                                for (u in allUnifiedPhotos) {
                                                    u.cloudFile?.let { m[it.internalId] = it }
                                                }
                                                m
                                            } else {
                                                cloudMap
                                            }
                                            Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE mergedCloudMap size=${map.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                            map
                                        }
                                        val photoDeviceMap = remember(useUnifiedPhotos, allUnifiedPhotos) {
                                            val t0 = SystemClock.elapsedRealtime()
                                            val map = if (useUnifiedPhotos) {
                                                allUnifiedPhotos.mapNotNull { u ->
                                                    u.deviceItem?.let { it.uniqueKey to it }
                                                }.toMap()
                                            } else {
                                                emptyMap()
                                            }
                                            Log.i("TV_VIEWER_PERF", "CLOUD_ROUTE photoDeviceMap size=${map.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                            map
                                        }
                                        val targetPhoto = remember(photoMediaItems, route.internalId) {
                                            val tFind0 = SystemClock.elapsedRealtime()
                                            val found = photoMediaItems.find {
                                                it.cloudInternalId == route.internalId ||
                                                    it.id == "cloud_${route.internalId}" ||
                                                    it.id == route.internalId
                                            }
                                            Log.i(
                                                "TV_VIEWER_PERF",
                                                "CLOUD_ROUTE targetFind found=${found != null} listSize=${photoMediaItems.size} ms=${SystemClock.elapsedRealtime() - tFind0}"
                                            )
                                            found
                                        }
                                        if (targetPhoto != null) {
                                            TeleVaultPhotoViewerRouteHost(
                                                viewModel = viewModel,
                                                photos = photoMediaItems,
                                                initialMediaId = targetPhoto.id,
                                                deviceItemsByKey = photoDeviceMap,
                                                cloudFilesById = mergedCloudMap,
                                                onBack = { navController.popBackStack() }
                                            )
                                        } else {
                                            MediaViewerScreen(
                                                initialTargetId = route.internalId,
                                                file = file,
                                                files = scopedFiles,
                                                versions = versions,
                                                downloadProgress = downloadProgress,
                                                channelTitle = settings.selectedChannelTitle,
                                                folders = folders,
                                                isDarkTheme = isDarkTheme,
                                                onActiveFileChanged = { activeViewerId = it },
                                                onPageFocused = viewModel::onViewerPageFocused,
                                                onBack = { navController.popBackStack() },
                                                onPrepareFileForViewing = viewModel::downloadFileForPlayback,
                                            onOpenCloudTarget = viewModel::openFileFromTelegramCloud,
                                            onPrepareVideoStreamTarget = viewModel::prepareVideoStreamTarget,
                                            onCreateTdLibStreamFactory = viewModel::createTdLibStreamFactory,
                                            onRefreshTdLibFileId = viewModel::refreshLiveTdLibFileId,
                                            onOpenCloudPdfProxy = viewModel::openCloudPdfProxy,
                                            onReleaseTempViewCache = { id -> viewModel.releaseTemporaryViewCache(id) },
                                            onReleaseCloudViewCache = viewModel::releaseTemporaryViewCache,
                                            onCancelDownload = viewModel::cancelActiveDownload,
                                            onToggleOffline = viewModel::toggleOfflinePin,
                                            onRemoveLocalCopy = viewModel::removeLocalCopyOnly,
                                            onToggleFavorite = viewModel::toggleFavorite,
                                            onRename = viewModel::renameFile,
                                            onShareFileIntent = viewModel::openOrShareFile,
                                            onSaveToDevice = viewModel::saveFileToDeviceUri,
                                            onRequestShareLink = viewModel::getShareLink,
                                            onUploadNewVersion = viewModel::uploadNewFileVersion,
                                            onRestoreVersion = viewModel::restoreFileVersion,
                                            onEnrichMetadata = viewModel::enrichFileMetadata,
                                            onMoveToVault = { id, lock -> viewModel.moveFilesToVault(listOf(id), lock) },
                                            onDelete = { id -> viewModel.deleteFiles(listOf(id)) },
                                            onPermanentDelete = { id -> viewModel.permanentlyDeleteFiles(listOf(id)) },
                                            audioPlaybackState = activePlaybackState,
                                            onPlayAudioTrack = viewModel::playAudioTrack,
                                            onToggleAudioPlayPause = viewModel::toggleAudioPlayPause,
                                            onSeekAudio = viewModel::seekAudioTo,
                                            onSeekAudioBy = viewModel::seekAudioBy,
                                            onNextAudio = viewModel::seekToNextAudio,
                                            onPrevAudio = viewModel::seekToPreviousAudio,
                                            onToggleAudioShuffle = viewModel::toggleAudioShuffle,
                                            onCycleAudioRepeat = viewModel::cycleAudioRepeatMode,
                                            onSelectAudioSpeed = viewModel::setAudioPlaybackSpeed,
                                            onSelectAudioSleepTimer = viewModel::setAudioSleepTimer,
                                            onOpenMusicPlayer = if (file?.isVaultLocked != true && scopeEnum != ViewerScope.VAULT) {
                                                {
                                                    navController.navigate(MusicPlayerRoute(openNowPlaying = true)) {
                                                        launchSingleTop = true
                                                    }
                                                }
                                            } else null,
                                            extractMusicGlowColors = viewModel::extractMusicGlowColors,
                                            onOpenExternal = viewModel::openFileExternally,
                                            onBackupLocalFile = viewModel::backupLocalFile,
                                            initialPage = route.initialPage,
                                            castUiState = castUiState,
                                            castController = viewModel.castMediaController
                                        )
                                    }
                                }
                                } else {
                                    MediaViewerScreen(
                                        initialTargetId = route.internalId,
                                        file = file,
                                        files = scopedFiles,
                                        versions = versions,
                                        downloadProgress = downloadProgress,
                                        channelTitle = settings.selectedChannelTitle,
                                        folders = folders,
                                        isDarkTheme = isDarkTheme,
                                        onActiveFileChanged = { activeViewerId = it },
                                        onPageFocused = viewModel::onViewerPageFocused,
                                        onBack = { navController.popBackStack() },
                                        onPrepareFileForViewing = viewModel::downloadFileForPlayback,
                                        onOpenCloudTarget = viewModel::openFileFromTelegramCloud,
                                        onPrepareVideoStreamTarget = viewModel::prepareVideoStreamTarget,
                                        onCreateTdLibStreamFactory = viewModel::createTdLibStreamFactory,
                                        onRefreshTdLibFileId = viewModel::refreshLiveTdLibFileId,
                                        onOpenCloudPdfProxy = viewModel::openCloudPdfProxy,
                                        onReleaseTempViewCache = { id -> viewModel.releaseTemporaryViewCache(id) },
                                        onReleaseCloudViewCache = viewModel::releaseTemporaryViewCache,
                                        onCancelDownload = viewModel::cancelActiveDownload,
                                        onToggleOffline = viewModel::toggleOfflinePin,
                                        onRemoveLocalCopy = viewModel::removeLocalCopyOnly,
                                        onToggleFavorite = viewModel::toggleFavorite,
                                        onRename = viewModel::renameFile,
                                        onShareFileIntent = viewModel::openOrShareFile,
                                        onSaveToDevice = viewModel::saveFileToDeviceUri,
                                        onRequestShareLink = viewModel::getShareLink,
                                        onUploadNewVersion = viewModel::uploadNewFileVersion,
                                        onRestoreVersion = viewModel::restoreFileVersion,
                                        onEnrichMetadata = viewModel::enrichFileMetadata,
                                        onMoveToVault = { id, lock -> viewModel.moveFilesToVault(listOf(id), lock) },
                                        onDelete = { id -> viewModel.deleteFiles(listOf(id)) },
                                        onPermanentDelete = { id -> viewModel.permanentlyDeleteFiles(listOf(id)) },
                                        audioPlaybackState = activePlaybackState,
                                        onPlayAudioTrack = viewModel::playAudioTrack,
                                        onToggleAudioPlayPause = viewModel::toggleAudioPlayPause,
                                        onSeekAudio = viewModel::seekAudioTo,
                                        onSeekAudioBy = viewModel::seekAudioBy,
                                        onNextAudio = viewModel::seekToNextAudio,
                                        onPrevAudio = viewModel::seekToPreviousAudio,
                                        onToggleAudioShuffle = viewModel::toggleAudioShuffle,
                                        onCycleAudioRepeat = viewModel::cycleAudioRepeatMode,
                                        onSelectAudioSpeed = viewModel::setAudioPlaybackSpeed,
                                        onSelectAudioSleepTimer = viewModel::setAudioSleepTimer,
                                        onOpenMusicPlayer = if (file?.isVaultLocked != true && scopeEnum != ViewerScope.VAULT) {
                                            {
                                                navController.navigate(MusicPlayerRoute(openNowPlaying = true)) {
                                                    launchSingleTop = true
                                                }
                                            }
                                        } else null,
                                        extractMusicGlowColors = viewModel::extractMusicGlowColors,
                                        onOpenExternal = viewModel::openFileExternally,
                                        onBackupLocalFile = viewModel::backupLocalFile,
                                        initialPage = route.initialPage,
                                        castUiState = castUiState,
                                        castController = viewModel.castMediaController
                                    )
                                }
                            }

                            composable<DeviceMediaViewerRoute>(
                                enterTransition = {
                                    if (!animationsEnabled) EnterTransition.None
                                    else fadeIn(tween(TeleVaultMotion.FolderFadeMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                exitTransition = {
                                    if (!animationsEnabled) ExitTransition.None
                                    else fadeOut(tween(TeleVaultMotion.TabCrossfadeMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                popEnterTransition = {
                                    if (!animationsEnabled) EnterTransition.None
                                    else fadeIn(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing))
                                },
                                popExitTransition = {
                                    if (!animationsEnabled) ExitTransition.None
                                    else fadeOut(tween(TeleVaultMotion.BackSlideOutMs, easing = TeleVaultMotion.DefaultEasing))
                                }
                            ) { entry ->
                                val route = entry.toRoute<DeviceMediaViewerRoute>()
                                LaunchedEffect(route.uniqueKey, route.bucketName) {
                                    Log.i(
                                        "TV_VIEWER_PERF",
                                        "routeEnter=DEVICE_ROUTE hasBucket=${!route.bucketName.isNullOrBlank()} key=${route.uniqueKey.hashCode().toUInt().toString(16)}"
                                    )
                                }
                                val allDeviceItems by viewModel.deviceMediaItems.collectAsStateWithLifecycle()
                                val allDevicePhotos by viewModel.devicePhotos.collectAsStateWithLifecycle()
                                val unifiedItems by viewModel.unifiedGalleryItems.collectAsStateWithLifecycle()
                                val allUnifiedPhotos by viewModel.allPhotos.collectAsStateWithLifecycle()
                                val roomMediaItems by viewModel.mediaItems.collectAsStateWithLifecycle()
                                val backedUpDeviceKeys by viewModel.backedUpDeviceKeys.collectAsStateWithLifecycle()
                                val isVideoRouteKey = remember(route.uniqueKey) {
                                    route.uniqueKey.startsWith("vid_")
                                }

                                val scopedDeviceItems = remember(allDeviceItems, allDevicePhotos, route.bucketName, isVideoRouteKey) {
                                    val t0 = SystemClock.elapsedRealtime()
                                    val base = if (isVideoRouteKey) allDeviceItems else allDevicePhotos
                                    val bucket = route.bucketName
                                    val res = if (bucket.isNullOrBlank()) base
                                    else base.filter { it.bucketName.equals(bucket, ignoreCase = true) }
                                    Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE scopedDeviceItems in=${base.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                    res
                                }
                                val scopedUnifiedPhotos = remember(allUnifiedPhotos, route.bucketName) {
                                    val t0 = SystemClock.elapsedRealtime()
                                    val bucket = route.bucketName?.trim().orEmpty()
                                    // viewModel.allPhotos is already deduplicated & sorted by PhotoRepository.filterAndDeduplicatePhotos
                                    val res = if (bucket.isEmpty()) {
                                        allUnifiedPhotos
                                    } else {
                                        allUnifiedPhotos.filter { com.example.gallery.PhotoRepository.matchesAlbumBucket(it, bucket) }
                                    }
                                    Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE scopedUnifiedPhotos in=${allUnifiedPhotos.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                    res
                                }
                                val scopedUnifiedVideos = remember(isVideoRouteKey, unifiedItems, route.bucketName) {
                                    if (!isVideoRouteKey) {
                                        emptyList()
                                    } else {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val bucket = route.bucketName
                                        val vids = unifiedItems.filter { it.isVideo }
                                        val res = if (bucket.isNullOrBlank()) vids
                                        else vids.filter { com.example.gallery.PhotoRepository.matchesAlbumBucket(it, bucket) }
                                        Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE scopedUnifiedVideos in=${unifiedItems.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        res
                                    }
                                }
                                val roomById = remember(roomMediaItems) {
                                    val t0 = SystemClock.elapsedRealtime()
                                    val map = roomMediaItems.associateBy { it.id }
                                    Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE roomById size=${roomMediaItems.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                    map
                                }
                                val mappedPhotoMedia = remember(scopedUnifiedPhotos, roomById) {
                                    val t0 = SystemClock.elapsedRealtime()
                                    val res = UnifiedMediaEntityMapper.fromUnifiedGalleryItems(scopedUnifiedPhotos, roomById)
                                    Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE mappedPhotoMedia in=${scopedUnifiedPhotos.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                    res
                                }
                                val mappedVideoMedia = remember(isVideoRouteKey, scopedUnifiedVideos, roomById) {
                                    if (!isVideoRouteKey) {
                                        emptyList()
                                    } else {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val res = UnifiedMediaEntityMapper.fromUnifiedGalleryItems(scopedUnifiedVideos, roomById)
                                        Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE mappedVideoMedia in=${scopedUnifiedVideos.size} out=${res.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        res
                                    }
                                }
                                val targetItem = remember(mappedPhotoMedia, mappedVideoMedia, route.uniqueKey, isVideoRouteKey) {
                                    val t0 = SystemClock.elapsedRealtime()
                                    val primaryList = if (isVideoRouteKey) mappedVideoMedia else mappedPhotoMedia
                                    val secondaryList = if (isVideoRouteKey) mappedPhotoMedia else mappedVideoMedia
                                    val findMatch: (List<com.example.database.MediaItemEntity>) -> com.example.database.MediaItemEntity? = { list ->
                                        list.find {
                                            it.deviceUniqueKey == route.uniqueKey ||
                                                it.id == route.uniqueKey ||
                                                it.id == "local_${route.uniqueKey}"
                                        }
                                    }
                                    val found = findMatch(primaryList) ?: findMatch(secondaryList)
                                    Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE targetItem found=${found != null} isVideo=${found?.isVideo} ms=${SystemClock.elapsedRealtime() - t0}")
                                    found
                                }

                                if (targetItem != null) {
                                    val activeUnified = if (targetItem.isVideo) scopedUnifiedVideos else scopedUnifiedPhotos
                                    val devMap = remember(activeUnified, scopedDeviceItems) {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val m = LinkedHashMap<String, com.example.gallery.DeviceMediaItem>(scopedDeviceItems.size)
                                        for (d in scopedDeviceItems) m[d.uniqueKey] = d
                                        for (u in activeUnified) u.deviceItem?.let { m[it.uniqueKey] = it }
                                        Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE devMap size=${m.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        m
                                    }
                                    val cloudMap = remember(activeUnified) {
                                        val t0 = SystemClock.elapsedRealtime()
                                        val map = activeUnified.mapNotNull { u -> u.cloudFile?.let { it.internalId to it } }.toMap()
                                        Log.i("TV_VIEWER_PERF", "DEVICE_ROUTE cloudMap size=${map.size} ms=${SystemClock.elapsedRealtime() - t0}")
                                        map
                                    }
                                    if (targetItem.isVideo) {
                                        val cloudId = targetItem.cloudInternalId
                                        val localUri = targetItem.localUri
                                        LaunchedEffect(targetItem.id) {
                                            if (!cloudId.isNullOrBlank()) {
                                                PlayerActivity.launchCloudVideo(
                                                    context = appContext,
                                                    internalId = cloudId,
                                                    title = targetItem.displayName,
                                                    mimeType = targetItem.mimeType
                                                )
                                            } else if (!localUri.isNullOrBlank()) {
                                                PlayerActivity.launchLocalVideo(
                                                    context = appContext,
                                                    uriString = localUri,
                                                    title = targetItem.displayName,
                                                    mimeType = targetItem.mimeType
                                                )
                                            }
                                            navController.popBackStack()
                                        }
                                    } else {
                                        TeleVaultPhotoViewerRouteHost(
                                            viewModel = viewModel,
                                            photos = mappedPhotoMedia,
                                            initialMediaId = targetItem.id,
                                            deviceItemsByKey = devMap,
                                            cloudFilesById = cloudMap,
                                            onBack = { navController.popBackStack() }
                                        )
                                    }
                                } else {
                                    DeviceMediaViewerScreen(
                                        initialUniqueKey = route.uniqueKey,
                                        items = if (isVideoRouteKey) scopedDeviceItems else scopedDeviceItems.filterNot { it.isVideo },
                                        backedUpUniqueKeys = backedUpDeviceKeys,
                                        onVerifyOrRecoverDeviceItem = viewModel::verifyOrRecoverDeviceItem,
                                        onBack = { navController.popBackStack() },
                                        onUploadToCloud = { uris -> viewModel.uploadUris(uris) },
                                        onShareItem = { item -> viewModel.shareDeviceMediaUris(listOf(item)) },
                                        onMediaDeleted = {},
                                        onOptimisticallyDeleteDeviceItem = { key -> viewModel.optimisticallyDeleteDeviceMedia(listOf(key)) },
                                        onRollbackDeletedDeviceItem = { key -> viewModel.rollbackDeletedDeviceMedia(listOf(key)) },
                                        onNotifyUser = viewModel::emitGalleryMessage
                                    )
                                }
                            }

                            composable<SearchRoute> {
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val audioTrackMetaMap by viewModel.audioTrackMetaMap.collectAsStateWithLifecycle()
                                SmartSearchScreen(
                                    allFiles = allFiles,
                                    folders = folders,
                                    onBack = { navController.popBackStack() },
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.DRIVE) },
                                    onEnrichFile = viewModel::enrichFileMetadata,
                                    onDownloadFile = { id -> viewModel.downloadFile(id, true) },
                                    onShareMultiple = viewModel::shareMultipleFiles,
                                    onDeleteFiles = viewModel::moveToRecycleBin,
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    audioTrackMetaMap = audioTrackMetaMap
                                )
                            }

                            composable<TransfersRoute> {
                                val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                                val transferRecords by viewModel.transferRecords.collectAsStateWithLifecycle()
                                TransfersQueueScreen(
                                    pendingUploads = pendingUploads,
                                    transferRecords = transferRecords,
                                    isDarkTheme = isDarkTheme,
                                    onBack = { navController.popBackStack() },
                                    onPauseTransfer = viewModel::pauseTransfer,
                                    onResumeTransfer = viewModel::resumeTransfer,
                                    onCancelTransfer = viewModel::cancelTransfer,
                                    onRetryTransfer = viewModel::retryTransfer,
                                    onPauseAll = viewModel::pauseAllTransfers,
                                    onResumeAll = viewModel::resumeAllTransfers,
                                    onDeleteSelected = viewModel::deleteSelectedTransfers,
                                    onRedownloadSelected = viewModel::redownloadSelectedTransfers,
                                    onClearCompleted = viewModel::clearCompletedTransfers
                                )
                            }

                            composable<PrivateVaultRoute> {
                                val vaultFiles by viewModel.vaultFiles.collectAsStateWithLifecycle()
                                val vaultUiState by viewModel.vaultUiState.collectAsStateWithLifecycle()
                                val context = LocalContext.current
                                val biometricStrongAvailable = remember(context) {
                                    BiometricManager.from(context).canAuthenticate(
                                        BiometricManager.Authenticators.BIOMETRIC_STRONG
                                    ) == BiometricManager.BIOMETRIC_SUCCESS
                                }

                                LaunchedEffect(Unit) {
                                    viewModel.onEnterPrivateVaultScreen()
                                }

                                PrivateVaultScreen(
                                    settings = settings,
                                    uiState = vaultUiState,
                                    vaultFiles = vaultFiles,
                                    biometricStrongAvailable = biometricStrongAvailable,
                                    onBack = {
                                        if (!navController.popBackStack()) navigateTopLevel(HomeRoute)
                                    },
                                    onCreatePinOrPassword = viewModel::createNewVaultPinOrPassword,
                                    onConfirmRecoverySaved = viewModel::confirmVaultRecoveryKeySaved,
                                    onUnlockWithPin = viewModel::unlockVaultV2WithPin,
                                    onUnlockWithBiometricSuccess = viewModel::completeBiometricUnlock,
                                    onCreateBiometricUnlockCipher = viewModel::createBiometricUnlockCipher,
                                    onUnlockWithRecoveryKey = viewModel::unlockVaultWithRecoveryKey,
                                    onRestoreCloudVault = viewModel::restoreCloudVault,
                                    onRetryCloudDiscovery = viewModel::retryCloudVaultCheck,
                                    onMigrateLegacyVault = viewModel::verifyAndMigrateLegacyVault,
                                    onLockVault = { viewModel.lockVault(silent = false) },
                                    onRequestEnableFingerprint = { activity ->
                                        val cipher = viewModel.createBiometricEnrollCipher()
                                        if (cipher != null) {
                                            val executor = ContextCompat.getMainExecutor(activity)
                                            val prompt = BiometricPrompt(
                                                activity,
                                                executor,
                                                object : BiometricPrompt.AuthenticationCallback() {
                                                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                                                        val resCipher = result.cryptoObject?.cipher
                                                        if (resCipher != null) {
                                                            viewModel.completeBiometricEnroll(resCipher)
                                                        }
                                                    }
                                                }
                                            )
                                            val info = BiometricPrompt.PromptInfo.Builder()
                                                .setTitle("Enroll Fingerprint for Private Vault")
                                                .setSubtitle("Authenticate to bind hardware Keystore key")
                                                .setNegativeButtonText("Cancel")
                                                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                                                .build()
                                            prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
                                        }
                                    },
                                    onDisableFingerprint = { viewModel.setVaultBiometricEnabled(false) },
                                    onSetAutoLockSeconds = viewModel::setVaultAutoLockSeconds,
                                    onSetBlockScreenshots = viewModel::setVaultBlockScreenshots,
                                    onSetEncryptUploads = viewModel::setVaultEncryptUploads,
                                    onChangePinOrPassword = viewModel::changeVaultPinOrPassword,
                                    onRegenerateRecoveryKey = viewModel::regenerateVaultRecoveryKey,
                                    onBackupNow = viewModel::backupPendingVaultNow,
                                    onEncryptUris = viewModel::encryptAndAddVaultUris,
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.VAULT) },
                                    onRestoreToPhone = viewModel::restoreVaultFileToPhone,
                                    onPermanentlyDelete = viewModel::permanentlyDeleteVaultFile,
                                    onConfirmRemoveOriginals = viewModel::confirmRemoveOriginalsFromPhone,
                                    onDismissRemoveOriginals = viewModel::dismissRemoveOriginalsPrompt
                                )
                            }

                            composable<DuplicatesRoute> {
                                val cloudDuplicateState by viewModel.cloudDuplicateScanState.collectAsStateWithLifecycle()
                                val allCloudFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                LaunchedEffect(Unit) {
                                    viewModel.loadCloudDuplicateStatus()
                                }
                                CloudDuplicatesScreen(
                                    scanState = cloudDuplicateState,
                                    cloudFiles = allCloudFiles,
                                    onBack = { navController.popBackStack() },
                                    onStartScan = { viewModel.startCloudDuplicateScan(false) },
                                    onStartExactVerification = viewModel::startCloudDuplicateExactVerification,
                                    onPauseScan = viewModel::pauseCloudDuplicateScan,
                                    onResumeScan = viewModel::resumeCloudDuplicateScan,
                                    onCancelScan = viewModel::cancelCloudDuplicateScan,
                                    onToggleWifiOnly = viewModel::setCloudDuplicateWifiOnly,
                                    onToggleSelect = viewModel::toggleCloudDuplicateSelection,
                                    onKeepCopy = viewModel::keepCloudDuplicateCopy,
                                    onSelectGroupExtras = viewModel::selectAllDuplicatesInCloudGroup,
                                    onDeselectGroup = viewModel::deselectAllInCloudGroup,
                                    onSelectExactExtras = viewModel::selectAllExactCloudDuplicateExtras,
                                    onClearSelection = viewModel::clearCloudDuplicateSelection,
                                    onConfirmDelete = viewModel::deleteSelectedCloudDuplicates,
                                    onDismissDeleteSummary = viewModel::dismissCloudDuplicateDeleteSummary,
                                    onOpenCloudFile = { id -> openMediaViewer(id, ViewerScope.DRIVE) },
                                    onRequestCloudThumb = viewModel::ensureThumbnail
                                )
                            }

                            composable<RecycleBinRoute> {
                                val deletedFiles by viewModel.deletedFiles.collectAsStateWithLifecycle()
                                RecycleBinScreen(
                                    deletedFiles = deletedFiles,
                                    onBack = { navController.popBackStack() },
                                    onRestoreFiles = viewModel::restoreFromRecycleBin,
                                    onPermanentDelete = viewModel::permanentlyDeleteFiles,
                                    onEmptyBin = viewModel::emptyRecycleBin,
                                    onRequestCloudThumb = viewModel::ensureThumbnail
                                )
                            }

                            composable<AnalyticsRoute> {
                                val analyticsSummary by viewModel.analyticsSummary.collectAsStateWithLifecycle()
                                LaunchedEffect(Unit) {
                                    viewModel.refreshCacheSize(force = true)
                                }
                                AnalyticsScreen(
                                    summary = analyticsSummary,
                                    onBack = { navController.popBackStack() },
                                    onOpenDuplicates = { navController.navigate(DuplicatesRoute) },
                                    onClearCache = viewModel::clearNonPinnedCache,
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.DRIVE) }
                                )
                            }

                            composable<DocumentScannerRoute> {
                                val scannedPages by viewModel.scannedPages.collectAsStateWithLifecycle()
                                val folders by viewModel.folders.collectAsStateWithLifecycle()
                                val isScannerBusy by viewModel.isScannerBusy.collectAsStateWithLifecycle()
                                DocumentScannerScreen(
                                    scannedPages = scannedPages,
                                    folders = folders,
                                    isBusy = isScannerBusy,
                                    onBack = { navController.popBackStack() },
                                    onCreateCaptureTarget = viewModel::createScanCaptureTargetFile,
                                    onCameraCaptured = viewModel::onCameraScanCaptured,
                                    onAddGalleryImages = viewModel::addGalleryImagesToScan,
                                    onUpdatePage = viewModel::updateScanPage,
                                    onRemovePage = viewModel::removeScanPage,
                                    onExportPdf = viewModel::exportAndUploadScannedPdf
                                )
                            }

                            composable<OfflineManagerRoute> {
                                val offlinePinnedFiles by viewModel.offlinePinnedFiles.collectAsStateWithLifecycle()
                                OfflineManagerScreen(
                                    offlineFiles = offlinePinnedFiles,
                                    onBack = { navController.popBackStack() },
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.DRIVE) },
                                    onRemoveLocalCopyOnly = viewModel::removeLocalCopyOnly
                                )
                            }

                            composable<MusicPlayerRoute> { entry ->
                                val musicRoute = entry.toRoute<MusicPlayerRoute>()
                                val playbackState by viewModel.audioPlaybackState.collectAsStateWithLifecycle()
                                val allFiles: List<CloudFileEntity> by viewModel.allFiles.collectAsStateWithLifecycle()
                                val transferRecords by viewModel.transferRecords.collectAsStateWithLifecycle()
                                val activeDownloadProgress: Float? = remember(playbackState.activeMusicTrack?.id, transferRecords) {
                                    val activeId = playbackState.activeMusicTrack?.id ?: return@remember null
                                    val rec = transferRecords.firstOrNull { r ->
                                        r.fileInternalId == activeId &&
                                            r.direction == com.example.database.TransferDirection.DOWNLOAD.name &&
                                            (r.status == com.example.database.TransferStatus.PENDING.name ||
                                                r.status == com.example.database.TransferStatus.INITIALIZING.name ||
                                                r.status == com.example.database.TransferStatus.ACTIVE.name ||
                                                r.status == com.example.database.TransferStatus.RETRYING.name)
                                    } ?: return@remember null
                                    if (rec.totalBytes > 0L) {
                                        (rec.transferredBytes.toFloat() / rec.totalBytes.toFloat()).coerceIn(0f, 1f)
                                    } else {
                                        0f
                                    }
                                }
                                val musicFiles: List<CloudFileEntity> = remember(allFiles) {
                                    CloudFileClassifier.partitionOthersSection(allFiles).musicFiles
                                }
                                val musicMetaKey = remember(musicFiles) {
                                    musicFiles.fold(0) { acc, f ->
                                        31 * acc + "${f.internalId}|${f.localCachedPath}|${f.thumbnailLocalPath}".hashCode()
                                    }
                                }
                                LaunchedEffect(musicMetaKey) {
                                    if (musicFiles.isNotEmpty()) {
                                        viewModel.prefetchAudioMetadata(musicFiles)
                                        musicFiles.forEach { file ->
                                            if (file.thumbnailLocalPath.isNullOrBlank() && file.thumbnailFileId != null) {
                                                viewModel.ensureThumbnail(file)
                                            }
                                        }
                                    }
                                }
                                RestoredMusicPlayerScreen(
                                    playbackState = playbackState,
                                    isDarkTheme = isDarkTheme,
                                    onBack = { navController.popBackStack() },
                                    onToggleTheme = {
                                        viewModel.setThemePreference(
                                            if (isDarkTheme) ThemePreference.SOFT_LIGHT else ThemePreference.PURE_BLACK
                                        )
                                    },
                                    onPlayTrack = viewModel::playMusicTrack,
                                    onTogglePlayPause = viewModel::toggleAudioPlayPause,
                                    onSeekTo = viewModel::seekAudioTo,
                                    onNext = viewModel::seekToNextAudio,
                                    onPrevious = viewModel::seekToPreviousAudio,
                                    onToggleShuffle = viewModel::toggleAudioShuffle,
                                    onCycleRepeat = viewModel::cycleAudioRepeatMode,
                                    onToggleFavorite = viewModel::toggleMusicFavorite,
                                    onAddSongsFromUri = viewModel::addLocalMusicUris,
                                    onShareTrack = viewModel::shareMusicTrack,
                                    onKeepOffline = viewModel::toggleMusicKeepOffline,
                                    onRemoveFromPlayer = viewModel::removeMusicTrackFromPlayer,
                                    onDismissBanner = viewModel::clearAudioStatusBanner,
                                    onSetQueueAndPlay = viewModel::setMusicQueueAndPlay,
                                    onSelectSortMode = viewModel::setMusicLibrarySortMode,
                                    onToggleFavoritesOnly = viewModel::toggleMusicFavoritesOnlyFilter,
                                    onPickAiSong = viewModel::pickAiRecommendedSong,
                                    onToggleAiOnlineMode = viewModel::setMusicAiOnlineModeEnabled,
                                    onDismissAiReason = viewModel::dismissMusicAiPickReason,
                                    onSetEqualizerEnabled = viewModel::setMusicEqualizerEnabled,
                                    onSelectEqualizerPreset = viewModel::selectMusicEqualizerPreset,
                                    onSetEqualizerBandLevel = viewModel::setMusicEqualizerBandLevel,
                                    initialShowNowPlaying = musicRoute.openNowPlaying,
                                    onDownloadTrack = { id -> viewModel.downloadMusicTracks(listOf(id)) },
                                    onDownloadTracks = viewModel::downloadMusicTracks,
                                    onDeleteTracks = viewModel::deleteMusicTracksBulk,
                                    onRescanMetadata = viewModel::scanMusicMedia,
                                    onPlayNext = viewModel::playMusicTrackNext,
                                    onAddToQueue = viewModel::addMusicTrackToQueue,
                                    onSetFavoritesOnly = viewModel::setMusicFavoritesOnlyFilter,
                                    themePreference = settings.themePreference,
                                    activeDownloadProgress = activeDownloadProgress,
                                    onMoveUpcoming = viewModel::moveUpcomingMusicTrack,
                                    onRemoveUpcoming = viewModel::removeUpcomingMusicTrack,
                                    onClearUpcoming = viewModel::clearUpcomingMusicQueue,
                                    onUndoClearUpcoming = viewModel::undoClearUpcomingMusicQueue
                                )
                            }

                            composable<CloudCategoryRoute> { entry ->
                                val route = entry.toRoute<CloudCategoryRoute>()
                                val category = remember(route.categoryName) {
                                    runCatching { HomeStorageCategory.valueOf(route.categoryName) }
                                        .getOrDefault(HomeStorageCategory.PHOTOS)
                                }
                                val allFiles by viewModel.allFiles.collectAsStateWithLifecycle()
                                val syncState by viewModel.syncState.collectAsStateWithLifecycle()
                                val audioTrackMetaMap by viewModel.audioTrackMetaMap.collectAsStateWithLifecycle()
                                CloudCategoryFilesScreen(
                                    category = category,
                                    allFiles = allFiles,
                                    syncState = syncState,
                                    onRetrySync = viewModel::retryGallerySync,
                                    onBack = { navController.popBackStack() },
                                    onOpenViewer = { id -> openMediaViewer(id, ViewerScope.DRIVE) },
                                    onDownloadFile = { id -> viewModel.downloadFile(id, true) },
                                    onShareFile = { file -> shareTargetFile = file },
                                    onShareMultiple = viewModel::shareMultipleFiles,
                                    onDeleteFiles = viewModel::moveToRecycleBin,
                                    onRequestThumb = viewModel::ensureThumbnail,
                                    audioTrackMetaMap = audioTrackMetaMap
                                )
                            }
                        }

                        if (showUploadSheet) {
                            val pendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                            val transferRecords by viewModel.transferRecords.collectAsStateWithLifecycle()
                            UploadQueueBottomSheet(
                                pendingUploads = pendingUploads,
                                transferRecords = transferRecords,
                                onPickPhotosOrVideos = { uris -> viewModel.uploadUris(uris) },
                                onPickAnyFiles = { uris -> viewModel.uploadUris(uris) },
                                onPickFolder = { uri -> viewModel.uploadFolderTree(uri) },
                                onRetryUpload = viewModel::retryUpload,
                                onCancelUpload = viewModel::cancelUpload,
                                onDismiss = { showUploadSheet = false }
                            )
                        }

                        shareTargetFile?.let { target ->
                            ShareOptionsBottomSheet(
                                file = target,
                                onRequestShareLink = viewModel::getShareLink,
                                onShareFileIntent = viewModel::openOrShareFile,
                                onDismiss = { shareTargetFile = null }
                            )
                        }

                        val dupPrompt by viewModel.duplicateUploadPrompt.collectAsStateWithLifecycle()
                        dupPrompt?.let { prompt ->
                            val colors = TeleVaultTheme.colors
                            NeuDialog(
                                onDismissRequest = viewModel::dismissDuplicateUploadPrompt,
                                title = "Already in cloud"
                            ) {
                                Text(
                                    text = if (prompt.skippedCount > 1) {
                                        "${prompt.skippedCount} duplicate files skipped. \"${prompt.fileName}\" already exists in your cloud."
                                    } else {
                                        "\"${prompt.fileName}\" is already uploaded to your cloud."
                                    },
                                    fontFamily = RobotoBoldFontFamily,
                                    fontSize = 13.5.sp,
                                    color = colors.mutedText
                                )
                                Spacer(Modifier.height(16.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    NeuPillButton(
                                        onClick = viewModel::dismissDuplicateUploadPrompt,
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("duplicate_prompt_dismiss_button")
                                    ) {
                                        Text("Dismiss", fontFamily = RobotoBoldFontFamily, color = colors.text)
                                    }
                                    val existingId = prompt.existingFileId
                                    if (existingId != null) {
                                        NeuPillButton(
                                            onClick = {
                                                viewModel.dismissDuplicateUploadPrompt()
                                                openMediaViewer(existingId, ViewerScope.DRIVE)
                                            },
                                            isAccent = true,
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("duplicate_prompt_view_existing_button")
                                        ) {
                                            Text("View existing", fontFamily = RobotoBoldFontFamily, color = colors.onAccent)
                                        }
                                    }
                                }
                            }
                        }
                        val backStackEntry by navController.currentBackStackEntryAsState()
                        val currentDestination = backStackEntry?.destination
                        val isVaultRoute = currentDestination?.hasRoute<PrivateVaultRoute>() == true
                        val isVaultViewer = currentDestination?.hasRoute<MediaViewerRoute>() == true && runCatching {
                            backStackEntry?.toRoute<MediaViewerRoute>()?.scope == ViewerScope.VAULT.name
                        }.getOrDefault(false)
                        val shouldBlockScreenshots = settings.vaultBlockScreenshots && (isVaultRoute || isVaultViewer)
                        val hostActivity = LocalContext.current as? FragmentActivity
                        DisposableEffect(shouldBlockScreenshots, hostActivity) {
                            if (shouldBlockScreenshots) {
                                hostActivity?.window?.setFlags(
                                    WindowManager.LayoutParams.FLAG_SECURE,
                                    WindowManager.LayoutParams.FLAG_SECURE
                                )
                            } else {
                                hostActivity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                            onDispose {
                                hostActivity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                            }
                        }
                        val isHiddenMiniPlayerRoute = currentDestination?.let { dest ->
                            dest.hasRoute<MusicPlayerRoute>() ||
                                dest.hasRoute<PrivateVaultRoute>() ||
                                dest.hasRoute<DocumentScannerRoute>() ||
                                dest.hasRoute<MediaViewerRoute>() ||
                                dest.hasRoute<DeviceMediaViewerRoute>()
                        } ?: false
                        val miniPlayerBottomClearance = when {
                            currentDestination?.hasRoute<HomeRoute>() == true && isHomeBottomNavVisible -> 96.dp
                            currentDestination?.hasRoute<FilesRoute>() == true -> 96.dp
                            else -> 16.dp
                        }
                        GlobalFloatingMiniPlayerHost(
                            viewModel = viewModel,
                            isHiddenRoute = isHiddenMiniPlayerRoute,
                            bottomClearance = miniPlayerBottomClearance,
                            onOpenNowPlaying = {
                                navController.navigate(MusicPlayerRoute(openNowPlaying = true)) {
                                    launchSingleTop = true
                                }
                            },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )

                        // Paper Plane Transfer Animation overlay & circular reveal into Transfers
                        var activeLaunchEvent by remember { mutableStateOf<TransferLaunchEvent?>(null) }
                        LaunchedEffect(viewModel) {
                            viewModel.transferLaunchEvents.collect { evt ->
                                activeLaunchEvent = evt
                            }
                        }
                        val allPendingUploads by viewModel.pendingUploads.collectAsStateWithLifecycle()
                        val allTransferRecords by viewModel.transferRecords.collectAsStateWithLifecycle()
                        val uploadProgressMap by viewModel.uploadProgress.collectAsStateWithLifecycle()
                        val playbackForClearance by viewModel.audioPlaybackState.collectAsStateWithLifecycle()
                        val extraMiniPlayerOffset = if (!isHiddenMiniPlayerRoute && playbackForClearance.hasActiveTrack) 76.dp else 0.dp
                        val isOnOverlaySuppressedRoute = currentDestination?.let { dest ->
                            dest.hasRoute<TransfersRoute>() ||
                                dest.hasRoute<PrivateVaultRoute>() ||
                                dest.hasRoute<DocumentScannerRoute>() ||
                                dest.hasRoute<MediaViewerRoute>() ||
                                dest.hasRoute<DeviceMediaViewerRoute>()
                        } ?: false
                        PaperPlaneTransferOverlay(
                            launchEvent = activeLaunchEvent,
                            pendingUploads = allPendingUploads,
                            transferRecords = allTransferRecords,
                            uploadProgressMap = uploadProgressMap,
                            themePreference = settings.themePreference,
                            bottomClearance = miniPlayerBottomClearance + extraMiniPlayerOffset + 12.dp,
                            visible = !isOnOverlaySuppressedRoute,
                            onOpenTransfers = {
                                navController.navigate(TransfersRoute) {
                                    launchSingleTop = true
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )

                        // Shared-file confirmation bottom sheet before starting upload
                        val pendingShared by viewModel.pendingSharedImport.collectAsStateWithLifecycle()
                        pendingShared?.let { shared ->
                            SharedFileConfirmBottomSheet(
                                displayName = shared.displayName,
                                totalSizeBytes = shared.totalSizeBytes,
                                itemCount = shared.itemCount,
                                previewUri = shared.previewUri,
                                onConfirmUpload = viewModel::confirmPendingSharedImport,
                                onDismiss = viewModel::dismissPendingSharedImport
                            )
                        }
                    }
                    }
                }
            }

            is TelegramAuthState.WaitApiCredentials,
            is TelegramAuthState.WaitPhoneNumber,
            is TelegramAuthState.WaitCode,
            is TelegramAuthState.WaitPassword -> {
                val isAuthBusy by viewModel.isAuthBusy.collectAsStateWithLifecycle()
                val authFormError by viewModel.authFormError.collectAsStateWithLifecycle()
                TelegramAuthScreen(
                    authState = currentAuth,
                    isBusy = isAuthBusy,
                    formError = authFormError,
                    onSaveApiCredentials = viewModel::saveApiCredentials,
                    onSubmitPhone = viewModel::submitPhoneNumber,
                    onSubmitCode = viewModel::submitVerificationCode,
                    onResendCode = viewModel::resendCode,
                    onSubmitPassword = viewModel::submitTwoFactorPassword
                )
            }

            is TelegramAuthState.Uninitialized,
            is TelegramAuthState.WaitTdlibParameters,
            is TelegramAuthState.LoggingOut,
            is TelegramAuthState.Closed -> Unit
        }

        val sharedImportProgress by viewModel.sharedImportProgress.collectAsStateWithLifecycle()
        if (sharedImportProgress.isImporting) {
            val colors = TeleVaultTheme.colors
            val total = sharedImportProgress.total.coerceAtLeast(1)
            val label = buildString {
                append("Importing ${sharedImportProgress.completed.coerceAtMost(total)} / $total")
                if (sharedImportProgress.currentFileName.isNotBlank()) {
                    append(" • ${sharedImportProgress.currentFileName}")
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("shared_import_progress_banner")
            ) {
                Text(
                    text = label,
                    fontFamily = RobotoBoldFontFamily,
                    fontSize = 12.5.sp,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                LinearProgressIndicator(
                    progress = { (sharedImportProgress.completed.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                    color = colors.accent,
                    trackColor = colors.accent.copy(alpha = 0.2f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 96.dp)
        )
    }
}

@Composable
private fun GlobalFloatingMiniPlayerHost(
    viewModel: VaultViewModel,
    isHiddenRoute: Boolean,
    bottomClearance: androidx.compose.ui.unit.Dp,
    onOpenNowPlaying: () -> Unit,
    modifier: Modifier = Modifier
) {
    val playbackState by viewModel.audioPlaybackState.collectAsStateWithLifecycle()
    val tracker = remember { MiniPlayerVisibilityTracker() }
    var revision by remember { mutableStateOf(0) }
    val activeTrackId = playbackState.activeMusicTrack?.id ?: playbackState.activeTrack?.internalId

    LaunchedEffect(playbackState.isPlaying, activeTrackId) {
        tracker.onPlaybackUpdated(
            isPlaying = playbackState.isPlaying,
            activeTrackId = activeTrackId
        )
        revision++
    }

    val isVisible = remember(revision, playbackState.isPlaying, playbackState.hasActiveTrack, isHiddenRoute) {
        tracker.shouldShow(
            isPlaying = playbackState.isPlaying,
            hasActiveTrack = playbackState.hasActiveTrack,
            isHiddenRoute = isHiddenRoute
        )
    }

    FloatingMusicMiniPlayerBar(
        playbackState = playbackState,
        visible = isVisible,
        bottomClearance = bottomClearance,
        onOpenNowPlaying = onOpenNowPlaying,
        onTogglePlayPause = viewModel::toggleAudioPlayPause,
        onDismiss = {
            tracker.dismiss()
            revision++
        },
        modifier = modifier
    )
}
