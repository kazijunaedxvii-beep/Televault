package com.example.player

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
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
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.R
import com.example.telegram.TdLibGateway
import com.example.viewer.TdLibVideoDataSource
import dagger.hilt.android.AndroidEntryPoint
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
    lateinit var playbackBridge: VideoPlaybackBridge

    private var exoPlayer: ExoPlayer? = null
    private var mediaSession: MediaSession? = null
    private var activeCodecFallbackAttempted = false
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

        val defaultFactory = DefaultDataSource.Factory(this)
        val streamDelegatingFactory = DataSource.Factory {
            TeleVaultVideoDelegatingDataSource(
                tdLibGateway = tdLibGateway,
                fallbackFactory = defaultFactory
            )
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 12_000,
                /* maxBufferMs = */ 35_000,
                /* bufferForPlaybackMs = */ 800,
                /* bufferForPlaybackAfterRebufferMs = */ 1_600
            )
            .setTargetBufferBytes(32 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ true)
            .build()

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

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

    @OptIn(UnstableApi::class)
    private fun attachFallbackListener(player: ExoPlayer) {
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem != null && mediaItem.mediaId != currentMediaItemRef?.mediaId) {
                    activeCodecFallbackAttempted = false
                }
                currentMediaItemRef = mediaItem
            }

            override fun onPlayerError(error: PlaybackException) {
                val isCodecOrRenderError = error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
                    error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED
                if (isCodecOrRenderError && !activeCodecFallbackAttempted) {
                    activeCodecFallbackAttempted = true
                    val item = player.currentMediaItem ?: currentMediaItemRef ?: return
                    val pos = player.currentPosition.coerceAtLeast(0L)
                    val repeatMode = player.repeatMode
                    val params: PlaybackParameters = player.playbackParameters
                    val shouldPlay = player.playWhenReady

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
        private const val VIDEO_SESSION_ID = "televault_video_session"
        private const val VIDEO_SESSION_REQUEST_CODE = 4201
    }
}

/**
 * Routes `televault://tdlib/...` URIs to [TdLibVideoDataSource] for progressive Telegram streaming
 * with seeking support, and delegates local (`content://`, `file://`) and HTTP/HTTPS URIs to Media3's
 * standard [DefaultDataSource].
 */
@OptIn(UnstableApi::class)
private class TeleVaultVideoDelegatingDataSource(
    private val tdLibGateway: TdLibGateway,
    private val fallbackFactory: DataSource.Factory
) : DataSource {

    private val listeners = LinkedHashSet<TransferListener>()
    private var activeDelegate: DataSource? = null

    override fun addTransferListener(transferListener: TransferListener) {
        listeners += transferListener
        activeDelegate?.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val params = VideoPlaybackBridge.parseTdLibStreamParams(dataSpec.uri)
        val delegate = if (params != null) {
            TdLibVideoDataSource(
                tdLibGateway = tdLibGateway,
                fileId = params.fileId,
                knownSize = params.fileSize,
                deleteTdLibTempOnClose = false
            )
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

    override fun close() {
        val delegate = activeDelegate
        activeDelegate = null
        runCatching { delegate?.close() }
    }
}
