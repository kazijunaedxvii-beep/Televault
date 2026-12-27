package com.example.audio

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Format
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.mp3.Mp3Extractor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.example.MainActivity
import com.example.R
import com.example.storage.StorageRepository
import com.example.telegram.TdLibGateway
import com.example.viewer.TdLibVideoDataSource
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import javax.inject.Inject

@AndroidEntryPoint
class TeleVaultAudioService : MediaSessionService() {

    @Inject
    lateinit var tdLibGateway: TdLibGateway

    @Inject
    lateinit var storageRepository: StorageRepository

    @Inject
    lateinit var transportBridge: MusicServiceTransportBridge

    private var mediaSession: MediaSession? = null
    private var audioStreamCache: SimpleCache? = null

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()
        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .build()
            .apply {
                setSmallIcon(R.drawable.ic_televault_notification)
            }
        setMediaNotificationProvider(notificationProvider)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val cacheDir = File(cacheDir, "audio_stream_cache").apply { mkdirs() }
        val maxCacheBytes = transportBridge.audioCacheLimitBytes
            .coerceIn(MIN_AUDIO_CACHE_BYTES, MAX_AUDIO_CACHE_BYTES)
        val streamCache = runCatching {
            SimpleCache(
                cacheDir,
                LeastRecentlyUsedCacheEvictor(maxCacheBytes),
                StandaloneDatabaseProvider(this)
            )
        }.getOrNull().also { audioStreamCache = it }

        transportBridge.readCachedStreamPrefix = { cacheKey, maxBytes ->
            readContiguousPrefixFromCache(streamCache, cacheKey, maxBytes)
        }

        val defaultFactory = DefaultDataSource.Factory(this)
        val cloudRawFactory = DataSource.Factory {
            TdLibCloudOnlyDataSource(
                tdLibGateway = tdLibGateway,
                storageRepository = storageRepository
            )
        }
        val cachedCloudFactory = if (streamCache != null) {
            CacheDataSource.Factory()
                .setCache(streamCache)
                .setCacheKeyFactory { dataSpec ->
                    TdLibVideoDataSource.buildStableCacheKey(dataSpec.uri, dataSpec.key)
                }
                .setUpstreamDataSourceFactory(cloudRawFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            cloudRawFactory
        }

        val cachedDefaultFactory = if (streamCache != null) {
            CacheDataSource.Factory()
                .setCache(streamCache)
                .setUpstreamDataSourceFactory(defaultFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            defaultFactory
        }

        val cloudDelegatingFactory = DataSource.Factory {
            TeleVaultDelegatingDataSource(
                cloudStreamFactory = cachedCloudFactory,
                fallbackFactory = cachedDefaultFactory
            )
        }

        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 75_000,
                /* bufferForPlaybackMs = */ 1_250,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setTargetBufferBytes(32 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ true)
            .build()

        val extractorsFactory = DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)
            .setMp3ExtractorFlags(Mp3Extractor.FLAG_ENABLE_INDEX_SEEKING)

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean
            ): AudioSink? {
                // Respect Media3's safe default instead of forcing float PCM (which breaks some Bluetooth/DAC sinks).
                return super.buildAudioSink(
                    context,
                    enableFloatOutput,
                    enableAudioTrackPlaybackParams
                )
            }
        }.setEnableDecoderFallback(true)

        val exoPlayer = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cloudDelegatingFactory, extractorsFactory))
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()

        transportBridge.onWakeModeChanged = { isNetworkStream ->
            val targetMode = if (isNetworkStream) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL
            runCatching { exoPlayer.setWakeMode(targetMode) }
        }
        transportBridge.currentAudioSessionId = exoPlayer.audioSessionId
        transportBridge.onAudioSessionIdChanged?.invoke(exoPlayer.audioSessionId)
        exoPlayer.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                transportBridge.currentAudioSessionId = audioSessionId
                transportBridge.onAudioSessionIdChanged?.invoke(audioSessionId)
            }

            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                val mediaId = exoPlayer.currentMediaItem?.mediaId
                val title = mediaMetadata.title?.toString()?.trim()?.takeIf { it.isNotBlank() }
                val artist = mediaMetadata.artist?.toString()?.trim()?.takeIf { it.isNotBlank() }
                val album = mediaMetadata.albumTitle?.toString()?.trim()?.takeIf { it.isNotBlank() }
                val albumArtist = mediaMetadata.albumArtist?.toString()?.trim()?.takeIf { it.isNotBlank() }
                if (title != null || artist != null || album != null || albumArtist != null) {
                    transportBridge.onMediaMetadataChanged?.invoke(mediaId, title, artist, album, albumArtist)
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val mediaId = exoPlayer.currentMediaItem?.mediaId
                var selectedAudioFormat: Format? = null
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_AUDIO) {
                        for (i in 0 until group.length) {
                            if (group.isTrackSelected(i)) {
                                selectedAudioFormat = group.getTrackFormat(i)
                                break
                            }
                        }
                        if (selectedAudioFormat != null) break
                    }
                }
                val fmt = selectedAudioFormat ?: return
                val sampleRate = if (fmt.sampleRate != Format.NO_VALUE && fmt.sampleRate > 0) fmt.sampleRate else 0
                val channels = if (fmt.channelCount != Format.NO_VALUE && fmt.channelCount > 0) fmt.channelCount else 0
                val bitDepth = pcmEncodingToBitDepth(fmt.pcmEncoding)
                transportBridge.onAudioFormatChanged?.invoke(
                    mediaId,
                    fmt.bitrate,
                    fmt.averageBitrate,
                    sampleRate,
                    channels,
                    bitDepth
                )
            }
        })

        val sessionPlayer = object : ForwardingPlayer(exoPlayer) {
            override fun getAvailableCommands(): Player.Commands {
                val base = super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                if (transportBridge.canSkipQueue?.invoke() == true) {
                    base.add(Player.COMMAND_SEEK_TO_NEXT)
                    base.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                }
                return base.build()
            }

            override fun isCommandAvailable(command: Int): Boolean {
                return when (command) {
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> mediaItemCount > 0 || super.isCommandAvailable(command)
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM ->
                        (transportBridge.canSkipQueue?.invoke() == true) || super.isCommandAvailable(command)
                    else -> super.isCommandAvailable(command)
                }
            }

            override fun hasNextMediaItem(): Boolean {
                return (transportBridge.canSkipQueue?.invoke() == true) || super.hasNextMediaItem()
            }

            override fun hasPreviousMediaItem(): Boolean {
                return mediaItemCount > 0 || super.hasPreviousMediaItem()
            }

            override fun seekToNext() {
                transportBridge.onSkipNext?.invoke() ?: super.seekToNext()
            }

            override fun seekToNextMediaItem() {
                transportBridge.onSkipNext?.invoke() ?: super.seekToNextMediaItem()
            }

            override fun seekToPrevious() {
                transportBridge.onSkipPrevious?.invoke() ?: super.seekToPrevious()
            }

            override fun seekToPreviousMediaItem() {
                transportBridge.onSkipPrevious?.invoke() ?: super.seekToPreviousMediaItem()
            }
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null ||
            !player.playWhenReady ||
            player.mediaItemCount == 0 ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopSelf()
        }
    }

    @OptIn(UnstableApi::class)
    override fun onDestroy() {
        transportBridge.onWakeModeChanged = null
        transportBridge.readCachedStreamPrefix = null
        transportBridge.onMediaMetadataChanged = null
        transportBridge.onAudioFormatChanged = null
        transportBridge.currentAudioSessionId = 0
        transportBridge.onAudioSessionIdChanged?.invoke(0)
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        runCatching { audioStreamCache?.release() }
        audioStreamCache = null
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private fun readContiguousPrefixFromCache(
        cache: SimpleCache?,
        cacheKey: String,
        maxBytes: Int
    ): ByteArray? {
        if (cache == null || cacheKey.isBlank() || maxBytes <= 0) return null
        return runCatching {
            val spans = cache.getCachedSpans(cacheKey)
            if (spans.isEmpty()) return@runCatching null
            val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
            val buf = ByteArray(16 * 1024)
            var cursor = 0L
            for (span in spans) {
                if (!span.isCached) break
                if (span.position > cursor) break
                val spanFile = span.file ?: break
                if (!spanFile.exists()) break
                val skipInside = (cursor - span.position).coerceAtLeast(0L)
                val availableInSpan = (span.length - skipInside).coerceAtLeast(0L)
                if (availableInSpan <= 0L) continue
                val remainingCap = (maxBytes - out.size()).toLong()
                if (remainingCap <= 0L) break
                val toReadTotal = minOf(availableInSpan, remainingCap)
                RandomAccessFile(spanFile, "r").use { raf ->
                    raf.seek(skipInside)
                    var readSoFar = 0L
                    while (readSoFar < toReadTotal) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), toReadTotal - readSoFar).toInt())
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        readSoFar += n.toLong()
                    }
                }
                cursor += toReadTotal
                if (out.size() >= maxBytes) break
            }
            out.toByteArray().takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    @OptIn(UnstableApi::class)
    private fun pcmEncodingToBitDepth(pcmEncoding: Int): Int = when (pcmEncoding) {
        C.ENCODING_PCM_8BIT -> 8
        C.ENCODING_PCM_16BIT -> 16
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
        else -> 0
    }

    @OptIn(UnstableApi::class)
    private class TdLibCloudOnlyDataSource(
        private val tdLibGateway: TdLibGateway,
        private val storageRepository: StorageRepository
    ) : DataSource {
        private var delegate: TdLibVideoDataSource? = null
        private val listeners = LinkedHashSet<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            if (listeners.add(transferListener)) {
                delegate?.addTransferListener(transferListener)
            }
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            val fileId = TdLibVideoDataSource.parseFileId(uri)
                ?: throw IOException("Missing TDLib file ID in stream URI: $uri")
            val internalId = TdLibVideoDataSource.parseInternalId(uri)
            val knownSize = uri.getQueryParameter("size")?.toLongOrNull() ?: 0L
            val refresher: (suspend () -> Int?)? = if (internalId != null) {
                { storageRepository.refreshLiveTdLibFileId(internalId)?.first }
            } else {
                null
            }
            val source = TdLibVideoDataSource(
                tdLibGateway = tdLibGateway,
                fileId = fileId,
                knownSize = knownSize,
                deleteTdLibTempOnClose = false,
                refreshFileId = refresher
            )
            listeners.forEach { source.addTransferListener(it) }
            delegate = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return delegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = delegate?.uri

        override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
            return delegate?.responseHeaders ?: mutableMapOf()
        }

        override fun close() {
            val toClose = delegate
            delegate = null
            runCatching { toClose?.close() }
        }
    }

    @OptIn(UnstableApi::class)
    private class TeleVaultDelegatingDataSource(
        private val cloudStreamFactory: DataSource.Factory,
        private val fallbackFactory: DataSource.Factory
    ) : DataSource {

        private var activeDelegate: DataSource? = null
        private val listeners = LinkedHashSet<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            if (listeners.add(transferListener)) {
                activeDelegate?.addTransferListener(transferListener)
            }
        }

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            val delegate = if (uri.scheme == "televault-stream") {
                cloudStreamFactory.createDataSource()
            } else {
                fallbackFactory.createDataSource()
            }
            listeners.forEach { delegate.addTransferListener(it) }
            activeDelegate = delegate
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return activeDelegate?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
        }

        override fun getUri(): Uri? = activeDelegate?.uri

        override fun getResponseHeaders(): MutableMap<String, MutableList<String>> {
            return activeDelegate?.responseHeaders ?: mutableMapOf()
        }

        override fun close() {
            val toClose = activeDelegate
            activeDelegate = null
            try {
                toClose?.close()
            } catch (_: Throwable) {
                // Swallow delegate close exceptions so release never crashes playback teardown.
            }
        }
    }

    companion object {
        private const val MIN_AUDIO_CACHE_BYTES = 64L * 1024L * 1024L
        private const val MAX_AUDIO_CACHE_BYTES = 512L * 1024L * 1024L
    }
}
