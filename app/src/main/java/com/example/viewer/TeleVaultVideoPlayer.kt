package com.example.viewer

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.util.Log
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.player.TeleVaultMediaCodecSelector
import com.example.player.TeleVaultVideoStreamCache
import com.example.share.ShareSheetHelper
import com.example.database.MediaItemEntity
import com.example.storage.DeleteMediaScope
import com.example.storage.DownloadToGalleryOutcome
import com.example.storage.MediaTransferKind
import com.example.storage.MediaTransferState
import com.example.storage.MediaTransferStatus
import com.example.storage.PreparedSharePayload
import com.example.storage.TrashRestoreSnapshot
import com.example.storage.VideoPlayTarget
import com.example.ui.theme.NeuDialog
import com.example.ui.theme.NeuPillButton
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(UnstableApi::class)
@Composable
fun TeleVaultVideoPlayer(
    videos: List<MediaItemEntity>,
    initialMediaId: String,
    transferStates: Map<String, MediaTransferState>,
    onBack: () -> Unit,
    onPrepareVideoStreamTarget: suspend (String) -> VideoPlayTarget?,
    onCreateTdLibStreamFactory: (fileId: Int, fileSize: Long) -> TdLibVideoDataSource.Factory,
    onRefreshTdLibFileId: (suspend (String) -> Int?)? = null,
    onUpdatePlaybackPosition: (mediaId: String, positionMs: Long) -> Unit,
    onUpdateSubtitleUri: (mediaId: String, subtitleUri: String?) -> Unit,
    onPlayAudioInBackground: (
        mediaId: String,
        title: String,
        uri: Uri,
        mimeType: String,
        positionMs: Long,
        speed: Float,
        durationMs: Long
    ) -> Unit,
    onBackup: (MediaItemEntity) -> Unit,
    onDownloadToGallery: suspend (MediaItemEntity) -> DownloadToGalleryOutcome,
    onCancelDownload: (MediaItemEntity) -> Unit,
    onPrepareShare: suspend (MediaItemEntity, (Int) -> Unit) -> Result<PreparedSharePayload>,
    onCancelShare: (MediaItemEntity) -> Unit,
    onCleanupShareTemp: (File?) -> Unit,
    onMoveToTrash: suspend (MediaItemEntity, DeleteMediaScope) -> Result<TrashRestoreSnapshot>,
    onRestoreTrash: suspend (TrashRestoreSnapshot) -> Result<Unit>,
    onRequestDeviceDelete: (Uri, onDeleted: () -> Unit) -> Unit,
    onRefreshGallery: () -> Unit,
    onNotifyUser: (String) -> Unit
) {
    val context = LocalContext.current
    val activity = remember(context) { context as? Activity }
    val scope = rememberCoroutineScope()
    val palette = TeleVaultTheme.colors
    val pipController = LocalTeleVaultPipController.current
    val isInPip = pipController?.isInPictureInPicture == true
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val frameExtractor = remember(context) { LocalVideoFrameExtractor(context) }

    val safeVideos = remember(videos) { videos.ifEmpty { emptyList() } }
    var currentMediaId by remember(initialMediaId) {
        mutableStateOf(initialMediaId.ifBlank { safeVideos.firstOrNull()?.id.orEmpty() })
    }
    val resolvedIndex = safeVideos.indexOfFirst { it.id == currentMediaId }
    val currentIndex = if (resolvedIndex >= 0) resolvedIndex else 0
    val currentItem = safeVideos.getOrNull(currentIndex)
    if (currentItem == null) {
        LaunchedEffect(Unit) { onBack() }
        return
    }
    LaunchedEffect(currentItem.id) {
        if (currentMediaId != currentItem.id) {
            currentMediaId = currentItem.id
        }
    }

    var isChromeVisible by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var showUnlockPillBriefly by remember { mutableStateOf(false) }
    var chromeInteractionTick by remember { mutableIntStateOf(0) }

    var isPlaying by remember { mutableStateOf(false) }
    var isBuffering by remember { mutableStateOf(true) }
    var isLoadingSource by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var preferSoftwareDecoder by remember(currentItem.id) { mutableStateOf(false) }
    var retryToken by remember(currentItem.id) { mutableIntStateOf(0) }
    var retryAttempt by remember(currentItem.id) { mutableIntStateOf(0) }
    var forcedRefreshFileId by remember(currentItem.id) { mutableStateOf<Int?>(null) }
    var retryJob by remember { mutableStateOf<Job?>(null) }
    var pendingRebuildSeekPos by remember { mutableStateOf<Long?>(null) }
    var pendingRebuildPlayWhenReady by remember { mutableStateOf<Boolean?>(null) }
    var positionMs by remember { mutableLongStateOf(currentItem.playbackPositionMs.coerceAtLeast(0L)) }
    var bufferedPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(currentItem.durationMs.coerceAtLeast(0L)) }
    var isLooping by remember { mutableStateOf(false) }
    var autoplayNext by remember { mutableStateOf(true) }
    var isLandscapeLocked by remember { mutableStateOf(false) }

    // Per-video remembered speed map + current active speed
    val sessionSpeeds = remember { mutableMapOf<String, Float>() }
    var selectedSpeed by remember(currentItem.id) {
        mutableFloatStateOf(sessionSpeeds[currentItem.id] ?: 1.0f)
    }
    var isHolding2xSpeed by remember { mutableStateOf(false) }

    // Quality & Subtitle track state
    var qualityOptions by remember { mutableStateOf<List<VideoQualityOption>>(emptyList()) }
    var selectedQualityId by remember(currentItem.id) { mutableStateOf("auto") }
    var subtitleOptions by remember { mutableStateOf<List<SubtitleTrackOption>>(emptyList()) }
    var selectedSubtitleId by remember(currentItem.id) { mutableStateOf("off") }
    var technicalMeta by remember(currentItem.id) { mutableStateOf(VideoTechnicalMetadata()) }
    var detailedMeta by remember(currentItem.id) { mutableStateOf(VideoDetailedMetadata()) }

    // Source / cloud stream state
    var activeStreamUri by remember(currentItem.id) { mutableStateOf<Uri?>(null) }
    var isCloudStream by remember(currentItem.id) { mutableStateOf(false) }
    var activeLocalFile by remember(currentItem.id) { mutableStateOf<File?>(null) }
    var activeContentUri by remember(currentItem.id) { mutableStateOf<Uri?>(null) }
    var handedOffToBgAudio by remember { mutableStateOf(false) }

    // Gesture & Seek preview state
    var hudState by remember { mutableStateOf<VideoGestureHudState>(VideoGestureHudState.None) }
    var scrubPreviewBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var lastTapDeltaSeconds by remember { mutableIntStateOf(0) }
    var lastTapIsForward by remember { mutableStateOf(true) }
    var lastTapEpochMs by remember { mutableLongStateOf(0L) }
    var currentBrightness by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
        )
    }

    // Bottom sheets / dialogs
    var showSpeedSheet by remember { mutableStateOf(false) }
    var showQualitySheet by remember { mutableStateOf(false) }
    var showSubtitleSheet by remember { mutableStateOf(false) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var shareProgressItem by remember { mutableStateOf<MediaItemEntity?>(null) }
    var shareProgressPercent by remember { mutableIntStateOf(0) }
    var shareJob by remember { mutableStateOf<Job?>(null) }
    var downloadErrorDialogMsg by remember { mutableStateOf<String?>(null) }
    var autoplayCountdownSec by remember(currentItem.id) { mutableIntStateOf(0) }

    val currentItemState by rememberUpdatedState(currentItem)
    val currentIndexState by rememberUpdatedState(currentIndex)
    val safeVideosCountState by rememberUpdatedState(safeVideos.size)
    val isLoopingState by rememberUpdatedState(isLooping)
    val autoplayNextState by rememberUpdatedState(autoplayNext)
    val preferSoftwareState by rememberUpdatedState(preferSoftwareDecoder)
    val retryAttemptState by rememberUpdatedState(retryAttempt)
    val onRefreshTdLibFileIdState by rememberUpdatedState(onRefreshTdLibFileId)

    // Delegating DataSource: routes TDLib `televault-stream://` through the shared bounded
    // SimpleCache (keyed on stable internalId) and keeps local/content URIs uncached.
    val delegatingDataSourceFactory = remember(context) {
        val defaultFactory = DefaultDataSource.Factory(context)
        val rawCloudFactory = DataSource.Factory {
            object : DataSource {
                private var delegate: DataSource? = null
                private val listeners = mutableListOf<TransferListener>()

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners += transferListener
                    delegate?.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val uri = dataSpec.uri
                    val fileId = TdLibVideoDataSource.parseFileId(uri)
                        ?: throw IOException("Missing TDLib fileId in $uri")
                    val fileSize = uri.getQueryParameter("size")?.toLongOrNull() ?: 0L
                    val resolved = onCreateTdLibStreamFactory(fileId, fileSize).createDataSource()
                    listeners.forEach { resolved.addTransferListener(it) }
                    delegate = resolved
                    return resolved.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = delegate?.uri

                override fun getResponseHeaders(): MutableMap<String, MutableList<String>> =
                    delegate?.responseHeaders ?: mutableMapOf()

                override fun close() {
                    try {
                        delegate?.close()
                    } finally {
                        delegate = null
                    }
                }
            }
        }
        val streamCache = TeleVaultVideoStreamCache.getOrCreate(context)
        val cachedCloudFactory = if (streamCache != null) {
            CacheDataSource.Factory()
                .setCache(streamCache)
                .setCacheKeyFactory { dataSpec ->
                    TeleVaultVideoStreamCache.buildCacheKey(dataSpec.uri, dataSpec.key)
                }
                .setUpstreamDataSourceFactory(rawCloudFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            rawCloudFactory
        }
        DataSource.Factory {
            object : DataSource {
                private var delegate: DataSource? = null
                private val listeners = mutableListOf<TransferListener>()

                override fun addTransferListener(transferListener: TransferListener) {
                    listeners += transferListener
                    delegate?.addTransferListener(transferListener)
                }

                override fun open(dataSpec: DataSpec): Long {
                    val resolved = if (TeleVaultVideoStreamCache.isCloudStreamUri(dataSpec.uri)) {
                        cachedCloudFactory.createDataSource()
                    } else {
                        defaultFactory.createDataSource()
                    }
                    listeners.forEach { resolved.addTransferListener(it) }
                    delegate = resolved
                    return resolved.open(dataSpec)
                }

                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

                override fun getUri(): Uri? = delegate?.uri

                override fun getResponseHeaders(): MutableMap<String, MutableList<String>> =
                    delegate?.responseHeaders ?: mutableMapOf()

                override fun close() {
                    try {
                        delegate?.close()
                    } finally {
                        delegate = null
                    }
                }
            }
        }
    }

    val exoPlayer = remember(context, preferSoftwareDecoder) {
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()
        val renderersFactory = DefaultRenderersFactory(context)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(TeleVaultMediaCodecSelector(preferSoftwareDecoder))
        ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(
                    delegatingDataSourceFactory,
                    TeleVaultVideoStreamCache.buildTunedExtractorsFactory()
                )
            )
            .setLoadControl(TeleVaultVideoStreamCache.buildTunedLoadControl())
            .setAudioAttributes(audioAttrs, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .build()
    }

    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }

    // Update quality & subtitle tracks helper
    fun refreshTrackOptions(tracks: Tracks) {
        val videoOpts = mutableListOf<VideoQualityOption>()
        videoOpts += VideoQualityOption(id = "auto", label = "Auto", isAuto = true)
        val subOpts = mutableListOf<SubtitleTrackOption>()
        subOpts += SubtitleTrackOption(id = "off", label = "Off", isOff = true)

        tracks.groups.forEachIndexed { gIdx, group ->
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    for (tIdx in 0 until group.length) {
                        if (group.isTrackSupported(tIdx)) {
                            val fmt = group.getTrackFormat(tIdx)
                            val height = fmt.height
                            val label = if (height > 0) "${height}p" else "Track ${tIdx + 1}"
                            videoOpts += VideoQualityOption(
                                id = "v_${gIdx}_$tIdx",
                                label = label,
                                width = fmt.width,
                                height = height,
                                bitrate = fmt.bitrate,
                                groupIndex = gIdx,
                                trackIndex = tIdx
                            )
                            if (fmt.sampleMimeType != null || fmt.codecs != null) {
                                technicalMeta = technicalMeta.copy(
                                    width = fmt.width.takeIf { it > 0 } ?: technicalMeta.width,
                                    height = fmt.height.takeIf { it > 0 } ?: technicalMeta.height,
                                    videoCodec = fmt.codecs ?: fmt.sampleMimeType ?: technicalMeta.videoCodec,
                                    videoBitrateBps = fmt.bitrate.takeIf { it > 0 } ?: technicalMeta.videoBitrateBps,
                                    frameRate = fmt.frameRate.takeIf { it > 0f } ?: technicalMeta.frameRate
                                )
                            }
                        }
                    }
                }
                C.TRACK_TYPE_AUDIO -> {
                    for (tIdx in 0 until group.length) {
                        if (group.isTrackSelected(tIdx)) {
                            val fmt = group.getTrackFormat(tIdx)
                            technicalMeta = technicalMeta.copy(
                                audioCodec = fmt.codecs ?: fmt.sampleMimeType ?: technicalMeta.audioCodec,
                                sampleRateHz = fmt.sampleRate.takeIf { it > 0 } ?: technicalMeta.sampleRateHz
                            )
                        }
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (tIdx in 0 until group.length) {
                        if (group.isTrackSupported(tIdx)) {
                            val fmt = group.getTrackFormat(tIdx)
                            val label = fmt.label?.takeIf { it.isNotBlank() }
                                ?: fmt.language?.uppercase()
                                ?: "Subtitles ${subOpts.size}"
                            val optId = "t_${gIdx}_$tIdx"
                            subOpts += SubtitleTrackOption(
                                id = optId,
                                label = label,
                                language = fmt.language,
                                groupIndex = gIdx,
                                trackIndex = tIdx
                            )
                            if (group.isTrackSelected(tIdx)) {
                                selectedSubtitleId = optId
                            }
                        }
                    }
                }
            }
        }
        qualityOptions = videoOpts
        subtitleOptions = subOpts
    }

    // Player listener
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (!playing) {
                    val item = currentItemState
                    val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    onUpdatePlaybackPosition(item.id, pos)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    isLoadingSource = false
                    loadError = null
                    retryAttempt = 0
                    retryJob?.cancel()
                    durationMs = exoPlayer.duration.takeIf { it > 0L } ?: currentItemState.durationMs
                    technicalMeta = technicalMeta.copy(durationMs = durationMs)
                } else if (playbackState == Player.STATE_ENDED) {
                    val endedItem = currentItemState
                    onUpdatePlaybackPosition(endedItem.id, 0L)
                    positionMs = 0L
                    if (!isLoopingState && autoplayNextState && currentIndexState < safeVideosCountState - 1) {
                        autoplayCountdownSec = 3
                    }
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                refreshTrackOptions(tracks)
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    technicalMeta = technicalMeta.copy(width = videoSize.width, height = videoSize.height)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val httpStatus = TeleVaultVideoStreamCache.extractHttpStatusCode(error)
                val attempt = retryAttemptState
                Log.w(
                    "TeleVaultVideoPlayer",
                    "Video error code=${error.errorCodeName}(${error.errorCode}) http=${httpStatus ?: -1} " +
                        "attempt=$attempt sw=$preferSoftwareState cause=${error.cause?.message ?: error.message}"
                )
                val decision = VideoPlayerMath.classifyVideoPlaybackError(
                    errorCode = error.errorCode,
                    httpStatusCode = httpStatus,
                    message = error.cause?.message ?: error.message,
                    retryAttempt = attempt
                )
                if (decision.isCodecError && !preferSoftwareState) {
                    retryJob?.cancel()
                    pendingRebuildSeekPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    pendingRebuildPlayWhenReady = exoPlayer.playWhenReady
                    isBuffering = true
                    isLoadingSource = true
                    loadError = null
                    preferSoftwareDecoder = true
                    return
                }
                if (decision.shouldRetry) {
                    val failedItem = currentItemState
                    val savedPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val shouldPlay = exoPlayer.playWhenReady
                    retryAttempt = attempt + 1
                    isBuffering = true
                    loadError = null
                    retryJob?.cancel()
                    retryJob = scope.launch {
                        delay(decision.backoffMs)
                        if (currentItemState.id != failedItem.id) return@launch
                        val cloudId = failedItem.cloudInternalId
                        if (decision.shouldRefreshSource && !cloudId.isNullOrBlank()) {
                            val refreshedId = onRefreshTdLibFileIdState?.invoke(cloudId)
                            if (refreshedId != null && refreshedId > 0) {
                                forcedRefreshFileId = refreshedId
                            }
                            pendingRebuildSeekPos = savedPos
                            pendingRebuildPlayWhenReady = shouldPlay
                            retryToken += 1
                        } else {
                            exoPlayer.seekTo(savedPos)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = shouldPlay
                        }
                    }
                    return
                }
                isBuffering = false
                isLoadingSource = false
                loadError = decision.userMessage
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            retryJob?.cancel()
            exoPlayer.removeListener(listener)
            onUpdatePlaybackPosition(currentItemState.id, exoPlayer.currentPosition.coerceAtLeast(0L))
            exoPlayer.release()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            retryJob?.cancel()
            frameExtractor.clear()
        }
    }

    // Load active video into ExoPlayer
    fun buildMediaItemFor(
        item: MediaItemEntity,
        uri: Uri,
        externalSubtitleUri: String?,
        resolvedMimeType: String?
    ): MediaItem {
        val builder = MediaItem.Builder()
            .setMediaId(item.id)
            .setUri(uri)
        if (!resolvedMimeType.isNullOrBlank()) {
            builder.setMimeType(resolvedMimeType)
        }
        if (!externalSubtitleUri.isNullOrBlank()) {
            val subUri = Uri.parse(externalSubtitleUri)
            val subConfig = MediaItem.SubtitleConfiguration.Builder(subUri)
                .setMimeType(VideoPlayerMath.inferSubtitleMimeType(externalSubtitleUri))
                .setLanguage("und")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            builder.setSubtitleConfigurations(listOf(subConfig))
        }
        return builder.build()
    }

    LaunchedEffect(currentItem.id, retryToken, exoPlayer) {
        isLoadingSource = true
        isBuffering = true
        loadError = null
        autoplayCountdownSec = 0
        handedOffToBgAudio = false
        scrubPreviewBitmap = null

        val speed = sessionSpeeds[currentItem.id] ?: 1.0f
        selectedSpeed = speed
        exoPlayer.playbackParameters = PlaybackParameters(speed)
        exoPlayer.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF

        var resolvedUri: Uri? = null
        var cloudStreaming = false
        var localFile: File? = null
        var contentUri: Uri? = null

        val localUriStr = currentItem.localUri
        if (!localUriStr.isNullOrBlank()) {
            val parsed = runCatching { Uri.parse(localUriStr) }.getOrNull()
            if (parsed != null) {
                val readable: Boolean = withContext<Boolean>(Dispatchers.IO) {
                    if (parsed.scheme == "file") {
                        val f = parsed.path?.let(::File)
                        if (f != null && f.exists() && f.length() > 0L) {
                            localFile = f
                            true
                        } else false
                    } else {
                        runCatching {
                            context.contentResolver.openAssetFileDescriptor(parsed, "r")?.use { it.length != 0L } ?: false
                        }.getOrDefault(false).also { ok ->
                            if (ok) contentUri = parsed
                        }
                    }
                }
                if (readable) {
                    resolvedUri = parsed
                }
            }
        }

        if (resolvedUri == null && !currentItem.cloudInternalId.isNullOrBlank()) {
            val refreshedOverride = forcedRefreshFileId
            forcedRefreshFileId = null
            if (refreshedOverride != null && refreshedOverride > 0) {
                resolvedUri = TdLibVideoDataSource.buildCloudStreamUri(
                    fileId = refreshedOverride,
                    internalId = currentItem.cloudInternalId,
                    fileSize = currentItem.size
                )
                cloudStreaming = true
            } else {
                when (val target = onPrepareVideoStreamTarget(currentItem.cloudInternalId)) {
                    is VideoPlayTarget.LocalFile -> {
                        localFile = target.file
                        resolvedUri = Uri.fromFile(target.file)
                        cloudStreaming = false
                    }
                    is VideoPlayTarget.CloudStream -> {
                        resolvedUri = TdLibVideoDataSource.buildCloudStreamUri(
                            fileId = target.fileId,
                            internalId = currentItem.cloudInternalId,
                            fileSize = target.fileSize
                        )
                        cloudStreaming = true
                    }
                    null -> Unit
                }
            }
        }

        if (resolvedUri == null) {
            isLoadingSource = false
            isBuffering = false
            loadError = "Video source is unavailable. Tap Retry to try again."
            return@LaunchedEffect
        }

        activeStreamUri = resolvedUri
        isCloudStream = cloudStreaming
        activeLocalFile = localFile
        activeContentUri = contentUri
        exoPlayer.setWakeMode(if (cloudStreaming) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)

        val resolvedMime: String? = VideoPlayerMath.resolveVideoMimeType(
            mimeTypeHint = currentItem.mimeType,
            fileName = currentItem.displayName,
            uriString = resolvedUri.toString()
        ) ?: if (!cloudStreaming) {
            withContext<String?>(Dispatchers.IO) {
                TeleVaultVideoStreamCache.sniffLocalOrUriVideoMime(context, resolvedUri)
            }
        } else {
            null
        }

        val resumePos = pendingRebuildSeekPos ?: currentItem.playbackPositionMs.coerceAtLeast(0L)
        val shouldPlay = pendingRebuildPlayWhenReady ?: true
        pendingRebuildSeekPos = null
        pendingRebuildPlayWhenReady = null
        positionMs = resumePos
        val mediaItem = buildMediaItemFor(currentItem, resolvedUri, currentItem.subtitleUri, resolvedMime)
        exoPlayer.setMediaItem(mediaItem, resumePos)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = shouldPlay
    }

    // Poll playback position (250ms) and persist to Room every 5s while playing
    LaunchedEffect(exoPlayer, currentItem.id) {
        var lastSavedMs = 0L
        while (isActive) {
            val livePos = exoPlayer.currentPosition.coerceAtLeast(0L)
            val liveBuf = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            val liveDur = exoPlayer.duration.takeIf { it > 0L } ?: durationMs
            positionMs = livePos
            bufferedPositionMs = liveBuf
            if (liveDur > 0L) durationMs = liveDur
            val now = System.currentTimeMillis()
            if (exoPlayer.isPlaying && (now - lastSavedMs >= 5_000L)) {
                lastSavedMs = now
                onUpdatePlaybackPosition(currentItem.id, livePos)
            }
            delay(250L)
        }
    }

    // Autoplay Next countdown
    LaunchedEffect(autoplayCountdownSec, currentIndex, safeVideos.size) {
        if (autoplayCountdownSec > 0) {
            delay(1_000L)
            val nextSec = autoplayCountdownSec - 1
            if (nextSec <= 0 && currentIndex < safeVideos.lastIndex) {
                onUpdatePlaybackPosition(currentItem.id, 0L)
                safeVideos.getOrNull(currentIndex + 1)?.let { currentMediaId = it.id }
            } else {
                autoplayCountdownSec = nextSec
            }
        }
    }

    // Extract full technical & file metadata whenever the Details sheet opens without touching playback
    LaunchedEffect(showInfoSheet, currentItem.id, activeStreamUri, isCloudStream) {
        if (showInfoSheet) {
            val hints = VideoMetadataExtractor.captureLivePlayerHints(exoPlayer)
            val targetUri = activeLocalFile?.let(Uri::fromFile) ?: activeContentUri ?: activeStreamUri
            detailedMeta = VideoMetadataExtractor.extract(
                context = context,
                uri = targetUri,
                titleHint = currentItem.displayName,
                mimeTypeHint = currentItem.mimeType,
                mediaItem = currentItem,
                technicalMeta = technicalMeta,
                liveHints = hints,
                isCloudStream = isCloudStream
            )
        }
    }

    // Auto-hide chrome after 3s while playing
    LaunchedEffect(isChromeVisible, isPlaying, isLocked, chromeInteractionTick, showSpeedSheet, showQualitySheet, showSubtitleSheet, showInfoSheet, showDeleteDialog, shareProgressItem) {
        val modalOpen = showSpeedSheet || showQualitySheet || showSubtitleSheet || showInfoSheet || showDeleteDialog || shareProgressItem != null
        if (isChromeVisible && isPlaying && !isLocked && !modalOpen) {
            delay(TeleVaultTheme.ChromeAutoHideDelayMs)
            isChromeVisible = false
        }
    }

    // Flash unlock pill briefly when screen is locked and tapped
    LaunchedEffect(showUnlockPillBriefly) {
        if (showUnlockPillBriefly) {
            delay(2_200L)
            showUnlockPillBriefly = false
        }
    }

    // Keep screen awake only while playing and not in PiP
    DisposableEffect(isPlaying, isInPip, playerViewRef) {
        playerViewRef?.keepScreenOn = isPlaying && !isInPip
        onDispose {
            playerViewRef?.keepScreenOn = false
        }
    }

    // Restore window brightness and orientation on exit
    DisposableEffect(activity) {
        onDispose {
            activity?.let { act ->
                val attrs = act.window.attributes
                if (attrs.screenBrightness >= 0f) {
                    attrs.screenBrightness = -1f
                    act.window.attributes = attrs
                }
                act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }

    // PiP controller + BroadcastReceiver + Android 8+ PiP params sync
    fun enterPipMode() {
        val act = activity ?: return
        if (!deviceSupportsPip(context)) return
        val w = technicalMeta.width.takeIf { it > 0 } ?: currentItem.width.takeIf { it > 0 } ?: 16
        val h = technicalMeta.height.takeIf { it > 0 } ?: currentItem.height.takeIf { it > 0 } ?: 9
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                act.enterPictureInPictureMode(buildVideoPipParams(context, exoPlayer.isPlaying, w, h))
            }
        }
    }

    LaunchedEffect(isPlaying, technicalMeta.width, technicalMeta.height, isInPip) {
        val act = activity ?: return@LaunchedEffect
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && deviceSupportsPip(context)) {
            val w = technicalMeta.width.takeIf { it > 0 } ?: currentItem.width.takeIf { it > 0 } ?: 16
            val h = technicalMeta.height.takeIf { it > 0 } ?: currentItem.height.takeIf { it > 0 } ?: 9
            runCatching {
                act.setPictureInPictureParams(buildVideoPipParams(context, isPlaying, w, h))
            }
        }
    }

    DisposableEffect(pipController, exoPlayer) {
        pipController?.registerPlayerPipHooks(
            canAutoEnter = { exoPlayer.isPlaying && !handedOffToBgAudio },
            enterPip = { enterPipMode() }
        )
        val unregisterReceiver = registerPipRemoteActionReceiver(
            context = context,
            onRewind10s = {
                exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
            },
            onTogglePlayPause = {
                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
            },
            onForward10s = {
                val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur))
            }
        )
        onDispose {
            pipController?.unregisterPlayerPipHooks()
            unregisterReceiver()
        }
    }

    // Lifecycle observer: pause when backgrounded unless PiP or handed off to background audio
    DisposableEffect(lifecycleOwner, isInPip, handedOffToBgAudio) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !isInPip && !handedOffToBgAudio) {
                exoPlayer.pause()
                onUpdatePlaybackPosition(currentItemState.id, exoPlayer.currentPosition.coerceAtLeast(0L))
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Subtitle document picker (.srt / .vtt)
    val subtitlePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { pickedUri ->
        if (pickedUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    pickedUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val uriStr = pickedUri.toString()
            onUpdateSubtitleUri(currentItem.id, uriStr)
            val resumeAt = exoPlayer.currentPosition.coerceAtLeast(0L)
            val wasPlaying = exoPlayer.isPlaying
            val stream = activeStreamUri
            if (stream != null) {
                val resolvedMime = VideoPlayerMath.resolveVideoMimeType(
                    mimeTypeHint = currentItem.mimeType,
                    fileName = currentItem.displayName,
                    uriString = stream.toString()
                )
                val updated = buildMediaItemFor(currentItem, stream, uriStr, resolvedMime)
                exoPlayer.setMediaItem(updated, resumeAt)
                exoPlayer.prepare()
                if (wasPlaying) exoPlayer.play()
                selectedSubtitleId = "external"
            }
            onNotifyUser("Subtitles loaded")
        }
    }

    BackHandler {
        if (isLocked) {
            showUnlockPillBriefly = true
        } else {
            onBack()
        }
    }

    fun selectQuality(option: VideoQualityOption) {
        selectedQualityId = option.id
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        if (!option.isAuto && option.groupIndex >= 0 && option.trackIndex >= 0) {
            val group = exoPlayer.currentTracks.groups.getOrNull(option.groupIndex)
            if (group != null) {
                builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            }
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    fun selectSubtitle(option: SubtitleTrackOption) {
        selectedSubtitleId = option.id
        val builder = exoPlayer.trackSelectionParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
        if (option.isOff) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        } else {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            if (option.groupIndex >= 0 && option.trackIndex >= 0) {
                val group = exoPlayer.currentTracks.groups.getOrNull(option.groupIndex)
                if (group != null) {
                    builder.addOverride(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
                }
            }
        }
        exoPlayer.trackSelectionParameters = builder.build()
    }

    fun launchShareFlow(item: MediaItemEntity) {
        shareProgressPercent = 0
        shareJob?.cancel()
        shareJob = scope.launch {
            if (item.localUri.isNullOrBlank()) {
                shareProgressItem = item
            }
            val result = onPrepareShare(item) { pct ->
                shareProgressPercent = pct
            }
            shareProgressItem = null
            result.onSuccess { payload ->
                val chooser = ShareSheetHelper.buildSendChooserIntent(
                    uris = listOf(payload.contentUri),
                    mimeType = payload.mimeType,
                    title = "Share ${item.displayName}",
                    contentResolver = context.contentResolver
                )
                runCatching { context.startActivity(chooser) }
                    .onFailure { onNotifyUser("No app available to share this video") }
                onCleanupShareTemp(payload.tempCacheFile)
            }.onFailure { err ->
                if (err !is CancellationException) {
                    onNotifyUser(err.localizedMessage ?: "Failed to prepare video for sharing")
                }
            }
        }
    }

    fun launchDownloadFlow(item: MediaItemEntity) {
        scope.launch {
            when (val outcome = onDownloadToGallery(item)) {
                is DownloadToGalleryOutcome.AlreadyOnDevice -> {
                    onNotifyUser("Already on this device")
                }
                is DownloadToGalleryOutcome.SavedToGallery -> {
                    onRefreshGallery()
                    snackbarHostState.showSnackbar("Saved to Movies/TeleVault")
                }
                is DownloadToGalleryOutcome.Failure -> {
                    downloadErrorDialogMsg = outcome.message
                }
            }
        }
    }

    fun performTrashMove(item: MediaItemEntity, delScope: DeleteMediaScope) {
        scope.launch {
            val proceedWithRoomAndCloud: () -> Unit = {
                scope.launch {
                    onMoveToTrash(item, delScope)
                        .onSuccess { snapshot ->
                            val res = snackbarHostState.showSnackbar(
                                message = "Moved to Recycle Bin (30 days)",
                                actionLabel = "Undo",
                                duration = SnackbarDuration.Long
                            )
                            if (res == SnackbarResult.ActionPerformed) {
                                onRestoreTrash(snapshot)
                            } else if (safeVideos.size <= 1) {
                                onBack()
                            } else {
                                val remaining = safeVideos.filter { it.id != item.id }
                                val nextIdx = currentIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
                                remaining.getOrNull(nextIdx)?.let { currentMediaId = it.id }
                            }
                        }
                        .onFailure { onNotifyUser(it.localizedMessage ?: "Delete failed") }
                }
            }
            if ((delScope == DeleteMediaScope.DEVICE_ONLY || delScope == DeleteMediaScope.BOTH) &&
                !item.localUri.isNullOrBlank() &&
                item.localUri.startsWith("content://")
            ) {
                onRequestDeviceDelete(Uri.parse(item.localUri), proceedWithRoomAndCloud)
            } else {
                proceedWithRoomAndCloud()
            }
        }
    }

    val bufferedPct = exoPlayer.bufferedPercentage.coerceIn(0, 100)
    val statusBadgeText = if (isCloudStream) {
        if (isBuffering || isLoadingSource) "Streaming from Telegram $bufferedPct%"
        else "Streaming from Telegram"
    } else {
        "Offline"
    }
    val activeTransfer = transferStates[currentItem.id]
        ?: currentItem.cloudInternalId?.let { transferStates[it] }

    val playerBackdropColor = palette.background
    val shutterColorInt = remember(palette.background) {
        palette.background.toArgb()
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(playerBackdropColor)
            .testTag("televault_video_player_root")
    ) {
        val containerWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val containerHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

        // Video surface
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(playerBackdropColor)
                    .pointerInput(isLocked, isPlaying, currentItem.id) {
                        detectTapGestures(
                            onPress = {
                                val startSpeed = selectedSpeed
                                tryAwaitRelease()
                                if (isHolding2xSpeed) {
                                    isHolding2xSpeed = false
                                    exoPlayer.playbackParameters = PlaybackParameters(startSpeed)
                                    hudState = VideoGestureHudState.None
                                }
                            },
                            onLongPress = {
                                if (!isLocked) {
                                    isHolding2xSpeed = true
                                    exoPlayer.playbackParameters = PlaybackParameters(2.0f)
                                    hudState = VideoGestureHudState.SpeedHoldHud
                                }
                            },
                            onTap = {
                                if (isLocked) {
                                    showUnlockPillBriefly = !showUnlockPillBriefly
                                } else {
                                    isChromeVisible = !isChromeVisible
                                    chromeInteractionTick++
                                }
                            },
                            onDoubleTap = { offset ->
                                if (isLocked) {
                                    showUnlockPillBriefly = true
                                    return@detectTapGestures
                                }
                                val third = containerWidthPx / 3f
                                when {
                                    offset.x < third || offset.x > 2f * third -> {
                                        val isForward = offset.x > 2f * third
                                        val now = System.currentTimeMillis()
                                        val accumulated = VideoPlayerMath.accumulateDoubleTapDeltaSeconds(
                                            previousDeltaSeconds = lastTapDeltaSeconds,
                                            previousIsForward = lastTapIsForward,
                                            previousTapTimestampMs = lastTapEpochMs,
                                            nowMs = now,
                                            isForward = isForward
                                        )
                                        lastTapDeltaSeconds = accumulated
                                        lastTapIsForward = isForward
                                        lastTapEpochMs = now
                                        val jumpStepMs = if (isForward) 10_000L else -10_000L
                                        val dur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                                        exoPlayer.seekTo((exoPlayer.currentPosition + jumpStepMs).coerceIn(0L, dur))
                                        hudState = VideoGestureHudState.DoubleTapJump(accumulated, isForward)
                                        scope.launch {
                                            delay(850L)
                                            if (System.currentTimeMillis() - lastTapEpochMs >= 800L) {
                                                hudState = VideoGestureHudState.None
                                                lastTapDeltaSeconds = 0
                                            }
                                        }
                                    }
                                    else -> {
                                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                                    }
                                }
                            }
                        )
                    }
                    .pointerInput(isLocked, durationMs, containerWidthPx, containerHeightPx) {
                        var dragMode = 0 // 0=none, 1=horizontal, 2=leftVert(brightness), 3=rightVert(volume)
                        var dragStartX = 0f
                        var cumulativeX = 0f
                        var scrubStartPos = 0L
                        var scrubTargetPos = 0L
                        var volumeFraction = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
                            audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1).toFloat()

                        detectDragGestures(
                            onDragStart = { startOffset ->
                                if (isLocked) return@detectDragGestures
                                dragMode = 0
                                dragStartX = startOffset.x
                                cumulativeX = 0f
                                scrubStartPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                scrubTargetPos = scrubStartPos
                                val maxV = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                volumeFraction = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxV.toFloat()
                            },
                            onDrag = { change, dragAmount ->
                                if (isLocked) return@detectDragGestures
                                change.consume()
                                if (isHolding2xSpeed) {
                                    isHolding2xSpeed = false
                                    exoPlayer.playbackParameters = PlaybackParameters(selectedSpeed)
                                }
                                if (dragMode == 0) {
                                    dragMode = if (abs(dragAmount.x) >= abs(dragAmount.y)) {
                                        1
                                    } else if (dragStartX < containerWidthPx * 0.4f) {
                                        2
                                    } else {
                                        3
                                    }
                                }
                                when (dragMode) {
                                    1 -> {
                                        if (durationMs > 0L) {
                                            cumulativeX += dragAmount.x
                                            scrubTargetPos = VideoPlayerMath.computeHorizontalScrubTarget(
                                                startPositionMs = scrubStartPos,
                                                cumulativeDragX = cumulativeX,
                                                containerWidthPx = containerWidthPx,
                                                durationMs = durationMs
                                            )
                                            hudState = VideoGestureHudState.SeekPreview(
                                                targetPositionMs = scrubTargetPos,
                                                durationMs = durationMs,
                                                deltaMs = scrubTargetPos - scrubStartPos
                                            )
                                            scope.launch {
                                                scrubPreviewBitmap = frameExtractor.getFrameForPosition(
                                                    localFile = activeLocalFile,
                                                    contentUri = activeContentUri,
                                                    positionMs = scrubTargetPos
                                                )
                                            }
                                        }
                                    }
                                    2 -> {
                                        val nextBrightness = VideoPlayerMath.computeBrightnessAfterDrag(
                                            currentBrightness = currentBrightness,
                                            dragDeltaY = dragAmount.y,
                                            containerHeightPx = containerHeightPx
                                        )
                                        currentBrightness = nextBrightness
                                        activity?.window?.let { win ->
                                            val attrs = win.attributes
                                            attrs.screenBrightness = nextBrightness
                                            win.attributes = attrs
                                        }
                                        hudState = VideoGestureHudState.BrightnessHud((nextBrightness * 100f).roundToInt())
                                    }
                                    3 -> {
                                        volumeFraction = VideoPlayerMath.computeVolumeFractionAfterDrag(
                                            currentFraction = volumeFraction,
                                            dragDeltaY = dragAmount.y,
                                            containerHeightPx = containerHeightPx
                                        )
                                        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                                        val step = VideoPlayerMath.fractionToStreamStep(volumeFraction, maxVol)
                                        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
                                        hudState = VideoGestureHudState.VolumeHud((volumeFraction * 100f).roundToInt())
                                    }
                                }
                            },
                            onDragEnd = {
                                if (dragMode == 1 && durationMs > 0L) {
                                    exoPlayer.seekTo(scrubTargetPos)
                                }
                                dragMode = 0
                                hudState = VideoGestureHudState.None
                                scrubPreviewBitmap = null
                            },
                            onDragCancel = {
                                dragMode = 0
                                hudState = VideoGestureHudState.None
                                scrubPreviewBitmap = null
                            }
                        )
                    }
            ) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            useController = false
                            setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                            setShutterBackgroundColor(shutterColorInt)
                            resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                            player = exoPlayer
                            playerViewRef = this
                        }
                    },
                    update = { view ->
                        view.setShutterBackgroundColor(shutterColorInt)
                        if (view.player !== exoPlayer) {
                            view.player = exoPlayer
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Loading / Buffering Cloud Stream Pill (shown cleanly when buffering and chrome hidden or loading)
            if (!isInPip && (isLoadingSource || (isBuffering && !isChromeVisible))) {
                GlassSurface(
                    shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                    modifier = Modifier.align(Alignment.Center)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        CircularProgressIndicator(
                            color = palette.accent,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Text(
                            text = statusBadgeText,
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }

            // Error overlay with retry
            if (loadError != null && !isInPip) {
                GlassSurface(
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 20.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Text(
                            text = loadError.orEmpty(),
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            color = palette.errorTint
                        )
                        NeuPillButton(
                            onClick = {
                                loadError = null
                                retryAttempt = 0
                                retryJob?.cancel()
                                pendingRebuildSeekPos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                pendingRebuildPlayWhenReady = true
                                retryToken += 1
                            },
                            isAccent = true
                        ) {
                            Text(
                                text = "Retry",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.onAccent
                            )
                        }
                    }
                }
            }

            // Gesture HUD overlay (brightness, volume, horizontal scrub, double-tap, 2x hold)
            if (!isInPip) {
                VideoGestureHudOverlay(
                    hudState = hudState,
                    scrubFrameBitmap = scrubPreviewBitmap,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(bottom = 110.dp)
                )
            }

            // Autoplay Next countdown banner
            if (!isInPip && autoplayCountdownSec > 0 && currentIndex < safeVideos.lastIndex) {
                val nextTitle = safeVideos[currentIndex + 1].displayName
                GlassSurface(
                    shape = RoundedCornerShape(TeleVaultTheme.Radii.Card),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 136.dp, start = 20.dp, end = 20.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(16.dp)
                    ) {
                        Icon(Icons.Default.SkipNext, contentDescription = null, tint = palette.accent)
                        Text(
                            text = "Next in ${autoplayCountdownSec}s: $nextTitle",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        TextButton(onClick = { autoplayCountdownSec = 0 }) {
                            Text(
                                text = "Cancel",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.errorTint
                            )
                        }
                    }
                }
            }

            // Locked-screen unobtrusive unlock chip
            val playerAnimsEnabled = com.example.ui.theme.LocalAnimationsEnabled.current
            val playerFadeMs = if (playerAnimsEnabled) com.example.ui.theme.TeleVaultMotion.MenuCloseMs else 0
            AnimatedVisibility(
                visible = !isInPip && isLocked && showUnlockPillBriefly,
                enter = fadeIn(tween(playerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                exit = fadeOut(tween(playerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 42.dp)
            ) {
                GlassSurface(
                    shape = RoundedCornerShape(TeleVaultTheme.PillCornerRadius),
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable {
                            isLocked = false
                            showUnlockPillBriefly = false
                            isChromeVisible = true
                            chromeInteractionTick++
                        }
                        .testTag("video_unlock_pill")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.Lock, contentDescription = "Unlock screen", tint = palette.accent)
                        Text(
                            text = "Screen Locked — Tap to Unlock",
                            fontFamily = RobotoBoldFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = palette.textPrimary
                        )
                    }
                }
            }

            // Full Video Chrome (Top Bar, Center Controls, Bottom Seek/Utility Bar)
            AnimatedVisibility(
                visible = !isInPip && isChromeVisible && !isLocked,
                enter = fadeIn(tween(playerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                exit = fadeOut(tween(playerFadeMs, easing = com.example.ui.theme.TeleVaultMotion.DefaultEasing)),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    VideoPlayerTopBar(
                        item = currentItem,
                        statusBadgeText = statusBadgeText,
                        isCloudStream = isCloudStream,
                        playbackSpeed = selectedSpeed,
                        qualityLabel = qualityOptions.find { it.id == selectedQualityId }?.label ?: "Auto",
                        showQualitySelector = qualityOptions.size > 2,
                        hasActiveSubtitles = selectedSubtitleId != "off",
                        transferState = activeTransfer,
                        autoplayNext = autoplayNext,
                        hasPlaylistMultiple = safeVideos.size > 1,
                        onBack = onBack,
                        onOpenSpeedMenu = { showSpeedSheet = true },
                        onOpenQualityMenu = { showQualitySheet = true },
                        onOpenSubtitleMenu = { showSubtitleSheet = true },
                        onShare = { launchShareFlow(currentItem) },
                        onDownload = { launchDownloadFlow(currentItem) },
                        onCancelDownload = { onCancelDownload(currentItem) },
                        onBackup = { onBackup(currentItem) },
                        onOpenInfo = { showInfoSheet = true },
                        onOpenDelete = { showDeleteDialog = true },
                        onPlayAudioInBackground = {
                            val streamUri = activeStreamUri
                            if (streamUri != null) {
                                handedOffToBgAudio = true
                                val pos = exoPlayer.currentPosition.coerceAtLeast(0L)
                                val dur = exoPlayer.duration.takeIf { it > 0L } ?: currentItem.durationMs
                                exoPlayer.pause()
                                onPlayAudioInBackground(
                                    currentItem.id,
                                    currentItem.displayName,
                                    streamUri,
                                    currentItem.mimeType,
                                    pos,
                                    selectedSpeed,
                                    dur
                                )
                                onBack()
                            } else {
                                onNotifyUser("Video stream is still initializing")
                            }
                        },
                        onToggleAutoplayNext = { autoplayNext = !autoplayNext },
                        modifier = Modifier.align(Alignment.TopCenter)
                    )

                    VideoPlayerCenterControls(
                        isPlaying = isPlaying,
                        isBuffering = isBuffering,
                        hasPrevious = currentIndex > 0,
                        hasNext = currentIndex < safeVideos.lastIndex,
                        onPrevious = {
                            if (currentIndex > 0) {
                                onUpdatePlaybackPosition(currentItem.id, exoPlayer.currentPosition.coerceAtLeast(0L))
                                safeVideos.getOrNull(currentIndex - 1)?.let { currentMediaId = it.id }
                            }
                            chromeInteractionTick++
                        },
                        onRewind10s = {
                            exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L))
                            chromeInteractionTick++
                        },
                        onTogglePlayPause = {
                            if (exoPlayer.isPlaying) {
                                exoPlayer.pause()
                            } else {
                                if (exoPlayer.playbackState == Player.STATE_ENDED) {
                                    exoPlayer.seekTo(0L)
                                }
                                exoPlayer.play()
                            }
                            chromeInteractionTick++
                        },
                        onForward10s = {
                            val maxDur = exoPlayer.duration.takeIf { it > 0L } ?: Long.MAX_VALUE
                            exoPlayer.seekTo((exoPlayer.currentPosition + 10_000L).coerceAtMost(maxDur))
                            chromeInteractionTick++
                        },
                        onNext = {
                            if (currentIndex < safeVideos.lastIndex) {
                                onUpdatePlaybackPosition(currentItem.id, exoPlayer.currentPosition.coerceAtLeast(0L))
                                safeVideos.getOrNull(currentIndex + 1)?.let { currentMediaId = it.id }
                            }
                            chromeInteractionTick++
                        },
                        modifier = Modifier.align(Alignment.Center)
                    )

                    VideoPlayerBottomBar(
                        positionMs = positionMs,
                        bufferedPositionMs = bufferedPositionMs,
                        durationMs = durationMs,
                        isLocked = isLocked,
                        isLooping = isLooping,
                        isLandscapeLocked = isLandscapeLocked,
                        showPipButton = deviceSupportsPip(context),
                        scrubPreviewBitmap = scrubPreviewBitmap,
                        onScrubStart = { chromeInteractionTick++ },
                        onScrubPreviewPosition = { targetMs ->
                            chromeInteractionTick++
                            scope.launch {
                                scrubPreviewBitmap = frameExtractor.getFrameForPosition(
                                    localFile = activeLocalFile,
                                    contentUri = activeContentUri,
                                    positionMs = targetMs
                                )
                            }
                        },
                        onScrubCommit = { targetMs ->
                            exoPlayer.seekTo(targetMs)
                            scrubPreviewBitmap = null
                            chromeInteractionTick++
                        },
                        onToggleLock = {
                            isLocked = true
                            showUnlockPillBriefly = true
                        },
                        onToggleLoop = {
                            isLooping = !isLooping
                            exoPlayer.repeatMode = if (isLooping) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                            chromeInteractionTick++
                        },
                        onEnterPip = { enterPipMode() },
                        onToggleFullscreenRotate = {
                            val act = activity
                            if (act != null) {
                                isLandscapeLocked = !isLandscapeLocked
                                act.requestedOrientation = if (isLandscapeLocked) {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                                } else {
                                    ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                                }
                            }
                            chromeInteractionTick++
                        },
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }

            // Sheets & Dialogs
            if (showSpeedSheet) {
                VideoSpeedMenuSheet(
                    currentSpeed = selectedSpeed,
                    onSelectSpeed = { speed ->
                        selectedSpeed = speed
                        sessionSpeeds[currentItem.id] = speed
                        exoPlayer.playbackParameters = PlaybackParameters(speed)
                    },
                    onDismiss = { showSpeedSheet = false }
                )
            }

            if (showQualitySheet) {
                VideoQualityMenuSheet(
                    options = qualityOptions,
                    selectedId = selectedQualityId,
                    onSelectOption = ::selectQuality,
                    onDismiss = { showQualitySheet = false }
                )
            }

            if (showSubtitleSheet) {
                VideoSubtitleMenuSheet(
                    options = subtitleOptions,
                    selectedId = selectedSubtitleId,
                    onSelectOption = ::selectSubtitle,
                    onPickExternalSubtitle = {
                        subtitlePickerLauncher.launch(arrayOf("*/*"))
                    },
                    onDismiss = { showSubtitleSheet = false }
                )
            }

            if (showInfoSheet) {
                VideoInfoBottomSheet(
                    item = currentItem,
                    meta = technicalMeta,
                    detailedMeta = detailedMeta,
                    isCloudStream = isCloudStream,
                    onDismiss = { showInfoSheet = false }
                )
            }

            if (showDeleteDialog) {
                PhotoDeleteOptionsDialog(
                    displayName = currentItem.displayName,
                    hasLocalCopy = !currentItem.localUri.isNullOrBlank(),
                    hasCloudCopy = !currentItem.cloudInternalId.isNullOrBlank(),
                    onSelectScope = { delScope ->
                        showDeleteDialog = false
                        performTrashMove(currentItem, delScope)
                    },
                    onDismiss = { showDeleteDialog = false }
                )
            }

            shareProgressItem?.let { item ->
                SharePrepareProgressDialog(
                    fileName = item.displayName,
                    progressPercent = shareProgressPercent,
                    onCancel = {
                        shareJob?.cancel()
                        onCancelShare(item)
                        shareProgressItem = null
                    }
                )
            }

            downloadErrorDialogMsg?.let { errMsg ->
                NeuDialog(
                    onDismissRequest = { downloadErrorDialogMsg = null },
                    title = "Download Failed"
                ) {
                    Text(
                        text = errMsg,
                        fontFamily = RobotoBoldFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        color = palette.mutedText
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        NeuPillButton(
                            onClick = { downloadErrorDialogMsg = null },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Dismiss",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.text
                            )
                        }
                        NeuPillButton(
                            onClick = {
                                downloadErrorDialogMsg = null
                                launchDownloadFlow(currentItem)
                            },
                            isAccent = true,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Retry",
                                fontFamily = RobotoBoldFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = palette.onAccent
                            )
                        }
                    }
                }
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 128.dp, start = 20.dp, end = 20.dp)
            )
    }
}
