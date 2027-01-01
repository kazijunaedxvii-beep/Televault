package com.example.player

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import com.example.R
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.example.core.prefs.AppSettingsRepository
import com.example.database.CloudFileEntity
import com.example.storage.StorageRepository
import com.example.storage.VideoPlayTarget
import com.example.viewer.VideoDetailedMetadata
import com.example.viewer.VideoMetadataExtractor
import com.example.viewer.VideoPlayerMath
import com.example.viewer.buildVideoPipParams
import com.example.viewer.deviceSupportsPip
import com.example.viewer.registerPipRemoteActionReceiver
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class PlayerActivity : ComponentActivity() {

    @Inject
    lateinit var storageRepository: StorageRepository

    @Inject
    lateinit var playbackBridge: VideoPlaybackBridge

    @Inject
    lateinit var settingsRepository: AppSettingsRepository

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null
    private var unregisterPipReceiver: (() -> Unit)? = null

    private var currentRequestState = mutableStateOf<PlayerLaunchRequest?>(null)
    private var isInPipModeState = mutableStateOf(false)
    private var controllerReadyVersion = mutableIntStateOf(0)
    private var latestVideoWidth = 16
    private var latestVideoHeight = 9
    private var latestIsPlaying = false
    private var isClosingFromUser = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.BLACK))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        // Start in UNSPECIFIED so the player naturally obeys the phone's rotation lock.
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

        lifecycleScope.launch {
            settingsRepository.settingsFlow.collect { appSettings ->
                playbackBridge.videoCacheLimitBytes = (appSettings.maxCacheSizeMb.toLong() * 1024L * 1024L)
                    .coerceIn(
                        VideoPlaybackBridge.MIN_VIDEO_CACHE_BYTES,
                        VideoPlaybackBridge.MAX_VIDEO_CACHE_BYTES
                    )
                val req = currentRequestState.value
                val isVault = req?.isVault == true || (req?.cloudInternalId?.let { id ->
                    withContext(Dispatchers.IO) {
                        storageRepository.observeFileById(id).firstOrNull()?.isVaultLocked == true
                    }
                } == true)
                if (appSettings.vaultBlockScreenshots && isVault) {
                    window.setFlags(
                        WindowManager.LayoutParams.FLAG_SECURE,
                        WindowManager.LayoutParams.FLAG_SECURE
                    )
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
        }
        currentRequestState.value = parseLaunchRequest(intent)
        connectToPlaybackService()

        unregisterPipReceiver = registerPipRemoteActionReceiver(
            context = this,
            onRewind10s = { seekByMs(-10_000L) },
            onTogglePlayPause = { togglePlayPause() },
            onForward10s = { seekByMs(10_000L) }
        )

        setContent {
            val request = currentRequestState.value
            val inPip by isInPipModeState
            val readyVer by controllerReadyVersion
            val bgAudioEnabled by playbackBridge.backgroundAudioEnabled.collectAsState()

            PlayerScreenRoot(
                request = request,
                controller = if (readyVer >= 0) mediaController else null,
                isInPipMode = inPip,
                isBackgroundAudioEnabled = bgAudioEnabled,
                onBack = {
                    isClosingFromUser = true
                    if (!playbackBridge.backgroundAudioEnabled.value) {
                        stopAndClearSession()
                    }
                    finish()
                },
                onTogglePip = { enterPipIfSupported() },
                onToggleRotation = { toggleOrientation() },
                onToggleBackgroundAudio = { enable ->
                    playbackBridge.setBackgroundAudioEnabled(enable)
                },
                onUpdateSystemBars = { showBars -> updateSystemBars(showBars) },
                onPlaybackInfoChanged = { playing, w, h ->
                    latestIsPlaying = playing
                    if (w > 0 && h > 0) {
                        latestVideoWidth = w
                        latestVideoHeight = h
                    }
                    updateKeepScreenOn(playing)
                    updatePipParamsSafely()
                },
                resolveCloudTarget = { internalId, onProgress ->
                    resolveCloudVideoTarget(internalId, onProgress)
                },
                lookupCloudFile = { internalId ->
                    withContext(Dispatchers.IO) {
                        runCatching { storageRepository.observeFileById(internalId).firstOrNull() }.getOrNull()
                    }
                },
                playbackBridge = playbackBridge
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        isClosingFromUser = false
        currentRequestState.value = parseLaunchRequest(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!isClosingFromUser && latestIsPlaying && !playbackBridge.backgroundAudioEnabled.value && deviceSupportsPip(this)) {
            enterPipIfSupported()
        }
    }

    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isInPipModeState.value = isInPictureInPictureMode
        updateSystemBars(!isInPictureInPictureMode)
    }

    override fun onStop() {
        super.onStop()
        val inPip = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) isInPictureInPictureMode else false
        // Pause only when NOT entering PiP, NOT rotating/recreating, and background audio is OFF.
        if (!inPip && !isChangingConfigurations && !playbackBridge.backgroundAudioEnabled.value) {
            mediaController?.pause()
        }
    }

    override fun onDestroy() {
        unregisterPipReceiver?.invoke()
        unregisterPipReceiver = null
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        controllerFuture?.let { future ->
            MediaController.releaseFuture(future)
        }
        controllerFuture = null
        mediaController = null
        if (isFinishing && !playbackBridge.backgroundAudioEnabled.value) {
            storageRepository.setActiveVideoStream(null, null)
            playbackBridge.onStopPlaybackRequested?.invoke()
        }
        super.onDestroy()
    }

    private fun connectToPlaybackService() {
        val sessionToken = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture = future
        future.addListener(
            {
                runCatching { future.get() }.onSuccess { controller ->
                    mediaController = controller
                    controllerReadyVersion.intValue += 1
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private fun togglePlayPause() {
        val ctrl = mediaController ?: return
        if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
    }

    private fun seekByMs(deltaMs: Long) {
        val ctrl = mediaController ?: return
        val maxDur = ctrl.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
        val target = (ctrl.currentPosition + deltaMs).coerceIn(0L, maxDur)
        ctrl.seekTo(target)
    }

    private fun stopAndClearSession() {
        storageRepository.setActiveVideoStream(null, null)
        mediaController?.let { ctrl ->
            ctrl.pause()
            ctrl.stop()
            ctrl.clearMediaItems()
        }
        playbackBridge.onStopPlaybackRequested?.invoke()
    }

    private fun toggleOrientation() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        requestedOrientation = if (isLandscape) {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        } else {
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }

    private fun enterPipIfSupported() {
        if (!deviceSupportsPip(this) || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val params = buildVideoPipParams(
            context = this,
            isPlaying = latestIsPlaying,
            videoWidth = latestVideoWidth,
            videoHeight = latestVideoHeight
        )
        runCatching { enterPictureInPictureMode(params) }
    }

    private fun updatePipParamsSafely() {
        if (!deviceSupportsPip(this) || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val params = buildVideoPipParams(
            context = this,
            isPlaying = latestIsPlaying && !playbackBridge.backgroundAudioEnabled.value,
            videoWidth = latestVideoWidth,
            videoHeight = latestVideoHeight
        )
        runCatching { setPictureInPictureParams(params) }
    }

    private fun updateKeepScreenOn(playing: Boolean) {
        if (playing) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun updateSystemBars(visible: Boolean) {
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        if (visible) {
            insets.show(WindowInsetsCompat.Type.systemBars())
        } else {
            insets.hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private suspend fun resolveCloudVideoTarget(
        internalId: String,
        onProgress: (Float?, String) -> Unit
    ): Result<ResolvedVideoSource> = withContext(Dispatchers.IO) {
        onProgress(null, "Connecting...")
        val streamResult = storageRepository.prepareVideoStreamTarget(internalId)
        streamResult.fold(
            onSuccess = { target ->
                when (target) {
                    is VideoPlayTarget.LocalFile -> {
                        storageRepository.setActiveVideoStream(internalId, null)
                        Result.success(
                            ResolvedVideoSource(
                                uri = Uri.fromFile(target.file),
                                mimeType = null,
                                isNetworkStream = false
                            )
                        )
                    }
                    is VideoPlayTarget.CloudStream -> {
                        storageRepository.setActiveVideoStream(internalId, target.fileId)
                        val resolvedMime = VideoPlayerMath.resolveVideoMimeType(
                            mimeTypeHint = target.mimeType,
                            fileName = target.fileName
                        )
                        Result.success(
                            ResolvedVideoSource(
                                uri = VideoPlaybackBridge.buildTdLibStreamUri(
                                    fileId = target.fileId,
                                    fileSize = target.fileSize,
                                    fileName = target.fileName,
                                    mimeType = resolvedMime.orEmpty(),
                                    internalId = internalId
                                ),
                                mimeType = resolvedMime,
                                isNetworkStream = true
                            )
                        )
                    }
                }
            },
            onFailure = {
                // Fallback: download first with progress indicator, then play local file.
                onProgress(null, "Downloading video...")
                val progressJob = lifecycleScope.launch(Dispatchers.IO) {
                    val fileId = runCatching { storageRepository.observeFileById(internalId).firstOrNull()?.telegramFileId }.getOrNull()
                    if (fileId != null) {
                        storageRepository.activeDownloadProgress.collect { map ->
                            val frac = map[fileId]?.coerceIn(0f, 1f) ?: return@collect
                            onProgress(frac, "Downloading ${(frac * 100).toInt()}%")
                        }
                    }
                }
                try {
                    val fileResult = storageRepository.prepareFileForViewing(internalId)
                    fileResult.map { file: File ->
                        ResolvedVideoSource(
                            uri = Uri.fromFile(file),
                            mimeType = null,
                            isNetworkStream = false
                        )
                    }
                } finally {
                    progressJob.cancel()
                }
            }
        )
    }

    private fun parseLaunchRequest(intent: Intent?): PlayerLaunchRequest? {
        if (intent == null) return null
        val cloudId = intent.getStringExtra(EXTRA_CLOUD_INTERNAL_ID)?.takeIf { it.isNotBlank() }
        val explicitUri = intent.getStringExtra(EXTRA_URI_STRING)?.takeIf { it.isNotBlank() }?.let(Uri::parse)
            ?: intent.data
        val rawTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() }
        val mimeType = intent.getStringExtra(EXTRA_MIME_TYPE)?.takeIf { it.isNotBlank() }
            ?: intent.type
        val startPosMs = intent.getLongExtra(EXTRA_START_POSITION_MS, 0L).coerceAtLeast(0L)

        val isVault = intent.getBooleanExtra(EXTRA_IS_VAULT, false)

        if (cloudId != null) {
            return PlayerLaunchRequest(
                mediaKey = "cloud:$cloudId",
                cloudInternalId = cloudId,
                uri = null,
                title = rawTitle ?: "Video",
                mimeType = mimeType,
                startPositionMs = startPosMs,
                isVault = isVault
            )
        }
        if (explicitUri != null) {
            val resolvedName = rawTitle ?: queryDisplayName(explicitUri) ?: "Video"
            return PlayerLaunchRequest(
                mediaKey = "uri:$explicitUri",
                cloudInternalId = null,
                uri = explicitUri,
                title = resolvedName,
                mimeType = mimeType,
                startPositionMs = startPosMs,
                isVault = isVault
            )
        }
        return null
    }

    private fun queryDisplayName(uri: Uri): String? {
        if (uri.scheme == "content") {
            runCatching {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) {
                        val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) return c.getString(idx)?.takeIf { it.isNotBlank() }
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    companion object {
        const val EXTRA_CLOUD_INTERNAL_ID = "extra_cloud_internal_id"
        const val EXTRA_URI_STRING = "extra_uri_string"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_MIME_TYPE = "extra_mime_type"
        const val EXTRA_START_POSITION_MS = "extra_start_position_ms"
        const val EXTRA_IS_VAULT = "extra_is_vault"

        fun createIntentForCloudVideo(
            context: Context,
            internalId: String,
            title: String,
            mimeType: String? = null,
            startPositionMs: Long = 0L,
            isVault: Boolean = false
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_CLOUD_INTERNAL_ID, internalId)
            putExtra(EXTRA_TITLE, title)
            if (!mimeType.isNullOrBlank()) putExtra(EXTRA_MIME_TYPE, mimeType)
            if (startPositionMs > 0L) putExtra(EXTRA_START_POSITION_MS, startPositionMs)
            putExtra(EXTRA_IS_VAULT, isVault)
        }

        fun createIntentForUri(
            context: Context,
            uriString: String,
            title: String,
            mimeType: String? = null,
            startPositionMs: Long = 0L
        ): Intent = Intent(context, PlayerActivity::class.java).apply {
            putExtra(EXTRA_URI_STRING, uriString)
            putExtra(EXTRA_TITLE, title)
            if (!mimeType.isNullOrBlank()) putExtra(EXTRA_MIME_TYPE, mimeType)
            if (startPositionMs > 0L) putExtra(EXTRA_START_POSITION_MS, startPositionMs)
        }

        fun launchCloudVideo(
            context: Context,
            internalId: String,
            title: String,
            mimeType: String? = null,
            startPositionMs: Long = 0L,
            isVault: Boolean = false
        ) {
            context.startActivity(createIntentForCloudVideo(context, internalId, title, mimeType, startPositionMs, isVault))
        }

        fun launchLocalVideo(
            context: Context,
            uriString: String,
            title: String,
            mimeType: String? = null,
            startPositionMs: Long = 0L
        ) {
            context.startActivity(createIntentForUri(context, uriString, title, mimeType, startPositionMs))
        }
    }
}

private data class PlayerLaunchRequest(
    val mediaKey: String,
    val cloudInternalId: String?,
    val uri: Uri?,
    val title: String,
    val mimeType: String?,
    val startPositionMs: Long,
    val isVault: Boolean = false
)

private data class ResolvedVideoSource(
    val uri: Uri,
    val mimeType: String?,
    val isNetworkStream: Boolean
)

@OptIn(UnstableApi::class)
@Composable
private fun PlayerScreenRoot(
    request: PlayerLaunchRequest?,
    controller: MediaController?,
    isInPipMode: Boolean,
    isBackgroundAudioEnabled: Boolean,
    onBack: () -> Unit,
    onTogglePip: () -> Unit,
    onToggleRotation: () -> Unit,
    onToggleBackgroundAudio: (Boolean) -> Unit,
    onUpdateSystemBars: (Boolean) -> Unit,
    onPlaybackInfoChanged: (isPlaying: Boolean, width: Int, height: Int) -> Unit,
    resolveCloudTarget: suspend (String, (Float?, String) -> Unit) -> Result<ResolvedVideoSource>,
    lookupCloudFile: suspend (String) -> CloudFileEntity?,
    playbackBridge: VideoPlaybackBridge
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf<Float?>(null) }
    var downloadLabel by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedPositionMs by remember { mutableLongStateOf(0L) }
    var videoWidth by remember { mutableIntStateOf(16) }
    var videoHeight by remember { mutableIntStateOf(9) }

    var controlsVisible by rememberSaveable { mutableStateOf(true) }
    var isLocked by rememberSaveable { mutableStateOf(false) }
    var isLooping by rememberSaveable { mutableStateOf(false) }
    var playbackSpeed by rememberSaveable { mutableFloatStateOf(1.0f) }
    var aspectRatioMode by remember { mutableStateOf(VideoAspectRatioMode.FIT) }
    var retryNonce by remember { mutableIntStateOf(0) }
    var activeResolvedSource by remember(request?.mediaKey) { mutableStateOf<ResolvedVideoSource?>(null) }
    var showDetailsSheet by remember { mutableStateOf(false) }
    var isLoadingDetails by remember { mutableStateOf(false) }
    var detailsMetadata by remember(request?.mediaKey) { mutableStateOf(VideoDetailedMetadata()) }

    var doubleTapDelta by remember { mutableStateOf<Int?>(null) }
    var doubleTapIsForward by remember { mutableStateOf(true) }
    var lastDoubleTapAtMs by remember { mutableLongStateOf(0L) }
    var statusToast by remember { mutableStateOf<String?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* Playback continues regardless; notification shows if permitted */ }

    fun showToast(message: String) {
        statusToast = message
    }

    LaunchedEffect(statusToast) {
        if (statusToast != null) {
            delay(1_500L)
            statusToast = null
        }
    }

    LaunchedEffect(doubleTapDelta, lastDoubleTapAtMs) {
        if (doubleTapDelta != null) {
            delay(850L)
            if (System.currentTimeMillis() - lastDoubleTapAtMs >= 800L) {
                doubleTapDelta = null
            }
        }
    }

    LaunchedEffect(controlsVisible, isInPipMode) {
        if (!isInPipMode) {
            onUpdateSystemBars(controlsVisible)
        }
    }

    LaunchedEffect(controlsVisible, isPlaying, isLocked, isBuffering, isDownloading, showDetailsSheet) {
        if (controlsVisible && isPlaying && !isBuffering && !isDownloading && !showDetailsSheet) {
            delay(3_500L)
            controlsVisible = false
        }
    }

    // Observe live MediaController state across rotations without restarting playback
    DisposableEffect(controller) {
        if (controller == null) return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                onPlaybackInfoChanged(playing, videoWidth, videoHeight)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    durationMs = controller.duration.coerceAtLeast(0L)
                    errorMessage = null
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    videoWidth = videoSize.width
                    videoHeight = videoSize.height
                    onPlaybackInfoChanged(isPlaying, videoWidth, videoHeight)
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                isLooping = repeatMode == Player.REPEAT_MODE_ONE
            }

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                playbackSpeed = playbackParameters.speed
            }

            override fun onPlayerError(error: PlaybackException) {
                val httpStatus = TeleVaultVideoStreamCache.extractHttpStatusCode(error)
                Log.w(
                    "PlayerActivity",
                    "Player error code=${error.errorCodeName}(${error.errorCode}) http=${httpStatus ?: -1} cause=${error.cause?.message ?: error.message}"
                )
                val decision = VideoPlayerMath.classifyVideoPlaybackError(
                    errorCode = error.errorCode,
                    httpStatusCode = httpStatus,
                    message = error.cause?.message ?: error.message,
                    retryAttempt = VideoPlayerMath.MAX_AUTO_RETRIES
                )
                isBuffering = false
                errorMessage = decision.userMessage
            }
        }
        controller.addListener(listener)
        // Sync initial state immediately after rotation/reconnect
        isPlaying = controller.isPlaying
        isBuffering = controller.playbackState == Player.STATE_BUFFERING
        durationMs = controller.duration.coerceAtLeast(0L)
        positionMs = controller.currentPosition.coerceAtLeast(0L)
        bufferedPositionMs = controller.bufferedPosition.coerceAtLeast(0L)
        isLooping = controller.repeatMode == Player.REPEAT_MODE_ONE
        playbackSpeed = controller.playbackParameters.speed
        onDispose {
            controller.removeListener(listener)
        }
    }

    // Position ticker
    LaunchedEffect(controller) {
        if (controller == null) return@LaunchedEffect
        while (isActive) {
            positionMs = controller.currentPosition.coerceAtLeast(0L)
            bufferedPositionMs = controller.bufferedPosition.coerceAtLeast(0L)
            val dur = controller.duration
            if (dur > 0L) durationMs = dur
            delay(300L)
        }
    }

    // Load media only when the requested media key changes (so rotation NEVER restarts playback!)
    LaunchedEffect(controller, request?.mediaKey, retryNonce) {
        if (controller == null || request == null) return@LaunchedEffect
        val alreadyLoaded = retryNonce == 0 &&
            playbackBridge.activeMediaKey == request.mediaKey &&
            controller.mediaItemCount > 0 &&
            controller.playbackState != Player.STATE_IDLE
        if (alreadyLoaded) {
            return@LaunchedEffect
        }

        errorMessage = null
        val resolved: ResolvedVideoSource = if (request.cloudInternalId != null) {
            isDownloading = true
            downloadProgress = null
            downloadLabel = "Connecting..."
            val res = resolveCloudTarget(request.cloudInternalId) { prog, label ->
                downloadProgress = prog
                downloadLabel = label
            }
            isDownloading = false
            downloadProgress = null
            downloadLabel = null
            res.getOrElse { err ->
                errorMessage = err.message ?: "Unable to stream video."
                return@LaunchedEffect
            }
        } else {
            val uri = request.uri ?: run {
                errorMessage = "No video source provided."
                return@LaunchedEffect
            }
            val isHttp = uri.scheme.equals("http", ignoreCase = true) ||
                uri.scheme.equals("https", ignoreCase = true)
            ResolvedVideoSource(uri = uri, mimeType = request.mimeType, isNetworkStream = isHttp)
        }

        activeResolvedSource = resolved
        playbackBridge.activeMediaKey = request.mediaKey
        playbackBridge.activeTitle = request.title
        playbackBridge.activeInternalId = request.cloudInternalId
        playbackBridge.updateWakeMode(resolved.isNetworkStream)

        val resolvedMime: String? = resolved.mimeType?.takeIf { it.isNotBlank() }
            ?: VideoPlayerMath.resolveVideoMimeType(
                mimeTypeHint = request.mimeType,
                fileName = request.title,
                uriString = resolved.uri.toString()
            )
            ?: withContext<String?>(Dispatchers.IO) {
                TeleVaultVideoStreamCache.sniffLocalOrUriVideoMime(context, resolved.uri)
            }
        val itemBuilder = MediaItem.Builder()
            .setMediaId(request.mediaKey)
            .setUri(resolved.uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(request.title)
                    .build()
            )
        if (!resolvedMime.isNullOrBlank()) {
            itemBuilder.setMimeType(resolvedMime)
        }

        controller.setMediaItem(itemBuilder.build(), request.startPositionMs)
        controller.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        controller.setPlaybackSpeed(playbackSpeed)
        controller.prepare()
        controller.playWhenReady = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PlayerDarkColors.Background)
    ) {
        if (controller != null) {
            AndroidView(
                factory = { ctx ->
                    val view = LayoutInflater.from(ctx)
                        .inflate(R.layout.televault_player_view, null, false) as PlayerView
                    view.apply {
                        useController = false
                        setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                        setShutterBackgroundColor(AndroidColor.BLACK)
                        keepScreenOn = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        player = controller
                        resizeMode = aspectRatioMode.toResizeMode()
                    }
                },
                update = { view ->
                    if (view.player !== controller) view.player = controller
                    val desiredResize = aspectRatioMode.toResizeMode()
                    if (view.resizeMode != desiredResize) view.resizeMode = desiredResize
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        VideoPlayerOverlay(
            title = request?.title ?: "Video",
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            isDownloading = isDownloading,
            downloadProgress = downloadProgress,
            downloadLabel = downloadLabel,
            errorMessage = errorMessage,
            positionMs = positionMs,
            durationMs = durationMs,
            bufferedPositionMs = bufferedPositionMs,
            controlsVisible = controlsVisible,
            isLocked = isLocked,
            isLooping = isLooping,
            isBackgroundAudioEnabled = isBackgroundAudioEnabled,
            playbackSpeed = playbackSpeed,
            aspectRatioMode = aspectRatioMode,
            supportsPip = deviceSupportsPip(context),
            isInPipMode = isInPipMode,
            doubleTapDeltaSeconds = doubleTapDelta,
            doubleTapIsForward = doubleTapIsForward,
            statusToast = statusToast,
            onBack = onBack,
            onToggleControls = { controlsVisible = !controlsVisible },
            onDoubleTapSeek = { isForward ->
                val now = System.currentTimeMillis()
                val nextDelta = VideoPlayerMath.accumulateDoubleTapDeltaSeconds(
                    previousDeltaSeconds = doubleTapDelta ?: 0,
                    previousIsForward = doubleTapIsForward,
                    previousTapTimestampMs = lastDoubleTapAtMs,
                    nowMs = now,
                    isForward = isForward
                )
                doubleTapIsForward = isForward
                doubleTapDelta = nextDelta
                lastDoubleTapAtMs = now
                controller?.let { ctrl ->
                    val stepMs = if (isForward) 10_000L else -10_000L
                    val maxDur = ctrl.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                    val target = (ctrl.currentPosition + stepMs).coerceIn(0L, maxDur)
                    ctrl.seekTo(target)
                    positionMs = target
                }
            },
            onTogglePlayPause = {
                controller?.let { ctrl ->
                    if (ctrl.isPlaying) ctrl.pause() else ctrl.play()
                }
                controlsVisible = true
            },
            onSeekByMs = { deltaMs ->
                controller?.let { ctrl ->
                    val maxDur = ctrl.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                    val target = (ctrl.currentPosition + deltaMs).coerceIn(0L, maxDur)
                    ctrl.seekTo(target)
                    positionMs = target
                }
                controlsVisible = true
            },
            onSeekToMs = { targetMs ->
                controller?.seekTo(targetMs.coerceAtLeast(0L))
                positionMs = targetMs.coerceAtLeast(0L)
                controlsVisible = true
            },
            onToggleLock = {
                isLocked = !isLocked
                controlsVisible = true
                showToast(if (isLocked) "Locked" else "Unlocked")
            },
            onTogglePip = onTogglePip,
            onToggleRotation = onToggleRotation,
            onCycleAspectRatio = {
                aspectRatioMode = aspectRatioMode.next()
                showToast(aspectRatioMode.label)
                controlsVisible = true
            },
            onSelectSpeed = { speed ->
                playbackSpeed = speed
                controller?.setPlaybackSpeed(speed)
                showToast(VideoPlayerMath.formatSpeedLabel(speed))
                controlsVisible = true
            },
            onToggleLoop = {
                val next = !isLooping
                isLooping = next
                controller?.repeatMode = if (next) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                showToast(if (next) "Loop on" else "Loop off")
                controlsVisible = true
            },
            onToggleBackgroundAudio = {
                val next = !isBackgroundAudioEnabled
                if (next && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val granted = ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                    if (!granted) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                onToggleBackgroundAudio(next)
                showToast(if (next) "Background audio on" else "Background audio off")
                controlsVisible = true
            },
            onRetry = {
                errorMessage = null
                retryNonce += 1
            },
            showDetailsSheet = showDetailsSheet,
            detailsMetadata = detailsMetadata,
            isLoadingDetails = isLoadingDetails,
            onOpenDetails = {
                showDetailsSheet = true
                controlsVisible = true
                val liveHints = VideoMetadataExtractor.captureLivePlayerHints(controller)
                val targetUri = activeResolvedSource?.uri ?: request?.uri
                val targetMime = activeResolvedSource?.mimeType ?: request?.mimeType
                val cloudId = request?.cloudInternalId
                val isStream = activeResolvedSource?.isNetworkStream ?: false
                isLoadingDetails = true
                scope.launch {
                    val cloudEntity = cloudId?.let { lookupCloudFile(it) }
                    detailsMetadata = VideoMetadataExtractor.extract(
                        context = context,
                        uri = targetUri,
                        titleHint = request?.title,
                        mimeTypeHint = targetMime,
                        cloudFile = cloudEntity,
                        liveHints = liveHints,
                        isCloudStream = isStream
                    )
                    isLoadingDetails = false
                }
            },
            onDismissDetails = {
                showDetailsSheet = false
            }
        )
    }
}
