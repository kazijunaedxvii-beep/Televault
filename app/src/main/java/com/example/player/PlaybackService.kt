package com.example.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.R
import com.example.storage.StorageRepository
import com.example.telegram.TdLibGateway
import com.example.viewer.TdLibVideoDataSource
import com.example.viewer.VideoPlayerMath
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/**
 * Shared codec selector supporting automatic fallback to software decoders (`c2.android.*` /
 * `OMX.google.*`) whenever a hardware decoder reports errors or renders corrupted frames.
 */
@UnstableApi
internal class TeleVaultMediaCodecSelector(
    private val preferSoftware: Boolean
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean
    ): MutableList<MediaCodecInfo> {
        val base = MediaCodecSelector.DEFAULT.getDecoderInfos(
            mimeType,
            requiresSecureDecoder,
            requiresTunnelingDecoder
        )
        if (!preferSoftware || base.size <= 1) return base.toMutableList()
        val (software, hardware) = base.partition { info -> isSoftwareDecoder(info) }
        return if (software.isNotEmpty()) {
            (software + hardware).toMutableList()
        } else {
            base.toMutableList()
        }
    }

    companion object {
        fun isSoftwareDecoder(info: MediaCodecInfo): Boolean {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (!info.hardwareAccelerated || info.softwareOnly) return true
            }
            val lower = info.name.lowercase()
            return lower.startsWith("c2.android.") ||
                lower.startsWith("omx.google.") ||
                lower.contains(".sw.")
        }
    }
}

@AndroidEntryPoint
class PlaybackService : MediaSessionService() {

    @Inject
    lateinit var tdLibGateway: TdLibGateway

    @Inject
    lateinit var storageRepository: StorageRepository

    @Inject
    lateinit var playbackBridge: VideoPlaybackBridge

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var activeCodecFallbackAttempted = false
    private var activeRetryAttempt = 0
    private var pendingRetryRunnable: Runnable? = null
    private var currentMediaItemRef: MediaItem? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_televault_notification)
            }
        setMediaNotificationProvider(notificationProvider)

        val player = buildExoPlayer(preferSoftwareDecoder = false)
        attachFallbackListener(player)

        val sessionIntent = Intent(this, PlayerActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            VIDEO_SESSION_REQUEST_CODE,
            sessionIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        exoPlayer = player
        mediaSession = MediaSession.Builder(this, player)
            .setId(VIDEO_SESSION_ID)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()

        wireBridgeCallbacks()
    }

    @OptIn(UnstableApi::class)
    private fun buildExoPlayer(preferSoftwareDecoder: Boolean): ExoPlayer {
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        val streamCache = TeleVaultVideoStreamCache.getOrCreate(
            context = this,
            maxBytes = playbackBridge.videoCacheLimitBytes
        )
        val cloudRawFactory = DataSource.Factory {
            TeleVaultTdLibVideoDataSource(
                tdLibGateway = tdLibGateway,
                storageRepository = storageRepository,
                fallbackInternalIdProvider = { playbackBridge.activeInternalId }
            )
        }
        val cachedCloudFactory = if (streamCache != null) {
            CacheDataSource.Factory()
                .setCache(streamCache)
                .setCacheKeyFactory { dataSpec ->
                    TeleVaultVideoStreamCache.buildCacheKey(dataSpec.uri, dataSpec.key)
                }
                .setUpstreamDataSourceFactory(cloudRawFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            cloudRawFactory
        }
        val defaultFactory = DefaultDataSource.Factory(this)
        val streamDelegatingFactory = DataSource.Factory {
            TeleVaultVideoDelegatingDataSource(
                cloudStreamFactory = cachedCloudFactory,
                fallbackFactory = defaultFactory
            )
        }

        val loadControl = TeleVaultVideoStreamCache.buildTunedLoadControl()
        val extractorsFactory = TeleVaultVideoStreamCache.buildTunedExtractorsFactory()

        val renderersFactory = DefaultRenderersFactory(this)
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setMediaCodecSelector(TeleVaultMediaCodecSelector(preferSoftwareDecoder))

        return ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(streamDelegatingFactory, extractorsFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT)
            .setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
            .setWakeMode(
                if (playbackBridge.activeIsNetworkStream) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL
            )
            .build()
    }

    private fun cancelPendingRetry() {
        pendingRetryRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRetryRunnable = null
    }

    @OptIn(UnstableApi::class)
    private fun attachFallbackListener(player: ExoPlayer) {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem != null && mediaItem.mediaId != currentMediaItemRef?.mediaId) {
                    activeCodecFallbackAttempted = false
                    activeRetryAttempt = 0
                    cancelPendingRetry()
                }
                currentMediaItemRef = mediaItem
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    activeRetryAttempt = 0
                    cancelPendingRetry()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val httpStatus = TeleVaultVideoStreamCache.extractHttpStatusCode(error)
                Log.w(
                    TAG,
                    "Video playback error code=${error.errorCodeName}(${error.errorCode}) " +
                        "http=${httpStatus ?: -1} attempt=$activeRetryAttempt cause=${error.cause?.message ?: error.message}"
                )

                val decision = VideoPlayerMath.classifyVideoPlaybackError(
                    errorCode = error.errorCode,
                    httpStatusCode = httpStatus,
                    message = error.cause?.message ?: error.message,
                    retryAttempt = activeRetryAttempt
                )

                if (decision.isCodecError && !activeCodecFallbackAttempted) {
                    cancelPendingRetry()
                    activeCodecFallbackAttempted = true
                    val item = player.currentMediaItem ?: currentMediaItemRef ?: return
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val repeatMode = player.repeatMode
                    val params: PlaybackParameters = player.playbackParameters
                    val shouldPlay = player.playWhenReady

                    Log.i(TAG, "Falling back to software decoder for mediaId=${item.mediaId} at ${pos}ms")
                    val replacement = buildExoPlayer(preferSoftwareDecoder = true)
                    attachFallbackListener(replacement)
                    replacement.repeatMode = repeatMode
                    replacement.playbackParameters = params
                    replacement.setMediaItem(item, pos)
                    replacement.prepare()
                    replacement.playWhenReady = shouldPlay

                    mediaSession?.player = replacement
                    exoPlayer = replacement
                    wireBridgeCallbacks()
                    runCatching {
                        player.stop()
                        player.release()
                    }
                    return
                }

                if (decision.shouldRetry) {
                    val item = player.currentMediaItem ?: currentMediaItemRef ?: return
                    val targetPos = player.currentPosition.coerceAtLeast(0L)
                    val shouldPlay = player.playWhenReady
                    val attempt = activeRetryAttempt
                    activeRetryAttempt += 1
                    cancelPendingRetry()

                    val retryTask = Runnable {
                        val activePlayer = exoPlayer ?: return@Runnable
                        if (activePlayer !== player) return@Runnable
                        if (currentMediaItemRef?.mediaId != item.mediaId) return@Runnable

                        val currentUri = item.localConfiguration?.uri
                        val streamParams = VideoPlaybackBridge.parseTdLibStreamParams(currentUri)
                        val refreshId = streamParams?.internalId ?: playbackBridge.activeInternalId

                        if (decision.shouldRefreshSource && streamParams != null && !refreshId.isNullOrBlank()) {
                            serviceScope.launch {
                                val refreshed = runCatching {
                                    storageRepository.refreshLiveTdLibFileId(refreshId)
                                }.getOrNull()
                                withContext(Dispatchers.Main) {
                                    if (exoPlayer !== player || currentMediaItemRef?.mediaId != item.mediaId) {
                                        return@withContext
                                    }
                                    val updatedItem = if (refreshed != null && refreshed.first > 0) {
                                        Log.i(TAG, "Refreshed TDLib video handle ${streamParams.fileId} -> ${refreshed.first} for attempt=${attempt + 1}")
                                        val refreshedUri = VideoPlaybackBridge.buildTdLibStreamUri(
                                            fileId = refreshed.first,
                                            fileSize = if (refreshed.second > 0L) refreshed.second else streamParams.fileSize,
                                            fileName = streamParams.fileName,
                                            mimeType = streamParams.mimeType,
                                            internalId = refreshId
                                        )
                                        item.buildUpon().setUri(refreshedUri).build()
                                    } else {
                                        item
                                    }
                                    player.setMediaItem(updatedItem, targetPos)
                                    player.prepare()
                                    player.playWhenReady = shouldPlay
                                }
                            }
                        } else {
                            Log.i(TAG, "Retrying video playback mediaId=${item.mediaId} attempt=${attempt + 1} at ${targetPos}ms")
                            player.seekTo(targetPos)
                            player.prepare()
                            player.playWhenReady = shouldPlay
                        }
                    }
                    pendingRetryRunnable = retryTask
                    mainHandler.postDelayed(retryTask, decision.backoffMs)
                } else {
                    Log.e(
                        TAG,
                        "Video playback failed permanently code=${error.errorCodeName}(${error.errorCode}) " +
                            "http=${httpStatus ?: -1} attempts=$activeRetryAttempt",
                        error
                    )
                }
            }
        })
    }

    private fun wireBridgeCallbacks() {
        playbackBridge.onWakeModeChanged = { isNetworkStream ->
            val targetMode = if (isNetworkStream) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL
            runCatching { exoPlayer?.setWakeMode(targetMode) }
        }
        playbackBridge.onStopPlaybackRequested = {
            cancelPendingRetry()
            runCatching {
                exoPlayer?.stop()
                exoPlayer?.clearMediaItems()
            }
            stopSelf()
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        val keepPlaying = playbackBridge.backgroundAudioEnabled.value &&
            player != null &&
            player.playWhenReady &&
            player.mediaItemCount > 0 &&
            player.playbackState != Player.STATE_ENDED
        if (!keepPlaying) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        cancelPendingRetry()
        serviceScope.cancel()
        playbackBridge.onWakeModeChanged = null
        playbackBridge.onStopPlaybackRequested = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        exoPlayer = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "PlaybackService"
        private const val VIDEO_SESSION_ID = "televault_video_session"
        private const val VIDEO_SESSION_REQUEST_CODE = 4201
    }
}

/**
 * TDLib-backed upstream [DataSource] for `televault://tdlib/...` URIs, wired with a one-shot
 * `internalId`-based fileId refresher so stale TDLib handles recover mid-stream.
 */
@OptIn(UnstableApi::class)
private class TeleVaultTdLibVideoDataSource(
    private val tdLibGateway: TdLibGateway,
    private val storageRepository: StorageRepository,
    private val fallbackInternalIdProvider: () -> String?
) : DataSource {

    private val listeners = LinkedHashSet<TransferListener>()
    private var delegate: TdLibVideoDataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        delegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val params = VideoPlaybackBridge.parseTdLibStreamParams(dataSpec.uri)
            ?: throw IOException("Invalid TDLib video stream URI: ${dataSpec.uri}")
        val internalId = params.internalId ?: fallbackInternalIdProvider()
        val refresher: (suspend () -> Int?)? = if (!internalId.isNullOrBlank()) {
            { storageRepository.refreshLiveTdLibFileId(internalId)?.first }
        } else {
            null
        }
        val source = TdLibVideoDataSource(
            tdLibGateway = tdLibGateway,
            fileId = params.fileId,
            knownSize = params.fileSize,
            deleteTdLibTempOnClose = false,
            refreshFileId = refresher
        )
        for (listener in listeners) {
            source.addTransferListener(listener)
        }
        delegate = source
        return source.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val active = delegate ?: throw IOException("TDLib video data source is not open")
        return active.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = delegate?.uri

    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> =
        delegate?.responseHeaders ?: mutableMapOf()

    override fun close() {
        val active = delegate
        delegate = null
        runCatching { active?.close() }
    }
}

/**
 * Routes `televault://tdlib/...` URIs to the cached TDLib stream factory for progressive Telegram
 * streaming with seeking support, and delegates local (`content://`, `file://`) and HTTP/HTTPS URIs
 * directly to Media3's standard [DefaultDataSource] so local files are never duplicated in cache.
 */
@OptIn(UnstableApi::class)
private class TeleVaultVideoDelegatingDataSource(
    private val cloudStreamFactory: DataSource.Factory,
    private val fallbackFactory: DataSource.Factory
) : DataSource {

    private val listeners = LinkedHashSet<TransferListener>()
    private var activeDelegate: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        activeDelegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val delegate = if (TeleVaultVideoStreamCache.isCloudStreamUri(dataSpec.uri)) {
            cloudStreamFactory.createDataSource()
        } else {
            fallbackFactory.createDataSource()
        }
        for (listener in listeners) {
            delegate.addTransferListener(listener)
        }
        activeDelegate = delegate
        return delegate.open(dataSpec)
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val delegate = activeDelegate ?: throw IOException("Video data source is not open")
        return delegate.read(buffer, offset, length)
    }

    override fun getUri(): Uri? = activeDelegate?.uri

    override fun getResponseHeaders(): MutableMap<String, MutableList<String>> =
        activeDelegate?.responseHeaders ?: mutableMapOf()

    override fun close() {
        val delegate = activeDelegate
        activeDelegate = null
        runCatching { delegate?.close() }
    }
}
