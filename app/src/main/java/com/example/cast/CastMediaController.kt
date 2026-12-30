package com.example.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Immutable
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.CastMediaControlIntent
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class CastConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED
}

@Immutable
data class CastDeviceInfo(
    val routeId: String,
    val name: String,
    val description: String? = null,
    val isSelected: Boolean = false
)

@Immutable
data class CastMediaItem(
    val id: String,
    val title: String,
    val mimeType: String,
    val isImage: Boolean,
    val isVideo: Boolean,
    val isAudio: Boolean,
    val localPath: String? = null
)

@Immutable
data class CastUiState(
    val isSdkAvailable: Boolean = true,
    val isDiscovering: Boolean = false,
    val connectionState: CastConnectionState = CastConnectionState.DISCONNECTED,
    val connectedDeviceName: String? = null,
    val lastDeviceRouteId: String? = null,
    val lastDeviceName: String? = null,
    val availableDevices: List<CastDeviceInfo> = emptyList(),
    val currentItem: CastMediaItem? = null,
    val queueSize: Int = 0,
    val currentIndex: Int = 0,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isConvertingImage: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val warningMessage: String? = null,
    val errorMessage: String? = null
)

/**
 * Manages real Google Cast SDK sessions (Default Media Receiver), MediaRouter device discovery,
 * local authenticated HTTP Range server orchestration via [CastMediaForegroundService],
 * HEIC -> JPEG conversion, unsupported video warnings, playback controls, and reconnect.
 */
@Singleton
class CastMediaController @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _uiState = MutableStateFlow(CastUiState())
    val uiState: StateFlow<CastUiState> = _uiState.asStateFlow()

    private var castContext: CastContext? = null
    private var mediaRouter: MediaRouter? = null
    private var routeSelector: MediaRouteSelector? = null
    private var activeSession: CastSession? = null
    private var remoteClient: RemoteMediaClient? = null
    private var positionPollJob: Job? = null
    private var initialized = false

    private var queue: List<CastMediaItem> = emptyList()
    private var queueIndex: Int = 0
    private var fileResolver: (suspend (CastMediaItem) -> File?)? = null

    private val routeCallback = object : MediaRouter.Callback() {
        override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) = refreshRoutes()
        override fun onRouteSelected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
        override fun onRouteUnselected(router: MediaRouter, route: MediaRouter.RouteInfo, reason: Int) = refreshRoutes()
    }

    private val remoteClientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            syncRemotePlaybackState()
        }

        override fun onMetadataUpdated() {
            syncRemotePlaybackState()
        }
    }

    private val sessionListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) {
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTING,
                    connectedDeviceName = session.castDevice?.friendlyName,
                    errorMessage = null
                )
            }
        }

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            attachSession(session)
            val deviceName = session.castDevice?.friendlyName ?: "TV"
            val currentRouteId = mediaRouter?.selectedRoute?.id
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTED,
                    connectedDeviceName = deviceName,
                    lastDeviceName = deviceName,
                    lastDeviceRouteId = currentRouteId ?: it.lastDeviceRouteId,
                    errorMessage = null
                )
            }
            if (queue.isNotEmpty()) {
                loadCurrentQueueItem()
            }
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.DISCONNECTED,
                    connectedDeviceName = null,
                    errorMessage = "Could not connect to TV (error $error). Check that phone and TV share the same Wi-Fi."
                )
            }
        }

        override fun onSessionEnding(session: CastSession) = Unit

        override fun onSessionEnded(session: CastSession, error: Int) {
            detachSession()
            CastMediaForegroundService.stop(context)
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.DISCONNECTED,
                    connectedDeviceName = null,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = 0L,
                    durationMs = 0L
                )
            }
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) {
            _uiState.update { it.copy(connectionState = CastConnectionState.CONNECTING) }
        }

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            attachSession(session)
            val deviceName = session.castDevice?.friendlyName ?: _uiState.value.lastDeviceName ?: "TV"
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTED,
                    connectedDeviceName = deviceName,
                    lastDeviceName = deviceName,
                    errorMessage = null
                )
            }
            syncRemotePlaybackState()
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            detachSession()
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.DISCONNECTED,
                    connectedDeviceName = null,
                    errorMessage = "Cast session could not reconnect (error $error)."
                )
            }
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTING,
                    isBuffering = true
                )
            }
        }
    }

    init {
        CastMediaForegroundService.onStopRequestedByNotification = {
            mainHandler.post { disconnect() }
        }
    }

    fun startDiscovery() {
        mainHandler.post {
            ensureInitialized()
            val router = mediaRouter ?: return@post
            val selector = routeSelector ?: return@post
            runCatching {
                router.addCallback(
                    selector,
                    routeCallback,
                    MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY or MediaRouter.CALLBACK_FLAG_PERFORM_ACTIVE_SCAN
                )
                _uiState.update { it.copy(isDiscovering = true) }
                refreshRoutes()
            }
        }
    }

    fun stopDiscovery() {
        mainHandler.post {
            runCatching {
                mediaRouter?.removeCallback(routeCallback)
            }
            _uiState.update { it.copy(isDiscovering = false) }
        }
    }

    fun prepareQueue(
        items: List<CastMediaItem>,
        startIndex: Int,
        resolver: suspend (CastMediaItem) -> File?
    ) {
        if (items.isEmpty()) return
        queue = items
        queueIndex = startIndex.coerceIn(0, items.lastIndex)
        fileResolver = resolver
        val current = queue[queueIndex]
        val compat = CastMediaCompatibility.assessCompatibility(current.title, current.mimeType)
        _uiState.update {
            it.copy(
                currentItem = current,
                queueSize = queue.size,
                currentIndex = queueIndex,
                warningMessage = compat.warningMessage,
                errorMessage = if (!compat.isSupported) compat.warningMessage else null
            )
        }
        if (_uiState.value.connectionState == CastConnectionState.CONNECTED) {
            loadCurrentQueueItem()
        }
    }

    fun connectToDevice(routeId: String) {
        mainHandler.post {
            ensureInitialized()
            val router = mediaRouter ?: return@post
            val target = router.routes.firstOrNull { it.id == routeId }
            if (target == null) {
                _uiState.update {
                    it.copy(errorMessage = "Device is no longer available on this Wi-Fi network.")
                }
                refreshRoutes()
                return@post
            }
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.CONNECTING,
                    lastDeviceRouteId = target.id,
                    lastDeviceName = target.name,
                    errorMessage = null
                )
            }
            runCatching {
                router.selectRoute(target)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        connectionState = CastConnectionState.DISCONNECTED,
                        errorMessage = err.message ?: "Failed to select Cast device."
                    )
                }
            }
        }
    }

    fun reconnect() {
        val lastRouteId = _uiState.value.lastDeviceRouteId
        if (!lastRouteId.isNullOrBlank()) {
            connectToDevice(lastRouteId)
        } else {
            startDiscovery()
            _uiState.update {
                it.copy(errorMessage = "Scanning for your TV… select it from the list below.")
            }
        }
    }

    fun disconnect() {
        mainHandler.post {
            runCatching {
                castContext?.sessionManager?.endCurrentSession(true)
            }
            detachSession()
            CastMediaForegroundService.stop(context)
            _uiState.update {
                it.copy(
                    connectionState = CastConnectionState.DISCONNECTED,
                    connectedDeviceName = null,
                    isPlaying = false,
                    isBuffering = false,
                    positionMs = 0L,
                    durationMs = 0L
                )
            }
        }
    }

    fun togglePlayPause() {
        val client = remoteClient ?: return
        runCatching {
            if (_uiState.value.isPlaying) {
                client.pause()
            } else {
                client.play()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        val client = remoteClient ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        runCatching {
            client.seek(MediaSeekOptions.Builder().setPosition(clamped).build())
            _uiState.update { it.copy(positionMs = clamped) }
        }
    }

    fun skipNext() {
        if (queue.isEmpty() || queueIndex >= queue.lastIndex) return
        queueIndex++
        loadCurrentQueueItem()
    }

    fun skipPrevious() {
        if (queue.isEmpty() || queueIndex <= 0) return
        queueIndex--
        loadCurrentQueueItem()
    }

    private fun ensureInitialized() {
        if (initialized) return
        initialized = true
        try {
            val ctx = CastContext.getSharedInstance(context)
            castContext = ctx
            val selector = MediaRouteSelector.Builder()
                .addControlCategory(
                    CastMediaControlIntent.categoryForCast(
                        CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
                    )
                )
                .build()
            routeSelector = selector
            mediaRouter = MediaRouter.getInstance(context)
            ctx.sessionManager.addSessionManagerListener(sessionListener, CastSession::class.java)
            ctx.sessionManager.currentCastSession?.let { existing ->
                attachSession(existing)
                _uiState.update {
                    it.copy(
                        isSdkAvailable = true,
                        connectionState = CastConnectionState.CONNECTED,
                        connectedDeviceName = existing.castDevice?.friendlyName,
                        lastDeviceName = existing.castDevice?.friendlyName
                    )
                }
            }
        } catch (_: Throwable) {
            _uiState.update {
                it.copy(
                    isSdkAvailable = false,
                    errorMessage = "Google Cast services are unavailable on this device."
                )
            }
        }
    }

    private fun refreshRoutes() {
        val router = mediaRouter ?: return
        val selector = routeSelector ?: return
        val selectedId = router.selectedRoute.id
        val devices = router.routes
            .filter { route -> !route.isDefault && route.matchesSelector(selector) }
            .map { route ->
                CastDeviceInfo(
                    routeId = route.id,
                    name = route.name,
                    description = route.description,
                    isSelected = route.id == selectedId && !router.selectedRoute.isDefault
                )
            }
            .sortedBy { it.name.lowercase() }
        _uiState.update { it.copy(availableDevices = devices) }
    }

    private fun attachSession(session: CastSession) {
        if (activeSession === session && remoteClient != null) return
        detachSession()
        activeSession = session
        remoteClient = session.remoteMediaClient?.also { client ->
            client.registerCallback(remoteClientCallback)
        }
        startPositionPolling()
    }

    private fun detachSession() {
        positionPollJob?.cancel()
        positionPollJob = null
        runCatching { remoteClient?.unregisterCallback(remoteClientCallback) }
        remoteClient = null
        activeSession = null
    }

    private fun startPositionPolling() {
        positionPollJob?.cancel()
        positionPollJob = scope.launch {
            while (isActive) {
                syncRemotePlaybackState()
                delay(1_000L)
            }
        }
    }

    private fun syncRemotePlaybackState() {
        val client = remoteClient ?: return
        val status = client.mediaStatus ?: return
        val state = status.playerState
        val isPlaying = state == MediaStatus.PLAYER_STATE_PLAYING
        val isBuffering = state == MediaStatus.PLAYER_STATE_BUFFERING || state == MediaStatus.PLAYER_STATE_LOADING
        val duration = client.streamDuration.coerceAtLeast(0L)
        val position = client.approximateStreamPosition.coerceAtLeast(0L)

        var errorMsg: String? = null
        if (state == MediaStatus.PLAYER_STATE_IDLE && status.idleReason == MediaStatus.IDLE_REASON_ERROR) {
            val current = _uiState.value.currentItem
            errorMsg = if (current?.isVideo == true) {
                "Your TV could not play \"${current.title}\". The video codec/container may be unsupported by Chromecast's Default Receiver — play on phone or convert to MP4 (H.264/AAC)."
            } else {
                "Your TV could not load this file. Verify both devices share the same Wi-Fi network."
            }
        }

        _uiState.update { prev ->
            prev.copy(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = position,
                durationMs = duration,
                errorMessage = errorMsg ?: prev.errorMessage
            )
        }
    }

    private fun loadCurrentQueueItem() {
        val item = queue.getOrNull(queueIndex) ?: return
        val client = remoteClient ?: return
        val deviceName = _uiState.value.connectedDeviceName ?: "TV"

        scope.launch {
            val compat = CastMediaCompatibility.assessCompatibility(item.title, item.mimeType)
            _uiState.update {
                it.copy(
                    currentItem = item,
                    queueSize = queue.size,
                    currentIndex = queueIndex,
                    warningMessage = compat.warningMessage,
                    errorMessage = if (!compat.isSupported) compat.warningMessage else null,
                    isConvertingImage = compat.needsHeicConversion,
                    isBuffering = true,
                    positionMs = 0L,
                    durationMs = 0L
                )
            }

            if (!compat.isSupported) {
                _uiState.update { it.copy(isBuffering = false, isConvertingImage = false) }
                return@launch
            }

            val hostIp = withContext(Dispatchers.IO) { CastMediaCompatibility.findLocalLanIpv4Address() }
            if (hostIp == null) {
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isConvertingImage = false,
                        errorMessage = "Connect this phone to the same Wi-Fi network as your TV to cast."
                    )
                }
                return@launch
            }

            val sourceFile = try {
                withContext(Dispatchers.IO) {
                    val direct = item.localPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
                    direct ?: fileResolver?.invoke(item)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isConvertingImage = false,
                        errorMessage = t.message ?: "Failed to prepare file for casting."
                    )
                }
                return@launch
            }

            if (sourceFile == null || !sourceFile.exists() || sourceFile.length() <= 0L) {
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        isConvertingImage = false,
                        errorMessage = "Download this file locally before casting it to your TV."
                    )
                }
                return@launch
            }

            val serveFile = if (compat.needsHeicConversion) {
                val targetJpg = File(File(context.cacheDir, "cast_converted"), "${item.id}.jpg")
                val converted = withContext(Dispatchers.IO) {
                    CastMediaCompatibility.convertHeicToJpeg(sourceFile, targetJpg)
                }
                _uiState.update { it.copy(isConvertingImage = false) }
                if (!converted || !targetJpg.exists()) {
                    _uiState.update {
                        it.copy(
                            isBuffering = false,
                            errorMessage = "Could not convert this HEIC/HEIF image to JPEG for your TV."
                        )
                    }
                    return@launch
                }
                targetJpg
            } else {
                sourceFile
            }

            val server = withContext(Dispatchers.IO) {
                CastMediaForegroundService.startOrUpdate(context, deviceName, item.title)
                CastMediaForegroundService.ensureServerStarted()
            }
            val served = server.registerMedia(
                id = item.id,
                file = serveFile,
                mimeType = compat.effectiveMimeType
            )
            val url = CastMediaCompatibility.buildMediaUrl(
                hostIp = hostIp,
                port = server.listeningPort,
                token = server.sessionToken,
                mediaId = served.id
            )

            val metaType = when {
                item.isImage -> MediaMetadata.MEDIA_TYPE_PHOTO
                item.isVideo -> MediaMetadata.MEDIA_TYPE_MOVIE
                else -> MediaMetadata.MEDIA_TYPE_MUSIC_TRACK
            }
            val metadata = MediaMetadata(metaType).apply {
                putString(MediaMetadata.KEY_TITLE, item.title)
            }
            val streamType = if (item.isImage) MediaInfo.STREAM_TYPE_NONE else MediaInfo.STREAM_TYPE_BUFFERED
            val mediaInfo = MediaInfo.Builder(url)
                .setStreamType(streamType)
                .setContentType(compat.effectiveMimeType)
                .setMetadata(metadata)
                .build()

            val request = MediaLoadRequestData.Builder()
                .setMediaInfo(mediaInfo)
                .setAutoplay(true)
                .build()

            runCatching {
                client.load(request)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBuffering = false,
                        errorMessage = err.message ?: "Failed to send media to your TV."
                    )
                }
            }
        }
    }
}
