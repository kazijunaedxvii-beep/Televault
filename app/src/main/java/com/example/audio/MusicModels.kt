package com.example.audio

import androidx.compose.runtime.Immutable
import com.example.core.util.CloudHiddenFilter
import com.example.database.CloudFileEntity
import com.example.storage.ThumbnailCacheKeyBuilder
import kotlinx.serialization.Serializable
import java.io.File
import kotlin.random.Random

enum class MusicSourceType {
    VAULT_CLOUD,
    DEVICE_URI,
    APP_OFFLINE
}

@Serializable
enum class RepeatMode {
    OFF,
    ALL,
    ONE;

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }
}

@Serializable
enum class LibrarySortMode(val label: String) {
    RECENT("Recent"),
    MOST_PLAYED("Most Played"),
    TITLE("Title")
}

@Serializable
enum class TimeOfDayBucket {
    MORNING,    // 05:00 - 11:59
    AFTERNOON,  // 12:00 - 16:59
    EVENING,    // 17:00 - 21:59
    NIGHT;      // 22:00 - 04:59

    companion object {
        fun fromHourOfDay(hour24: Int): TimeOfDayBucket = when (hour24) {
            in 5..11 -> MORNING
            in 12..16 -> AFTERNOON
            in 17..21 -> EVENING
            else -> NIGHT
        }
    }
}

@Serializable
data class TrackListeningStats(
    val playCount: Int = 0,
    val totalListenFraction: Float = 0f,
    val completionSamples: Int = 0,
    val skipCount: Int = 0,
    val lastSkippedAtMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L,
    val timeOfDayCounts: Map<TimeOfDayBucket, Int> = emptyMap(),
    val meaningfulListenCount: Int = 0,
    val manualSelectCount: Int = 0,
    val replayCount: Int = 0,
    val playlistSaveCount: Int = 0,
    val searchHitCount: Int = 0
) {
    val averageCompletionRate: Float
        get() = if (completionSamples <= 0) 0f
        else (totalListenFraction / completionSamples.toFloat()).coerceIn(0f, 1f)
}

@Serializable
data class EqualizerState(
    val enabled: Boolean = false,
    val presetName: String = "Flat",
    val bandLevelsMb: List<Int> = emptyList(),
    val minLevelMb: Int = -1500,
    val maxLevelMb: Int = 1500,
    val bandFrequenciesHz: List<Int> = emptyList(),
    val presets: List<String> = listOf("Flat", "Bass Boost", "Vocal", "Rock", "Pop", "Jazz", "Classical"),
    val isHardwareSupported: Boolean = true
)

enum class SleepTimerOption(val label: String, val durationMs: Long) {
    OFF("Sleep", 0L),
    MIN_15("15m", 15L * 60L * 1000L),
    MIN_30("30m", 30L * 60L * 1000L),
    MIN_60("60m", 60L * 60L * 1000L);

    fun next(): SleepTimerOption = when (this) {
        OFF -> MIN_15
        MIN_15 -> MIN_30
        MIN_30 -> MIN_60
        MIN_60 -> OFF
    }
}

@Immutable
data class MusicTrack(
    val id: String,
    val sourceType: MusicSourceType,
    val title: String,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val filename: String,
    val mimeType: String,
    val formatLabel: String,
    val fileSizeBytes: Long,
    val durationMs: Long = 0L,
    val artworkPath: String? = null,
    val isFavorite: Boolean = false,
    val isOffline: Boolean = false,
    val isDownloadingOffline: Boolean = false,
    val cloudFile: CloudFileEntity? = null,
    val contentUriString: String? = null,
    val offlineFilePath: String? = null,
    val playCount: Int = 0,
    val lastPlayedAtMs: Long = 0L,
    val addedAtMs: Long = 0L,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val isBitrateEstimated: Boolean = false,
    val hasHighResArt: Boolean = false,
    val channels: Int = 0,
    val extractionStatus: String? = null,
    val lastVerifiedMs: Long = 0L
) {
    val isVaultCloud: Boolean get() = cloudFile != null

    val displayTitle: String
        get() = AudioMetadataNormalizer.cleanDisplayTitle(title, filename)

    val displayArtist: String
        get() = AudioMetadataNormalizer.displayArtistOrDefault(
            artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        )

    val qualityBadge: String
        get() = AudioMetadataNormalizer.formatAudioQualityLine(
            formatLabel = formatLabel,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            bitrateKbps = bitrateKbps,
            isEstimatedBitrate = isBitrateEstimated
        )

    val artistAndAlbumLabel: String
        get() = listOfNotNull(
            displayArtist,
            album?.takeIf { it.isNotBlank() }
        ).joinToString(" - ")

    fun stableArtworkCacheKey(sizeBucketPx: Int = 0): String =
        ThumbnailCacheKeyBuilder.buildAudioArtKeyV2(
            storageSource = sourceType.name,
            stableUniqueIdOrHash = id,
            sizeBucketPx = sizeBucketPx
        )
}

@Serializable
data class PersistedLocalTrack(
    val id: String,
    val uriString: String,
    val displayFilename: String,
    val title: String,
    val artist: String? = null,
    val albumArtist: String? = null,
    val album: String? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val genre: String? = null,
    val mimeType: String,
    val fileSizeBytes: Long,
    val durationMs: Long = 0L,
    val artworkPath: String? = null,
    val offlineFilePath: String? = null,
    val isFavorite: Boolean = false,
    val addedAtMs: Long = 0L
)

@Serializable
data class MusicPlaylist(
    val id: String,
    val name: String,
    val trackIds: List<String> = emptyList(),
    val createdAtMs: Long = 0L,
    val moodLabel: String? = null,
    val seedTrackId: String? = null,
    val isAiGenerated: Boolean = false
)

@Serializable
data class PersistedMusicSession(
    val localTracks: List<PersistedLocalTrack> = emptyList(),
    val queueOrder: List<String> = emptyList(),
    val excludedCloudIds: Set<String> = emptySet(),
    val lastTrackId: String? = null,
    val lastPositionMs: Long = 0L,
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val sortMode: LibrarySortMode = LibrarySortMode.RECENT,
    val favoritesOnlyFilter: Boolean = false,
    val trackStats: Map<String, TrackListeningStats> = emptyMap(),
    val recentAiPickIds: List<String> = emptyList(),
    val aiOnlineModeEnabled: Boolean = false,
    val lastAiPickReason: String? = null,
    val equalizerPreset: String = "Flat",
    val equalizerEnabled: Boolean = false,
    val metadataRecoveryVersion: Int = 0,
    val playlists: List<MusicPlaylist> = emptyList(),
    val aiSearchTerms: List<String> = emptyList(),
    val lastAiPlaylistId: String? = null,
    val lastAiPlaylistMood: String? = null
)

sealed interface PreviousTrackAction {
    data object NoOp : PreviousTrackAction
    data object RestartCurrent : PreviousTrackAction
    data class JumpToIndex(val index: Int) : PreviousTrackAction
}

object MusicQueueEngine {

    const val PREVIOUS_RESTART_THRESHOLD_MS: Long = 3_000L
    val ALLOWED_SPEEDS: List<Float> = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun clampPlaybackSpeed(speed: Float): Float {
        return ALLOWED_SPEEDS.minByOrNull { kotlin.math.abs(it - speed) } ?: 1.0f
    }

    fun formatSpeedChipLabel(speed: Float): String {
        val normalized = clampPlaybackSpeed(speed)
        return when (normalized) {
            1.0f -> "1x"
            2.0f -> "2x"
            1.5f -> "1.5x"
            1.25f -> "1.25x"
            0.75f -> "0.75x"
            else -> "${normalized}x"
        }
    }

    fun inferAudioFormatLabel(filename: String, mimeType: String): String {
        val ext = filename.substringAfterLast('.', "").trim().uppercase()
        if (ext.isNotBlank() && ext.length <= 5 && ext.all { it.isLetterOrDigit() }) {
            return ext
        }
        val lowerMime = mimeType.lowercase()
        return when {
            lowerMime.contains("mpeg") || lowerMime.contains("mp3") -> "MP3"
            lowerMime.contains("flac") -> "FLAC"
            lowerMime.contains("mp4") || lowerMime.contains("m4a") || lowerMime.contains("aac") -> "M4A"
            lowerMime.contains("ogg") || lowerMime.contains("vorbis") -> "OGG"
            lowerMime.contains("opus") -> "OPUS"
            lowerMime.contains("wav") || lowerMime.contains("wave") -> "WAV"
            lowerMime.contains("webm") -> "WEBM"
            else -> "AUDIO"
        }
    }

    fun mergeAndOrderTracks(
        cloudTracks: List<CloudFileEntity>,
        localTracks: List<PersistedLocalTrack>,
        excludedCloudIds: Set<String>,
        queueOrder: List<String>,
        metadataMap: Map<String, AudioTrackMeta>,
        offlineSavingIds: Set<String> = emptySet(),
        trackStats: Map<String, TrackListeningStats> = emptyMap()
    ): List<MusicTrack> {
        val byId = LinkedHashMap<String, MusicTrack>()

        for (cloud in cloudTracks) {
            if (cloud.internalId in excludedCloudIds || cloud.isDeleted) continue
            val meta = metadataMap[cloud.internalId]
            val cachedFile = cloud.localCachedPath?.takeIf { it.isNotBlank() }?.let(::File)
            val hasValidOffline = cloud.isOfflinePinned && cachedFile != null && cachedFile.exists() && cachedFile.length() > 0L
            val artPath = meta?.artworkPath?.takeIf {
                ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = false) &&
                    AudioMetadataNormalizer.isValidImageFile(File(it))
            } ?: cloud.thumbnailLocalPath?.takeIf {
                ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = true) &&
                    AudioMetadataNormalizer.isValidImageFile(File(it))
            }
            val resolvedMime = CloudHiddenFilter.inferMimeType(cloud.mimeType, cloud.originalFilename)
            val stats = trackStats[cloud.internalId]
            val normalizedTitle = AudioMetadataNormalizer.cleanDisplayTitle(meta?.title, cloud.originalFilename)
            val normalizedArtist = AudioMetadataNormalizer.cleanDisplayArtist(
                meta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: meta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                cloud.originalFilename
            )

            byId[cloud.internalId] = MusicTrack(
                id = cloud.internalId,
                sourceType = if (hasValidOffline) MusicSourceType.APP_OFFLINE else MusicSourceType.VAULT_CLOUD,
                title = normalizedTitle,
                artist = normalizedArtist,
                albumArtist = meta?.albumArtist?.takeIf { it.isNotBlank() && !AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                album = meta?.album?.takeIf { it.isNotBlank() },
                trackNumber = meta?.trackNumber,
                discNumber = meta?.discNumber,
                year = meta?.year,
                genre = meta?.genre?.takeIf { it.isNotBlank() },
                filename = cloud.originalFilename,
                mimeType = resolvedMime,
                formatLabel = inferAudioFormatLabel(cloud.originalFilename, resolvedMime),
                fileSizeBytes = cloud.fileSize.coerceAtLeast(0L),
                durationMs = (meta?.durationMs?.takeIf { it > 0L } ?: (cloud.durationSeconds * 1000L)).coerceAtLeast(0L),
                artworkPath = artPath,
                isFavorite = cloud.isFavorite,
                isOffline = hasValidOffline,
                isDownloadingOffline = cloud.internalId in offlineSavingIds,
                cloudFile = cloud,
                contentUriString = null,
                offlineFilePath = if (hasValidOffline) cachedFile?.absolutePath else null,
                playCount = stats?.playCount ?: 0,
                lastPlayedAtMs = stats?.lastPlayedAtMs ?: 0L,
                addedAtMs = cloud.uploadTimestamp * if (cloud.uploadTimestamp in 1L..9_999_999_999L) 1000L else 1L,
                sampleRateHz = meta?.sampleRateHz ?: 0,
                bitDepth = meta?.bitDepth ?: 0,
                bitrateKbps = meta?.bitrateKbps ?: 0,
                isBitrateEstimated = meta?.isBitrateEstimated ?: false,
                hasHighResArt = meta?.hasHighResArt ?: false,
                channels = meta?.channels ?: 0,
                extractionStatus = meta?.extractionStatus,
                lastVerifiedMs = meta?.lastVerifiedMs ?: 0L
            )
        }

        for (local in localTracks) {
            val meta = metadataMap[local.id]
            val offlineFile = local.offlineFilePath?.takeIf { it.isNotBlank() }?.let(::File)
            val hasOffline = offlineFile != null && offlineFile.exists() && offlineFile.length() > 0L
            val artPath = meta?.artworkPath?.takeIf {
                ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = false) &&
                    AudioMetadataNormalizer.isValidImageFile(File(it))
            } ?: local.artworkPath?.takeIf {
                ThumbnailCacheKeyBuilder.isIsolatedAudioArtworkPath(it, requireAudioThumbsDir = false) &&
                    AudioMetadataNormalizer.isValidImageFile(File(it))
            }
            val resolvedMime = CloudHiddenFilter.inferMimeType(local.mimeType, local.displayFilename)
            val stats = trackStats[local.id]
            val normalizedTitle = AudioMetadataNormalizer.cleanDisplayTitle(
                meta?.title?.takeIf { it.isNotBlank() } ?: local.title,
                local.displayFilename
            )
            val normalizedArtist = AudioMetadataNormalizer.cleanDisplayArtist(
                meta?.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: local.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: meta?.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                    ?: local.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                local.displayFilename
            )

            byId[local.id] = MusicTrack(
                id = local.id,
                sourceType = if (hasOffline) MusicSourceType.APP_OFFLINE else MusicSourceType.DEVICE_URI,
                title = normalizedTitle,
                artist = normalizedArtist,
                albumArtist = (meta?.albumArtist ?: local.albumArtist)
                    ?.takeIf { it.isNotBlank() && !AudioMetadataNormalizer.isInternalOrTechnicalCode(it) },
                album = meta?.album?.takeIf { it.isNotBlank() } ?: local.album,
                trackNumber = meta?.trackNumber ?: local.trackNumber,
                discNumber = meta?.discNumber ?: local.discNumber,
                year = meta?.year ?: local.year,
                genre = meta?.genre?.takeIf { it.isNotBlank() } ?: local.genre,
                filename = local.displayFilename,
                mimeType = resolvedMime,
                formatLabel = inferAudioFormatLabel(local.displayFilename, resolvedMime),
                fileSizeBytes = (if (hasOffline) offlineFile?.length() ?: 0L else local.fileSizeBytes).coerceAtLeast(0L),
                durationMs = (meta?.durationMs?.takeIf { it > 0L } ?: local.durationMs).coerceAtLeast(0L),
                artworkPath = artPath,
                isFavorite = local.isFavorite,
                isOffline = hasOffline,
                isDownloadingOffline = local.id in offlineSavingIds,
                cloudFile = null,
                contentUriString = local.uriString,
                offlineFilePath = if (hasOffline) offlineFile?.absolutePath else null,
                playCount = stats?.playCount ?: 0,
                lastPlayedAtMs = stats?.lastPlayedAtMs ?: 0L,
                addedAtMs = local.addedAtMs,
                sampleRateHz = meta?.sampleRateHz ?: 0,
                bitDepth = meta?.bitDepth ?: 0,
                bitrateKbps = meta?.bitrateKbps ?: 0,
                isBitrateEstimated = meta?.isBitrateEstimated ?: false,
                hasHighResArt = meta?.hasHighResArt ?: false,
                channels = meta?.channels ?: 0,
                extractionStatus = meta?.extractionStatus,
                lastVerifiedMs = meta?.lastVerifiedMs ?: 0L
            )
        }

        if (byId.isEmpty()) return emptyList()
        if (queueOrder.isEmpty()) return byId.values.toList()

        val ordered = ArrayList<MusicTrack>(byId.size)
        val seen = HashSet<String>(byId.size)
        for (id in queueOrder) {
            val track = byId[id]
            if (track != null && seen.add(id)) {
                ordered.add(track)
            }
        }
        for ((id, track) in byId) {
            if (seen.add(id)) {
                ordered.add(track)
            }
        }
        return ordered
    }

    fun filterAndSortLibrary(
        tracks: List<MusicTrack>,
        query: String,
        sortMode: LibrarySortMode,
        favoritesOnly: Boolean
    ): List<MusicTrack> {
        val trimmed = query.trim().lowercase()
        val filtered = tracks.filter { track ->
            if (favoritesOnly && !track.isFavorite) return@filter false
            if (trimmed.isEmpty()) return@filter true
            track.displayTitle.lowercase().contains(trimmed) ||
                track.title.lowercase().contains(trimmed) ||
                track.artist.orEmpty().lowercase().contains(trimmed) ||
                track.albumArtist.orEmpty().lowercase().contains(trimmed) ||
                track.album.orEmpty().lowercase().contains(trimmed) ||
                track.genre.orEmpty().lowercase().contains(trimmed) ||
                track.filename.lowercase().contains(trimmed)
        }
        return when (sortMode) {
            LibrarySortMode.RECENT -> filtered.sortedWith(
                compareByDescending<MusicTrack> { maxOf(it.lastPlayedAtMs, it.addedAtMs) }
                    .thenBy { it.displayTitle.lowercase() }
            )
            LibrarySortMode.MOST_PLAYED -> filtered.sortedWith(
                compareByDescending<MusicTrack> { it.playCount }
                    .thenByDescending { it.lastPlayedAtMs }
                    .thenBy { it.displayTitle.lowercase() }
            )
            LibrarySortMode.TITLE -> filtered.sortedWith(
                compareBy<MusicTrack> { it.displayTitle.lowercase() }
                    .thenBy { it.displayArtist.lowercase() }
            )
        }
    }

    fun buildShuffleOrder(
        queueSize: Int,
        anchorIndex: Int,
        random: Random = Random.Default
    ): List<Int> {
        if (queueSize <= 0) return emptyList()
        val others = (0 until queueSize).filter { it != anchorIndex }.shuffled(random)
        return if (anchorIndex in 0 until queueSize) {
            listOf(anchorIndex) + others
        } else {
            others
        }
    }

    fun computeNextIndex(
        currentIndex: Int,
        queueSize: Int,
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode,
        fromTrackCompletion: Boolean,
        shuffleOrder: List<Int> = emptyList()
    ): Int? {
        if (queueSize <= 0) return null
        val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)

        if (fromTrackCompletion && repeatMode == RepeatMode.ONE) {
            return safeCurrent
        }

        if (shuffleEnabled && shuffleOrder.size == queueSize) {
            val posInShuffle = shuffleOrder.indexOf(safeCurrent)
            if (posInShuffle in shuffleOrder.indices) {
                val nextShufflePos = posInShuffle + 1
                if (nextShufflePos in shuffleOrder.indices) {
                    return shuffleOrder[nextShufflePos]
                }
                return if (!fromTrackCompletion || repeatMode == RepeatMode.ALL) {
                    shuffleOrder.first()
                } else {
                    null
                }
            }
        }

        val linearNext = safeCurrent + 1
        if (linearNext in 0 until queueSize) {
            return linearNext
        }
        return if (!fromTrackCompletion || repeatMode == RepeatMode.ALL) {
            0
        } else {
            null
        }
    }

    fun computePreviousAction(
        currentPositionMs: Long,
        currentIndex: Int,
        queueSize: Int,
        shuffleEnabled: Boolean,
        repeatMode: RepeatMode,
        shuffleOrder: List<Int> = emptyList()
    ): PreviousTrackAction {
        if (queueSize <= 0) return PreviousTrackAction.NoOp
        if (currentPositionMs > PREVIOUS_RESTART_THRESHOLD_MS) {
            return PreviousTrackAction.RestartCurrent
        }
        val safeCurrent = currentIndex.coerceIn(0, queueSize - 1)

        if (shuffleEnabled && shuffleOrder.size == queueSize) {
            val posInShuffle = shuffleOrder.indexOf(safeCurrent)
            if (posInShuffle > 0) {
                return PreviousTrackAction.JumpToIndex(shuffleOrder[posInShuffle - 1])
            }
            return if (queueSize > 1) {
                PreviousTrackAction.JumpToIndex(shuffleOrder.last())
            } else {
                PreviousTrackAction.RestartCurrent
            }
        }

        if (safeCurrent > 0) {
            return PreviousTrackAction.JumpToIndex(safeCurrent - 1)
        }
        return if (queueSize > 1) {
            PreviousTrackAction.JumpToIndex(queueSize - 1)
        } else {
            PreviousTrackAction.RestartCurrent
        }
    }

    fun clampSeekDelta(currentMs: Long, deltaMs: Long, durationMs: Long): Long {
        val upper = if (durationMs > 0L) durationMs else Long.MAX_VALUE
        return (currentMs + deltaMs).coerceIn(0L, upper)
    }
}

@Immutable
data class MusicAlbumGroup(
    val key: String,
    val name: String,
    val artist: String,
    val tracks: List<MusicTrack>,
    val artworkPath: String?,
    val lastPlayedAtMs: Long,
    val latestAddedAtMs: Long,
    val totalPlays: Int
)

@Immutable
data class MusicArtistGroup(
    val key: String,
    val name: String,
    val tracks: List<MusicTrack>,
    val artworkPath: String?,
    val albumCount: Int,
    val lastPlayedAtMs: Long,
    val totalPlays: Int
)

@Immutable
data class MusicFolderGroup(
    val key: String,
    val name: String,
    val tracks: List<MusicTrack>
)

/**
 * Pure grouping and filtering utilities backed strictly by real [MusicTrack] library items.
 */
object MusicLibraryGrouper {

    fun filterTracks(tracks: List<MusicTrack>, query: String): List<MusicTrack> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return tracks
        return tracks.filter { track ->
            track.displayTitle.lowercase().contains(q) ||
                track.title.lowercase().contains(q) ||
                track.displayArtist.lowercase().contains(q) ||
                track.artist.orEmpty().lowercase().contains(q) ||
                track.albumArtist.orEmpty().lowercase().contains(q) ||
                track.album.orEmpty().lowercase().contains(q) ||
                track.genre.orEmpty().lowercase().contains(q) ||
                track.filename.lowercase().contains(q)
        }
    }

    fun sortTracks(tracks: List<MusicTrack>, sort: MusicSortOption): List<MusicTrack> = when (sort) {
        MusicSortOption.NAME_ASC -> tracks.sortedBy { it.displayTitle.lowercase() }
        MusicSortOption.NAME_DESC -> tracks.sortedByDescending { it.displayTitle.lowercase() }
        MusicSortOption.RECENT -> tracks.sortedWith(
            compareByDescending<MusicTrack> { maxOf(it.addedAtMs, it.lastPlayedAtMs) }
                .thenBy { it.displayTitle.lowercase() }
        )
        MusicSortOption.MOST_PLAYED -> tracks.sortedWith(
            compareByDescending<MusicTrack> { it.playCount }
                .thenByDescending { it.lastPlayedAtMs }
                .thenBy { it.displayTitle.lowercase() }
        )
    }

    fun recentlyAdded(tracks: List<MusicTrack>): List<MusicTrack> =
        tracks.sortedWith(
            compareByDescending<MusicTrack> { it.addedAtMs }
                .thenByDescending { it.lastPlayedAtMs }
                .thenBy { it.displayTitle.lowercase() }
        )

    fun history(tracks: List<MusicTrack>): List<MusicTrack> =
        tracks.filter { it.lastPlayedAtMs > 0L }
            .sortedByDescending { it.lastPlayedAtMs }

    fun favorites(tracks: List<MusicTrack>): List<MusicTrack> =
        tracks.filter { it.isFavorite }
            .sortedBy { it.displayTitle.lowercase() }

    fun mostPlayed(tracks: List<MusicTrack>): List<MusicTrack> =
        tracks.filter { it.playCount > 0 }
            .sortedWith(
                compareByDescending<MusicTrack> { it.playCount }
                    .thenByDescending { it.lastPlayedAtMs }
            )

    fun groupAlbums(
        tracks: List<MusicTrack>,
        query: String = "",
        sort: MusicSortOption = MusicSortOption.NAME_ASC
    ): List<MusicAlbumGroup> {
        val grouped = tracks.groupBy { track ->
            val albumName = track.album?.trim()?.takeIf { it.isNotBlank() } ?: "Unknown album"
            albumName.lowercase()
        }
        val list = grouped.map { (key, albumTracks) ->
            val displayAlbum = albumTracks.firstOrNull { !it.album.isNullOrBlank() }?.album?.trim()
                ?: "Unknown album"
            val artists = albumTracks.map { it.displayArtist }.distinct()
            val displayArtist = if (artists.size == 1) artists.first() else albumTracks.first().albumArtist?.takeIf { it.isNotBlank() } ?: artists.firstOrNull().orEmpty()
            MusicAlbumGroup(
                key = key,
                name = displayAlbum,
                artist = displayArtist.ifBlank { "Unknown artist" },
                tracks = albumTracks.sortedWith(compareBy<MusicTrack> { it.discNumber ?: 0 }.thenBy { it.trackNumber ?: Int.MAX_VALUE }.thenBy { it.displayTitle.lowercase() }),
                artworkPath = albumTracks.firstNotNullOfOrNull { it.artworkPath?.takeIf(String::isNotBlank) },
                lastPlayedAtMs = albumTracks.maxOfOrNull { it.lastPlayedAtMs } ?: 0L,
                latestAddedAtMs = albumTracks.maxOfOrNull { it.addedAtMs } ?: 0L,
                totalPlays = albumTracks.sumOf { it.playCount }
            )
        }
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) list else list.filter {
            it.name.lowercase().contains(q) || it.artist.lowercase().contains(q)
        }
        return when (sort) {
            MusicSortOption.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            MusicSortOption.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            MusicSortOption.RECENT -> filtered.sortedWith(
                compareByDescending<MusicAlbumGroup> { maxOf(it.lastPlayedAtMs, it.latestAddedAtMs) }
                    .thenBy { it.name.lowercase() }
            )
            MusicSortOption.MOST_PLAYED -> filtered.sortedWith(
                compareByDescending<MusicAlbumGroup> { it.totalPlays }
                    .thenByDescending { it.lastPlayedAtMs }
                    .thenBy { it.name.lowercase() }
            )
        }
    }

    fun groupArtists(
        tracks: List<MusicTrack>,
        query: String = "",
        sort: MusicSortOption = MusicSortOption.NAME_ASC
    ): List<MusicArtistGroup> {
        val grouped = tracks.groupBy { it.displayArtist.trim().lowercase().ifBlank { "unknown artist" } }
        val list = grouped.map { (key, artistTracks) ->
            val name = artistTracks.first().displayArtist.ifBlank { "Unknown artist" }
            val albums = artistTracks.map { it.album?.trim().orEmpty().lowercase() }.distinct().size
            MusicArtistGroup(
                key = key,
                name = name,
                tracks = artistTracks.sortedBy { it.displayTitle.lowercase() },
                artworkPath = artistTracks.firstNotNullOfOrNull { it.artworkPath?.takeIf(String::isNotBlank) },
                albumCount = albums,
                lastPlayedAtMs = artistTracks.maxOfOrNull { it.lastPlayedAtMs } ?: 0L,
                totalPlays = artistTracks.sumOf { it.playCount }
            )
        }
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) list else list.filter { it.name.lowercase().contains(q) }
        return when (sort) {
            MusicSortOption.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            MusicSortOption.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            MusicSortOption.RECENT -> filtered.sortedWith(
                compareByDescending<MusicArtistGroup> { it.lastPlayedAtMs }
                    .thenBy { it.name.lowercase() }
            )
            MusicSortOption.MOST_PLAYED -> filtered.sortedWith(
                compareByDescending<MusicArtistGroup> { it.totalPlays }
                    .thenBy { it.name.lowercase() }
            )
        }
    }

    fun groupFolders(tracks: List<MusicTrack>): List<MusicFolderGroup> {
        return tracks.groupBy { track ->
            val rel = track.cloudFile?.relativePath?.trim()?.trim('/')?.takeIf { it.isNotBlank() }
            when {
                rel != null -> rel
                track.sourceType == MusicSourceType.APP_OFFLINE -> "Saved Offline"
                track.sourceType == MusicSourceType.DEVICE_URI -> "Device Storage"
                else -> "TeleVault Cloud"
            }
        }.map { (folderName, folderTracks) ->
            MusicFolderGroup(
                key = folderName.lowercase(),
                name = folderName,
                tracks = folderTracks.sortedBy { it.displayTitle.lowercase() }
            )
        }.sortedBy { it.name.lowercase() }
    }

    fun sortPlaylists(
        playlists: List<MusicPlaylist>,
        query: String = "",
        sort: MusicSortOption = MusicSortOption.NAME_ASC
    ): List<MusicPlaylist> {
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) playlists else playlists.filter { it.name.lowercase().contains(q) }
        return when (sort) {
            MusicSortOption.NAME_ASC -> filtered.sortedBy { it.name.lowercase() }
            MusicSortOption.NAME_DESC -> filtered.sortedByDescending { it.name.lowercase() }
            MusicSortOption.RECENT -> filtered.sortedByDescending { it.createdAtMs }
            MusicSortOption.MOST_PLAYED -> filtered.sortedByDescending { it.trackIds.size }
        }
    }
}

/**
 * Resolves real audio MIME types from metadata, filename extension, and magic-byte signatures
 * (MP3, M4A/MP4, FLAC, OGG, Opus, AAC/ADTS, WAV) instead of passing `application/octet-stream`
 * to Media3/ExoPlayer.
 */
object AudioMimeResolver {
    fun sniffMimeFromHeader(bytes: ByteArray, length: Int = bytes.size): String? {
        if (length < 4) return null
        // FLAC: "fLaC"
        if (bytes[0] == 0x66.toByte() && bytes[1] == 0x4C.toByte() &&
            bytes[2] == 0x61.toByte() && bytes[3] == 0x43.toByte()
        ) {
            return "audio/flac"
        }
        // OGG / Opus: "OggS" (check OpusHead signature within first page header if present)
        if (bytes[0] == 0x4F.toByte() && bytes[1] == 0x67.toByte() &&
            bytes[2] == 0x67.toByte() && bytes[3] == 0x53.toByte()
        ) {
            if (length >= 36) {
                val headStr = String(bytes, 28, minOf(8, length - 28), Charsets.ISO_8859_1)
                if (headStr == "OpusHead") return "audio/opus"
            }
            return "audio/ogg"
        }
        // WAV: "RIFF"...."WAVE"
        if (length >= 12 &&
            bytes[0] == 0x52.toByte() && bytes[1] == 0x49.toByte() &&
            bytes[2] == 0x46.toByte() && bytes[3] == 0x46.toByte() &&
            bytes[8] == 0x57.toByte() && bytes[9] == 0x41.toByte() &&
            bytes[10] == 0x56.toByte() && bytes[11] == 0x45.toByte()
        ) {
            return "audio/wav"
        }
        // MP4 / M4A: "ftyp" at offset 4
        if (length >= 8 &&
            bytes[4] == 0x66.toByte() && bytes[5] == 0x74.toByte() &&
            bytes[6] == 0x79.toByte() && bytes[7] == 0x70.toByte()
        ) {
            return "audio/mp4"
        }
        // MP3 with ID3v2 header
        if (bytes[0] == 0x49.toByte() && bytes[1] == 0x44.toByte() && bytes[2] == 0x33.toByte()) {
            return "audio/mpeg"
        }
        // ADTS AAC sync word (0xFFF0 mask; layer bits == 00) vs MP3 frame sync (layer bits != 00)
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xF0) == 0xF0) {
            val layer = (b1 ushr 1) and 0x03
            return if (layer == 0) "audio/aac" else "audio/mpeg"
        }
        return null
    }

    fun resolveAudioMimeType(
        declaredMime: String?,
        fileName: String?,
        headerBytes: ByteArray? = null,
        headerLength: Int = headerBytes?.size ?: 0
    ): String {
        val cleaned = declaredMime?.trim()?.lowercase()?.substringBefore(';').orEmpty()
        if (cleaned.isNotBlank() &&
            cleaned != "application/octet-stream" &&
            cleaned != "binary/octet-stream" &&
            (cleaned.startsWith("audio/") || cleaned == "application/ogg")
        ) {
            return if (cleaned == "application/ogg") "audio/ogg" else cleaned
        }
        val fromExt = CloudHiddenFilter.inferMimeType(declaredMime, fileName)
            .trim()
            .lowercase()
            .substringBefore(';')
        if (fromExt.isNotBlank() &&
            fromExt != "application/octet-stream" &&
            fromExt.startsWith("audio/")
        ) {
            return fromExt
        }
        if (headerBytes != null && headerLength >= 4) {
            val sniffed = sniffMimeFromHeader(headerBytes, headerLength)
            if (sniffed != null) return sniffed
        }
        return if (fromExt.isNotBlank() && fromExt != "application/octet-stream") {
            fromExt
        } else {
            "audio/*"
        }
    }
}


