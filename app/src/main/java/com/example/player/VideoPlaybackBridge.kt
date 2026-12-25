package com.example.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.ui.AspectRatioFrameLayout
import com.example.viewer.TdLibVideoDataSource
import com.example.viewer.VideoPlayerMath
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class VideoAspectRatioMode(val label: String) {
    FIT("Fit"),
    CROP("Crop"),
    STRETCH("Stretch");

    fun next(): VideoAspectRatioMode = when (this) {
        FIT -> CROP
        CROP -> STRETCH
        STRETCH -> FIT
    }

    @OptIn(UnstableApi::class)
    fun toResizeMode(): Int = when (this) {
        FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        CROP -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }
}

val PLAYER_SPEED_OPTIONS: List<Float> = listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

/**
 * Shared singleton bridge between [PlayerActivity] and [PlaybackService].
 * Keeps background audio mode, active video identity, cache limit, and Telegram stream metadata
 * synchronized across rotations and background transitions without restarting playback.
 */
@Singleton
class VideoPlaybackBridge @Inject constructor() {

    private val _backgroundAudioEnabled = MutableStateFlow(false)
    val backgroundAudioEnabled: StateFlow<Boolean> = _backgroundAudioEnabled.asStateFlow()

    @Volatile
    var videoCacheLimitBytes: Long = DEFAULT_VIDEO_CACHE_BYTES

    @Volatile
    var activeMediaKey: String? = null

    @Volatile
    var activeTitle: String = "Video"

    @Volatile
    var activeInternalId: String? = null

    @Volatile
    var activeIsNetworkStream: Boolean = false

    @Volatile
    var onWakeModeChanged: ((isNetworkStream: Boolean) -> Unit)? = null

    @Volatile
    var onStopPlaybackRequested: (() -> Unit)? = null

    fun setBackgroundAudioEnabled(enabled: Boolean) {
        _backgroundAudioEnabled.value = enabled
    }

    fun toggleBackgroundAudio(): Boolean {
        val next = !_backgroundAudioEnabled.value
        _backgroundAudioEnabled.value = next
        return next
    }

    fun updateWakeMode(isNetworkStream: Boolean) {
        activeIsNetworkStream = isNetworkStream
        onWakeModeChanged?.invoke(isNetworkStream)
    }

    companion object {
        const val TDLIB_STREAM_SCHEME = "televault"
        const val TDLIB_STREAM_HOST = "tdlib"
        const val MIN_VIDEO_CACHE_BYTES = 64L * 1024L * 1024L
        const val DEFAULT_VIDEO_CACHE_BYTES = 256L * 1024L * 1024L
        const val MAX_VIDEO_CACHE_BYTES = 512L * 1024L * 1024L

        fun buildTdLibStreamUri(
            fileId: Int,
            fileSize: Long,
            fileName: String,
            mimeType: String,
            internalId: String? = null
        ): Uri = Uri.Builder()
            .scheme(TDLIB_STREAM_SCHEME)
            .authority(TDLIB_STREAM_HOST)
            .appendPath(fileId.toString())
            .appendQueryParameter("size", fileSize.coerceAtLeast(0L).toString())
            .appendQueryParameter("name", fileName)
            .appendQueryParameter("mime", mimeType)
            .apply {
                if (!internalId.isNullOrBlank()) {
                    appendQueryParameter("id", internalId)
                }
            }
            .build()

        fun parseTdLibStreamParams(uri: Uri?): TdLibStreamParams? {
            if (uri == null) return null
            if (!TDLIB_STREAM_SCHEME.equals(uri.scheme, ignoreCase = true)) return null
            if (!TDLIB_STREAM_HOST.equals(uri.authority, ignoreCase = true)) return null
            val fileId = uri.lastPathSegment?.toIntOrNull() ?: return null
            val size = uri.getQueryParameter("size")?.toLongOrNull() ?: 0L
            return TdLibStreamParams(
                fileId = fileId,
                fileSize = size,
                fileName = uri.getQueryParameter("name").orEmpty(),
                mimeType = uri.getQueryParameter("mime").orEmpty(),
                internalId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
            )
        }
    }
}

data class TdLibStreamParams(
    val fileId: Int,
    val fileSize: Long,
    val fileName: String,
    val mimeType: String,
    val internalId: String? = null
)

/**
 * Process-wide Media3 video stream cache & tuned builder helper shared across [PlaybackService],
 * [com.example.viewer.TeleVaultVideoPlayer], and [com.example.gallery.Media3VideoPlayer].
 *
 * Uses a dedicated `video_stream_cache` directory (separate from `audio_stream_cache`) and keeps
 * exactly one active [SimpleCache] instance per process to prevent Media3 directory lock crashes.
 */
@OptIn(UnstableApi::class)
object TeleVaultVideoStreamCache {
    private const val TAG = "TeleVaultVideoCache"
    private const val CACHE_DIR_NAME = "video_stream_cache"

    @Volatile
    private var instance: SimpleCache? = null

    @Synchronized
    fun getOrCreate(
        context: Context,
        maxBytes: Long = VideoPlaybackBridge.DEFAULT_VIDEO_CACHE_BYTES
    ): SimpleCache? {
        instance?.let { return it }
        val appCtx = context.applicationContext
        val bounded = maxBytes.coerceIn(
            VideoPlaybackBridge.MIN_VIDEO_CACHE_BYTES,
            VideoPlaybackBridge.MAX_VIDEO_CACHE_BYTES
        )
        return runCatching<SimpleCache?> {
            val dir = File(appCtx.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
            SimpleCache(
                dir,
                LeastRecentlyUsedCacheEvictor(bounded),
                StandaloneDatabaseProvider(appCtx)
            ).also { instance = it }
        }.onFailure { err ->
            Log.w(TAG, "Unable to initialize video SimpleCache: ${err.message}")
        }.getOrNull()
    }

    /**
     * Stable cache key based on TeleVault's `internalId` (instead of ephemeral TDLib `fileId`s)
     * across both `televault://tdlib/...` and `televault-stream://tdlib/...` stream URIs.
     */
    fun buildCacheKey(uri: Uri?, explicitKey: String? = null): String {
        if (!explicitKey.isNullOrBlank()) return explicitKey
        val bridgeParams = VideoPlaybackBridge.parseTdLibStreamParams(uri)
        if (bridgeParams != null && !bridgeParams.internalId.isNullOrBlank()) {
            return if (bridgeParams.fileSize > 0L) {
                "tv_vid_${bridgeParams.internalId}_${bridgeParams.fileSize}"
            } else {
                "tv_vid_${bridgeParams.internalId}"
            }
        }
        return TdLibVideoDataSource.buildStableCacheKey(uri, explicitKey)
    }

    fun isCloudStreamUri(uri: Uri?): Boolean {
        if (uri == null) return false
        val scheme = uri.scheme?.lowercase() ?: return false
        return scheme == "televault-stream" ||
            (scheme == VideoPlaybackBridge.TDLIB_STREAM_SCHEME &&
                VideoPlaybackBridge.TDLIB_STREAM_HOST.equals(uri.authority, ignoreCase = true))
    }

    fun buildTunedLoadControl(): DefaultLoadControl =
        DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 15_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 1_250,
                /* bufferForPlaybackAfterRebufferMs = */ 2_500
            )
            .setTargetBufferBytes(24 * 1024 * 1024)
            .setPrioritizeTimeOverSizeThresholds(true)
            .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ true)
            .build()

    fun buildTunedExtractorsFactory(): DefaultExtractorsFactory =
        DefaultExtractorsFactory()
            .setConstantBitrateSeekingEnabled(true)

    fun extractHttpStatusCode(error: PlaybackException): Int? {
        var cause: Throwable? = error.cause
        var depth = 0
        while (cause != null && depth < 6) {
            if (cause is HttpDataSource.InvalidResponseCodeException) {
                return cause.responseCode
            }
            cause = cause.cause
            depth++
        }
        return null
    }

    /**
     * Reads up to 64 header bytes on the caller's IO thread to sniff real video container MIME
     * when metadata is missing or generic (wildcard video MIME or `application/octet-stream`).
     */
    fun sniffLocalOrUriVideoMime(context: Context, uri: Uri?): String? {
        if (uri == null) return null
        if (isCloudStreamUri(uri)) return null
        return runCatching<String?> {
            val header = ByteArray(64)
            val read = if (uri.scheme == "file") {
                val f = uri.path?.let(::File) ?: return@runCatching null
                if (!f.exists() || f.length() <= 0L) return@runCatching null
                f.inputStream().use { it.read(header) }
            } else {
                context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: -1
            }
            if (read > 0) VideoPlayerMath.sniffVideoMimeFromHeader(header, read) else null
        }.getOrNull()
    }
}
