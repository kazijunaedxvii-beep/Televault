package com.example.viewer

import android.content.ContentResolver
import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import com.example.core.util.HashUtils
import com.example.database.CloudFileEntity
import com.example.database.MediaItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Immutable
data class VideoDetailedMetadata(
    val filename: String = UNAVAILABLE,
    val fileFormat: String = UNAVAILABLE,
    val fileSize: String = UNAVAILABLE,
    val resolution: String = UNAVAILABLE,
    val duration: String = UNAVAILABLE,
    val frameRate: String = UNAVAILABLE,
    val videoCodec: String = UNAVAILABLE,
    val audioCodec: String = UNAVAILABLE,
    val creationDate: String = UNAVAILABLE,
    val lastModifiedDate: String = UNAVAILABLE,
    val storageLocation: String = UNAVAILABLE
) {
    fun asRows(): List<Pair<String, String>> = listOf(
        "Filename" to filename,
        "File format" to fileFormat,
        "File size" to fileSize,
        "Video resolution" to resolution,
        "Duration" to duration,
        "Frame rate (FPS)" to frameRate,
        "Video codec" to videoCodec,
        "Audio codec" to audioCodec,
        "Creation date" to creationDate,
        "Last modified date" to lastModifiedDate,
        "Storage location" to storageLocation
    )

    companion object {
        const val UNAVAILABLE = "Unavailable"
    }
}

@Immutable
data class LivePlayerTrackHints(
    val width: Int = 0,
    val height: Int = 0,
    val durationMs: Long = 0L,
    val frameRate: Float = 0f,
    val videoCodecRaw: String? = null,
    val videoMimeType: String? = null,
    val audioCodecRaw: String? = null,
    val audioMimeType: String? = null
)

object VideoMetadataExtractor {

    private const val UNAVAILABLE = VideoDetailedMetadata.UNAVAILABLE

    /**
     * Reads live track & format hints safely on the main thread from a [Player].
     */
    @OptIn(UnstableApi::class)
    fun captureLivePlayerHints(player: Player?): LivePlayerTrackHints {
        if (player == null) return LivePlayerTrackHints()
        val videoSize = runCatching { player.videoSize }.getOrNull()
        var width = videoSize?.width?.takeIf { it > 0 } ?: 0
        var height = videoSize?.height?.takeIf { it > 0 } ?: 0
        val durationMs = runCatching { player.duration }.getOrDefault(0L).takeIf { it > 0L } ?: 0L
        var fps = 0f
        var vCodec: String? = null
        var vMime: String? = null
        var aCodec: String? = null
        var aMime: String? = null

        val tracks: Tracks? = runCatching { player.currentTracks }.getOrNull()
        tracks?.groups?.forEach { group ->
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    for (i in 0 until group.length) {
                        val selected = group.isTrackSelected(i)
                        if (selected || (vCodec == null && vMime == null && group.isTrackSupported(i))) {
                            val fmt = group.getTrackFormat(i)
                            if (fmt.width > 0 && (selected || width == 0)) width = fmt.width
                            if (fmt.height > 0 && (selected || height == 0)) height = fmt.height
                            if (fmt.frameRate > 0f && (selected || fps <= 0f)) fps = fmt.frameRate
                            if (fmt.codecs != null && (selected || vCodec == null)) vCodec = fmt.codecs
                            if (fmt.sampleMimeType != null && (selected || vMime == null)) vMime = fmt.sampleMimeType
                        }
                    }
                }
                C.TRACK_TYPE_AUDIO -> {
                    for (i in 0 until group.length) {
                        val selected = group.isTrackSelected(i)
                        if (selected || (aCodec == null && aMime == null && group.isTrackSupported(i))) {
                            val fmt = group.getTrackFormat(i)
                            if (fmt.codecs != null && (selected || aCodec == null)) aCodec = fmt.codecs
                            if (fmt.sampleMimeType != null && (selected || aMime == null)) aMime = fmt.sampleMimeType
                        }
                    }
                }
            }
        }
        return LivePlayerTrackHints(
            width = width,
            height = height,
            durationMs = durationMs,
            frameRate = fps,
            videoCodecRaw = vCodec,
            videoMimeType = vMime,
            audioCodecRaw = aCodec,
            audioMimeType = aMime
        )
    }

    /**
     * Extracts genuine technical, file, date, and storage metadata on [Dispatchers.IO].
     * Never invents or guesses values: any unavailable field returns [VideoDetailedMetadata.UNAVAILABLE].
     */
    suspend fun extract(
        context: Context,
        uri: Uri?,
        titleHint: String? = null,
        mimeTypeHint: String? = null,
        cloudFile: CloudFileEntity? = null,
        mediaItem: MediaItemEntity? = null,
        technicalMeta: VideoTechnicalMetadata? = null,
        liveHints: LivePlayerTrackHints? = null,
        isCloudStream: Boolean = false
    ): VideoDetailedMetadata = withContext(Dispatchers.IO) {
        val scheme = uri?.scheme?.lowercase(Locale.US)
        val isLocalUri = scheme == "file" || scheme == "content"

        var resolvedFilename: String? = cloudFile?.originalFilename?.takeIf { it.isNotBlank() }
            ?: mediaItem?.displayName?.takeIf { it.isNotBlank() }
            ?: titleHint?.takeIf { it.isNotBlank() && it != "Video" }
        var resolvedMime: String? = cloudFile?.mimeType?.takeIf { it.isNotBlank() }
            ?: mediaItem?.mimeType?.takeIf { it.isNotBlank() }
            ?: mimeTypeHint?.takeIf { it.isNotBlank() }
        var resolvedSizeBytes: Long = cloudFile?.fileSize?.takeIf { it > 0L }
            ?: mediaItem?.size?.takeIf { it > 0L }
            ?: 0L
        var resolvedWidth: Int = liveHints?.width?.takeIf { it > 0 }
            ?: technicalMeta?.width?.takeIf { it > 0 }
            ?: cloudFile?.mediaWidth?.takeIf { it > 0 }
            ?: mediaItem?.width?.takeIf { it > 0 }
            ?: 0
        var resolvedHeight: Int = liveHints?.height?.takeIf { it > 0 }
            ?: technicalMeta?.height?.takeIf { it > 0 }
            ?: cloudFile?.mediaHeight?.takeIf { it > 0 }
            ?: mediaItem?.height?.takeIf { it > 0 }
            ?: 0
        var resolvedDurationMs: Long = liveHints?.durationMs?.takeIf { it > 0L }
            ?: technicalMeta?.durationMs?.takeIf { it > 0L }
            ?: mediaItem?.durationMs?.takeIf { it > 0L }
            ?: cloudFile?.durationSeconds?.takeIf { it > 0 }?.let { it * 1000L }
            ?: 0L
        var resolvedFps: Float = liveHints?.frameRate?.takeIf { it > 0f }
            ?: technicalMeta?.frameRate?.takeIf { it > 0f }
            ?: 0f
        var resolvedVideoCodecRaw: String? = liveHints?.videoCodecRaw
            ?: technicalMeta?.videoCodec
        var resolvedVideoMime: String? = liveHints?.videoMimeType
        var resolvedAudioCodecRaw: String? = liveHints?.audioCodecRaw
            ?: technicalMeta?.audioCodec
        var resolvedAudioMime: String? = liveHints?.audioMimeType
        var resolvedCreatedMs: Long = mediaItem?.dateTaken?.takeIf { it > 0L }
            ?: cloudFile?.uploadTimestamp?.takeIf { it > 0L }
            ?: 0L
        var resolvedModifiedMs: Long = mediaItem?.dateModifiedSec?.takeIf { it > 0L }?.let { it * 1000L } ?: 0L
        var resolvedLocation: String? = null

        // 1. Direct File inspection (local file URI or local cached copy)
        val localFile: File? = when {
            scheme == "file" -> uri?.path?.let(::File)?.takeIf { it.exists() }
            else -> cloudFile?.localCachedPath?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() }
        }
        if (localFile != null) {
            if (resolvedFilename.isNullOrBlank()) resolvedFilename = localFile.name
            if (resolvedSizeBytes <= 0L) resolvedSizeBytes = localFile.length().takeIf { it > 0L } ?: 0L
            if (resolvedModifiedMs <= 0L) resolvedModifiedMs = localFile.lastModified().takeIf { it > 0L } ?: 0L
            if (resolvedLocation.isNullOrBlank()) {
                resolvedLocation = if (cloudFile != null) {
                    "Offline Cache (${localFile.parent ?: localFile.name})"
                } else {
                    localFile.absolutePath
                }
            }
        }

        // 2. ContentResolver & MediaStore inspection (for content:// URIs)
        if (scheme == "content" && uri != null) {
            val cr = context.contentResolver
            queryContentResolverDetails(cr, uri)?.let { row ->
                if (resolvedFilename.isNullOrBlank()) resolvedFilename = row.displayName
                if (resolvedSizeBytes <= 0L) resolvedSizeBytes = row.sizeBytes
                if (resolvedMime.isNullOrBlank()) resolvedMime = row.mimeType
                if (resolvedWidth <= 0 && row.width > 0) resolvedWidth = row.width
                if (resolvedHeight <= 0 && row.height > 0) resolvedHeight = row.height
                if (resolvedDurationMs <= 0L && row.durationMs > 0L) resolvedDurationMs = row.durationMs
                if (resolvedCreatedMs <= 0L && row.dateTakenMs > 0L) resolvedCreatedMs = row.dateTakenMs
                if (resolvedModifiedMs <= 0L && row.dateModifiedMs > 0L) resolvedModifiedMs = row.dateModifiedMs
                if (resolvedLocation.isNullOrBlank()) {
                    resolvedLocation = row.locationPath
                }
            }
        }

        // 3. Probe MediaExtractor + MediaMetadataRetriever ONLY on local sources (never stall network streams)
        val probeUri: Uri? = when {
            isLocalUri -> uri
            localFile != null -> Uri.fromFile(localFile)
            else -> null
        }
        if (probeUri != null) {
            probeMediaExtractor(context, probeUri)?.let { ext ->
                if (resolvedVideoMime.isNullOrBlank()) resolvedVideoMime = ext.videoMime
                if (resolvedAudioMime.isNullOrBlank()) resolvedAudioMime = ext.audioMime
                if (resolvedWidth <= 0 && ext.width > 0) resolvedWidth = ext.width
                if (resolvedHeight <= 0 && ext.height > 0) resolvedHeight = ext.height
                if (resolvedDurationMs <= 0L && ext.durationMs > 0L) resolvedDurationMs = ext.durationMs
                if (resolvedFps <= 0f && ext.frameRate > 0f) resolvedFps = ext.frameRate
            }

            if (resolvedWidth <= 0 || resolvedHeight <= 0 || resolvedDurationMs <= 0L ||
                resolvedFps <= 0f || resolvedCreatedMs <= 0L || resolvedMime.isNullOrBlank()
            ) {
                probeMediaMetadataRetriever(context, probeUri)?.let { mmr ->
                    if (resolvedWidth <= 0 && mmr.width > 0) resolvedWidth = mmr.width
                    if (resolvedHeight <= 0 && mmr.height > 0) resolvedHeight = mmr.height
                    if (resolvedDurationMs <= 0L && mmr.durationMs > 0L) resolvedDurationMs = mmr.durationMs
                    if (resolvedFps <= 0f && mmr.frameRate > 0f) resolvedFps = mmr.frameRate
                    if (resolvedMime.isNullOrBlank()) resolvedMime = mmr.mimeType
                    if (resolvedCreatedMs <= 0L && mmr.dateEpochMs > 0L) resolvedCreatedMs = mmr.dateEpochMs
                }
            }
        }

        // 4. Fallback filename from URI last segment if still blank
        if (resolvedFilename.isNullOrBlank()) {
            resolvedFilename = uri?.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: titleHint?.takeIf { it.isNotBlank() }
        }

        // 5. Determine genuine storage location / source
        if (resolvedLocation.isNullOrBlank()) {
            resolvedLocation = when {
                cloudFile != null && isCloudStream -> {
                    "Telegram Cloud (Channel ${cloudFile.telegramChannelId})"
                }
                cloudFile != null && !cloudFile.relativePath.isNullOrBlank() -> {
                    "Telegram Cloud (${cloudFile.relativePath})"
                }
                cloudFile != null -> {
                    "Telegram Cloud (Channel ${cloudFile.telegramChannelId})"
                }
                isCloudStream || scheme == "televault-stream" -> {
                    "Telegram Cloud Stream"
                }
                mediaItem?.bucketName?.isNotBlank() == true -> {
                    "Device Gallery (${mediaItem.bucketName})"
                }
                scheme == ContentResolver.SCHEME_CONTENT && uri != null -> {
                    "Device Storage (${uri.authority ?: "MediaStore"})"
                }
                scheme == "http" || scheme == "https" -> uri.host?.let { "Remote Stream ($it)" }
                else -> null
            }
        }

        val formatText = formatContainerFormat(resolvedMime, resolvedFilename)
        val sizeText = if (resolvedSizeBytes > 0L) HashUtils.formatBytes(resolvedSizeBytes) else UNAVAILABLE
        val resolutionText = if (resolvedWidth > 0 && resolvedHeight > 0) {
            "$resolvedWidth × $resolvedHeight px"
        } else {
            UNAVAILABLE
        }
        val durationText = if (resolvedDurationMs > 0L) {
            VideoPlayerMath.formatTimestamp(resolvedDurationMs)
        } else {
            UNAVAILABLE
        }
        val fpsText = if (resolvedFps > 0f && resolvedFps.isFinite()) {
            val rounded = if (kotlin.math.abs(resolvedFps - resolvedFps.toInt()) < 0.05f) {
                "${resolvedFps.toInt()} fps"
            } else {
                String.format(Locale.US, "%.2f fps", resolvedFps)
            }
            rounded
        } else {
            UNAVAILABLE
        }
        val videoCodecText = formatCodecLabel(
            codecs = resolvedVideoCodecRaw,
            mimeType = resolvedVideoMime,
            isAudio = false
        )
        val audioCodecText = formatCodecLabel(
            codecs = resolvedAudioCodecRaw,
            mimeType = resolvedAudioMime,
            isAudio = true
        )
        val creationText = if (resolvedCreatedMs > 0L) formatEpochDate(resolvedCreatedMs) else UNAVAILABLE
        val modifiedText = if (resolvedModifiedMs > 0L) formatEpochDate(resolvedModifiedMs) else UNAVAILABLE

        VideoDetailedMetadata(
            filename = resolvedFilename?.takeIf { it.isNotBlank() } ?: UNAVAILABLE,
            fileFormat = formatText,
            fileSize = sizeText,
            resolution = resolutionText,
            duration = durationText,
            frameRate = fpsText,
            videoCodec = videoCodecText,
            audioCodec = audioCodecText,
            creationDate = creationText,
            lastModifiedDate = modifiedText,
            storageLocation = resolvedLocation?.takeIf { it.isNotBlank() } ?: UNAVAILABLE
        )
    }

    private data class ContentRowInfo(
        val displayName: String? = null,
        val sizeBytes: Long = 0L,
        val mimeType: String? = null,
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
        val dateTakenMs: Long = 0L,
        val dateModifiedMs: Long = 0L,
        val locationPath: String? = null
    )

    private fun queryContentResolverDetails(cr: ContentResolver, uri: Uri): ContentRowInfo? = runCatching {
        val columns = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT,
            MediaStore.Video.VideoColumns.DURATION,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.RELATIVE_PATH,
            @Suppress("DEPRECATION")
            MediaStore.MediaColumns.DATA
        )
        cr.query(uri, columns, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            fun getStr(col: String): String? {
                val idx = c.getColumnIndex(col)
                return if (idx >= 0 && !c.isNull(idx)) c.getString(idx)?.takeIf { it.isNotBlank() } else null
            }
            fun getLong(col: String): Long {
                val idx = c.getColumnIndex(col)
                return if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else 0L
            }
            fun getInt(col: String): Int {
                val idx = c.getColumnIndex(col)
                return if (idx >= 0 && !c.isNull(idx)) c.getInt(idx) else 0
            }

            val name = getStr(OpenableColumns.DISPLAY_NAME)
            val relPath = getStr(MediaStore.MediaColumns.RELATIVE_PATH)
            @Suppress("DEPRECATION")
            val dataPath = getStr(MediaStore.MediaColumns.DATA)
            val location = when {
                !dataPath.isNullOrBlank() -> dataPath
                !relPath.isNullOrBlank() && !name.isNullOrBlank() -> "$relPath$name"
                !relPath.isNullOrBlank() -> relPath
                else -> null
            }
            val dateModSec = getLong(MediaStore.MediaColumns.DATE_MODIFIED)
            ContentRowInfo(
                displayName = name,
                sizeBytes = getLong(OpenableColumns.SIZE).coerceAtLeast(0L),
                mimeType = getStr(MediaStore.MediaColumns.MIME_TYPE),
                width = getInt(MediaStore.MediaColumns.WIDTH).coerceAtLeast(0),
                height = getInt(MediaStore.MediaColumns.HEIGHT).coerceAtLeast(0),
                durationMs = getLong(MediaStore.Video.VideoColumns.DURATION).coerceAtLeast(0L),
                dateTakenMs = getLong(MediaStore.MediaColumns.DATE_TAKEN).coerceAtLeast(0L),
                dateModifiedMs = if (dateModSec > 0L) dateModSec * 1000L else 0L,
                locationPath = location
            )
        }
    }.getOrNull()

    private data class ExtractorInfo(
        val videoMime: String? = null,
        val audioMime: String? = null,
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
        val frameRate: Float = 0f
    )

    private fun probeMediaExtractor(context: Context, uri: Uri): ExtractorInfo? {
        val extractor = MediaExtractor()
        return try {
            val filePath = uri.path
            if (uri.scheme == "file" && !filePath.isNullOrBlank()) {
                extractor.setDataSource(filePath)
            } else {
                extractor.setDataSource(context, uri, null)
            }
            var vMime: String? = null
            var aMime: String? = null
            var w = 0
            var h = 0
            var durMs = 0L
            var fps = 0f
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/", ignoreCase = true) && vMime == null) {
                    vMime = mime
                    if (fmt.containsKey(MediaFormat.KEY_WIDTH)) w = fmt.getInteger(MediaFormat.KEY_WIDTH)
                    if (fmt.containsKey(MediaFormat.KEY_HEIGHT)) h = fmt.getInteger(MediaFormat.KEY_HEIGHT)
                    if (fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    if (fmt.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                        fps = runCatching { fmt.getFloat(MediaFormat.KEY_FRAME_RATE) }
                            .getOrElse {
                                runCatching { fmt.getInteger(MediaFormat.KEY_FRAME_RATE).toFloat() }.getOrDefault(0f)
                            }
                    }
                } else if (mime.startsWith("audio/", ignoreCase = true) && aMime == null) {
                    aMime = mime
                }
            }
            ExtractorInfo(
                videoMime = vMime,
                audioMime = aMime,
                width = w,
                height = h,
                durationMs = durMs,
                frameRate = fps
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private data class RetrieverInfo(
        val width: Int = 0,
        val height: Int = 0,
        val durationMs: Long = 0L,
        val frameRate: Float = 0f,
        val mimeType: String? = null,
        val dateEpochMs: Long = 0L
    )

    private fun probeMediaMetadataRetriever(context: Context, uri: Uri): RetrieverInfo? {
        val mmr = MediaMetadataRetriever()
        return try {
            val filePath = uri.path
            if (uri.scheme == "file" && !filePath.isNullOrBlank()) {
                mmr.setDataSource(filePath)
            } else {
                mmr.setDataSource(context, uri)
            }
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val fps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            val mime = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.takeIf { it.isNotBlank() }
            val dateRaw = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
            val parsedDateMs = parseRetrieverDate(dateRaw)
            RetrieverInfo(
                width = w,
                height = h,
                durationMs = dur,
                frameRate = fps,
                mimeType = mime,
                dateEpochMs = parsedDateMs
            )
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { mmr.release() }
        }
    }

    internal fun parseRetrieverDate(raw: String?): Long {
        val value = raw?.trim()?.takeIf { it.isNotBlank() } ?: return 0L
        val patterns = listOf(
            "yyyyMMdd'T'HHmmss.SSS'Z'",
            "yyyyMMdd'T'HHmmss'Z'",
            "yyyyMMdd'T'HHmmss",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in patterns) {
            val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val parsed = runCatching { fmt.parse(value)?.time }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    internal fun formatContainerFormat(mimeType: String?, filename: String?): String {
        val ext = filename?.substringAfterLast('.', "")?.trim()?.lowercase(Locale.US)?.takeIf { it.isNotBlank() }
        val mime = mimeType?.trim()?.lowercase(Locale.US)
        return when {
            mime == "video/mp4" || mime == "video/m4v" || ext == "mp4" || ext == "m4v" -> "MP4"
            mime == "video/x-matroska" || ext == "mkv" -> "MKV"
            mime == "video/webm" || ext == "webm" -> "WebM"
            mime == "video/quicktime" || ext == "mov" -> "MOV"
            mime == "video/x-msvideo" || mime == "video/avi" || ext == "avi" -> "AVI"
            mime == "video/3gpp" || ext == "3gp" -> "3GP"
            mime == "video/mp2t" || ext == "ts" || ext == "m2ts" -> "MPEG-TS"
            mime == "video/x-flv" || ext == "flv" -> "FLV"
            !ext.isNullOrBlank() && ext.length <= 5 -> ext.uppercase(Locale.US)
            !mime.isNullOrBlank() && mime.contains('/') -> mime.substringAfter('/').uppercase(Locale.US)
            else -> UNAVAILABLE
        }
    }

    internal fun formatCodecLabel(codecs: String?, mimeType: String?, isAudio: Boolean): String {
        val c = codecs?.trim()?.lowercase(Locale.US).orEmpty()
        val m = mimeType?.trim()?.lowercase(Locale.US).orEmpty()
        if (!isAudio) {
            return when {
                c.startsWith("avc") || c.startsWith("h264") || m == "video/avc" -> "H.264 (AVC)"
                c.startsWith("hev") || c.startsWith("hvc") || c.startsWith("h265") || m == "video/hevc" -> "H.265 (HEVC)"
                c.startsWith("vp09") || c.startsWith("vp9") || m.contains("vp9") -> "VP9"
                c.startsWith("vp08") || c.startsWith("vp8") || m.contains("vp8") -> "VP8"
                c.startsWith("av01") || m == "video/av01" -> "AV1"
                c.startsWith("mp4v") || m == "video/mp4v-es" -> "MPEG-4 Visual"
                c.startsWith("dvh") || m == "video/dolby-vision" -> "Dolby Vision"
                c.isNotBlank() -> codecs?.trim().orEmpty().ifBlank { UNAVAILABLE }
                m.startsWith("video/") -> m.removePrefix("video/").uppercase(Locale.US)
                else -> UNAVAILABLE
            }
        } else {
            return when {
                c.startsWith("mp4a") || m == "audio/mp4a-latm" || m == "audio/aac" -> "AAC"
                c.startsWith("opus") || m == "audio/opus" -> "Opus"
                c.startsWith("vorbis") || m == "audio/vorbis" -> "Vorbis"
                m == "audio/mpeg" || m == "audio/mp3" -> "MP3"
                c.startsWith("ac-3") || m == "audio/ac3" -> "AC-3"
                c.startsWith("ec-3") || m == "audio/eac3" -> "E-AC-3"
                c.startsWith("flac") || m == "audio/flac" -> "FLAC"
                c.startsWith("dtsc") || m.contains("dts") -> "DTS"
                m.startsWith("audio/raw") -> "PCM"
                c.isNotBlank() -> codecs?.trim().orEmpty().ifBlank { UNAVAILABLE }
                m.startsWith("audio/") -> m.removePrefix("audio/").uppercase(Locale.US)
                else -> UNAVAILABLE
            }
        }
    }

    internal fun formatEpochDate(epochMs: Long): String {
        if (epochMs <= 0L) return UNAVAILABLE
        val fmt = SimpleDateFormat("MMM d, yyyy 'at' h:mm a", Locale.getDefault())
        return fmt.format(Date(epochMs))
    }
}
