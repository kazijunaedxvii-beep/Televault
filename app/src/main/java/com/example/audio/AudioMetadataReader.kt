package com.example.audio

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.example.core.util.MediaIdentityUtils
import com.example.database.AudioMetadataDao
import com.example.database.AudioMetadataEntity
import com.example.database.AudioMetadataExtractionStatus
import com.example.database.CloudFileEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Immutable
data class AudioTrackMeta(
    val internalId: String,
    val title: String,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val durationMs: Long = 0L,
    val artworkPath: String? = null,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val channels: Int = 0,
    val bitrateKbps: Int = 0,
    val isBitrateEstimated: Boolean = false,
    val embeddedArtworkBytes: Long = 0L,
    val hasHighResArt: Boolean = false,
    val extractionStatus: String? = null,
    val lastVerifiedMs: Long = 0L
) {
    val displayTitle: String
        get() = AudioMetadataNormalizer.cleanDisplayTitle(title, null)

    val displayArtist: String
        get() = AudioMetadataNormalizer.displayArtistOrDefault(
            artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        )
}

@Singleton
class AudioMetadataReader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val audioMetadataDao: AudioMetadataDao
) {
    private val metaCacheDir by lazy {
        File(context.cacheDir, "audio_meta").apply {
            mkdirs()
            com.example.core.util.CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }
    private val audioThumbsDir by lazy {
        File(context.filesDir, com.example.storage.ThumbnailCacheKeyBuilder.AUDIO_THUMBS_DIR_NAME).apply {
            mkdirs()
            com.example.core.util.CloudHiddenFilter.ensureNoMediaFile(this)
        }
    }
    private val memoryCache = ConcurrentHashMap<String, AudioTrackMeta>()
    private val roomByFileId = ConcurrentHashMap<String, AudioMetadataEntity>()
    @Volatile
    private var roomCacheLoaded = false

    suspend fun loadAllCachedFromRoom(): Map<String, AudioTrackMeta> = withContext(Dispatchers.IO) {
        val rows = runCatching { audioMetadataDao.getAll() }.getOrDefault(emptyList())
        val map = LinkedHashMap<String, AudioTrackMeta>(rows.size)
        for (row in rows) {
            roomByFileId[row.fileId] = row
            val meta = row.toAudioTrackMeta()
            map[row.fileId] = meta
        }
        roomCacheLoaded = true
        map
    }

    /**
     * Reactive stream backed by Room (`audio_metadata_cache`) so Library, Mini Player, Home,
     * and Search surfaces automatically reflect newly resolved tags and artwork without restart.
     */
    fun observeAllCachedMetadata(): Flow<Map<String, AudioTrackMeta>> {
        return audioMetadataDao.observeAll()
            .map { rows ->
                val map = LinkedHashMap<String, AudioTrackMeta>(rows.size)
                for (row in rows) {
                    roomByFileId[row.fileId] = row
                    val roomMeta = row.toAudioTrackMeta()
                    val cacheKey = buildVersionedKey(row.stableFileKey)
                    val mem = memoryCache[cacheKey]
                    val chosen = if (mem != null && mem.lastVerifiedMs > roomMeta.lastVerifiedMs) mem else roomMeta
                    memoryCache[cacheKey] = chosen
                    map[row.fileId] = chosen
                }
                roomCacheLoaded = true
                map
            }
            .flowOn(Dispatchers.Default)
    }

    /**
     * Stores explicit Telegram `MessageAudio` title/performer metadata during channel sync without
     * overwriting already-verified embedded file header tags (`VERIFIED_EMBEDDED`).
     */
    suspend fun cacheTelegramExplicitMetadata(
        file: CloudFileEntity,
        telegramTitle: String?,
        telegramPerformer: String?
    ) = withContext(Dispatchers.IO) {
        if (!file.isAudio || file.isDeleted) return@withContext
        val cleanTgTitle = telegramTitle?.replace("\uFEFF", "")?.trim()?.takeUnless {
            it.isBlank() ||
                AudioMetadataNormalizer.isInternalOrTechnicalCode(it) ||
                it.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true)
        }
        val cleanTgPerformer = telegramPerformer?.replace("\uFEFF", "")?.trim()?.takeUnless {
            it.isBlank() || AudioMetadataNormalizer.isInternalOrTechnicalCode(it)
        }
        if (cleanTgTitle == null && cleanTgPerformer == null) return@withContext

        val stableKey = MediaIdentityUtils.buildAudioMetaKey(file)
        val cacheKey = buildVersionedKey(stableKey)
        val existingRoom = roomByFileId[file.internalId]
            ?: runCatching { audioMetadataDao.getByFileId(file.internalId) }.getOrNull()?.also {
                roomByFileId[file.internalId] = it
            }
        if (existingRoom != null &&
            existingRoom.stableFileKey == stableKey &&
            existingRoom.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
        ) {
            return@withContext
        }

        val resolved = AudioMetadataPriorityResolver.resolve(
            telegramTitle = cleanTgTitle,
            telegramPerformer = cleanTgPerformer,
            filename = file.originalFilename
        )
        val priorMeta = existingRoom?.takeIf { it.stableFileKey == stableKey }?.toAudioTrackMeta()
        val thumb = priorMeta?.artworkPath?.takeIf { isValidArtPath(it) }
            ?: file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
        val durationMs = listOf(
            priorMeta?.durationMs ?: 0L,
            (file.durationSeconds * 1000L).coerceAtLeast(0L)
        ).firstOrNull { it > 0L } ?: 0L

        val meta = AudioTrackMeta(
            internalId = file.internalId,
            title = resolved.title,
            artist = resolved.artist ?: priorMeta?.artist,
            albumArtist = priorMeta?.albumArtist,
            album = priorMeta?.album,
            trackNumber = priorMeta?.trackNumber,
            discNumber = priorMeta?.discNumber,
            year = priorMeta?.year,
            genre = priorMeta?.genre,
            durationMs = durationMs,
            artworkPath = thumb,
            sampleRateHz = priorMeta?.sampleRateHz ?: 0,
            bitDepth = priorMeta?.bitDepth ?: 0,
            channels = priorMeta?.channels ?: 0,
            bitrateKbps = priorMeta?.bitrateKbps ?: 0,
            isBitrateEstimated = priorMeta?.isBitrateEstimated ?: false,
            embeddedArtworkBytes = priorMeta?.embeddedArtworkBytes ?: 0L,
            hasHighResArt = priorMeta?.hasHighResArt ?: false,
            extractionStatus = AudioMetadataExtractionStatus.VERIFIED_CACHED.name,
            lastVerifiedMs = System.currentTimeMillis()
        )
        memoryCache[cacheKey] = meta
        persistToRoom(
            fileId = file.internalId,
            stableKey = stableKey,
            uriOrRef = existingRoom?.uriOrRef?.takeIf { it.startsWith("stream_probed://") }
                ?: file.localCachedPath?.takeIf { it.isNotBlank() }
                ?: "cloud://${file.telegramChannelId}/${file.telegramMessageId}",
            fileName = file.originalFilename,
            fileSize = file.fileSize.coerceAtLeast(0L),
            lastModifiedMs = file.uploadTimestamp,
            format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
            meta = meta
        )
    }

    suspend fun isStreamHeaderBackfillNeededAsync(
        file: CloudFileEntity,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean = withContext(Dispatchers.IO) {
        if (!file.isAudio || file.isClientEncrypted || file.isDeleted) return@withContext false
        val isStreamable = (file.telegramFileId != null || !file.telegramRemoteFileId.isNullOrBlank()) &&
            file.localCachedPath.isNullOrBlank()
        if (!isStreamable) return@withContext false
        val stableKey = MediaIdentityUtils.buildAudioMetaKey(file)
        val existingRoom = roomByFileId[file.internalId]
            ?: runCatching { audioMetadataDao.getByFileId(file.internalId) }.getOrNull()?.also {
                roomByFileId[file.internalId] = it
            }
        shouldBackfillCloudStream(
            existing = existingRoom,
            hasCachedEmbeddedArt = hasVerifiedEmbeddedArt(file),
            stableKey = stableKey,
            isStreamableAudio = true,
            forceRefresh = forceRefresh,
            nowMs = nowMs
        )
    }

    suspend fun markStreamHeaderAttempted(
        file: CloudFileEntity,
        isTransientError: Boolean = false
    ) = withContext(Dispatchers.IO) {
        if (!file.isAudio || file.isDeleted) return@withContext
        val stableKey = MediaIdentityUtils.buildAudioMetaKey(file)
        val cacheKey = buildVersionedKey(stableKey)
        val existingRoom = roomByFileId[file.internalId]
            ?: runCatching { audioMetadataDao.getByFileId(file.internalId) }.getOrNull()?.also {
                roomByFileId[file.internalId] = it
            }
        if (existingRoom != null &&
            existingRoom.stableFileKey == stableKey &&
            existingRoom.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
        ) {
            return@withContext
        }
        val base = existingRoom?.takeIf { it.stableFileKey == stableKey }?.toAudioTrackMeta()
            ?: buildFallbackMeta(file)
        val nextStatus = when {
            existingRoom?.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_CACHED.name ->
                AudioMetadataExtractionStatus.VERIFIED_CACHED.name
            isTransientError -> AudioMetadataExtractionStatus.ERROR.name
            else -> AudioMetadataExtractionStatus.FALLBACK_FILENAME.name
        }
        val updated = base.copy(
            extractionStatus = nextStatus,
            lastVerifiedMs = System.currentTimeMillis()
        )
        memoryCache[cacheKey] = updated
        persistToRoom(
            fileId = file.internalId,
            stableKey = stableKey,
            uriOrRef = file.localCachedPath?.takeIf { it.isNotBlank() }
                ?: "stream_probed://${file.telegramChannelId}/${file.telegramMessageId}",
            fileName = file.originalFilename,
            fileSize = file.fileSize.coerceAtLeast(0L),
            lastModifiedMs = file.uploadTimestamp,
            format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
            meta = updated
        )
    }

    fun getCachedOrFallback(file: CloudFileEntity): AudioTrackMeta {
        val cacheKey = buildVersionedKey(MediaIdentityUtils.buildAudioMetaKey(file))
        memoryCache[cacheKey]?.let { cached ->
            val resolvedArt = cached.artworkPath?.takeIf { isValidArtPath(it) }
                ?: file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
            return if (resolvedArt != cached.artworkPath) cached.copy(artworkPath = resolvedArt) else cached
        }
        roomByFileId[file.internalId]?.let { row ->
            val meta = row.toAudioTrackMeta()
            val resolvedArt = meta.artworkPath?.takeIf { isValidArtPath(it) }
                ?: file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
            return if (resolvedArt != meta.artworkPath) meta.copy(artworkPath = resolvedArt) else meta
        }
        return buildFallbackMeta(file)
    }

    /**
     * Returns true when verbatim extracted high-resolution artwork is already cached
     * on disk for [file] (distinct from Telegram's compressed preview thumbnail).
     */
    fun hasVerifiedEmbeddedArt(file: CloudFileEntity): Boolean {
        val cacheKey = buildVersionedKey(MediaIdentityUtils.buildAudioMetaKey(file))
        return findCachedArtworkFile(cacheKey) != null
    }

    /**
     * Persists header tags and verbatim embedded artwork extracted from a cloud stream
     * prefix (FLAC/ID3v2/MP4/OGG/WAV) into memory, JSON disk cache, and Room.
     * Never regresses existing higher-quality local artwork to a Telegram thumbnail.
     */
    suspend fun saveExtractedStreamTags(
        file: CloudFileEntity,
        parsed: ParsedAudioTags,
        media3BitrateBps: Int = -1,
        media3AverageBitrateBps: Int = -1
    ): AudioTrackMeta = withContext(Dispatchers.IO) {
        val stableKey = MediaIdentityUtils.buildAudioMetaKey(file)
        val cacheKey = buildVersionedKey(stableKey)
        val existingRoom = roomByFileId[file.internalId]
            ?: runCatching { audioMetadataDao.getByFileId(file.internalId) }.getOrNull()?.also {
                roomByFileId[file.internalId] = it
            }
        val priorMeta = existingRoom?.takeIf { it.stableFileKey == stableKey }?.toAudioTrackMeta()
        val existingHdArt = findCachedArtworkFile(cacheKey)?.absolutePath

        val validArtBytes = parsed.artworkBytes?.takeIf { AudioMetadataNormalizer.isValidImageBytes(it) }
        val savedArtPath = existingHdArt
            ?: validArtBytes?.let { bytes ->
                saveArtworkPreservingQuality(cacheKey, bytes, parsed.artworkMimeType)
            }
            ?: priorMeta?.artworkPath?.takeIf { isValidArtPath(it) }
            ?: file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }

        val hasHdArt = existingHdArt != null || (validArtBytes != null && savedArtPath != null)

        val resolved = AudioMetadataPriorityResolver.resolve(
            embeddedTitle = parsed.title,
            embeddedArtist = parsed.artist,
            embeddedAlbumArtist = parsed.albumArtist,
            embeddedAlbum = parsed.album,
            telegramTitle = priorMeta?.takeIf {
                it.extractionStatus in VERIFIED_STATUSES
            }?.title,
            telegramPerformer = priorMeta?.takeIf {
                it.extractionStatus in VERIFIED_STATUSES
            }?.artist,
            filename = file.originalFilename
        )

        val durationMs = listOf(
            parsed.durationMs,
            priorMeta?.durationMs ?: 0L,
            (file.durationSeconds * 1000L).coerceAtLeast(0L)
        ).firstOrNull { it > 0L } ?: 0L

        val embeddedArtLen = maxOf(parsed.embeddedArtworkBytes, priorMeta?.embeddedArtworkBytes ?: 0L)
        val resolvedBitrate = AudioBitrateEstimator.resolveBitrate(
            headerBitrateKbps = parsed.bitrateKbps.takeIf { it > 0 } ?: priorMeta?.takeIf { !it.isBitrateEstimated }?.bitrateKbps ?: 0,
            media3BitrateBps = media3BitrateBps,
            media3AverageBitrateBps = media3AverageBitrateBps,
            fileSizeBytes = file.fileSize.takeIf { it > 0L },
            embeddedArtworkBytes = embeddedArtLen,
            durationMs = durationMs
        )

        val hasEmbeddedTags = !parsed.title.isNullOrBlank() ||
            !parsed.artist.isNullOrBlank() ||
            !parsed.albumArtist.isNullOrBlank() ||
            !parsed.album.isNullOrBlank() ||
            !parsed.genre.isNullOrBlank() ||
            validArtBytes != null

        val status = when {
            hasEmbeddedTags -> AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
            priorMeta != null && priorMeta.extractionStatus in VERIFIED_STATUSES ->
                priorMeta.extractionStatus ?: AudioMetadataExtractionStatus.VERIFIED_CACHED.name
            else -> AudioMetadataExtractionStatus.FALLBACK_FILENAME.name
        }

        val merged = AudioTrackMeta(
            internalId = file.internalId,
            title = resolved.title,
            artist = resolved.artist,
            albumArtist = resolved.albumArtist ?: priorMeta?.albumArtist,
            album = resolved.album ?: priorMeta?.album,
            trackNumber = parsed.trackNumber ?: priorMeta?.trackNumber,
            discNumber = parsed.discNumber ?: priorMeta?.discNumber,
            year = parsed.year ?: priorMeta?.year,
            genre = parsed.genre ?: priorMeta?.genre,
            durationMs = durationMs,
            artworkPath = savedArtPath,
            sampleRateHz = if (parsed.sampleRateHz > 0) parsed.sampleRateHz else priorMeta?.sampleRateHz ?: 0,
            bitDepth = if (parsed.bitDepth > 0) parsed.bitDepth else priorMeta?.bitDepth ?: 0,
            channels = if (parsed.channels > 0) parsed.channels else priorMeta?.channels ?: 0,
            bitrateKbps = resolvedBitrate?.kbps ?: priorMeta?.bitrateKbps ?: 0,
            isBitrateEstimated = resolvedBitrate?.isEstimated ?: priorMeta?.isBitrateEstimated ?: false,
            embeddedArtworkBytes = embeddedArtLen,
            hasHighResArt = hasHdArt,
            extractionStatus = status,
            lastVerifiedMs = System.currentTimeMillis()
        )

        val jsonFile = File(metaCacheDir, "$cacheKey.json")
        writeJsonAtomically(
            jsonFile,
            buildJsonPayload(
                extracted = merged,
                extra = mapOf(
                    "telegramChannelId" to file.telegramChannelId,
                    "telegramMessageId" to file.telegramMessageId,
                    "versionNumber" to file.versionNumber
                )
            )
        )
        persistToRoom(
            fileId = file.internalId,
            stableKey = stableKey,
            uriOrRef = file.localCachedPath?.takeIf { it.isNotBlank() }
                ?: "stream_probed://${file.telegramChannelId}/${file.telegramMessageId}",
            fileName = file.originalFilename,
            fileSize = file.fileSize.coerceAtLeast(0L),
            lastModifiedMs = file.uploadTimestamp,
            format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
            meta = merged
        )
        memoryCache[cacheKey] = merged
        merged
    }

    /**
     * Merges live Media3 container metadata (`onMediaMetadataChanged`) and audio format metrics
     * (`onTracksChanged`: bitrate, sampleRate, channels, bitDepth) into the track cache without
     * overwriting already-verified embedded header tags or full-res artwork.
     */
    suspend fun mergeLiveMedia3Metadata(
        track: MusicTrack,
        mediaTitle: String? = null,
        mediaArtist: String? = null,
        mediaAlbum: String? = null,
        mediaAlbumArtist: String? = null,
        bitrateBps: Int = -1,
        averageBitrateBps: Int = -1,
        sampleRateHz: Int = 0,
        channels: Int = 0,
        bitDepth: Int = 0,
        durationMs: Long = 0L
    ): AudioTrackMeta? = withContext(Dispatchers.IO) {
        val cloud = track.cloudFile
        val existingRoom = roomByFileId[track.id]
            ?: runCatching { audioMetadataDao.getByFileId(track.id) }.getOrNull()?.also {
                roomByFileId[track.id] = it
            }
        val stableKey = if (cloud != null) {
            MediaIdentityUtils.buildAudioMetaKey(cloud)
        } else {
            existingRoom?.stableFileKey ?: return@withContext null
        }
        val cacheKey = buildVersionedKey(stableKey)
        val prior = memoryCache[cacheKey]
            ?: existingRoom?.toAudioTrackMeta()
            ?: cloud?.let { buildFallbackMeta(it) }
            ?: return@withContext null

        val isPriorVerifiedEmbedded = prior.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
        val cleanMediaTitle = firstValidTag(mediaTitle)
        val cleanMediaArtist = firstValidTag(mediaArtist)
        val cleanMediaAlbum = firstValidTag(mediaAlbum)
        val cleanMediaAlbumArtist = firstValidTag(mediaAlbumArtist)

        val resolvedTitle = firstValidTag(
            if (isPriorVerifiedEmbedded) prior.title else cleanMediaTitle,
            prior.title,
            cleanMediaTitle
        ) ?: prior.title
        val resolvedArtist = firstValidTag(
            if (isPriorVerifiedEmbedded) prior.artist else cleanMediaArtist,
            prior.artist,
            cleanMediaArtist
        )
        val resolvedAlbum = firstValidTag(prior.album, cleanMediaAlbum)
        val resolvedAlbumArtist = firstValidTag(prior.albumArtist, cleanMediaAlbumArtist)
        val effectiveDurationMs = listOf(durationMs, prior.durationMs, track.durationMs).firstOrNull { it > 0L } ?: 0L
        val effectiveFileSize = track.fileSizeBytes.takeIf { it > 0L } ?: cloud?.fileSize?.takeIf { it > 0L }

        val resolvedBitrate = AudioBitrateEstimator.resolveBitrate(
            headerBitrateKbps = if (!prior.isBitrateEstimated) prior.bitrateKbps else 0,
            media3BitrateBps = bitrateBps,
            media3AverageBitrateBps = averageBitrateBps,
            fileSizeBytes = effectiveFileSize,
            embeddedArtworkBytes = prior.embeddedArtworkBytes,
            durationMs = effectiveDurationMs
        )

        val nextSampleRate = if (prior.sampleRateHz > 0) prior.sampleRateHz else sampleRateHz.coerceAtLeast(0)
        val nextChannels = if (prior.channels > 0) prior.channels else channels.coerceAtLeast(0)
        val nextBitDepth = if (prior.bitDepth > 0) prior.bitDepth else bitDepth.coerceAtLeast(0)
        val nextBitrateKbps = resolvedBitrate?.kbps ?: prior.bitrateKbps
        val nextBitrateEst = resolvedBitrate?.isEstimated ?: prior.isBitrateEstimated

        val unchanged = resolvedTitle == prior.title &&
            resolvedArtist == prior.artist &&
            resolvedAlbum == prior.album &&
            resolvedAlbumArtist == prior.albumArtist &&
            nextSampleRate == prior.sampleRateHz &&
            nextChannels == prior.channels &&
            nextBitDepth == prior.bitDepth &&
            nextBitrateKbps == prior.bitrateKbps &&
            nextBitrateEst == prior.isBitrateEstimated &&
            effectiveDurationMs == prior.durationMs
        if (unchanged) return@withContext null

        val updated = prior.copy(
            title = resolvedTitle,
            artist = resolvedArtist,
            album = resolvedAlbum,
            albumArtist = resolvedAlbumArtist,
            durationMs = effectiveDurationMs,
            sampleRateHz = nextSampleRate,
            channels = nextChannels,
            bitDepth = nextBitDepth,
            bitrateKbps = nextBitrateKbps,
            isBitrateEstimated = nextBitrateEst,
            extractionStatus = if (isPriorVerifiedEmbedded || cleanMediaTitle != null || cleanMediaArtist != null || cleanMediaAlbum != null) {
                AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
            } else {
                prior.extractionStatus
            },
            lastVerifiedMs = System.currentTimeMillis()
        )
        memoryCache[cacheKey] = updated
        if (cloud != null) {
            persistToRoom(
                fileId = cloud.internalId,
                stableKey = stableKey,
                uriOrRef = cloud.localCachedPath?.takeIf { it.isNotBlank() }
                    ?: "cloud://${cloud.telegramChannelId}/${cloud.telegramMessageId}",
                fileName = cloud.originalFilename,
                fileSize = cloud.fileSize.coerceAtLeast(0L),
                lastModifiedMs = cloud.uploadTimestamp,
                format = MusicQueueEngine.inferAudioFormatLabel(cloud.originalFilename, cloud.mimeType),
                meta = updated
            )
            writeJsonAtomically(
                File(metaCacheDir, "$cacheKey.json"),
                buildJsonPayload(
                    extracted = updated,
                    extra = mapOf(
                        "telegramChannelId" to cloud.telegramChannelId,
                        "telegramMessageId" to cloud.telegramMessageId,
                        "versionNumber" to cloud.versionNumber
                    )
                )
            )
        }
        updated
    }

    suspend fun readMetadata(
        file: CloudFileEntity,
        localAudioFile: File? = null,
        forceVerify: Boolean = false
    ): AudioTrackMeta =
        withContext(Dispatchers.IO) {
            val stableKey = MediaIdentityUtils.buildAudioMetaKey(file)
            val cacheKey = buildVersionedKey(stableKey)
            val existingRoom = roomByFileId[file.internalId]
                ?: runCatching { audioMetadataDao.getByFileId(file.internalId) }.getOrNull()?.also {
                    roomByFileId[file.internalId] = it
                }

            val sourceFile = localAudioFile?.takeIf { it.exists() && it.length() > 0L }
                ?: if (!file.isClientEncrypted) {
                    file.localCachedPath?.let { File(it) }?.takeIf {
                        MediaIdentityUtils.validateCachedMediaFile(it, file.fileSize, file.sha256Hash, verifySha256 = false)
                    }
                } else null

            val resolvedSize = sourceFile?.length() ?: file.fileSize.coerceAtLeast(0L)
            val resolvedMtime = sourceFile?.lastModified() ?: file.uploadTimestamp
            val uriOrRef = sourceFile?.absolutePath ?: "cloud://${file.telegramChannelId}/${file.telegramMessageId}"

            val validFallbackThumb = file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
            if (!forceVerify) {
                memoryCache[cacheKey]?.let { cached ->
                    val hasValidArt = cached.artworkPath == null || isValidArtPath(cached.artworkPath)
                    val resolvedCached = if (cached.artworkPath == null && validFallbackThumb != null) {
                        cached.copy(artworkPath = validFallbackThumb).also { memoryCache[cacheKey] = it }
                    } else if (!hasValidArt) {
                        cached.copy(artworkPath = validFallbackThumb).also { memoryCache[cacheKey] = it }
                    } else cached
                    val verifiedEmbedded = resolvedCached.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
                    if (hasValidArt && (sourceFile == null || (resolvedCached.durationMs > 0L && verifiedEmbedded))) {
                        return@withContext resolvedCached
                    }
                }
                if (existingRoom != null && !needsReextraction(
                        existing = existingRoom,
                        stableKey = stableKey,
                        fileSize = resolvedSize,
                        lastModifiedMs = resolvedMtime,
                        uriOrRef = uriOrRef,
                        hasLocalSourceNow = sourceFile != null,
                        forceVerify = false
                    )
                ) {
                    val roomMeta = existingRoom.toAudioTrackMeta(
                        fallbackThumbPath = validFallbackThumb
                    )
                    memoryCache[cacheKey] = roomMeta
                    if (existingRoom.artworkPath == null && validFallbackThumb != null) {
                        persistToRoom(
                            fileId = file.internalId,
                            stableKey = stableKey,
                            uriOrRef = uriOrRef,
                            fileName = file.originalFilename,
                            fileSize = resolvedSize,
                            lastModifiedMs = resolvedMtime,
                            format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
                            meta = roomMeta
                        )
                    }
                    return@withContext roomMeta
                }
            }

            val jsonFile = File(metaCacheDir, "$cacheKey.json")

            if (!forceVerify && jsonFile.exists() && jsonFile.length() > 0L) {
                val diskCached: Pair<AudioTrackMeta, Boolean>? = runCatching<Pair<AudioTrackMeta, Boolean>?> {
                    val obj = JSONObject(jsonFile.readText())
                    if (obj.optInt("schemaVersion", 0) != META_SCHEMA_VERSION) {
                        return@runCatching null
                    }
                    val storedId = obj.optString("internalId", "")
                    val storedMsgId = obj.optLong("telegramMessageId", -1L)
                    val storedVersion = obj.optInt("versionNumber", -1)
                    if (storedId != file.internalId ||
                        storedMsgId != file.telegramMessageId ||
                        storedVersion != file.versionNumber
                    ) {
                        return@runCatching null
                    }
                    val artFromOriginal = obj.optBoolean("artFromOriginal", false)
                    val extractedCacheArt = findCachedArtworkFile(cacheKey)?.absolutePath
                    val storedArt = obj.optString("artworkPath").takeIf { isValidArtPath(it) }
                    val art = extractedCacheArt
                        ?: storedArt
                        ?: file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
                    val meta = AudioTrackMeta(
                        internalId = file.internalId,
                        title = AudioMetadataNormalizer.cleanDisplayTitle(
                            obj.optString("title").ifBlank { null },
                            file.originalFilename
                        ),
                        artist = AudioMetadataNormalizer.cleanDisplayArtist(
                            obj.optString("artist").ifBlank { null },
                            file.originalFilename
                        ),
                        albumArtist = obj.optString("albumArtist").ifBlank { null },
                        album = obj.optString("album").ifBlank { null },
                        trackNumber = obj.optInt("trackNumber", 0).takeIf { it > 0 },
                        discNumber = obj.optInt("discNumber", 0).takeIf { it > 0 },
                        year = obj.optInt("year", 0).takeIf { it > 0 },
                        genre = obj.optString("genre").ifBlank { null },
                        durationMs = obj.optLong("durationMs", file.durationSeconds * 1000L),
                        artworkPath = art,
                        sampleRateHz = obj.optInt("sampleRateHz", 0),
                        bitDepth = obj.optInt("bitDepth", 0),
                        channels = obj.optInt("channels", 0),
                        bitrateKbps = obj.optInt("bitrateKbps", 0),
                        isBitrateEstimated = obj.optBoolean("isBitrateEstimated", false),
                        embeddedArtworkBytes = obj.optLong("embeddedArtworkBytes", 0L),
                        hasHighResArt = artFromOriginal || extractedCacheArt != null,
                        extractionStatus = if (artFromOriginal) {
                            AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
                        } else {
                            AudioMetadataExtractionStatus.VERIFIED_CACHED.name
                        },
                        lastVerifiedMs = obj.optLong("lastVerifiedMs", System.currentTimeMillis())
                    )
                    meta to (artFromOriginal || extractedCacheArt != null)
                }.getOrNull()
                if (diskCached != null) {
                    val (cachedMeta, alreadyInspectedOriginal) = diskCached
                    memoryCache[cacheKey] = cachedMeta
                    if (sourceFile == null || (cachedMeta.durationMs > 0L && alreadyInspectedOriginal)) {
                        persistToRoom(
                            fileId = file.internalId,
                            stableKey = stableKey,
                            uriOrRef = uriOrRef,
                            fileName = file.originalFilename,
                            fileSize = resolvedSize,
                            lastModifiedMs = resolvedMtime,
                            format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
                            meta = cachedMeta
                        )
                        return@withContext cachedMeta
                    }
                }
            }

            if (sourceFile == null) {
                // Preserve any previously verified Room metadata (e.g. when temp cache was evicted!)
                if (existingRoom != null &&
                    existingRoom.extractionStatus in VERIFIED_STATUSES &&
                    existingRoom.stableFileKey == stableKey
                ) {
                    val preserved = existingRoom.toAudioTrackMeta(
                        fallbackThumbPath = file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
                    )
                    memoryCache[cacheKey] = preserved
                    return@withContext preserved
                }
                val fallback = buildFallbackMeta(file).copy(
                    extractionStatus = AudioMetadataExtractionStatus.MISSING_SOURCE.name,
                    lastVerifiedMs = System.currentTimeMillis()
                )
                memoryCache[cacheKey] = fallback
                persistToRoom(
                    fileId = file.internalId,
                    stableKey = stableKey,
                    uriOrRef = uriOrRef,
                    fileName = file.originalFilename,
                    fileSize = resolvedSize,
                    lastModifiedMs = resolvedMtime,
                    format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
                    meta = fallback
                )
                return@withContext fallback
            }

            // Strictly check ONLY the verbatim extracted artwork cache — never treat Telegram's
            // compressed `file.thumbnailLocalPath` as already-extracted full-res embedded artwork!
            val extractedCacheArt = findCachedArtworkFile(cacheKey)?.absolutePath

            val extracted = extractComprehensive(
                trackId = file.internalId,
                cacheKey = cacheKey,
                displayFilename = file.originalFilename,
                fallbackDurationMs = (file.durationSeconds * 1000L).coerceAtLeast(0L),
                existingExtractedArtPath = extractedCacheArt,
                fallbackThumbPath = file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) },
                sourceFile = sourceFile,
                sourceUri = null,
                priorRoomMeta = existingRoom?.takeIf { it.stableFileKey == stableKey }?.toAudioTrackMeta()
            )

            writeJsonAtomically(
                jsonFile,
                buildJsonPayload(
                    extracted = extracted,
                    extra = mapOf(
                        "telegramChannelId" to file.telegramChannelId,
                        "telegramMessageId" to file.telegramMessageId,
                        "versionNumber" to file.versionNumber
                    )
                )
            )
            persistToRoom(
                fileId = file.internalId,
                stableKey = stableKey,
                uriOrRef = uriOrRef,
                fileName = file.originalFilename,
                fileSize = resolvedSize,
                lastModifiedMs = resolvedMtime,
                format = MusicQueueEngine.inferAudioFormatLabel(file.originalFilename, file.mimeType),
                meta = extracted
            )

            memoryCache[cacheKey] = extracted
            extracted
        }

    suspend fun readMetadataFromUri(
        trackId: String,
        uri: Uri,
        displayFilename: String,
        fallbackDurationMs: Long = 0L,
        forceVerify: Boolean = false
    ): AudioTrackMeta = withContext(Dispatchers.IO) {
        val (fileSize, lastModMs) = resolveUriSizeAndModified(uri)
        val fingerprint = "${fileSize}_${lastModMs}"
        val stableKey = "local_${shaShort("$trackId|$fingerprint")}"
        val cacheKey = buildVersionedKey(stableKey)
        val existingRoom = roomByFileId[trackId]
            ?: runCatching { audioMetadataDao.getByFileId(trackId) }.getOrNull()?.also {
                roomByFileId[trackId] = it
            }

        if (!forceVerify) {
            memoryCache[cacheKey]?.let { cached ->
                val artValid = cached.artworkPath == null || isValidArtPath(cached.artworkPath)
                if (artValid && cached.durationMs > 0L) return@withContext cached
            }
            if (existingRoom != null && !needsReextraction(
                    existing = existingRoom,
                    stableKey = stableKey,
                    fileSize = fileSize,
                    lastModifiedMs = lastModMs,
                    uriOrRef = uri.toString(),
                    hasLocalSourceNow = true,
                    forceVerify = false
                )
            ) {
                val roomMeta = existingRoom.toAudioTrackMeta()
                memoryCache[cacheKey] = roomMeta
                return@withContext roomMeta
            }
        }
        val jsonFile = File(metaCacheDir, "$cacheKey.json")
        if (!forceVerify) {
            readLocalDiskCache(jsonFile, trackId, cacheKey, displayFilename, fallbackDurationMs)?.let { cached ->
                memoryCache[cacheKey] = cached
                persistToRoom(
                    fileId = trackId,
                    stableKey = stableKey,
                    uriOrRef = uri.toString(),
                    fileName = displayFilename,
                    fileSize = fileSize,
                    lastModifiedMs = lastModMs,
                    format = MusicQueueEngine.inferAudioFormatLabel(displayFilename, ""),
                    meta = cached
                )
                return@withContext cached
            }
        }
        val existingArt = findCachedArtworkFile(cacheKey)?.absolutePath
        val extracted = extractComprehensive(
            trackId = trackId,
            cacheKey = cacheKey,
            displayFilename = displayFilename,
            fallbackDurationMs = fallbackDurationMs,
            existingExtractedArtPath = existingArt,
            fallbackThumbPath = null,
            sourceFile = null,
            sourceUri = uri,
            priorRoomMeta = existingRoom?.toAudioTrackMeta()
        )
        writeLocalDiskCache(jsonFile, extracted)
        persistToRoom(
            fileId = trackId,
            stableKey = stableKey,
            uriOrRef = uri.toString(),
            fileName = displayFilename,
            fileSize = fileSize,
            lastModifiedMs = lastModMs,
            format = MusicQueueEngine.inferAudioFormatLabel(displayFilename, ""),
            meta = extracted
        )
        memoryCache[cacheKey] = extracted
        extracted
    }

    suspend fun readMetadataFromFile(
        trackId: String,
        file: File,
        displayFilename: String,
        fallbackDurationMs: Long = 0L,
        forceVerify: Boolean = false
    ): AudioTrackMeta = withContext(Dispatchers.IO) {
        val fileSize = if (file.exists()) file.length() else 0L
        val lastModMs = if (file.exists()) file.lastModified() else 0L
        val fingerprint = "${fileSize}_${lastModMs}"
        val stableKey = "local_${shaShort("$trackId|$fingerprint")}"
        val cacheKey = buildVersionedKey(stableKey)
        val existingRoom = roomByFileId[trackId]
            ?: runCatching { audioMetadataDao.getByFileId(trackId) }.getOrNull()?.also {
                roomByFileId[trackId] = it
            }

        if (!forceVerify) {
            memoryCache[cacheKey]?.let { cached ->
                val artValid = cached.artworkPath == null || isValidArtPath(cached.artworkPath)
                if (artValid && cached.durationMs > 0L) return@withContext cached
            }
            if (existingRoom != null && !needsReextraction(
                    existing = existingRoom,
                    stableKey = stableKey,
                    fileSize = fileSize,
                    lastModifiedMs = lastModMs,
                    uriOrRef = file.absolutePath,
                    hasLocalSourceNow = file.exists() && file.length() > 0L,
                    forceVerify = false
                )
            ) {
                val roomMeta = existingRoom.toAudioTrackMeta()
                memoryCache[cacheKey] = roomMeta
                return@withContext roomMeta
            }
        }
        val jsonFile = File(metaCacheDir, "$cacheKey.json")
        if (!forceVerify) {
            readLocalDiskCache(jsonFile, trackId, cacheKey, displayFilename, fallbackDurationMs)?.let { cached ->
                memoryCache[cacheKey] = cached
                persistToRoom(
                    fileId = trackId,
                    stableKey = stableKey,
                    uriOrRef = file.absolutePath,
                    fileName = displayFilename,
                    fileSize = fileSize,
                    lastModifiedMs = lastModMs,
                    format = MusicQueueEngine.inferAudioFormatLabel(displayFilename, ""),
                    meta = cached
                )
                return@withContext cached
            }
        }
        val existingArt = findCachedArtworkFile(cacheKey)?.absolutePath
        val extracted = extractComprehensive(
            trackId = trackId,
            cacheKey = cacheKey,
            displayFilename = displayFilename,
            fallbackDurationMs = fallbackDurationMs,
            existingExtractedArtPath = existingArt,
            fallbackThumbPath = null,
            sourceFile = file,
            sourceUri = null,
            priorRoomMeta = existingRoom?.toAudioTrackMeta()
        )
        writeLocalDiskCache(jsonFile, extracted)
        persistToRoom(
            fileId = trackId,
            stableKey = stableKey,
            uriOrRef = file.absolutePath,
            fileName = displayFilename,
            fileSize = fileSize,
            lastModifiedMs = lastModMs,
            format = MusicQueueEngine.inferAudioFormatLabel(displayFilename, ""),
            meta = extracted
        )
        memoryCache[cacheKey] = extracted
        extracted
    }

    private fun readLocalDiskCache(
        jsonFile: File,
        trackId: String,
        cacheKey: String,
        displayFilename: String,
        fallbackDurationMs: Long
    ): AudioTrackMeta? {
        if (!jsonFile.exists() || jsonFile.length() <= 0L) return null
        return runCatching<AudioTrackMeta?> {
            val obj = JSONObject(jsonFile.readText())
            if (obj.optInt("schemaVersion", 0) != META_SCHEMA_VERSION) return@runCatching null
            if (!obj.optBoolean("artFromOriginal", false)) return@runCatching null
            if (obj.optString("internalId", "") != trackId) return@runCatching null
            val art = findCachedArtworkFile(cacheKey)?.absolutePath
                ?: obj.optString("artworkPath").takeIf { isValidArtPath(it) }
            val duration = obj.optLong("durationMs", fallbackDurationMs).coerceAtLeast(0L)
            if (duration <= 0L) return@runCatching null
            AudioTrackMeta(
                internalId = trackId,
                title = AudioMetadataNormalizer.cleanDisplayTitle(
                    obj.optString("title").ifBlank { null },
                    displayFilename
                ),
                artist = AudioMetadataNormalizer.cleanDisplayArtist(
                    obj.optString("artist").ifBlank { null },
                    displayFilename
                ),
                albumArtist = obj.optString("albumArtist").ifBlank { null },
                album = obj.optString("album").ifBlank { null },
                trackNumber = obj.optInt("trackNumber", 0).takeIf { it > 0 },
                discNumber = obj.optInt("discNumber", 0).takeIf { it > 0 },
                year = obj.optInt("year", 0).takeIf { it > 0 },
                genre = obj.optString("genre").ifBlank { null },
                durationMs = duration,
                artworkPath = art,
                sampleRateHz = obj.optInt("sampleRateHz", 0),
                bitDepth = obj.optInt("bitDepth", 0),
                channels = obj.optInt("channels", 0),
                bitrateKbps = obj.optInt("bitrateKbps", 0),
                extractionStatus = obj.optString("extractionStatus").ifBlank { AudioMetadataExtractionStatus.VERIFIED_CACHED.name },
                lastVerifiedMs = obj.optLong("lastVerifiedMs", 0L)
            )
        }.getOrNull()
    }

    private fun writeLocalDiskCache(jsonFile: File, meta: AudioTrackMeta) {
        writeJsonAtomically(jsonFile, buildJsonPayload(meta))
    }

    private fun buildJsonPayload(extracted: AudioTrackMeta, extra: Map<String, Any> = emptyMap()): String {
        return JSONObject().apply {
            put("schemaVersion", META_SCHEMA_VERSION)
            put("artFromOriginal", extracted.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name)
            put("internalId", extracted.internalId)
            extra.forEach { (k, v) -> put(k, v) }
            put("title", extracted.title)
            put("artist", extracted.artist.orEmpty())
            put("albumArtist", extracted.albumArtist.orEmpty())
            put("album", extracted.album.orEmpty())
            put("trackNumber", extracted.trackNumber ?: 0)
            put("discNumber", extracted.discNumber ?: 0)
            put("year", extracted.year ?: 0)
            put("genre", extracted.genre.orEmpty())
            put("durationMs", extracted.durationMs)
            put("artworkPath", extracted.artworkPath.orEmpty())
            put("sampleRateHz", extracted.sampleRateHz)
            put("bitDepth", extracted.bitDepth)
            put("channels", extracted.channels)
            put("bitrateKbps", extracted.bitrateKbps)
            put("isBitrateEstimated", extracted.isBitrateEstimated)
            put("embeddedArtworkBytes", extracted.embeddedArtworkBytes)
            put("hasHighResArt", extracted.hasHighResArt)
            put("extractionStatus", extracted.extractionStatus.orEmpty())
            put("lastVerifiedMs", extracted.lastVerifiedMs)
        }.toString()
    }

    /**
     * Produces a Binder-safe artwork byte array for MediaSession notifications and lock-screen
     * controls without degrading the full-resolution artwork file shown inside the player UI.
     */
    suspend fun extractNotificationArtworkBytes(
        artworkPath: String?,
        maxBytes: Int = 900_000
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (artworkPath.isNullOrBlank()) return@withContext null
        val file = File(artworkPath)
        if (!AudioMetadataNormalizer.isValidImageFile(file)) return@withContext null
        if (file.length() in 1L..maxBytes.toLong()) {
            return@withContext runCatching<ByteArray?> { file.readBytes() }.getOrNull()
        }
        runCatching<ByteArray?> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            val maxDim = 1024
            while ((bounds.outWidth / sample) > maxDim * 2 || (bounds.outHeight / sample) > maxDim * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts) ?: return@runCatching null
            val scaled = scaleDownMax(bmp, maxDim)
            try {
                ByteArrayOutputStream().use { baos ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 94, baos)
                    val bytes = baos.toByteArray()
                    bytes.takeIf { it.isNotEmpty() && it.size <= maxBytes }
                }
            } finally {
                if (scaled !== bmp) scaled.recycle()
                bmp.recycle()
            }
        }.getOrNull()
    }

    suspend fun extractAmbientGlowColors(artworkPath: String?): Pair<Color, Color>? = withContext(Dispatchers.Default) {
        if (artworkPath.isNullOrBlank()) return@withContext null
        val file = File(artworkPath)
        if (!AudioMetadataNormalizer.isValidImageFile(file)) return@withContext null
        runCatching<Pair<Color, Color>?> {
            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
            try {
                sampleDominantGlowColors(bmp)
            } finally {
                bmp.recycle()
            }
        }.getOrNull()
    }

    private fun extractComprehensive(
        trackId: String,
        cacheKey: String,
        displayFilename: String,
        fallbackDurationMs: Long,
        existingExtractedArtPath: String?,
        fallbackThumbPath: String?,
        sourceFile: File?,
        sourceUri: Uri?,
        priorRoomMeta: AudioTrackMeta? = null
    ): AudioTrackMeta {
        var tagTitle: String? = null
        var tagArtist: String? = null
        var tagAlbumArtist: String? = null
        var tagAlbum: String? = null
        var tagTrackNum: Int? = null
        var tagDiscNum: Int? = null
        var tagYear: Int? = null
        var tagGenre: String? = null
        var durationMs = fallbackDurationMs.coerceAtLeast(0L)
        var sampleRateHz = 0
        var bitDepth = 0
        var channels = 0
        var bitrateKbps = 0
        var retrieverArtBytes: ByteArray? = null
        var hadReadError = false

        // Tier 1: Direct format-aware container parser (ID3v2/v1, FLAC, MP4/M4A, Ogg Vorbis/Opus, WAV id3/INFO).
        // Always invoked first when reading a local file/URI so verbatim UTF-8/UTF-16 TITLE, ARTIST,
        // ALBUM_ARTIST, TRACK_NUMBER, DISC_NUMBER, YEAR, GENRE, and front-cover art bytes are preserved!
        val parsed = runCatching {
            when {
                sourceFile != null -> {
                    RangeByteSourceFactory.createForFile(sourceFile).use { rbs ->
                        AudioTagReader.parse(rbs).toParsedAudioTags()
                    }
                }
                sourceUri != null -> {
                    val uriPath = sourceUri.path
                    if (sourceUri.scheme == "file" && !uriPath.isNullOrBlank()) {
                        val f = File(uriPath)
                        if (f.exists()) {
                            RangeByteSourceFactory.createForFile(f).use { rbs ->
                                AudioTagReader.parse(rbs).toParsedAudioTags()
                            }
                        } else {
                            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                                AudioTagParser.parseFromStream(input)
                            } ?: ParsedAudioTags()
                        }
                    } else {
                        val bytes = runCatching {
                            context.contentResolver.openInputStream(sourceUri)?.use { input ->
                                input.readNBytes(512 * 1024)
                            }
                        }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            RangeByteSourceFactory.createForBytes(bytes).use { rbs ->
                                AudioTagReader.parse(rbs).toParsedAudioTags()
                            }
                        } else {
                            ParsedAudioTags()
                        }
                    }
                }
                else -> ParsedAudioTags()
            }
        }.getOrElse {
            hadReadError = true
            ParsedAudioTags()
        }

        // Tier 2: Android MediaMetadataRetriever for gaps (duration, bitrate, sample rate, missing tags, fallback art)
        val needsRetriever = parsed.title.isNullOrBlank() ||
            parsed.artist.isNullOrBlank() ||
            parsed.album.isNullOrBlank() ||
            parsed.durationMs <= 0L ||
            parsed.sampleRateHz <= 0 ||
            parsed.bitrateKbps <= 0 ||
            (existingExtractedArtPath == null && parsed.artworkBytes == null)

        if (needsRetriever) {
            runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    when {
                        sourceFile != null -> retriever.setDataSource(sourceFile.absolutePath)
                        sourceUri != null -> {
                            runCatching {
                                retriever.setDataSource(context, sourceUri)
                            }.onFailure {
                                context.contentResolver.openFileDescriptor(sourceUri, "r")?.use { pfd ->
                                    retriever.setDataSource(pfd.fileDescriptor)
                                } ?: throw it
                            }.getOrThrow()
                        }
                        else -> return@runCatching
                    }

                    tagTitle = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    tagArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    tagAlbumArtist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    tagAlbum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    tagTrackNum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
                        ?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
                    tagDiscNum = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
                        ?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
                    tagYear = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                        ?.take(4)?.toIntOrNull()?.takeIf { it in 1900..2100 }
                    tagGenre = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE)
                        ?.trim()?.takeIf { it.isNotBlank() }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        ?.toLongOrNull()?.takeIf { it > 0L }?.let { durationMs = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)
                        ?.toIntOrNull()?.takeIf { it > 0 }?.let { sampleRateHz = it }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)
                        ?.toLongOrNull()?.takeIf { it > 0L }?.let { bitrateKbps = (it / 1000L).toInt() }
                    retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)
                        ?.toIntOrNull()?.takeIf { it > 0 }?.let { bitDepth = it }

                    if (existingExtractedArtPath == null && parsed.artworkBytes == null) {
                        retrieverArtBytes = retriever.embeddedPicture
                            ?.takeIf { AudioMetadataNormalizer.isValidImageBytes(it) }
                    }
                    hadReadError = false
                } finally {
                    runCatching { retriever.release() }
                }
            }
        }

        // Tier 3: Android MediaStore lookup for local content:// URIs if embedded tags are incomplete
        val msMeta = if (sourceUri != null &&
            (parsed.title.isNullOrBlank() && tagTitle.isNullOrBlank() ||
                parsed.artist.isNullOrBlank() && tagArtist.isNullOrBlank() ||
                parsed.album.isNullOrBlank() && tagAlbum.isNullOrBlank() ||
                (parsed.durationMs <= 0L && durationMs <= 0L))
        ) {
            queryMediaStoreAudioMetadata(sourceUri)
        } else {
            null
        }

        // Priority order: Direct Container Tag > MediaMetadataRetriever > MediaStore > Prior Verified Room Cache > Filename Fallback
        val rawTitle = firstValidTag(parsed.title, tagTitle, msMeta?.title, priorRoomMeta?.title)
        val rawArtist = firstValidTag(parsed.artist, tagArtist, msMeta?.artist, priorRoomMeta?.artist)
        val rawAlbumArtist = firstValidTag(parsed.albumArtist, tagAlbumArtist, msMeta?.albumArtist, priorRoomMeta?.albumArtist)
        val mergedAlbum = firstValidTag(parsed.album, tagAlbum, msMeta?.album, priorRoomMeta?.album)

        val mergedTitle = AudioMetadataNormalizer.cleanDisplayTitle(
            rawTagTitle = rawTitle,
            fallbackFilename = displayFilename
        )
        // Keep `artist` strictly separate from `albumArtist`. Never let `albumArtist` replace a valid performer.
        val mergedArtist = AudioMetadataNormalizer.cleanDisplayArtist(
            rawTagArtist = rawArtist,
            fallbackFilename = if (rawArtist.isNullOrBlank() && rawAlbumArtist.isNullOrBlank()) displayFilename else null
        )
        val mergedDurationMs = listOf(parsed.durationMs, durationMs, msMeta?.durationMs ?: 0L, priorRoomMeta?.durationMs ?: 0L)
            .firstOrNull { it > 0L } ?: 0L
        val mergedSampleRate = if (parsed.sampleRateHz > 0) parsed.sampleRateHz else sampleRateHz.takeIf { it > 0 } ?: priorRoomMeta?.sampleRateHz ?: 0
        val mergedBitDepth = if (parsed.bitDepth > 0) parsed.bitDepth else bitDepth.takeIf { it > 0 } ?: priorRoomMeta?.bitDepth ?: 0
        val mergedChannels = if (parsed.channels > 0) parsed.channels else channels.takeIf { it > 0 } ?: priorRoomMeta?.channels ?: 0
        val mergedBitrate = bitrateKbps.takeIf { it > 0 } ?: parsed.bitrateKbps.takeIf { it > 0 } ?: priorRoomMeta?.bitrateKbps ?: 0
        val mergedTrackNum = parsed.trackNumber ?: tagTrackNum ?: msMeta?.trackNumber ?: priorRoomMeta?.trackNumber
        val mergedDiscNum = parsed.discNumber ?: tagDiscNum ?: priorRoomMeta?.discNumber
        val mergedYear = parsed.year ?: tagYear ?: msMeta?.year ?: priorRoomMeta?.year
        val mergedGenre = firstValidTag(parsed.genre, tagGenre, priorRoomMeta?.genre)

        // Prefer direct container front-cover bytes verbatim; fall back to retriever art,
        // and only use Telegram/cloud thumbnail when the audio file itself carries no embedded art.
        val bestArtBytes = parsed.artworkBytes?.takeIf { AudioMetadataNormalizer.isValidImageBytes(it) }
            ?: retrieverArtBytes
        val bestArtMime = if (bestArtBytes === parsed.artworkBytes) parsed.artworkMimeType else null

        val savedArtPath = existingExtractedArtPath
            ?: bestArtBytes?.let { rawBytes ->
                saveArtworkPreservingQuality(cacheKey, rawBytes, bestArtMime)
            }
            ?: priorRoomMeta?.artworkPath?.takeIf { isValidArtPath(it) }
            ?: fallbackThumbPath

        val status = when {
            !parsed.title.isNullOrBlank() || !parsed.artist.isNullOrBlank() ||
                !tagTitle.isNullOrBlank() || !tagArtist.isNullOrBlank() ||
                parsed.artworkBytes != null || retrieverArtBytes != null ->
                AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
            msMeta != null && (!msMeta.title.isNullOrBlank() || !msMeta.artist.isNullOrBlank()) ->
                AudioMetadataExtractionStatus.VERIFIED_MEDIASTORE.name
            priorRoomMeta != null && priorRoomMeta.extractionStatus in VERIFIED_STATUSES ->
                AudioMetadataExtractionStatus.VERIFIED_CACHED.name
            hadReadError && mergedDurationMs <= 0L ->
                AudioMetadataExtractionStatus.ERROR.name
            else -> AudioMetadataExtractionStatus.FALLBACK_FILENAME.name
        }

        return AudioTrackMeta(
            internalId = trackId,
            title = mergedTitle,
            artist = mergedArtist,
            albumArtist = rawAlbumArtist,
            album = mergedAlbum,
            trackNumber = mergedTrackNum,
            discNumber = mergedDiscNum,
            year = mergedYear,
            genre = mergedGenre,
            durationMs = mergedDurationMs.coerceAtLeast(0L),
            artworkPath = savedArtPath,
            sampleRateHz = mergedSampleRate,
            bitDepth = mergedBitDepth,
            channels = mergedChannels,
            bitrateKbps = mergedBitrate,
            isBitrateEstimated = false,
            embeddedArtworkBytes = parsed.embeddedArtworkBytes,
            hasHighResArt = existingExtractedArtPath != null || bestArtBytes != null,
            extractionStatus = status,
            lastVerifiedMs = System.currentTimeMillis()
        )
    }

    private fun firstValidTag(vararg candidates: String?): String? {
        for (raw in candidates) {
            val cleaned = raw?.replace("\uFEFF", "")?.trim()
            if (!cleaned.isNullOrBlank() &&
                !AudioMetadataNormalizer.isInternalOrTechnicalCode(cleaned) &&
                !cleaned.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true)
            ) {
                return cleaned
            }
        }
        return null
    }

    private data class MediaStoreAudioRow(
        val title: String? = null,
        val artist: String? = null,
        val albumArtist: String? = null,
        val album: String? = null,
        val trackNumber: Int? = null,
        val year: Int? = null,
        val durationMs: Long = 0L
    )

    private fun queryMediaStoreAudioMetadata(uri: Uri): MediaStoreAudioRow? {
        if (uri.scheme != "content") return null
        return runCatching {
            val projection = buildList {
                add(MediaStore.Audio.Media.TITLE)
                add(MediaStore.Audio.Media.ARTIST)
                add(MediaStore.Audio.Media.ALBUM)
                add(MediaStore.Audio.Media.TRACK)
                add(MediaStore.Audio.Media.YEAR)
                add(MediaStore.Audio.Media.DURATION)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    add(MediaStore.Audio.Media.ALBUM_ARTIST)
                }
            }.toTypedArray()
            context.contentResolver.query(uri, projection, null, null, null)?.use { c ->
                if (!c.moveToFirst()) return@use null
                fun str(col: String): String? {
                    val idx = c.getColumnIndex(col)
                    if (idx < 0 || c.isNull(idx)) return null
                    return c.getString(idx)?.trim()?.takeIf { it.isNotBlank() && !AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                }
                fun intVal(col: String): Int? {
                    val idx = c.getColumnIndex(col)
                    if (idx < 0 || c.isNull(idx)) return null
                    return c.getInt(idx).takeIf { it > 0 }
                }
                fun longVal(col: String): Long {
                    val idx = c.getColumnIndex(col)
                    if (idx < 0 || c.isNull(idx)) return 0L
                    return c.getLong(idx).coerceAtLeast(0L)
                }
                val rawTrack = intVal(MediaStore.Audio.Media.TRACK)
                val normalizedTrack = rawTrack?.let { if (it >= 1000) it % 1000 else it }?.takeIf { it > 0 }
                val albumArtistCol = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    str(MediaStore.Audio.Media.ALBUM_ARTIST)
                } else null
                MediaStoreAudioRow(
                    title = str(MediaStore.Audio.Media.TITLE),
                    artist = str(MediaStore.Audio.Media.ARTIST),
                    albumArtist = albumArtistCol,
                    album = str(MediaStore.Audio.Media.ALBUM),
                    trackNumber = normalizedTrack,
                    year = intVal(MediaStore.Audio.Media.YEAR)?.takeIf { it in 1900..2100 },
                    durationMs = longVal(MediaStore.Audio.Media.DURATION)
                )
            }
        }.getOrNull()
    }

    private suspend fun persistToRoom(
        fileId: String,
        stableKey: String,
        uriOrRef: String,
        fileName: String,
        fileSize: Long,
        lastModifiedMs: Long,
        format: String,
        meta: AudioTrackMeta
    ) {
        val entity = AudioMetadataEntity(
            fileId = fileId,
            stableFileKey = stableKey,
            uriOrRef = uriOrRef,
            fileName = fileName,
            fileSize = fileSize.coerceAtLeast(0L),
            lastModifiedMs = lastModifiedMs.coerceAtLeast(0L),
            format = format,
            title = meta.title,
            artist = meta.artist,
            album = meta.album,
            albumArtist = meta.albumArtist,
            trackNumber = meta.trackNumber,
            discNumber = meta.discNumber,
            year = meta.year,
            genre = meta.genre,
            durationMs = meta.durationMs.coerceAtLeast(0L),
            artworkPath = meta.artworkPath,
            sampleRateHz = meta.sampleRateHz,
            bitDepth = meta.bitDepth,
            channels = meta.channels,
            bitrateKbps = meta.bitrateKbps,
            extractionStatus = meta.extractionStatus ?: AudioMetadataExtractionStatus.FALLBACK_FILENAME.name,
            lastVerifiedMs = meta.lastVerifiedMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
            schemaVersion = META_SCHEMA_VERSION,
            parserVersion = CURRENT_PARSER_VERSION
        )
        roomByFileId[fileId] = entity
        runCatching { audioMetadataDao.upsert(entity) }
    }

    private fun AudioMetadataEntity.toAudioTrackMeta(fallbackThumbPath: String? = null): AudioTrackMeta {
        val rawTitle = title.trim().takeIf { t ->
            t.isNotBlank() &&
            !t.equals("Audio Track", ignoreCase = true) &&
            !t.equals("Unknown", ignoreCase = true) &&
            !t.equals("<unknown>", ignoreCase = true) &&
            !t.equals("Track", ignoreCase = true)
        }
        val rawArtist = artist?.trim()?.takeIf { a ->
            a.isNotBlank() &&
            !a.equals("Unknown Artist", ignoreCase = true) &&
            !a.equals("Unknown", ignoreCase = true) &&
            !a.equals("<unknown>", ignoreCase = true) &&
            !a.equals("TeleVault Music", ignoreCase = true)
        }
        val rawAlbumArtist = albumArtist?.trim()?.takeIf { aa ->
            aa.isNotBlank() &&
            !aa.equals("Unknown Artist", ignoreCase = true) &&
            !aa.equals("Unknown", ignoreCase = true) &&
            !aa.equals("<unknown>", ignoreCase = true)
        }
        val art = artworkPath?.takeIf { isValidArtPath(it) } ?: fallbackThumbPath
        return AudioTrackMeta(
            internalId = fileId,
            title = AudioMetadataNormalizer.cleanDisplayTitle(rawTitle, fileName),
            artist = AudioMetadataNormalizer.cleanDisplayArtist(
                rawArtist,
                if (rawArtist.isNullOrBlank() && rawAlbumArtist.isNullOrBlank()) fileName else null
            ),
            albumArtist = rawAlbumArtist?.takeIf { !AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
            album = album?.takeIf { it.isNotBlank() },
            trackNumber = trackNumber,
            discNumber = discNumber,
            year = year,
            genre = genre?.takeIf { it.isNotBlank() },
            durationMs = durationMs.coerceAtLeast(0L),
            artworkPath = art,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            channels = channels,
            bitrateKbps = bitrateKbps,
            extractionStatus = extractionStatus,
            lastVerifiedMs = lastVerifiedMs
        )
    }

    /**
     * Preserves original embedded cover bytes verbatim (JPEG/PNG/WebP/GIF) up to 12 MB
     * so artwork never suffers destructive downscaling, recompression, or color loss.
     * Only exotic formats (e.g., BMP) or >12 MB covers are decoded cleanly as lossless PNG/high-Q JPEG.
     */
    private fun saveArtworkPreservingQuality(
        cacheKey: String,
        rawBytes: ByteArray,
        mimeType: String?
    ): String? {
        if (!AudioMetadataNormalizer.isValidImageBytes(rawBytes)) return null
        val detectedExt = AudioMetadataNormalizer.extensionForImage(mimeType, rawBytes)
        val isNativeDisplayFormat = detectedExt in setOf("jpg", "png", "webp", "gif")

        if (isNativeDisplayFormat && rawBytes.size <= MAX_VERBATIM_ARTWORK_BYTES) {
            val target = File(audioThumbsDir, "${cacheKey}_art.$detectedExt")
            return if (writeBytesAtomically(target, rawBytes)) target.absolutePath else null
        }

        return runCatching<String?> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            var sample = 1
            while ((bounds.outWidth / sample) > MAX_ARTWORK_DIMENSION_PX * 2 ||
                (bounds.outHeight / sample) > MAX_ARTWORK_DIMENSION_PX * 2
            ) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            val bmp = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
                ?: return@runCatching null
            val scaled = scaleDownMax(bmp, MAX_ARTWORK_DIMENSION_PX)
            val usePng = detectedExt == "png" || detectedExt == "bmp" || bmp.hasAlpha()
            val outExt = if (usePng) "png" else "jpg"
            val target = File(audioThumbsDir, "${cacheKey}_art.$outExt")
            val encoded = ByteArrayOutputStream().use { baos ->
                if (usePng) {
                    scaled.compress(Bitmap.CompressFormat.PNG, 100, baos)
                } else {
                    scaled.compress(Bitmap.CompressFormat.JPEG, 96, baos)
                }
                baos.toByteArray()
            }
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            if (encoded.isNotEmpty() && writeBytesAtomically(target, encoded)) target.absolutePath else null
        }.getOrNull()
    }

    private fun findCachedArtworkFile(cacheKey: String): File? {
        for (ext in listOf("png", "jpg", "webp", "gif")) {
            val candidate = File(audioThumbsDir, "${cacheKey}_art.$ext")
            if (AudioMetadataNormalizer.isValidImageFile(candidate)) return candidate
        }
        return null
    }

    private fun isValidArtPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (!com.example.storage.ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(path, requireAudioThumbsDir = false)) return false
        return AudioMetadataNormalizer.isValidImageFile(File(path))
    }

    private fun isValidCloudThumbArtPath(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        if (!com.example.storage.ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(path, requireAudioThumbsDir = true)) return false
        return AudioMetadataNormalizer.isValidImageFile(File(path))
    }

    private fun resolveUriSizeAndModified(uri: Uri): Pair<Long, Long> {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(
                    android.provider.OpenableColumns.SIZE,
                    android.provider.MediaStore.MediaColumns.DATE_MODIFIED
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val size = if (!cursor.isNull(0)) cursor.getLong(0).coerceAtLeast(0L) else 0L
                    val mtime = if (!cursor.isNull(1)) cursor.getLong(1).coerceAtLeast(0L) else 0L
                    size to mtime
                } else 0L to 0L
            } ?: (0L to 0L)
        }.getOrDefault(0L to 0L)
    }

    private fun writeBytesAtomically(target: File, bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val temp = File(target.parentFile, "${target.name}.${UUID.randomUUID().toString().take(8)}.tmp")
        return runCatching {
            FileOutputStream(temp).use { fos ->
                fos.write(bytes)
                fos.flush()
            }
            if (!temp.exists() || temp.length() <= 0L) {
                temp.delete()
                return false
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.exists() && target.length() > 0L
        }.getOrElse {
            runCatching { temp.delete() }
            false
        }
    }

    private fun writeJsonAtomically(target: File, content: String): Boolean {
        return writeBytesAtomically(target, content.toByteArray(Charsets.UTF_8))
    }

    private fun buildVersionedKey(base: String): String = "${base}_v$META_SCHEMA_VERSION"

    private fun buildFallbackMeta(file: CloudFileEntity): AudioTrackMeta {
        val resolved = AudioMetadataPriorityResolver.resolve(filename = file.originalFilename)
        val thumb = file.thumbnailLocalPath?.takeIf { isValidCloudThumbArtPath(it) }
        val durationMs = (file.durationSeconds * 1000L).coerceAtLeast(0L)
        val estBitrate = AudioBitrateEstimator.estimateKbps(
            fileSizeBytes = file.fileSize.takeIf { it > 0L },
            embeddedArtworkBytes = 0L,
            durationMs = durationMs
        )
        return AudioTrackMeta(
            internalId = file.internalId,
            title = resolved.title,
            artist = resolved.artist,
            album = null,
            durationMs = durationMs,
            bitrateKbps = estBitrate ?: 0,
            isBitrateEstimated = estBitrate != null,
            artworkPath = thumb
        )
    }

    private fun scaleDownMax(bmp: Bitmap, maxDim: Int): Bitmap {
        val ratio = minOf(maxDim.toFloat() / bmp.width, maxDim.toFloat() / bmp.height)
        if (ratio >= 1f) return bmp
        return Bitmap.createScaledBitmap(
            bmp,
            (bmp.width * ratio).toInt().coerceAtLeast(1),
            (bmp.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun shaShort(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return bytes.take(10).joinToString("") { "%02x".format(it) }
    }

    private fun sampleDominantGlowColors(bitmap: Bitmap): Pair<Color, Color>? {
        val w = bitmap.width
        val h = bitmap.height
        if (w <= 0 || h <= 0) return null
        val stepX = (w / 14).coerceAtLeast(1)
        val stepY = (h / 14).coerceAtLeast(1)
        var bestPrimaryScore = -1f
        var bestSecondaryScore = -1f
        var primaryColor: Color? = null
        var secondaryColor: Color? = null

        val hsv = FloatArray(3)
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val pixel = bitmap.getPixel(x, y)
                if (android.graphics.Color.alpha(pixel) > 128) {
                    android.graphics.Color.colorToHSV(pixel, hsv)
                    val sat = hsv[1]
                    val value = hsv[2]
                    val balance = 1f - kotlin.math.abs(value - 0.58f)
                    val score = sat * 1.4f + balance * 0.6f
                    val candidate = Color(pixel).copy(alpha = 1f)
                    if (score > bestPrimaryScore) {
                        if (primaryColor != null && hueDiff(primaryColor.toArgb(), pixel) > 28f) {
                            secondaryColor = primaryColor
                            bestSecondaryScore = bestPrimaryScore
                        }
                        primaryColor = candidate
                        bestPrimaryScore = score
                    } else if (score > bestSecondaryScore && primaryColor != null && hueDiff(primaryColor.toArgb(), pixel) > 24f) {
                        secondaryColor = candidate
                        bestSecondaryScore = score
                    }
                }
                x += stepX
            }
            y += stepY
        }
        val first = primaryColor ?: return null
        val second = secondaryColor ?: first
        return first to second
    }

    private fun hueDiff(c1: Int, c2: Int): Float {
        val h1 = FloatArray(3).also { android.graphics.Color.colorToHSV(c1, it) }[0]
        val h2 = FloatArray(3).also { android.graphics.Color.colorToHSV(c2, it) }[0]
        val d = kotlin.math.abs(h1 - h2)
        return minOf(d, 360f - d)
    }

    companion object {
        const val META_SCHEMA_VERSION = 4
        const val CURRENT_PARSER_VERSION = 2
        const val CURRENT_RECOVERY_VERSION = 1
        private const val MAX_VERBATIM_ARTWORK_BYTES = 12 * 1024 * 1024
        private const val MAX_ARTWORK_DIMENSION_PX = 4096

        const val FALLBACK_RETRY_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val ERROR_RETRY_TTL_MS = 6L * 60L * 60L * 1000L

        val VERIFIED_STATUSES = setOf(
            AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name,
            AudioMetadataExtractionStatus.VERIFIED_MEDIASTORE.name,
            AudioMetadataExtractionStatus.VERIFIED_CACHED.name
        )

        private fun normalizeCloudRef(ref: String): String {
            return if (ref.startsWith("stream_probed://")) {
                "cloud://" + ref.removePrefix("stream_probed://")
            } else {
                ref
            }
        }

        /**
         * Determines whether a cloud streaming track still needs a bounded Range header probe.
         * Skips tracks already verified with embedded tags/art and respects TTL on tagless tracks
         * unless [forceRefresh] is explicitly triggered.
         */
        fun shouldBackfillCloudStream(
            existing: AudioMetadataEntity?,
            hasCachedEmbeddedArt: Boolean,
            stableKey: String,
            isStreamableAudio: Boolean,
            forceRefresh: Boolean,
            nowMs: Long = System.currentTimeMillis()
        ): Boolean {
            if (!isStreamableAudio) return false
            if (existing == null || existing.stableFileKey != stableKey) return true
            if (existing.schemaVersion != META_SCHEMA_VERSION) return true
            if (existing.parserVersion < CURRENT_PARSER_VERSION) return true
            if (existing.title.equals("Audio Track", ignoreCase = true) ||
                existing.artist.equals("Unknown Artist", ignoreCase = true)
            ) return true
            if (forceRefresh) {
                return existing.extractionStatus != AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name ||
                    !hasCachedEmbeddedArt
            }
            val alreadyStreamProbed = existing.uriOrRef.startsWith("stream_probed://") ||
                existing.extractionStatus == AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name
            return when (existing.extractionStatus) {
                AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name -> false
                AudioMetadataExtractionStatus.MISSING_SOURCE.name -> true
                AudioMetadataExtractionStatus.ERROR.name ->
                    (nowMs - existing.lastVerifiedMs) > ERROR_RETRY_TTL_MS
                AudioMetadataExtractionStatus.FALLBACK_FILENAME.name ->
                    !alreadyStreamProbed || (nowMs - existing.lastVerifiedMs) > FALLBACK_RETRY_TTL_MS
                AudioMetadataExtractionStatus.VERIFIED_CACHED.name ->
                    !alreadyStreamProbed
                else -> true
            }
        }

        /**
         * Determines whether a cached Room metadata entry must be re-extracted.
         * Unchanged, already-verified rows at the current schema version are skipped for instant startup.
         */
        fun needsReextraction(
            existing: AudioMetadataEntity,
            stableKey: String,
            fileSize: Long,
            lastModifiedMs: Long,
            uriOrRef: String,
            hasLocalSourceNow: Boolean,
            forceVerify: Boolean
        ): Boolean {
            if (forceVerify) return true
            if (existing.schemaVersion != META_SCHEMA_VERSION) return true
            if (existing.parserVersion < CURRENT_PARSER_VERSION) return true
            if (existing.title.equals("Audio Track", ignoreCase = true) ||
                existing.artist.equals("Unknown Artist", ignoreCase = true)
            ) return true
            if (existing.stableFileKey != stableKey) return true
            if (hasLocalSourceNow && existing.extractionStatus != AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name) {
                return true
            }
            if (existing.extractionStatus == AudioMetadataExtractionStatus.ERROR.name ||
                existing.extractionStatus == AudioMetadataExtractionStatus.MISSING_SOURCE.name
            ) {
                return hasLocalSourceNow
            }
            if (fileSize > 0L && existing.fileSize != fileSize) return true
            if (lastModifiedMs > 0L && existing.lastModifiedMs != lastModifiedMs) return true
            if (uriOrRef.isNotBlank() && normalizeCloudRef(existing.uriOrRef) != normalizeCloudRef(uriOrRef)) return true
            return false
        }

        fun parseArtistAndTitleFromFilename(filename: String): Pair<String?, String> {
            val base = filename.substringBeforeLast('.', filename).trim()
                .ifBlank { filename.trim() }
            val separator = when {
                base.contains(" - ") -> " - "
                base.contains(" – ") -> " – "
                base.contains(" — ") -> " — "
                else -> null
            } ?: return null to base

            val idx = base.indexOf(separator)
            val left = base.substring(0, idx).trim()
            val right = base.substring(idx + separator.length).trim()
            return if (left.isNotBlank() && right.isNotBlank()) {
                left to right
            } else {
                null to base
            }
        }
    }
}
