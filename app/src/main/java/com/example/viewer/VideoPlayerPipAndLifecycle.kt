package com.example.viewer

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.Icon
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Rational
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private const val ACTION_PIP_CONTROL = "com.example.televault.ACTION_VIDEO_PIP_CONTROL"
private const val EXTRA_PIP_COMMAND = "pip_command"
private const val PIP_CMD_REWIND = 1
private const val PIP_CMD_TOGGLE_PLAY = 2
private const val PIP_CMD_FORWARD = 3

@Stable
class TeleVaultPipController {
    var isInPictureInPicture by mutableStateOf(false)
        internal set

    var canAutoEnterPip: () -> Boolean = { false }
        internal set

    var onRequestEnterPip: () -> Unit = {}
        internal set

    fun registerPlayerPipHooks(
        canAutoEnter: () -> Boolean,
        enterPip: () -> Unit
    ) {
        canAutoEnterPip = canAutoEnter
        onRequestEnterPip = enterPip
    }

    fun unregisterPlayerPipHooks() {
        canAutoEnterPip = { false }
        onRequestEnterPip = {}
    }

    fun updatePipMode(active: Boolean) {
        isInPictureInPicture = active
    }
}

val LocalTeleVaultPipController = staticCompositionLocalOf<TeleVaultPipController?> { null }

fun deviceSupportsPip(context: Context): Boolean {
    return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
}

@RequiresApi(Build.VERSION_CODES.O)
fun buildVideoPipParams(
    context: Context,
    isPlaying: Boolean,
    videoWidth: Int,
    videoHeight: Int
): PictureInPictureParams {
    val safeW = videoWidth.coerceAtLeast(1)
    val safeH = videoHeight.coerceAtLeast(1)
    val ratio = (safeW.toFloat() / safeH.toFloat()).coerceIn(0.45f, 2.35f)
    val rational = if (ratio >= 1f) {
        Rational((ratio * 100f).toInt(), 100)
    } else {
        Rational(100, (100f / ratio).toInt().coerceAtLeast(1))
    }

    val rewindIntent = PendingIntent.getBroadcast(
        context,
        PIP_CMD_REWIND,
        Intent(ACTION_PIP_CONTROL).setPackage(context.packageName).putExtra(EXTRA_PIP_COMMAND, PIP_CMD_REWIND),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val playPauseIntent = PendingIntent.getBroadcast(
        context,
        PIP_CMD_TOGGLE_PLAY,
        Intent(ACTION_PIP_CONTROL).setPackage(context.packageName).putExtra(EXTRA_PIP_COMMAND, PIP_CMD_TOGGLE_PLAY),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val forwardIntent = PendingIntent.getBroadcast(
        context,
        PIP_CMD_FORWARD,
        Intent(ACTION_PIP_CONTROL).setPackage(context.packageName).putExtra(EXTRA_PIP_COMMAND, PIP_CMD_FORWARD),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val actions = listOf(
        RemoteAction(
            Icon.createWithResource(context, android.R.drawable.ic_media_rew),
            "Back 10s",
            "Rewind 10 seconds",
            rewindIntent
        ),
        RemoteAction(
            Icon.createWithResource(
                context,
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            ),
            if (isPlaying) "Pause" else "Play",
            if (isPlaying) "Pause video" else "Play video",
            playPauseIntent
        ),
        RemoteAction(
            Icon.createWithResource(context, android.R.drawable.ic_media_ff),
            "Forward 10s",
            "Forward 10 seconds",
            forwardIntent
        )
    )

    val builder = PictureInPictureParams.Builder()
        .setAspectRatio(rational)
        .setActions(actions)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        builder.setAutoEnterEnabled(isPlaying)
        builder.setSeamlessResizeEnabled(true)
    }

    return builder.build()
}

fun registerPipRemoteActionReceiver(
    context: Context,
    onRewind10s: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onForward10s: () -> Unit
): () -> Unit {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != ACTION_PIP_CONTROL) return
            when (intent.getIntExtra(EXTRA_PIP_COMMAND, -1)) {
                PIP_CMD_REWIND -> onRewind10s()
                PIP_CMD_TOGGLE_PLAY -> onTogglePlayPause()
                PIP_CMD_FORWARD -> onForward10s()
            }
        }
    }
    val filter = IntentFilter(ACTION_PIP_CONTROL)
    ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    return {
        runCatching { context.unregisterReceiver(receiver) }
    }
}

/**
 * Caches quantized 1-second seek preview frames extracted via [MediaMetadataRetriever] for local/cached files.
 */
class LocalVideoFrameExtractor(
    private val context: Context
) {
    private val frameCache = object : LruCache<Long, Bitmap>(24) {}

    suspend fun getFrameForPosition(
        localFile: File?,
        contentUri: Uri?,
        positionMs: Long
    ): Bitmap? = withContext(Dispatchers.IO) {
        val bucketSec = (positionMs.coerceAtLeast(0L) / 1_000L)
        frameCache.get(bucketSec)?.let { return@withContext it }

        if (localFile == null && contentUri == null) return@withContext null

        val retriever = MediaMetadataRetriever()
        val extracted: Bitmap? = runCatching<Bitmap?> {
            when {
                localFile != null && localFile.exists() -> retriever.setDataSource(localFile.absolutePath)
                contentUri != null -> retriever.setDataSource(context, contentUri)
                else -> return@runCatching null
            }
            val timeUs = bucketSec * 1_000_000L
            val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                retriever.getScaledFrameAtTime(
                    timeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                    240,
                    144
                )
            } else {
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
            }
            val rot = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (raw != null && rot != 0) {
                val matrix = Matrix().apply { postRotate(rot.toFloat()) }
                val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
                if (rotated !== raw) raw.recycle()
                rotated
            } else {
                raw
            }
        }.getOrNull()
        runCatching { retriever.release() }
        if (extracted != null) {
            frameCache.put(bucketSec, extracted)
        }
        extracted
    }

    fun clear() {
        frameCache.evictAll()
    }
}
