package com.example.player

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Keeps background audio mode, active video identity, and Telegram stream metadata
 * synchronized across rotations and background transitions without restarting playback.
 */
@Singleton
class VideoPlaybackBridge @Inject constructor() {

    private val _backgroundAudioEnabled = MutableStateFlow(false)
    val backgroundAudioEnabled: StateFlow<Boolean> = _backgroundAudioEnabled.asStateFlow()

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

        fun buildTdLibStreamUri(
            fileId: Int,
            fileSize: Long,
            fileName: String,
            mimeType: String
        ): Uri = Uri.Builder()
            .scheme(TDLIB_STREAM_SCHEME)
            .authority(TDLIB_STREAM_HOST)
            .appendPath(fileId.toString())
            .appendQueryParameter("size", fileSize.coerceAtLeast(0L).toString())
            .appendQueryParameter("name", fileName)
            .appendQueryParameter("mime", mimeType)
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
                mimeType = uri.getQueryParameter("mime").orEmpty()
            )
        }
    }
}

data class TdLibStreamParams(
    val fileId: Int,
    val fileSize: Long,
    val fileName: String,
    val mimeType: String
)
