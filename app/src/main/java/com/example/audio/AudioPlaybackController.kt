package com.example.audio

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.example.core.prefs.AppSettingsRepository
import com.example.core.util.CloudHiddenFilter
import com.example.core.util.HashUtils
import com.example.database.AudioMetadataExtractionStatus
import com.example.database.CloudFileEntity
import com.example.storage.CloudOperationsRepository
import com.example.storage.StorageRepository
import com.example.storage.VideoPlayTarget
import com.example.viewer.TdLibVideoDataSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Immutable
data class AudioPlaybackState(
    val activeTrack: CloudFileEntity? = null,
    val activeMusicTrack: MusicTrack? = null,
    val queue: List<CloudFileEntity> = emptyList(),
    val musicQueue: List<MusicTrack> = emptyList(),
    val activeIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isLoadingFile: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val activeMeta: AudioTrackMeta? = null,
    val trackMetadataMap: Map<String, AudioTrackMeta> = emptyMap(),
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val playbackSpeed: Float = 1.0f,
    val sleepTimerOption: SleepTimerOption = SleepTimerOption.OFF,
    val sleepTimerRemainingMs: Long = 0L,
    val offlineSavingIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val statusBanner: String? = null,
    val sortMode: LibrarySortMode = LibrarySortMode.RECENT,
    val favoritesOnlyFilter: Boolean = false,
    val isPickingAiSong: Boolean = false,
    val aiPickReason: String? = null,
    val aiOnlineModeEnabled: Boolean = false,
    val recentAiPickIds: List<String> = emptyList(),
    val equalizerState: EqualizerState = EqualizerState(),
    val playlists: List<MusicPlaylist> = emptyList(),
    val isScanningLibrary: Boolean = false,
    val clearedUpcomingIds: Set<String> = emptySet(),
    val canUndoClearUpcoming: Boolean = false,
    val lastCreatedAiPlaylistName: String? = null,
    val lastCreatedAiPlaylistMood: String? = null,
    val lastCreatedAiPlaylistTrackCount: Int = 0,
    val lastCreatedAiPlaylistId: String? = null,
    val consecutivePlaybackFailures: Int = 0
) {
    val hasActiveTrack: Boolean get() = activeMusicTrack != null || activeTrack != null
    val effectiveQueue: List<MusicTrack>
        get() = if (clearedUpcomingIds.isEmpty()) {
            musicQueue
        } else {
            val activeId = activeMusicTrack?.id
            musicQueue.filter { it.id == activeId || it.id !in clearedUpcomingIds }
        }
    val canSkipNext: Boolean get() = effectiveQueue.size > 1 && activeIndex in musicQueue.indices
    val canSkipPrevious: Boolean get() = effectiveQueue.isNotEmpty() && activeIndex in musicQueue.indices
}

enum class PlaybackTrigger(val label: String) {
    NEXT("next"),
    PREV("prev"),
    MANUAL("manual"),
    AI_PICK("ai_pick"),
    AUTO_END("auto_end"),
    RETRY("retry"),
    EXTERNAL("external")
}

/**
 * Pure playback lifecycle guards used by [AudioPlaybackController] and unit tests.
 */
object PlaybackGuard {
    const val MAX_CONSECUTIVE_FAILURES = 3
    private const val PREMATURE_END_MIN_DURATION_MS = 10_000L
    private const val PREMATURE_END_POS_THRESHOLD_MS = 2_000L
    private const val NEAR_EOF_RESET_MARGIN_MS = 1_500L

    /**
     * Detects false `STATE_ENDED` events emitted by ExoPlayer when a streamed/partial file hits
     * an early read EOF near the start of a normal-length track.
     */
    fun isPrematureEnd(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs < PREMATURE_END_MIN_DURATION_MS) return false
        val threshold = minOf(PREMATURE_END_POS_THRESHOLD_MS, durationMs / 4L)
        return positionMs.coerceAtLeast(0L) < threshold
    }

    fun shouldTripCircuitBreaker(consecutiveFailures: Int): Boolean =
        consecutiveFailures >= MAX_CONSECUTIVE_FAILURES

    /**
     * Clears saved near-EOF resume positions (e.g., `2:49 / 2:49`) back to `0L` so reopening or
     * switching tracks never flashes a full progress bar or immediately ends.
     */
    fun sanitizeResumePosition(positionMs: Long, durationMs: Long): Long {
        val clamped = positionMs.coerceAtLeast(0L)
        if (durationMs > NEAR_EOF_RESET_MARGIN_MS && clamped >= durationMs - NEAR_EOF_RESET_MARGIN_MS) {
            return 0L
        }
        return clamped
    }
}

@Singleton
class AudioPlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val storageRepository: StorageRepository,
    private val cloudOperationsRepository: CloudOperationsRepository,
    private val audioMetadataReader: AudioMetadataReader,
    private val preferencesStore: MusicPlayerPreferencesStore,
    private val settingsRepository: AppSettingsRepository,
    private val transportBridge: MusicServiceTransportBridge,
    private val equalizerController: AudioEqualizerController,
    private val onlineAiRecommender: OnlineMusicAiRecommender,
    private val streamingAudioHeaderFetcher: StreamingAudioHeaderFetcher
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val musicOfflineDir by lazy {
        File(context.filesDir, "music_offline").apply { mkdirs() }
    }

    private val controllerMutex = Mutex()
    private var controller: MediaController? = null
    private var loadJob: Job? = null
    private var retryJob: Job? = null
    private var positionTickerJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var prefetchJob: Job? = null
    private var nextTrackPrebufferJob: Job? = null
    private var recoveryJob: Job? = null
    private var streamHeaderJob: Job? = null
    private var streamBackfillJob: Job? = null
    private var activeUnpinnedTrackRef: Pair<String, Int?>? = null

    private var latestCloudTracks: List<CloudFileEntity> = emptyList()
    private var latestSession: PersistedMusicSession = PersistedMusicSession()
    private var lastStructuralSessionKey: Int? = null
    private var restoredColdStartApplied = false
    private var metadataRecoveryStarted = false
    private var shuffleOrder: List<Int> = emptyList()
    private var lastPersistedPositionTickMs: Long = 0L
    private var clearedUpcomingSnapshot: Pair<List<String>, Set<String>>? = null

    @Volatile
    private var desiredPlayWhenReady: Boolean = false
    @Volatile
    private var playRequestGeneration: Long = 0L
    @Volatile
    private var lastEndedGeneration: Long = -1L
    @Volatile
    private var isAutoAdvancing: Boolean = false
    private var consecutiveFailureCount: Int = 0
    private var lastPlayedTrackId: String? = null
    private var activePlaybackTrigger: PlaybackTrigger = PlaybackTrigger.MANUAL
    private var retryTrackId: String? = null
    private var retryAttemptCount: Int = 0

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val ctrl = controller
            val cur = _state.value
            val activeId = cur.activeMusicTrack?.id
            val ctrlItemId = ctrl?.currentMediaItem?.mediaId
            if (cur.isLoadingFile || ctrlItemId == null || (activeId != null && ctrlItemId != activeId)) {
                return
            }
            val pos = ctrl?.currentPosition?.coerceAtLeast(0L) ?: cur.positionMs
            val dur = ctrl?.duration?.takeIf { it > 0L } ?: cur.durationMs
            _state.update { current ->
                current.copy(
                    isPlaying = isPlaying,
                    positionMs = pos,
                    durationMs = dur
                )
            }
            if (isPlaying) {
                retryTrackId = null
                retryAttemptCount = 0
                startPositionTicker()
                scheduleNextTrackPrebuffer()
            } else {
                nextTrackPrebufferJob?.cancel()
                stopPositionTicker()
                if (ctrl != null && ctrl.playbackState != Player.STATE_BUFFERING && ctrl.playbackState != Player.STATE_IDLE) {
                    persistLastPositionAsync(activeId, pos, dur)
                }
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // Sync desired state only for external/system changes (e.g. audio focus loss, noisy disconnect, notification pause).
            if (!_state.value.isLoadingFile &&
                reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM
            ) {
                desiredPlayWhenReady = playWhenReady
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val ctrl = controller
            val cur = _state.value
            val activeId = cur.activeMusicTrack?.id
            val ctrlItemId = ctrl?.currentMediaItem?.mediaId
            if (activeId != null && ctrlItemId != null && ctrlItemId != activeId) {
                return
            }
            val isStaleLoading = cur.isLoadingFile && ctrlItemId == null
            val isBuffering = playbackState == Player.STATE_BUFFERING
            val livePos = if (!isStaleLoading && ctrlItemId != null) {
                ctrl?.currentPosition?.coerceAtLeast(0L) ?: cur.positionMs
            } else {
                cur.positionMs
            }
            val liveDur = if (!isStaleLoading && ctrlItemId != null) {
                ctrl?.duration?.takeIf { it > 0L } ?: cur.durationMs
            } else {
                cur.durationMs
            }
            _state.update { current ->
                current.copy(
                    isBuffering = isBuffering,
                    isLoadingFile = if (playbackState == Player.STATE_READY || playbackState == Player.STATE_ENDED) {
                        false
                    } else {
                        current.isLoadingFile
                    },
                    durationMs = liveDur,
                    positionMs = livePos
                )
            }
            if (isBuffering) {
                nextTrackPrebufferJob?.cancel()
            } else if (playbackState == Player.STATE_READY && ctrl?.isPlaying == true) {
                scheduleNextTrackPrebuffer()
            }
            if (playbackState == Player.STATE_ENDED) {
                val activeGen = playRequestGeneration
                if (activeId == null || ctrlItemId == null || ctrlItemId != activeId ||
                    cur.isLoadingFile || lastEndedGeneration == activeGen || isAutoAdvancing
                ) {
                    Log.d(
                        TAG,
                        "[req=$activeGen trigger=${activePlaybackTrigger.label}] Ignoring stale/duplicate STATE_ENDED " +
                            "active=$activeId ctrlItem=$ctrlItemId loading=${cur.isLoadingFile} endedGen=$lastEndedGeneration autoAdv=$isAutoAdvancing"
                    )
                    return
                }
                if (PlaybackGuard.isPrematureEnd(livePos, liveDur)) {
                    Log.w(
                        TAG,
                        "[req=$activeGen trigger=${activePlaybackTrigger.label}] Premature STATE_ENDED blocked " +
                            "track=$activeId pos=$livePos/$liveDur"
                    )
                    lastEndedGeneration = activeGen
                    handlePlaybackFailure(
                        activeTrack = cur.activeMusicTrack,
                        userMessage = "Stream ended early. Check connection and tap Retry.",
                        canRetry = desiredPlayWhenReady && retryAttemptCount == 0,
                        retryDelayMs = 900L,
                        shouldRefreshSource = true
                    )
                    return
                }
                lastEndedGeneration = activeGen
                isAutoAdvancing = true
                consecutiveFailureCount = 0
                _state.update { it.copy(consecutivePlaybackFailures = 0) }
                Log.i(
                    TAG,
                    "[req=$activeGen trigger=${activePlaybackTrigger.label}] Natural STATE_ENDED track=$activeId pos=$livePos/$liveDur"
                )
                handleTrackCompleted()
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (reason != Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) return
            val cur = _state.value
            val activeGen = playRequestGeneration
            if (cur.isLoadingFile || lastEndedGeneration == activeGen || isAutoAdvancing) return
            val activeId = cur.activeMusicTrack?.id ?: return
            if (mediaItem == null || mediaItem.mediaId != activeId) {
                val livePos = controller?.currentPosition?.coerceAtLeast(0L) ?: cur.positionMs
                val liveDur = controller?.duration?.takeIf { it > 0L } ?: cur.durationMs
                if (PlaybackGuard.isPrematureEnd(livePos, liveDur)) {
                    Log.w(
                        TAG,
                        "[req=$activeGen] Blocked premature AUTO transition active=$activeId next=${mediaItem?.mediaId} pos=$livePos/$liveDur"
                    )
                    return
                }
                lastEndedGeneration = activeGen
                isAutoAdvancing = true
                if (cur.repeatMode == RepeatMode.ONE) {
                    playMusicTrack(
                        trackId = activeId,
                        initialSeekMs = 0L,
                        fromNaturalCompletion = true,
                        explicitSkip = false,
                        trigger = PlaybackTrigger.AUTO_END
                    )
                } else {
                    handleTrackCompleted()
                }
            }
        }

        @OptIn(UnstableApi::class)
        override fun onPlayerError(error: PlaybackException) {
            val cur = _state.value
            val activeTrack = cur.activeMusicTrack
            val ctrlItemId = controller?.currentMediaItem?.mediaId
            if (activeTrack != null && ctrlItemId != null && ctrlItemId != activeTrack.id) {
                Log.d(TAG, "[req=$playRequestGeneration] Ignoring stale error for item=$ctrlItemId active=${activeTrack.id}")
                return
            }
            val httpStatus = extractHttpStatusCode(error)
            val attempt = if (activeTrack != null && retryTrackId == activeTrack.id) {
                retryAttemptCount
            } else {
                0
            }
            Log.e(
                TAG,
                "[req=$playRequestGeneration trigger=${activePlaybackTrigger.label}] Audio playback error " +
                    "track=${activeTrack?.id} mime=${activeTrack?.mimeType} code=${error.errorCodeName}(${error.errorCode}) " +
                    "httpStatus=$httpStatus attempt=$attempt failures=$consecutiveFailureCount " +
                    "cause=${error.cause?.javaClass?.simpleName}: ${error.cause?.message ?: error.message}",
                error
            )
            val decision = AudioPlaybackErrorHandler.classifyAttempt(
                errorCode = error.errorCode,
                httpStatusCode = httpStatus,
                formatLabel = activeTrack?.formatLabel,
                fallbackMessage = error.localizedMessage,
                retryAttempt = attempt,
                wantsPlayback = desiredPlayWhenReady
            )
            handlePlaybackFailure(
                activeTrack = activeTrack,
                userMessage = decision.userMessage,
                canRetry = decision.shouldRetryOnce,
                retryDelayMs = decision.retryDelayMs,
                shouldRefreshSource = decision.shouldRefreshSource,
                statusBanner = decision.statusBanner
            )
        }
    }

    private fun handlePlaybackFailure(
        activeTrack: MusicTrack?,
        userMessage: String,
        canRetry: Boolean,
        retryDelayMs: Long = 800L,
        shouldRefreshSource: Boolean = false,
        statusBanner: String? = null
    ) {
        val nextFailures = consecutiveFailureCount + 1
        consecutiveFailureCount = nextFailures
        val circuitTripped = PlaybackGuard.shouldTripCircuitBreaker(nextFailures)

        if (activeTrack != null && canRetry && !circuitTripped && desiredPlayWhenReady) {
            val prevAttempt = if (retryTrackId == activeTrack.id) retryAttemptCount else 0
            retryTrackId = activeTrack.id
            retryAttemptCount = prevAttempt + 1
            val retryPos = PlaybackGuard.sanitizeResumePosition(_state.value.positionMs, _state.value.durationMs)
            _state.update {
                it.copy(
                    isBuffering = true,
                    isLoadingFile = false,
                    errorMessage = null,
                    consecutivePlaybackFailures = nextFailures,
                    statusBanner = statusBanner ?: "Reconnecting audio stream..."
                )
            }
            nextTrackPrebufferJob?.cancel()
            retryJob?.cancel()
            val errorGen = playRequestGeneration
            retryJob = scope.launch {
                delay(retryDelayMs)
                if (!isActive || !desiredPlayWhenReady ||
                    playRequestGeneration != errorGen ||
                    _state.value.activeMusicTrack?.id != activeTrack.id
                ) {
                    return@launch
                }
                if (shouldRefreshSource && activeTrack.cloudFile != null) {
                    withContext(Dispatchers.IO) {
                        storageRepository.refreshLiveTdLibFileId(activeTrack.cloudFile.internalId)
                    }
                }
                if (isActive && desiredPlayWhenReady &&
                    playRequestGeneration == errorGen &&
                    _state.value.activeMusicTrack?.id == activeTrack.id
                ) {
                    playMusicTrack(
                        trackId = activeTrack.id,
                        initialSeekMs = retryPos,
                        fromNaturalCompletion = false,
                        explicitSkip = false,
                        fromErrorOrAuto = true,
                        trigger = PlaybackTrigger.RETRY
                    )
                }
            }
            return
        }

        // Never auto-skip on error: stop cleanly and surface an actionable message + Retry.
        nextTrackPrebufferJob?.cancel()
        retryJob?.cancel()
        retryJob = null
        desiredPlayWhenReady = false
        isAutoAdvancing = false
        stopPositionTicker()
        runCatching { controller?.stop() }
        val finalMsg = if (circuitTripped) {
            "Stopped after $nextFailures playback errors. $userMessage"
        } else {
            userMessage
        }
        Log.w(
            TAG,
            "[req=$playRequestGeneration] Stopping playback on error failures=$nextFailures circuitTripped=$circuitTripped msg=$finalMsg"
        )
        _state.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                isLoadingFile = false,
                consecutivePlaybackFailures = nextFailures,
                errorMessage = finalMsg
            )
        }
    }

    init {
        transportBridge.onSkipNext = { seekToNext() }
        transportBridge.onSkipPrevious = { seekToPrevious() }
        transportBridge.canSkipQueue = { _state.value.effectiveQueue.size > 1 }
        transportBridge.onAudioSessionIdChanged = { sessionId ->
            scope.launch {
                equalizerController.attachToSession(
                    sessionId = sessionId,
                    savedEnabled = latestSession.equalizerEnabled,
                    savedPreset = latestSession.equalizerPreset
                )
            }
        }
        transportBridge.onMediaMetadataChanged = { mediaId, title, artist, album, albumArtist ->
            scope.launch {
                val activeTrack = _state.value.activeMusicTrack ?: return@launch
                if (mediaId != null && mediaId != activeTrack.id) return@launch
                val updated = audioMetadataReader.mergeLiveMedia3Metadata(
                    track = activeTrack,
                    mediaTitle = title,
                    mediaArtist = artist,
                    mediaAlbum = album,
                    mediaAlbumArtist = albumArtist,
                    durationMs = _state.value.durationMs
                ) ?: return@launch
                applyEnrichedTrackMeta(activeTrack.id, updated)
            }
        }
        transportBridge.onAudioFormatChanged = { mediaId, bitrateBps, averageBitrateBps, sampleRateHz, channelCount, bitDepth ->
            scope.launch {
                val activeTrack = _state.value.activeMusicTrack ?: return@launch
                if (mediaId != null && mediaId != activeTrack.id) return@launch
                val updated = audioMetadataReader.mergeLiveMedia3Metadata(
                    track = activeTrack,
                    bitrateBps = bitrateBps,
                    averageBitrateBps = averageBitrateBps,
                    sampleRateHz = sampleRateHz,
                    channels = channelCount,
                    bitDepth = bitDepth,
                    durationMs = _state.value.durationMs
                ) ?: return@launch
                applyEnrichedTrackMeta(activeTrack.id, updated)
            }
        }
        val activeSessionId = transportBridge.currentAudioSessionId
        if (activeSessionId > 0) {
            scope.launch {
                equalizerController.attachToSession(
                    sessionId = activeSessionId,
                    savedEnabled = latestSession.equalizerEnabled,
                    savedPreset = latestSession.equalizerPreset
                )
            }
        }

        scope.launch {
            equalizerController.state.collect { eqState ->
                _state.update { it.copy(equalizerState = eqState) }
            }
        }

        scope.launch {
            settingsRepository.settingsFlow.collect { appSettings ->
                val targetBytes = appSettings.maxCacheSizeMb.toLong().coerceIn(64L, 512L) * 1024L * 1024L
                transportBridge.audioCacheLimitBytes = targetBytes
            }
        }

        scope.launch {
            audioMetadataReader.observeAllCachedMetadata()
                .distinctUntilChanged()
                .collect { cachedRoomMap ->
                    var mapChanged = false
                    _state.update { current ->
                        val merged = current.trackMetadataMap.toMutableMap()
                        for ((id, incoming) in cachedRoomMap) {
                            val existing = merged[id]
                            val next = mergeAudioTrackMeta(existing, incoming)
                            if (existing != next) {
                                merged[id] = next
                                mapChanged = true
                            }
                        }
                        if (!mapChanged) return@update current
                        val updatedActiveMeta = current.activeMusicTrack?.id?.let { merged[it] } ?: current.activeMeta
                        current.copy(
                            trackMetadataMap = merged,
                            activeMeta = updatedActiveMeta
                        )
                    }
                    if (mapChanged) {
                        rebuildLibraryAndState(applyColdStartRestore = false)
                    }
                }
        }

        scope.launch {
            preferencesStore.sessionFlow.collect { session ->
                latestSession = session
                val structuralKey = computeStructuralSessionKey(session)
                if (structuralKey != lastStructuralSessionKey || !restoredColdStartApplied) {
                    lastStructuralSessionKey = structuralKey
                    rebuildLibraryAndState(applyColdStartRestore = !restoredColdStartApplied)
                }
                if (!metadataRecoveryStarted &&
                    session.metadataRecoveryVersion < AudioMetadataReader.CURRENT_RECOVERY_VERSION &&
                    (session.localTracks.isNotEmpty() || latestCloudTracks.isNotEmpty())
                ) {
                    triggerOneTimeMetadataRecovery(session.localTracks, latestCloudTracks)
                }
            }
        }
    }

    private fun triggerOneTimeMetadataRecovery(
        localTracks: List<PersistedLocalTrack>,
        cloudTracks: List<CloudFileEntity>
    ) {
        if (metadataRecoveryStarted) return
        metadataRecoveryStarted = true
        recoveryJob?.cancel()
        recoveryJob = scope.launch(Dispatchers.IO) {
            val recoveredMap = LinkedHashMap<String, AudioTrackMeta>()
            for (local in localTracks) {
                if (!isActive) return@launch
                val offlineFile = local.offlineFilePath?.takeIf { it.isNotBlank() }?.let(::File)
                    ?.takeIf { it.exists() && it.length() > 0L }
                val meta = when {
                    offlineFile != null -> audioMetadataReader.readMetadataFromFile(
                        trackId = local.id,
                        file = offlineFile,
                        displayFilename = local.displayFilename,
                        fallbackDurationMs = local.durationMs,
                        forceVerify = true
                    )
                    else -> {
                        val parsedUri = runCatching { Uri.parse(local.uriString) }.getOrNull()
                        if (parsedUri != null) {
                            audioMetadataReader.readMetadataFromUri(
                                trackId = local.id,
                                uri = parsedUri,
                                displayFilename = local.displayFilename,
                                fallbackDurationMs = local.durationMs,
                                forceVerify = true
                            )
                        } else null
                    }
                }
                if (meta != null) {
                    recoveredMap[local.id] = meta
                }
            }
            for (cloud in cloudTracks) {
                if (!isActive) return@launch
                val meta = audioMetadataReader.readMetadata(cloud, forceVerify = true)
                recoveredMap[cloud.internalId] = meta
            }
            if (recoveredMap.isNotEmpty()) {
                _state.update { current ->
                    current.copy(trackMetadataMap = current.trackMetadataMap + recoveredMap)
                }
                preferencesStore.updateSession { s ->
                    s.copy(
                        localTracks = s.localTracks.map { local ->
                            val meta = recoveredMap[local.id] ?: return@map local
                            local.copy(
                                title = meta.title.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) } ?: local.title,
                                artist = meta.artist ?: local.artist,
                                albumArtist = meta.albumArtist ?: local.albumArtist,
                                album = meta.album ?: local.album,
                                trackNumber = meta.trackNumber ?: local.trackNumber,
                                discNumber = meta.discNumber ?: local.discNumber,
                                year = meta.year ?: local.year,
                                genre = meta.genre ?: local.genre,
                                durationMs = meta.durationMs.takeIf { it > 0L } ?: local.durationMs,
                                artworkPath = meta.artworkPath ?: local.artworkPath
                            )
                        },
                        metadataRecoveryVersion = AudioMetadataReader.CURRENT_RECOVERY_VERSION
                    )
                }
                withContext(Dispatchers.Main.immediate) {
                    rebuildLibraryAndState(applyColdStartRestore = false)
                }
            } else {
                preferencesStore.updateSession { s ->
                    s.copy(metadataRecoveryVersion = AudioMetadataReader.CURRENT_RECOVERY_VERSION)
                }
            }
        }
    }

    private fun computeStructuralSessionKey(session: PersistedMusicSession): Int {
        var result = session.localTracks.hashCode()
        result = 31 * result + session.queueOrder.hashCode()
        result = 31 * result + session.excludedCloudIds.hashCode()
        result = 31 * result + session.shuffleEnabled.hashCode()
        result = 31 * result + session.repeatMode.hashCode()
        result = 31 * result + session.playbackSpeed.hashCode()
        result = 31 * result + session.sortMode.hashCode()
        result = 31 * result + session.favoritesOnlyFilter.hashCode()
        result = 31 * result + session.aiOnlineModeEnabled.hashCode()
        result = 31 * result + session.recentAiPickIds.hashCode()
        result = 31 * result + session.trackStats.hashCode()
        return result
    }

    fun syncCloudAudioTracks(cloudAudioFiles: List<CloudFileEntity>) {
        latestCloudTracks = cloudAudioFiles
        rebuildLibraryAndState(applyColdStartRestore = !restoredColdStartApplied)
        if (!metadataRecoveryStarted &&
            latestSession.metadataRecoveryVersion < AudioMetadataReader.CURRENT_RECOVERY_VERSION &&
            cloudAudioFiles.isNotEmpty()
        ) {
            triggerOneTimeMetadataRecovery(latestSession.localTracks, cloudAudioFiles)
        }
    }

    private fun rebuildLibraryAndState(applyColdStartRestore: Boolean) {
        val currentState = _state.value
        val session = latestSession

        val mergedQueue = MusicQueueEngine.mergeAndOrderTracks(
            cloudTracks = latestCloudTracks,
            localTracks = session.localTracks,
            excludedCloudIds = session.excludedCloudIds,
            queueOrder = session.queueOrder,
            metadataMap = currentState.trackMetadataMap,
            offlineSavingIds = currentState.offlineSavingIds,
            trackStats = session.trackStats
        )

        val currentActiveId = currentState.activeMusicTrack?.id
        val resolvedActiveTrack: MusicTrack?
        val resolvedIndex: Int
        var resolvedPosition = currentState.positionMs
        var resolvedDuration = currentState.durationMs

        if (currentActiveId != null) {
            val idx = mergedQueue.indexOfFirst { it.id == currentActiveId }
            val isExplicitlyExcluded = currentActiveId in session.excludedCloudIds
            val isBoundToController = controller?.currentMediaItem?.mediaId == currentActiveId
            val awaitingInitialCloudSync = !currentActiveId.startsWith("local_") && latestCloudTracks.isEmpty()
            if (idx >= 0) {
                resolvedActiveTrack = mergedQueue[idx]
                resolvedIndex = idx
                if (resolvedDuration <= 0L && resolvedActiveTrack.durationMs > 0L) {
                    resolvedDuration = resolvedActiveTrack.durationMs
                }
            } else if (!isExplicitlyExcluded && (currentState.isPlaying || currentState.isLoadingFile || currentState.isBuffering || currentActiveId.startsWith("video_bg_") || isBoundToController || awaitingInitialCloudSync)) {
                // Never clobber an active/paused loaded track due to a transient sync emission.
                resolvedActiveTrack = currentState.activeMusicTrack
                resolvedIndex = -1
            } else {
                resolvedActiveTrack = mergedQueue.firstOrNull()
                resolvedIndex = if (resolvedActiveTrack != null) 0 else -1
                resolvedPosition = 0L
                resolvedDuration = resolvedActiveTrack?.durationMs ?: 0L
            }
        } else if (applyColdStartRestore && mergedQueue.isNotEmpty()) {
            restoredColdStartApplied = true
            val restoredIdx = session.lastTrackId?.let { lastId ->
                mergedQueue.indexOfFirst { it.id == lastId }
            }?.takeIf { it >= 0 } ?: 0
            resolvedActiveTrack = mergedQueue[restoredIdx]
            resolvedIndex = restoredIdx
            resolvedDuration = resolvedActiveTrack.durationMs
            val targetPos = if (session.lastTrackId == resolvedActiveTrack.id) session.lastPositionMs else 0L
            val sanitizedPos = PlaybackGuard.sanitizeResumePosition(targetPos, resolvedDuration)
            resolvedPosition = if (resolvedDuration > 0L) sanitizedPos.coerceIn(0L, resolvedDuration) else sanitizedPos
        } else {
            resolvedActiveTrack = mergedQueue.firstOrNull()
            resolvedIndex = if (resolvedActiveTrack != null) 0 else -1
            if (resolvedActiveTrack != null && resolvedDuration <= 0L) {
                resolvedDuration = resolvedActiveTrack.durationMs
            }
        }

        val resolvedMeta = resolvedActiveTrack?.let { track ->
            currentState.trackMetadataMap[track.id] ?: AudioTrackMeta(
                internalId = track.id,
                title = track.title,
                artist = track.artist,
                album = track.album,
                durationMs = resolvedDuration.takeIf { it > 0L } ?: track.durationMs,
                artworkPath = track.artworkPath
            )
        }

        if (session.shuffleEnabled && (shuffleOrder.size != mergedQueue.size)) {
            shuffleOrder = MusicQueueEngine.buildShuffleOrder(mergedQueue.size, resolvedIndex)
        }

        _state.update { st ->
            st.copy(
                activeTrack = resolvedActiveTrack?.cloudFile,
                activeMusicTrack = resolvedActiveTrack,
                queue = mergedQueue.mapNotNull { it.cloudFile },
                musicQueue = mergedQueue,
                activeIndex = resolvedIndex,
                positionMs = resolvedPosition,
                durationMs = resolvedDuration,
                activeMeta = resolvedMeta ?: st.activeMeta,
                shuffleEnabled = session.shuffleEnabled,
                repeatMode = session.repeatMode,
                playbackSpeed = MusicQueueEngine.clampPlaybackSpeed(session.playbackSpeed),
                sortMode = session.sortMode,
                favoritesOnlyFilter = session.favoritesOnlyFilter,
                aiOnlineModeEnabled = session.aiOnlineModeEnabled,
                recentAiPickIds = session.recentAiPickIds,
                aiPickReason = st.aiPickReason ?: session.lastAiPickReason,
                playlists = session.playlists
            )
        }
    }

    fun prefetchMetadataForTracks(tracks: List<CloudFileEntity>, forceRefresh: Boolean = false) {
        if (tracks.isEmpty()) return
        prefetchJob?.cancel()
        prefetchJob = scope.launch(Dispatchers.IO) {
            val initialMap = tracks.associate { track ->
                track.internalId to audioMetadataReader.getCachedOrFallback(track)
            }
            _state.update { current ->
                val merged = current.trackMetadataMap.toMutableMap()
                for ((id, candidate) in initialMap) {
                    val existing = merged[id]
                    val next = mergeAudioTrackMeta(existing, candidate)
                    if (existing != next) {
                        merged[id] = next
                    }
                }
                current.copy(trackMetadataMap = merged)
            }

            // Batch updates smoothly: emit the first viewport-sized batch (40 tracks) immediately
            // so Music feels instant on first install, then chunk remaining tracks in batches of 40
            // to prevent recomposition storms on 1,000+ track libraries.
            val pendingBatch = LinkedHashMap<String, AudioTrackMeta>()
            var lastFlushMs = System.currentTimeMillis()
            var flushedCount = 0
            fun flushBatch() {
                if (pendingBatch.isEmpty()) return
                val snapshot = LinkedHashMap(pendingBatch)
                pendingBatch.clear()
                flushedCount += snapshot.size
                lastFlushMs = System.currentTimeMillis()
                _state.update { current ->
                    val updatedMap = current.trackMetadataMap.toMutableMap()
                    var updatedActiveMeta = current.activeMeta
                    for ((id, meta) in snapshot) {
                        val existing = updatedMap[id]
                        val mergedMeta = mergeAudioTrackMeta(existing, meta)
                        updatedMap[id] = mergedMeta
                        if (current.activeMusicTrack?.id == id) {
                            updatedActiveMeta = mergedMeta
                        }
                    }
                    current.copy(
                        trackMetadataMap = updatedMap,
                        activeMeta = updatedActiveMeta
                    )
                }
            }

            for (track in tracks) {
                if (!isActive) break
                val meta = audioMetadataReader.readMetadata(track, forceVerify = forceRefresh)
                pendingBatch[track.internalId] = meta
                val now = System.currentTimeMillis()
                val batchTarget = 40
                val flushIntervalMs = if (flushedCount == 0) 150L else 250L
                if (pendingBatch.size >= batchTarget || now - lastFlushMs >= flushIntervalMs) {
                    flushBatch()
                }
            }
            flushBatch()
            withContext(Dispatchers.Main.immediate) {
                rebuildLibraryAndState(applyColdStartRestore = false)
            }
        }
        launchBackgroundStreamMetadataBackfill(tracks = tracks, forceRefresh = forceRefresh)
    }

    private fun launchBackgroundStreamMetadataBackfill(
        tracks: List<CloudFileEntity>,
        forceRefresh: Boolean
    ) {
        if (tracks.isEmpty()) return
        streamBackfillJob?.cancel()
        streamBackfillJob = scope.launch(Dispatchers.IO) {
            if (!forceRefresh) {
                // Defer remote tag backfill slightly so first-install UI & playback startup stay snappy.
                delay(450L)
            }
            val candidates = tracks.filter { track ->
                !track.isDeleted &&
                    track.isAudio &&
                    !track.isClientEncrypted &&
                    track.localCachedPath.isNullOrBlank() &&
                    (track.telegramFileId != null || !track.telegramRemoteFileId.isNullOrBlank() || track.telegramMessageId > 0L) &&
                    audioMetadataReader.isStreamHeaderBackfillNeededAsync(track, forceRefresh = forceRefresh)
            }.sortedBy { track ->
                val meta = _state.value.trackMetadataMap[track.internalId]
                val unresolvedTitleOrArtist = meta == null ||
                    meta.title.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true) ||
                    AudioMetadataNormalizer.isInternalOrTechnicalCode(meta.title) ||
                    meta.artist.isNullOrBlank()
                val fmt = MusicQueueEngine.inferAudioFormatLabel(track.originalFilename, track.mimeType)
                when {
                    unresolvedTitleOrArtist && fmt == "WAV" -> 0
                    unresolvedTitleOrArtist -> 1
                    fmt in setOf("WAV", "FLAC", "M4A", "MP3") -> 2
                    else -> 3
                }
            }
            if (candidates.isEmpty()) return@launch

            val semaphore = Semaphore(2)
            coroutineScope {
                candidates.map { track ->
                    async {
                        semaphore.withPermit {
                            if (!isActive) return@withPermit
                            // Prioritize playback bandwidth over background tag scans: pause/defer while loading/buffering
                            while (_state.value.isLoadingFile || _state.value.isBuffering) {
                                delay(500L)
                                if (!isActive) return@withPermit
                            }
                            try {
                                val fileId = track.telegramFileId
                                    ?: storageRepository.refreshLiveTdLibFileId(track.internalId)?.first
                                    ?: return@withPermit
                                val streamUri = TdLibVideoDataSource.buildCloudStreamUri(
                                    fileId = fileId,
                                    internalId = track.internalId,
                                    fileSize = track.fileSize
                                )
                                streamingAudioHeaderFetcher.fetchAndCacheHeaderMetadata(
                                    cloudFile = track,
                                    streamUri = streamUri,
                                    forceRefresh = forceRefresh
                                )
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (_: Throwable) {
                                // Best-effort background enrichment; never crash library sync.
                            }
                        }
                    }
                }.awaitAll()
            }
        }
    }

    private fun extractionStatusRank(status: String?): Int = when (status) {
        AudioMetadataExtractionStatus.VERIFIED_EMBEDDED.name -> 5
        AudioMetadataExtractionStatus.VERIFIED_MEDIASTORE.name -> 4
        AudioMetadataExtractionStatus.VERIFIED_CACHED.name -> 3
        AudioMetadataExtractionStatus.FALLBACK_FILENAME.name -> 2
        AudioMetadataExtractionStatus.ERROR.name -> 1
        else -> 0
    }

    private fun mergeAudioTrackMeta(existing: AudioTrackMeta?, incoming: AudioTrackMeta): AudioTrackMeta {
        if (existing == null) return incoming
        val incomingRank = extractionStatusRank(incoming.extractionStatus)
        val existingRank = extractionStatusRank(existing.extractionStatus)
        val preferIncomingText = incomingRank > existingRank ||
            (incomingRank == existingRank && incoming.lastVerifiedMs >= existing.lastVerifiedMs)

        val incomingCleanTitle = incoming.title.takeUnless {
            it.isBlank() ||
                AudioMetadataNormalizer.isInternalOrTechnicalCode(it) ||
                it.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true)
        }
        val existingCleanTitle = existing.title.takeUnless {
            it.isBlank() ||
                AudioMetadataNormalizer.isInternalOrTechnicalCode(it) ||
                it.equals(AudioMetadataNormalizer.DEFAULT_TRACK_TITLE, ignoreCase = true)
        }
        val mergedTitle = if (preferIncomingText) {
            incomingCleanTitle ?: existingCleanTitle ?: incoming.title
        } else {
            existingCleanTitle ?: incomingCleanTitle ?: existing.title
        }

        val mergedArtist = if (preferIncomingText) {
            incoming.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: existing.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        } else {
            existing.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: incoming.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        }
        val mergedAlbumArtist = if (preferIncomingText) {
            incoming.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: existing.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        } else {
            existing.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                ?: incoming.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
        }
        val mergedAlbum = if (preferIncomingText) {
            incoming.album?.takeIf { it.isNotBlank() } ?: existing.album
        } else {
            existing.album?.takeIf { it.isNotBlank() } ?: incoming.album
        }
        val mergedArtPath = when {
            incoming.hasHighResArt && !incoming.artworkPath.isNullOrBlank() -> incoming.artworkPath
            existing.hasHighResArt && !existing.artworkPath.isNullOrBlank() -> existing.artworkPath
            !incoming.artworkPath.isNullOrBlank() -> incoming.artworkPath
            else -> existing.artworkPath
        }
        val mergedBitrate = when {
            incoming.bitrateKbps > 0 && !incoming.isBitrateEstimated -> incoming.bitrateKbps to false
            existing.bitrateKbps > 0 && !existing.isBitrateEstimated -> existing.bitrateKbps to false
            incoming.bitrateKbps > 0 -> incoming.bitrateKbps to incoming.isBitrateEstimated
            else -> existing.bitrateKbps to existing.isBitrateEstimated
        }
        val chosenStatus = if (incomingRank >= existingRank) incoming.extractionStatus else existing.extractionStatus

        return incoming.copy(
            title = mergedTitle,
            artist = mergedArtist,
            albumArtist = mergedAlbumArtist,
            album = mergedAlbum,
            trackNumber = incoming.trackNumber ?: existing.trackNumber,
            discNumber = incoming.discNumber ?: existing.discNumber,
            year = incoming.year ?: existing.year,
            genre = incoming.genre ?: existing.genre,
            durationMs = if (incoming.durationMs > 0L) incoming.durationMs else existing.durationMs,
            artworkPath = mergedArtPath,
            sampleRateHz = if (incoming.sampleRateHz > 0) incoming.sampleRateHz else existing.sampleRateHz,
            bitDepth = if (incoming.bitDepth > 0) incoming.bitDepth else existing.bitDepth,
            channels = if (incoming.channels > 0) incoming.channels else existing.channels,
            bitrateKbps = mergedBitrate.first,
            isBitrateEstimated = mergedBitrate.second,
            hasHighResArt = incoming.hasHighResArt || existing.hasHighResArt,
            extractionStatus = chosenStatus,
            lastVerifiedMs = maxOf(incoming.lastVerifiedMs, existing.lastVerifiedMs)
        )
    }

    fun playTrack(track: CloudFileEntity, queue: List<CloudFileEntity> = listOf(track)) {
        val requestGeneration = ++playRequestGeneration
        scope.launch {
            val incomingIds = queue.map { it.internalId }
            val currentSession = preferencesStore.getSnapshot()
            if (track.internalId in currentSession.excludedCloudIds || currentSession.queueOrder.isEmpty()) {
                preferencesStore.updateSession { s ->
                    val cleanedExcluded = s.excludedCloudIds - track.internalId
                    val mergedOrder = (s.queueOrder + incomingIds + track.internalId).distinct()
                    s.copy(
                        excludedCloudIds = cleanedExcluded,
                        queueOrder = mergedOrder
                    )
                }
            }
            if (playRequestGeneration != requestGeneration) return@launch
            if (latestCloudTracks.none { it.internalId == track.internalId }) {
                latestCloudTracks = (listOf(track) + latestCloudTracks).distinctBy { it.internalId }
                rebuildLibraryAndState(applyColdStartRestore = false)
            }
            playMusicTrack(track.internalId, initialSeekMs = 0L)
        }
    }

    fun playMusicTrack(
        trackId: String,
        initialSeekMs: Long = 0L,
        fromNaturalCompletion: Boolean = false,
        explicitSkip: Boolean = false,
        fromErrorOrAuto: Boolean = false,
        trigger: PlaybackTrigger = PlaybackTrigger.MANUAL
    ) {
        restoredColdStartApplied = true
        val prevState = _state.value
        val previousTrack = prevState.activeMusicTrack
        if (previousTrack != null && previousTrack.id != trackId) {
            recordTrackListenOutcomeInternal(
                track = previousTrack,
                positionMs = prevState.positionMs,
                durationMs = prevState.durationMs.takeIf { it > 0L } ?: previousTrack.durationMs,
                fromNaturalCompletion = fromNaturalCompletion,
                explicitSkip = explicitSkip,
                fromErrorOrAuto = fromErrorOrAuto
            )
        }

        val track = prevState.musicQueue.find { it.id == trackId } ?: return
        val targetIndex = prevState.musicQueue.indexOfFirst { it.id == trackId }.coerceAtLeast(0)

        if (prevState.shuffleEnabled && (shuffleOrder.size != prevState.musicQueue.size || targetIndex !in shuffleOrder)) {
            shuffleOrder = MusicQueueEngine.buildShuffleOrder(prevState.musicQueue.size, targetIndex)
        }

        val isReplay = lastPlayedTrackId == track.id && trigger != PlaybackTrigger.RETRY
        val isManualSelect = trigger == PlaybackTrigger.MANUAL
        lastPlayedTrackId = track.id
        if (trigger != PlaybackTrigger.RETRY) {
            recordTrackPlayStartInternal(
                trackId = track.id,
                isManualSelect = isManualSelect,
                isReplay = isReplay
            )
        }

        val generation = ++playRequestGeneration
        lastEndedGeneration = -1L
        isAutoAdvancing = false
        activePlaybackTrigger = trigger
        desiredPlayWhenReady = true
        if (trigger in setOf(PlaybackTrigger.NEXT, PlaybackTrigger.PREV, PlaybackTrigger.MANUAL, PlaybackTrigger.AI_PICK, PlaybackTrigger.RETRY)) {
            consecutiveFailureCount = 0
        }
        if (retryTrackId != track.id) {
            retryTrackId = null
            retryAttemptCount = 0
        }
        nextTrackPrebufferJob?.cancel()
        nextTrackPrebufferJob = null
        retryJob?.cancel()
        retryJob = null
        streamHeaderJob?.cancel()
        streamHeaderJob = null
        loadJob?.cancel()
        stopPositionTicker()
        val prevUnpinned = activeUnpinnedTrackRef?.takeIf { it.first != track.id }
        if (prevUnpinned != null) {
            activeUnpinnedTrackRef = null
            scope.launch(Dispatchers.IO) {
                storageRepository.releaseTemporaryViewCache(
                    internalId = prevUnpinned.first,
                    explicitTdLibFileId = prevUnpinned.second,
                    skipIfActiveAudio = false
                )
            }
        }
        storageRepository.setActiveAudioStreamId(track.cloudFile?.internalId)

        val fallbackMeta = _state.value.trackMetadataMap[track.id] ?: AudioTrackMeta(
            internalId = track.id,
            title = track.displayTitle,
            artist = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            artworkPath = track.artworkPath,
            sampleRateHz = track.sampleRateHz,
            bitDepth = track.bitDepth,
            channels = track.channels,
            bitrateKbps = track.bitrateKbps
        )
        val targetDurationMs = fallbackMeta.durationMs.takeIf { d -> d > 0L } ?: track.durationMs
        val sanitizedSeekMs = PlaybackGuard.sanitizeResumePosition(initialSeekMs, targetDurationMs)
        Log.i(
            TAG,
            "[req=$generation trigger=${trigger.label}] Load track=${track.id} pos=$sanitizedSeekMs/$targetDurationMs"
        )

        _state.update {
            it.copy(
                activeTrack = track.cloudFile,
                activeMusicTrack = track,
                activeIndex = targetIndex,
                isLoadingFile = true,
                isBuffering = false,
                isPlaying = false,
                positionMs = sanitizedSeekMs,
                durationMs = targetDurationMs,
                activeMeta = fallbackMeta,
                errorMessage = null,
                consecutivePlaybackFailures = consecutiveFailureCount
            )
        }
        persistLastPositionAsync(track.id, sanitizedSeekMs, targetDurationMs)

        loadJob = scope.launch {
            fun isStillCurrentTarget(): Boolean {
                val active = _state.value.activeMusicTrack ?: return false
                return isActive && playRequestGeneration == generation && active.id == track.id
            }

            try {
                val controllerDeferred = async { ensureConnectedController() }
                val resolvedSource = withContext(Dispatchers.IO) {
                    resolvePlayableSource(track)
                }
                if (!isStillCurrentTarget()) {
                    return@launch
                }

                when (resolvedSource) {
                    is ResolvedAudioSource.Error -> {
                        desiredPlayWhenReady = false
                        storageRepository.setActiveAudioStreamId(null)
                        _state.update {
                            it.copy(
                                isLoadingFile = false,
                                isPlaying = false,
                                errorMessage = resolvedSource.message
                            )
                        }
                        return@launch
                    }
                    is ResolvedAudioSource.Ready -> {
                        val meta = resolvedSource.meta
                        val artworkDeferred = async(Dispatchers.IO) {
                            audioMetadataReader.extractNotificationArtworkBytes(meta.artworkPath)
                        }
                        val mediaController = controllerDeferred.await()
                        val artworkBytes = artworkDeferred.await()
                        if (!isStillCurrentTarget()) return@launch

                        val isCloudStream = resolvedSource.uri.scheme == "televault-stream"
                        transportBridge.onWakeModeChanged?.invoke(isCloudStream)

                        val cleanTitle = AudioMetadataNormalizer.cleanDisplayTitle(meta.title, track.filename)
                        val cleanArtist = AudioMetadataNormalizer.displayArtistOrDefault(
                            meta.artist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                ?: meta.albumArtist?.takeUnless { AudioMetadataNormalizer.isInternalOrTechnicalCode(it) }
                                ?: track.artist
                        )
                        val metaBuilder = MediaMetadata.Builder()
                            .setTitle(cleanTitle)
                            .setDisplayTitle(cleanTitle)
                            .setArtist(cleanArtist)
                            .setSubtitle(cleanArtist)
                        meta.album?.takeIf { it.isNotBlank() }?.let { metaBuilder.setAlbumTitle(it) }
                        meta.albumArtist?.takeIf { it.isNotBlank() }?.let { metaBuilder.setAlbumArtist(it) }
                        meta.trackNumber?.takeIf { it > 0 }?.let { metaBuilder.setTrackNumber(it) }
                        meta.discNumber?.takeIf { it > 0 }?.let { metaBuilder.setDiscNumber(it) }
                        meta.year?.takeIf { it in 1900..2100 }?.let { metaBuilder.setReleaseYear(it) }
                        meta.genre?.takeIf { it.isNotBlank() }?.let { metaBuilder.setGenre(it) }
                        if (artworkBytes != null) {
                            metaBuilder.setArtworkData(artworkBytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                        }

                        val effectiveMime = resolvedSource.mimeType.takeUnless {
                            it.isBlank() || it == "audio/*" || it.equals("application/octet-stream", ignoreCase = true)
                        }
                        val mediaItemBuilder = MediaItem.Builder()
                            .setMediaId(track.id)
                            .setUri(resolvedSource.uri)
                            .setMediaMetadata(metaBuilder.build())
                        if (effectiveMime != null) {
                            mediaItemBuilder.setMimeType(effectiveMime)
                        }
                        val mediaItem = mediaItemBuilder.build()

                        val currentSpeed = _state.value.playbackSpeed
                        // Use exact PlaybackParameters.DEFAULT at 1.0x so ExoPlayer avoids unnecessary resampling.
                        mediaController.playbackParameters = if (currentSpeed == 1.0f) {
                            PlaybackParameters.DEFAULT
                        } else {
                            PlaybackParameters(currentSpeed)
                        }
                        val shouldStartPlaying = desiredPlayWhenReady
                        // Stop the previous item synchronously before swapping sources so no stale
                        // callbacks/buffers leak into the new track; keep only the single active
                        // item in ExoPlayer so un-refreshed cloud stream URLs can never auto-cascade.
                        runCatching { mediaController.stop() }
                        mediaController.setMediaItem(mediaItem, sanitizedSeekMs)
                        mediaController.playWhenReady = shouldStartPlaying
                        mediaController.prepare()
                        if (shouldStartPlaying) {
                            mediaController.play()
                        } else {
                            mediaController.pause()
                        }

                        _state.update { current ->
                            if (current.activeMusicTrack?.id != track.id) return@update current
                            val normalizedMeta = meta.copy(
                                title = cleanTitle,
                                artist = AudioMetadataNormalizer.cleanDisplayArtist(
                                    meta.artist ?: meta.albumArtist,
                                    track.filename
                                )
                            )
                            val updatedMetaMap = current.trackMetadataMap + (track.id to normalizedMeta)
                            val ctrlDur = if (mediaController.currentMediaItem?.mediaId == track.id) {
                                mediaController.duration.takeIf { d -> d > 0L }
                            } else null
                            current.copy(
                                isLoadingFile = false,
                                activeMeta = normalizedMeta,
                                durationMs = ctrlDur ?: normalizedMeta.durationMs.takeIf { d -> d > 0L } ?: current.durationMs,
                                positionMs = sanitizedSeekMs,
                                trackMetadataMap = updatedMetaMap,
                                errorMessage = null
                            )
                        }
                        // Re-sync play/pause if the user toggled rapidly right before isLoadingFile cleared.
                        val finalDesired = desiredPlayWhenReady
                        if (mediaController.playWhenReady != finalDesired) {
                            if (finalDesired) mediaController.play() else mediaController.pause()
                        }
                        if (track.cloudFile == null && (meta.durationMs > 0L || meta.artworkPath != null)) {
                            updatePersistedLocalMeta(track.id, meta)
                        }
                        if (isCloudStream && track.cloudFile != null) {
                            launchStreamHeaderEnrichment(
                                track = track,
                                streamUri = resolvedSource.uri,
                                generation = generation
                            )
                        }
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (!isStillCurrentTarget()) return@launch
                storageRepository.setActiveAudioStreamId(null)
                _state.update {
                    it.copy(
                        isLoadingFile = false,
                        isBuffering = false,
                        isPlaying = false,
                        errorMessage = t.localizedMessage ?: "Audio playback failed"
                    )
                }
            }
        }
    }

    private fun launchStreamHeaderEnrichment(
        track: MusicTrack,
        streamUri: Uri,
        generation: Long
    ) {
        val cloudFile = track.cloudFile ?: return
        streamHeaderJob?.cancel()
        streamHeaderJob = scope.launch(Dispatchers.IO) {
            val enriched = streamingAudioHeaderFetcher.fetchAndCacheHeaderMetadata(
                cloudFile = cloudFile,
                streamUri = streamUri
            ) ?: return@launch
            if (!isActive || playRequestGeneration != generation) return@launch
            withContext(Dispatchers.Main.immediate) {
                if (playRequestGeneration == generation) {
                    applyEnrichedTrackMeta(track.id, enriched)
                }
            }
        }
    }

    private fun applyEnrichedTrackMeta(trackId: String, updated: AudioTrackMeta) {
        _state.update { current ->
            val prevMeta = current.trackMetadataMap[trackId]
            val mergedMeta = mergeAudioTrackMeta(prevMeta, updated)
            val nextMetaMap = current.trackMetadataMap + (trackId to mergedMeta)
            val nextQueue = current.musicQueue.map { item ->
                if (item.id == trackId) {
                    item.copy(
                        title = mergedMeta.title,
                        artist = mergedMeta.artist,
                        albumArtist = mergedMeta.albumArtist ?: item.albumArtist,
                        album = mergedMeta.album ?: item.album,
                        durationMs = mergedMeta.durationMs.takeIf { it > 0L } ?: item.durationMs,
                        artworkPath = mergedMeta.artworkPath ?: item.artworkPath,
                        sampleRateHz = mergedMeta.sampleRateHz.takeIf { it > 0 } ?: item.sampleRateHz,
                        bitDepth = mergedMeta.bitDepth.takeIf { it > 0 } ?: item.bitDepth,
                        bitrateKbps = mergedMeta.bitrateKbps.takeIf { it > 0 } ?: item.bitrateKbps,
                        isBitrateEstimated = if (mergedMeta.bitrateKbps > 0) mergedMeta.isBitrateEstimated else item.isBitrateEstimated,
                        hasHighResArt = mergedMeta.hasHighResArt || item.hasHighResArt,
                        channels = mergedMeta.channels.takeIf { it > 0 } ?: item.channels,
                        extractionStatus = mergedMeta.extractionStatus ?: item.extractionStatus,
                        lastVerifiedMs = mergedMeta.lastVerifiedMs
                    )
                } else {
                    item
                }
            }
            val isActiveTrack = current.activeMusicTrack?.id == trackId
            val nextActiveTrack = if (isActiveTrack) {
                nextQueue.firstOrNull { it.id == trackId } ?: current.activeMusicTrack
            } else {
                current.activeMusicTrack
            }
            current.copy(
                activeMeta = if (isActiveTrack) mergedMeta else current.activeMeta,
                activeMusicTrack = nextActiveTrack,
                durationMs = if (isActiveTrack && mergedMeta.durationMs > 0L && current.durationMs <= 0L) {
                    mergedMeta.durationMs
                } else {
                    current.durationMs
                },
                trackMetadataMap = nextMetaMap,
                musicQueue = nextQueue
            )
        }
    }

    private sealed interface ResolvedAudioSource {
        data class Ready(val uri: Uri, val meta: AudioTrackMeta, val mimeType: String) : ResolvedAudioSource
        data class Error(val message: String) : ResolvedAudioSource
    }

    private suspend fun resolvePlayableSource(track: MusicTrack): ResolvedAudioSource {
        val offlineFile = track.offlineFilePath?.takeIf { it.isNotBlank() }?.let(::File)
        if (offlineFile != null) {
            if (offlineFile.exists() && offlineFile.length() > 0L) {
                val meta = if (track.cloudFile != null) {
                    audioMetadataReader.readMetadata(track.cloudFile, offlineFile)
                } else {
                    audioMetadataReader.readMetadataFromFile(track.id, offlineFile, track.filename, track.durationMs)
                }
                val resolvedMime = sniffAudioMimeFromFile(offlineFile, track.mimeType, track.filename)
                return ResolvedAudioSource.Ready(Uri.fromFile(offlineFile), meta, resolvedMime)
            } else if (track.cloudFile == null && track.contentUriString.isNullOrBlank()) {
                return ResolvedAudioSource.Error("Offline audio file is missing or corrupted.")
            }
        }

        val cloud = track.cloudFile
        if (cloud != null) {
            var targetResult = storageRepository.prepareAudioStreamTarget(cloud.internalId)
            if (targetResult.isFailure) {
                val refreshed = storageRepository.refreshLiveTdLibFileId(cloud.internalId)
                if (refreshed != null) {
                    targetResult = storageRepository.prepareAudioStreamTarget(cloud.internalId)
                }
            }
            val playTarget = targetResult.getOrElse { err ->
                Log.e(TAG, "prepareAudioStreamTarget failed for ${cloud.internalId}: ${err.message}", err)
                return ResolvedAudioSource.Error(err.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Unable to stream audio from Telegram Cloud.")
            }
            return when (playTarget) {
                is VideoPlayTarget.LocalFile -> {
                    if (!playTarget.file.exists() || playTarget.file.length() <= 0L) {
                        ResolvedAudioSource.Error("Audio file is empty or unreadable.")
                    } else {
                        if (playTarget.isTemporaryUnpinned) {
                            activeUnpinnedTrackRef = cloud.internalId to cloud.telegramFileId
                        }
                        val meta = audioMetadataReader.readMetadata(cloud, playTarget.file)
                        val resolvedMime = sniffAudioMimeFromFile(playTarget.file, cloud.mimeType, cloud.originalFilename)
                        ResolvedAudioSource.Ready(Uri.fromFile(playTarget.file), meta, resolvedMime)
                    }
                }
                is VideoPlayTarget.CloudStream -> {
                    activeUnpinnedTrackRef = cloud.internalId to playTarget.fileId
                    val uri = TdLibVideoDataSource.buildCloudStreamUri(
                        fileId = playTarget.fileId,
                        internalId = cloud.internalId,
                        fileSize = playTarget.fileSize
                    )
                    val meta = audioMetadataReader.getCachedOrFallback(cloud)
                    val resolvedMime = AudioMimeResolver.resolveAudioMimeType(
                        declaredMime = playTarget.mimeType.ifBlank { cloud.mimeType },
                        fileName = playTarget.fileName.ifBlank { cloud.originalFilename }
                    )
                    ResolvedAudioSource.Ready(uri, meta, resolvedMime)
                }
            }
        }

        val uriStr = track.contentUriString
            ?: return ResolvedAudioSource.Error("Audio source is unavailable.")
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull()
            ?: return ResolvedAudioSource.Error("Invalid audio URI.")
        val readable = runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                afd.length != 0L
            } ?: false
        }.getOrElse { err ->
            val msg = if (err is SecurityException) {
                "File permission was revoked. Re-add the song or remove it from the queue."
            } else {
                "Selected audio file is missing or unreadable."
            }
            return ResolvedAudioSource.Error(msg)
        }
        if (!readable) {
            return ResolvedAudioSource.Error("Audio file is missing, empty, or inaccessible.")
        }
        val meta = audioMetadataReader.readMetadataFromUri(track.id, uri, track.filename, track.durationMs)
        val resolvedMime = sniffAudioMimeFromUri(uri, track.mimeType, track.filename)
        return ResolvedAudioSource.Ready(uri, meta, resolvedMime)
    }

    private fun sniffAudioMimeFromFile(file: File, declaredMime: String?, fileName: String?): String {
        val header = ByteArray(64)
        val readLen = runCatching {
            file.inputStream().use { it.read(header) }
        }.getOrDefault(0).coerceAtLeast(0)
        return AudioMimeResolver.resolveAudioMimeType(declaredMime, fileName, header, readLen)
    }

    private fun sniffAudioMimeFromUri(uri: Uri, declaredMime: String?, fileName: String?): String {
        val resolverMime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
        val header = ByteArray(64)
        val readLen = runCatching {
            context.contentResolver.openInputStream(uri)?.use { it.read(header) } ?: 0
        }.getOrDefault(0).coerceAtLeast(0)
        val preferredDeclared = declaredMime?.takeUnless {
            it.isBlank() || it.equals("application/octet-stream", ignoreCase = true)
        } ?: resolverMime
        return AudioMimeResolver.resolveAudioMimeType(preferredDeclared, fileName, header, readLen)
    }

    /**
     * Hands off audio playback of a video (local URI or `televault-stream://`) into
     * `TeleVaultAudioService` (`MediaSessionService`) with background notification controls.
     */
    fun playVideoAudioStream(
        mediaId: String,
        title: String,
        uri: Uri,
        mimeType: String,
        startPositionMs: Long,
        speed: Float,
        durationMs: Long
    ) {
        val generation = ++playRequestGeneration
        desiredPlayWhenReady = true
        retryTrackId = null
        retryAttemptCount = 0
        nextTrackPrebufferJob?.cancel()
        nextTrackPrebufferJob = null
        loadJob?.cancel()
        val videoTrack = MusicTrack(
            id = "video_bg_$mediaId",
            sourceType = if (uri.scheme == "televault-stream") MusicSourceType.VAULT_CLOUD else MusicSourceType.DEVICE_URI,
            title = title,
            artist = "TeleVault Video Audio",
            album = "Background Playback",
            filename = title,
            mimeType = mimeType.ifBlank { "video/mp4" },
            formatLabel = "AUDIO",
            fileSizeBytes = 0L,
            durationMs = durationMs.coerceAtLeast(0L),
            contentUriString = uri.toString()
        )
        _state.update { current ->
            current.copy(
                activeMusicTrack = videoTrack,
                activeTrack = null,
                isLoadingFile = true,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                playbackSpeed = speed,
                errorMessage = null,
                statusBanner = "Playing audio in background"
            )
        }
        loadJob = scope.launch {
            fun isStillCurrentVideo(): Boolean {
                return isActive && playRequestGeneration == generation && _state.value.activeMusicTrack?.id == videoTrack.id
            }
            try {
                val mediaController = ensureConnectedController()
                if (!isStillCurrentVideo()) return@launch
                val mediaMeta = MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist("TeleVault Video Audio")
                    .setAlbumTitle("Background Playback")
                    .build()
                val mediaItem = MediaItem.Builder()
                    .setMediaId(videoTrack.id)
                    .setUri(uri)
                    .setMimeType(videoTrack.mimeType)
                    .setMediaMetadata(mediaMeta)
                    .build()
                val clampedSpeed = speed.coerceIn(0.25f, 3f)
                mediaController.playbackParameters = if (clampedSpeed == 1.0f) {
                    PlaybackParameters.DEFAULT
                } else {
                    PlaybackParameters(clampedSpeed)
                }
                val shouldStart = desiredPlayWhenReady
                mediaController.setMediaItem(mediaItem, startPositionMs.coerceAtLeast(0L))
                mediaController.playWhenReady = shouldStart
                mediaController.prepare()
                if (shouldStart) {
                    mediaController.play()
                } else {
                    mediaController.pause()
                }
                _state.update { current ->
                    current.copy(
                        isLoadingFile = false,
                        durationMs = mediaController.duration.takeIf { it > 0L } ?: durationMs.coerceAtLeast(0L),
                        errorMessage = null
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (!isStillCurrentVideo()) return@launch
                desiredPlayWhenReady = false
                _state.update {
                    it.copy(
                        isLoadingFile = false,
                        isPlaying = false,
                        errorMessage = t.localizedMessage ?: "Background audio playback failed"
                    )
                }
            }
        }
    }

    fun togglePlayPause() {
        val current = _state.value
        val track = current.activeMusicTrack ?: current.musicQueue.firstOrNull() ?: return
        if (current.isLoadingFile) {
            // Respect rapid play/pause taps while the selected track is still resolving/buffering.
            desiredPlayWhenReady = !desiredPlayWhenReady
            return
        }
        val ctrl = controller
        if (ctrl == null || !ctrl.isConnected || ctrl.mediaItemCount == 0 || ctrl.currentMediaItem?.mediaId != track.id) {
            playMusicTrack(track.id, initialSeekMs = current.positionMs)
            return
        }
        if (ctrl.isPlaying || ctrl.playWhenReady) {
            desiredPlayWhenReady = false
            ctrl.pause()
        } else {
            desiredPlayWhenReady = true
            if (ctrl.playbackState == Player.STATE_IDLE) {
                if (current.errorMessage != null) {
                    playMusicTrack(
                        trackId = track.id,
                        initialSeekMs = current.positionMs,
                        fromErrorOrAuto = true,
                        trigger = PlaybackTrigger.RETRY
                    )
                    return
                }
                ctrl.prepare()
            } else if (ctrl.playbackState == Player.STATE_ENDED) {
                ctrl.seekTo(0L)
            }
            ctrl.play()
        }
    }

    fun retryActiveTrack() {
        val current = _state.value
        val track = current.activeMusicTrack ?: return
        playMusicTrack(
            trackId = track.id,
            initialSeekMs = PlaybackGuard.sanitizeResumePosition(current.positionMs, current.durationMs),
            fromErrorOrAuto = true,
            trigger = PlaybackTrigger.RETRY
        )
    }

    fun seekTo(positionMs: Long) {
        val dur = _state.value.durationMs
        val clamped = if (dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        val ctrl = controller
        if (ctrl != null && ctrl.mediaItemCount > 0) {
            ctrl.seekTo(clamped)
        }
        _state.update { it.copy(positionMs = clamped) }
        persistLastPositionAsync(_state.value.activeMusicTrack?.id, clamped, dur)
    }

    fun seekBy(deltaMs: Long) {
        val current = _state.value
        val basePos = controller?.takeIf { it.mediaItemCount > 0 }?.currentPosition ?: current.positionMs
        val dur = controller?.duration?.takeIf { it > 0L } ?: current.durationMs
        val target = MusicQueueEngine.clampSeekDelta(basePos, deltaMs, dur)
        seekTo(target)
    }

    fun seekToNext() {
        val cur = _state.value
        val activeList = cur.effectiveQueue
        if (activeList.isEmpty()) return
        val activeIdx = cur.activeMusicTrack?.id?.let { id -> activeList.indexOfFirst { it.id == id } } ?: 0
        val nextIdx = MusicQueueEngine.computeNextIndex(
            currentIndex = activeIdx.coerceAtLeast(0),
            queueSize = activeList.size,
            shuffleEnabled = cur.shuffleEnabled && cur.clearedUpcomingIds.isEmpty(),
            repeatMode = cur.repeatMode,
            fromTrackCompletion = false,
            shuffleOrder = shuffleOrder
        ) ?: return
        playMusicTrack(
            trackId = activeList[nextIdx].id,
            initialSeekMs = 0L,
            fromNaturalCompletion = false,
            explicitSkip = true,
            fromErrorOrAuto = false,
            trigger = PlaybackTrigger.NEXT
        )
    }

    fun seekToPrevious() {
        val cur = _state.value
        val activeList = cur.effectiveQueue
        if (activeList.isEmpty()) return
        val activeIdx = cur.activeMusicTrack?.id?.let { id -> activeList.indexOfFirst { it.id == id } } ?: 0
        val livePos = controller?.takeIf { it.mediaItemCount > 0 }?.currentPosition ?: cur.positionMs
        when (
            val action = MusicQueueEngine.computePreviousAction(
                currentPositionMs = livePos,
                currentIndex = activeIdx.coerceAtLeast(0),
                queueSize = activeList.size,
                shuffleEnabled = cur.shuffleEnabled && cur.clearedUpcomingIds.isEmpty(),
                repeatMode = cur.repeatMode,
                shuffleOrder = shuffleOrder
            )
        ) {
            is PreviousTrackAction.NoOp -> Unit
            is PreviousTrackAction.RestartCurrent -> {
                seekTo(0L)
            }
            is PreviousTrackAction.JumpToIndex -> {
                playMusicTrack(
                    trackId = activeList[action.index].id,
                    initialSeekMs = 0L,
                    fromNaturalCompletion = false,
                    explicitSkip = false,
                    fromErrorOrAuto = false,
                    trigger = PlaybackTrigger.PREV
                )
            }
        }
    }

    private fun handleTrackCompleted() {
        val cur = _state.value
        val ctrl = controller
        val activeList = cur.effectiveQueue
        if (activeList.isEmpty()) {
            isAutoAdvancing = false
            return
        }
        val activeIdx = cur.activeMusicTrack?.id?.let { id -> activeList.indexOfFirst { it.id == id } } ?: 0
        val nextIdx = MusicQueueEngine.computeNextIndex(
            currentIndex = activeIdx.coerceAtLeast(0),
            queueSize = activeList.size,
            shuffleEnabled = cur.shuffleEnabled && cur.clearedUpcomingIds.isEmpty(),
            repeatMode = cur.repeatMode,
            fromTrackCompletion = true,
            shuffleOrder = shuffleOrder
        )
        if (nextIdx == null) {
            cur.activeMusicTrack?.let { finished ->
                recordTrackListenOutcomeInternal(
                    track = finished,
                    positionMs = cur.durationMs.takeIf { it > 0L } ?: cur.positionMs,
                    durationMs = cur.durationMs.takeIf { it > 0L } ?: finished.durationMs,
                    fromNaturalCompletion = true,
                    explicitSkip = false,
                    fromErrorOrAuto = false
                )
            }
            isAutoAdvancing = false
            desiredPlayWhenReady = false
            ctrl?.seekTo(0L)
            ctrl?.pause()
            _state.update { it.copy(isPlaying = false, positionMs = 0L) }
            persistLastPositionAsync(cur.activeMusicTrack?.id, 0L, cur.durationMs)
        } else if (cur.repeatMode == RepeatMode.ONE && nextIdx == activeIdx && ctrl != null &&
            ctrl.currentMediaItem?.mediaId == cur.activeMusicTrack?.id
        ) {
            cur.activeMusicTrack?.let { finished ->
                recordTrackListenOutcomeInternal(
                    track = finished,
                    positionMs = cur.durationMs.takeIf { it > 0L } ?: cur.positionMs,
                    durationMs = cur.durationMs.takeIf { it > 0L } ?: finished.durationMs,
                    fromNaturalCompletion = true,
                    explicitSkip = false,
                    fromErrorOrAuto = false
                )
                recordTrackPlayStartInternal(finished.id, isManualSelect = false, isReplay = true)
            }
            lastEndedGeneration = -1L
            isAutoAdvancing = false
            ctrl.seekTo(0L)
            ctrl.play()
        } else {
            playMusicTrack(
                trackId = activeList[nextIdx].id,
                initialSeekMs = 0L,
                fromNaturalCompletion = true,
                explicitSkip = false,
                fromErrorOrAuto = false,
                trigger = PlaybackTrigger.AUTO_END
            )
        }
    }

    fun toggleShuffle() {
        val newShuffle = !_state.value.shuffleEnabled
        val queueSize = _state.value.musicQueue.size
        val activeIndex = _state.value.activeIndex
        shuffleOrder = if (newShuffle && queueSize > 0) {
            MusicQueueEngine.buildShuffleOrder(queueSize, activeIndex)
        } else {
            emptyList()
        }
        _state.update { it.copy(shuffleEnabled = newShuffle) }
        scope.launch {
            preferencesStore.updateSession { it.copy(shuffleEnabled = newShuffle) }
        }
    }

    fun cycleRepeatMode() {
        val nextMode = _state.value.repeatMode.next()
        _state.update { it.copy(repeatMode = nextMode) }
        scope.launch {
            preferencesStore.updateSession { it.copy(repeatMode = nextMode) }
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = MusicQueueEngine.clampPlaybackSpeed(speed)
        controller?.playbackParameters = if (clamped == 1.0f) {
            PlaybackParameters.DEFAULT
        } else {
            PlaybackParameters(clamped)
        }
        _state.update { it.copy(playbackSpeed = clamped) }
        scope.launch {
            preferencesStore.updateSession { it.copy(playbackSpeed = clamped) }
        }
    }

    fun setSleepTimer(option: SleepTimerOption) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (option == SleepTimerOption.OFF) {
            _state.update { it.copy(sleepTimerOption = SleepTimerOption.OFF, sleepTimerRemainingMs = 0L) }
            return
        }
        val totalMs = option.durationMs
        _state.update {
            it.copy(
                sleepTimerOption = option,
                sleepTimerRemainingMs = totalMs,
                statusBanner = "Sleep timer set for ${option.label}"
            )
        }
        sleepTimerJob = scope.launch {
            var remaining = totalMs
            while (isActive && remaining > 0L) {
                delay(1_000L)
                remaining = (remaining - 1_000L).coerceAtLeast(0L)
                _state.update { it.copy(sleepTimerRemainingMs = remaining) }
            }
            if (isActive && remaining <= 0L) {
                controller?.pause()
                _state.update {
                    it.copy(
                        isPlaying = false,
                        sleepTimerOption = SleepTimerOption.OFF,
                        sleepTimerRemainingMs = 0L,
                        statusBanner = "Sleep timer ended — playback paused"
                    )
                }
            }
        }
    }

    fun clearStatusBanner() {
        _state.update { it.copy(statusBanner = null) }
    }

    fun setQueueAndPlay(orderedTrackIds: List<String>, startTrackId: String) {
        val requestGeneration = ++playRequestGeneration
        scope.launch {
            clearedUpcomingSnapshot = null
            _state.update { it.copy(clearedUpcomingIds = emptySet(), canUndoClearUpcoming = false) }
            if (orderedTrackIds.isNotEmpty()) {
                val distinctOrder = orderedTrackIds.distinct()
                val newOrder = distinctOrder + latestSession.queueOrder.filterNot { it in distinctOrder }
                latestSession = latestSession.copy(queueOrder = newOrder)
                shuffleOrder = emptyList()
                rebuildLibraryAndState(applyColdStartRestore = false)
                preferencesStore.updateSession { s ->
                    val remaining = s.queueOrder.filterNot { it in distinctOrder }
                    s.copy(queueOrder = distinctOrder + remaining)
                }
            }
            if (playRequestGeneration != requestGeneration) return@launch
            playMusicTrack(startTrackId, initialSeekMs = 0L)
        }
    }

    fun setLibrarySortMode(mode: LibrarySortMode) {
        _state.update { it.copy(sortMode = mode) }
        scope.launch {
            preferencesStore.updateSession { it.copy(sortMode = mode) }
        }
    }

    fun setFavoritesOnlyFilter(enabled: Boolean) {
        _state.update { it.copy(favoritesOnlyFilter = enabled) }
        scope.launch {
            preferencesStore.updateSession { it.copy(favoritesOnlyFilter = enabled) }
        }
    }

    fun toggleFavoritesOnlyFilter() {
        setFavoritesOnlyFilter(!_state.value.favoritesOnlyFilter)
    }

    private fun buildMedia3QueueItem(track: MusicTrack): MediaItem? {
        val cloud = track.cloudFile
        val cloudFileId = cloud?.telegramFileId
        val uri = when {
            !track.offlineFilePath.isNullOrBlank() -> Uri.fromFile(File(track.offlineFilePath))
            !track.contentUriString.isNullOrBlank() -> Uri.parse(track.contentUriString)
            cloud != null && cloudFileId != null && !cloud.isClientEncrypted ->
                TdLibVideoDataSource.buildCloudStreamUri(
                    fileId = cloudFileId,
                    internalId = cloud.internalId,
                    fileSize = cloud.fileSize
                )
            else -> return null
        }
        val meta = MediaMetadata.Builder()
            .setTitle(track.displayTitle)
            .setArtist(track.displayArtist)
            .build()
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uri)
            .setMediaMetadata(meta)
            .build()
    }

    /**
     * Keeps a bounded window of the real Media3 player playlist mirrored with the active queue
     * around the currently loaded item without interrupting playback or exceeding Binder limits.
     */
    private fun syncMedia3SurroundingItems(
        mediaController: MediaController,
        activeTrackId: String
    ) {
        val activeList = _state.value.effectiveQueue
        if (activeList.size <= 1) return
        val activeIdx = activeList.indexOfFirst { it.id == activeTrackId }
        if (activeIdx < 0) return
        runCatching {
            val beforeStart = (activeIdx - MAX_MEDIA3_WINDOW_BEFORE).coerceAtLeast(0)
            val afterEnd = (activeIdx + 1 + MAX_MEDIA3_WINDOW_AFTER).coerceAtMost(activeList.size)
            val before = if (beforeStart < activeIdx) {
                activeList.subList(beforeStart, activeIdx).mapNotNull(::buildMedia3QueueItem)
            } else {
                emptyList()
            }
            val after = if (activeIdx + 1 < afterEnd) {
                activeList.subList(activeIdx + 1, afterEnd).mapNotNull(::buildMedia3QueueItem)
            } else {
                emptyList()
            }
            if (before.isNotEmpty()) {
                mediaController.addMediaItems(0, before)
            }
            if (after.isNotEmpty()) {
                mediaController.addMediaItems(after)
            }
        }
    }

    private fun findMediaItemIndex(ctrl: MediaController, trackId: String): Int {
        for (i in 0 until ctrl.mediaItemCount) {
            if (ctrl.getMediaItemAt(i).mediaId == trackId) return i
        }
        return -1
    }

    fun playTrackNext(trackId: String) {
        scope.launch {
            val current = _state.value
            val track = current.musicQueue.firstOrNull { it.id == trackId } ?: return@launch
            val activeId = current.activeMusicTrack?.id
            if (activeId == trackId) {
                _state.update { it.copy(statusBanner = "\"${track.displayTitle}\" is already playing") }
                return@launch
            }
            val currentIds = current.musicQueue.map { it.id }.toMutableList()
            val existingIdx = currentIds.indexOf(trackId)
            if (existingIdx >= 0) currentIds.removeAt(existingIdx)
            val activeIdx = if (activeId != null) currentIds.indexOf(activeId) else -1
            val insertIdx = if (activeIdx >= 0) (activeIdx + 1).coerceAtMost(currentIds.size) else 0
            currentIds.add(insertIdx, trackId)

            _state.update { it.copy(clearedUpcomingIds = it.clearedUpcomingIds - trackId) }
            latestSession = latestSession.copy(queueOrder = currentIds)
            shuffleOrder = emptyList()
            rebuildLibraryAndState(applyColdStartRestore = false)
            _state.update { it.copy(statusBanner = "Playing \"${track.displayTitle}\" next") }
            preferencesStore.updateSession { s -> s.copy(queueOrder = currentIds) }
        }
    }

    fun addTrackToQueue(trackId: String) {
        scope.launch {
            val current = _state.value
            val track = current.musicQueue.firstOrNull { it.id == trackId } ?: return@launch
            val currentIds = current.musicQueue.map { it.id }.toMutableList()
            val existingIdx = currentIds.indexOf(trackId)
            if (existingIdx >= 0) currentIds.removeAt(existingIdx)
            currentIds.add(trackId)

            _state.update { it.copy(clearedUpcomingIds = it.clearedUpcomingIds - trackId) }
            latestSession = latestSession.copy(queueOrder = currentIds)
            shuffleOrder = emptyList()
            rebuildLibraryAndState(applyColdStartRestore = false)
            _state.update { it.copy(statusBanner = "Added \"${track.displayTitle}\" to queue") }
            preferencesStore.updateSession { s -> s.copy(queueOrder = currentIds) }
        }
    }

    /**
     * Reorders an upcoming track in the real Media3 player playlist (`moveMediaItem`)
     * and persists the new queue order so it survives app restart.
     */
    fun moveUpcomingTrack(trackId: String, targetTrackId: String) {
        if (trackId == targetTrackId) return
        scope.launch {
            val current = _state.value
            val currentIds = current.musicQueue.map { it.id }.toMutableList()
            val fromIdx = currentIds.indexOf(trackId)
            val toIdx = currentIds.indexOf(targetTrackId)
            if (fromIdx < 0 || toIdx < 0) return@launch
            val activeId = current.activeMusicTrack?.id
            if (trackId == activeId || targetTrackId == activeId) return@launch

            val moved = currentIds.removeAt(fromIdx)
            currentIds.add(toIdx, moved)

            controller?.let { ctrl ->
                runCatching {
                    val fromMedia = findMediaItemIndex(ctrl, trackId)
                    val toMedia = findMediaItemIndex(ctrl, targetTrackId)
                    if (fromMedia >= 0 && toMedia >= 0 && fromMedia != toMedia) {
                        ctrl.moveMediaItem(fromMedia, toMedia)
                    }
                }
            }

            latestSession = latestSession.copy(queueOrder = currentIds)
            shuffleOrder = emptyList()
            rebuildLibraryAndState(applyColdStartRestore = false)
            preferencesStore.updateSession { s -> s.copy(queueOrder = currentIds) }
        }
    }

    /**
     * Removes an upcoming track from the real Media3 player playlist (`removeMediaItems`)
     * without deleting the user's cloud or device file.
     */
    fun removeUpcomingTrack(trackId: String) {
        scope.launch {
            val current = _state.value
            val activeId = current.activeMusicTrack?.id
            if (trackId == activeId) return@launch

            controller?.let { ctrl ->
                runCatching {
                    val mediaIdx = findMediaItemIndex(ctrl, trackId)
                    if (mediaIdx >= 0) {
                        ctrl.removeMediaItems(mediaIdx, mediaIdx + 1)
                    }
                }
            }

            _state.update { it.copy(clearedUpcomingIds = it.clearedUpcomingIds + trackId) }
        }
    }

    /**
     * Clears upcoming items only from the real Media3 player playlist (`removeMediaItems`),
     * preserving the currently playing song and earlier items, and saving a snapshot for one-tap Undo.
     */
    fun clearUpcomingQueue() {
        scope.launch {
            val current = _state.value
            val activeId = current.activeMusicTrack?.id ?: return@launch
            val activeList = current.effectiveQueue
            val activeIdx = activeList.indexOfFirst { it.id == activeId }
            val upcoming = if (activeIdx >= 0 && activeIdx + 1 < activeList.size) {
                activeList.subList(activeIdx + 1, activeList.size)
            } else {
                emptyList()
            }
            if (upcoming.isEmpty()) return@launch

            val upcomingIds = upcoming.map { it.id }
            clearedUpcomingSnapshot = upcomingIds to current.clearedUpcomingIds

            controller?.let { ctrl ->
                runCatching {
                    val activeMediaIdx = findMediaItemIndex(ctrl, activeId)
                    if (activeMediaIdx >= 0 && ctrl.mediaItemCount > activeMediaIdx + 1) {
                        ctrl.removeMediaItems(activeMediaIdx + 1, ctrl.mediaItemCount)
                    }
                }
            }

            _state.update {
                it.copy(
                    clearedUpcomingIds = it.clearedUpcomingIds + upcomingIds,
                    canUndoClearUpcoming = true,
                    statusBanner = "Cleared ${upcomingIds.size} upcoming song${if (upcomingIds.size == 1) "" else "s"}"
                )
            }
        }
    }

    fun undoClearUpcomingQueue() {
        val snapshot = clearedUpcomingSnapshot ?: return
        val (restoredIds, prevClearedIds) = snapshot
        clearedUpcomingSnapshot = null
        scope.launch {
            val current = _state.value
            val byId = current.musicQueue.associateBy { it.id }
            val restoredTracks = restoredIds.mapNotNull { byId[it] }
            _state.update {
                it.copy(
                    clearedUpcomingIds = prevClearedIds,
                    canUndoClearUpcoming = false,
                    statusBanner = "Restored ${restoredTracks.size} upcoming song${if (restoredTracks.size == 1) "" else "s"}"
                )
            }
        }
    }

    fun createPlaylist(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val newPlaylist = MusicPlaylist(
            id = "pl_${UUID.randomUUID()}",
            name = trimmed,
            trackIds = emptyList(),
            createdAtMs = System.currentTimeMillis()
        )
        _state.update { it.copy(playlists = it.playlists + newPlaylist, statusBanner = "Created \"$trimmed\"") }
        scope.launch {
            preferencesStore.updateSession { session ->
                session.copy(playlists = session.playlists + newPlaylist)
            }
        }
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return
        _state.update { st ->
            st.copy(playlists = st.playlists.map { if (it.id == playlistId) it.copy(name = trimmed) else it })
        }
        scope.launch {
            preferencesStore.updateSession { session ->
                session.copy(playlists = session.playlists.map { if (it.id == playlistId) it.copy(name = trimmed) else it })
            }
        }
    }

    fun deletePlaylist(playlistId: String) {
        _state.update { st ->
            st.copy(playlists = st.playlists.filterNot { it.id == playlistId })
        }
        scope.launch {
            preferencesStore.updateSession { session ->
                session.copy(playlists = session.playlists.filterNot { it.id == playlistId })
            }
        }
    }

    fun addTrackToPlaylist(playlistId: String, trackId: String) {
        var targetName = ""
        _state.update { st ->
            st.copy(
                playlists = st.playlists.map { pl ->
                    if (pl.id == playlistId) {
                        targetName = pl.name
                        if (trackId in pl.trackIds) pl else pl.copy(trackIds = pl.trackIds + trackId)
                    } else pl
                },
                statusBanner = if (targetName.isNotBlank()) "Added to $targetName" else st.statusBanner
            )
        }
        scope.launch {
            preferencesStore.updateSession { session ->
                val updatedPlaylists = session.playlists.map { pl ->
                    if (pl.id == playlistId && trackId !in pl.trackIds) pl.copy(trackIds = pl.trackIds + trackId) else pl
                }
                session.copy(
                    playlists = updatedPlaylists,
                    trackStats = MusicRecommendationEngine.recordPlaylistSave(session.trackStats, listOf(trackId))
                )
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        _state.update { st ->
            st.copy(
                playlists = st.playlists.map { pl ->
                    if (pl.id == playlistId) pl.copy(trackIds = pl.trackIds.filterNot { it == trackId }) else pl
                }
            )
        }
        scope.launch {
            preferencesStore.updateSession { session ->
                session.copy(
                    playlists = session.playlists.map { pl ->
                        if (pl.id == playlistId) pl.copy(trackIds = pl.trackIds.filterNot { it == trackId }) else pl
                    }
                )
            }
        }
    }

    fun scanMediaLibrary() {
        val currentCloud = latestCloudTracks
        _state.update { it.copy(isScanningLibrary = true, statusBanner = "Scanning music library...") }
        prefetchMetadataForTracks(currentCloud, forceRefresh = true)
        scope.launch {
            delay(450L)
            val count = _state.value.musicQueue.size
            _state.update {
                it.copy(
                    isScanningLibrary = false,
                    statusBanner = "Found $count song${if (count == 1) "" else "s"}"
                )
            }
        }
    }

    fun setAiOnlineModeEnabled(enabled: Boolean) {
        _state.update {
            it.copy(
                aiOnlineModeEnabled = enabled,
                statusBanner = if (enabled) "AI Pick online Gemini mode enabled" else "AI Pick set to offline mode"
            )
        }
        scope.launch {
            preferencesStore.updateSession { it.copy(aiOnlineModeEnabled = enabled) }
        }
    }

    fun dismissAiPickReason() {
        _state.update { it.copy(aiPickReason = null) }
    }

    fun setEqualizerEnabled(enabled: Boolean) {
        equalizerController.setEnabled(enabled)
        scope.launch {
            preferencesStore.updateSession { it.copy(equalizerEnabled = enabled) }
        }
    }

    fun selectEqualizerPreset(presetName: String) {
        equalizerController.selectPreset(presetName)
        scope.launch {
            preferencesStore.updateSession { it.copy(equalizerPreset = presetName) }
        }
    }

    fun setEqualizerBandLevel(bandIndex: Int, levelMb: Int) {
        equalizerController.setBandLevel(bandIndex, levelMb)
        scope.launch {
            preferencesStore.updateSession { it.copy(equalizerPreset = "Custom") }
        }
    }

    fun recordSearchHits(query: String, matchedTrackIds: List<String>) {
        val trimmed = query.trim()
        if (trimmed.length < 2 || matchedTrackIds.isEmpty()) return
        scope.launch {
            preferencesStore.updateSession { s ->
                val nextTerms = (listOf(trimmed) + s.aiSearchTerms.filterNot { it.equals(trimmed, ignoreCase = true) }).take(25)
                s.copy(
                    aiSearchTerms = nextTerms,
                    trackStats = MusicRecommendationEngine.recordSearchHits(s.trackStats, matchedTrackIds)
                )
            }
        }
    }

    fun pickAiRecommendedSong() {
        val cur = _state.value
        if (cur.isPickingAiSong) return
        if (cur.musicQueue.isEmpty()) {
            _state.update { it.copy(statusBanner = "Add songs to use AI Pick For Me") }
            return
        }
        _state.update { it.copy(isPickingAiSong = true, errorMessage = null) }

        scope.launch {
            try {
                val nowMs = System.currentTimeMillis()
                val timeBucket = MusicRecommendationEngine.currentTimeBucket(nowMs)
                val snapshot = preferencesStore.getSnapshot()
                val queue = _state.value.musicQueue
                val activeTrack = _state.value.activeMusicTrack
                val currentTrackId = activeTrack?.id

                val moodPlaylist = MusicRecommendationEngine.generateMoodAutoPlaylist(
                    tracks = queue,
                    statsMap = snapshot.trackStats,
                    recentPickIds = snapshot.recentAiPickIds,
                    anchorTrack = activeTrack,
                    nowMs = nowMs,
                    timeBucket = timeBucket,
                    maxTracks = 12
                )
                if (moodPlaylist == null || moodPlaylist.orderedTrackIds.isEmpty()) {
                    _state.update {
                        it.copy(
                            isPickingAiSong = false,
                            statusBanner = "Not enough songs available to build a mix"
                        )
                    }
                    return@launch
                }

                // Optionally let Gemini pick a featured track/reason when Online AI mode is enabled.
                var displayReason = moodPlaylist.reason
                val scored = if (snapshot.aiOnlineModeEnabled && queue.size > 1) {
                    MusicRecommendationEngine.scoreCandidates(
                        tracks = queue,
                        statsMap = snapshot.trackStats,
                        recentPickIds = snapshot.recentAiPickIds,
                        currentTrackId = currentTrackId,
                        nowMs = nowMs,
                        timeBucket = timeBucket,
                        anchorTrack = activeTrack
                    )
                } else emptyList()

                if (snapshot.aiOnlineModeEnabled && scored.size > 1) {
                    val favorites = queue.filter { it.isFavorite }
                    val recentlySkipped = queue.filter {
                        val st = snapshot.trackStats[it.id]
                        st != null && st.skipCount > 0 && st.lastSkippedAtMs > 0L
                    }.sortedByDescending { snapshot.trackStats[it.id]?.lastSkippedAtMs ?: 0L }

                    val onlineRes = onlineAiRecommender.pickOnline(
                        candidates = scored,
                        favorites = favorites,
                        recentlySkipped = recentlySkipped,
                        timeBucket = timeBucket
                    )
                    onlineRes.onSuccess { onlinePick ->
                        displayReason = onlinePick.reason
                    }.onFailure { err ->
                        Log.w(TAG, "Online AI pick fallback to offline mood mix: ${err.localizedMessage}")
                    }
                }

                val elapsed = System.currentTimeMillis() - nowMs
                if (elapsed < 380L) {
                    delay(380L - elapsed)
                }

                // Avoid duplicate playlist names cleanly
                val existingNames = snapshot.playlists.map { it.name.lowercase() }.toSet()
                var playlistName = moodPlaylist.name
                var suffix = 2
                while (playlistName.lowercase() in existingNames && suffix < 50) {
                    playlistName = "${moodPlaylist.name} ($suffix)"
                    suffix++
                }
                val newPlaylist = MusicPlaylist(
                    id = "pl_ai_${UUID.randomUUID()}",
                    name = playlistName,
                    trackIds = moodPlaylist.orderedTrackIds,
                    createdAtMs = nowMs,
                    moodLabel = moodPlaylist.moodLabel,
                    seedTrackId = moodPlaylist.anchorTrackId,
                    isAiGenerated = true
                )

                val upcomingIds = moodPlaylist.orderedTrackIds.filter { it != currentTrackId }
                val baseOrder = if (currentTrackId != null) {
                    val remaining = snapshot.queueOrder.filterNot { it == currentTrackId || it in upcomingIds }
                    (listOf(currentTrackId) + upcomingIds + remaining).distinct()
                } else {
                    val remaining = snapshot.queueOrder.filterNot { it in upcomingIds }
                    (moodPlaylist.orderedTrackIds + remaining).distinct()
                }
                val firstPickId = upcomingIds.firstOrNull() ?: moodPlaylist.orderedTrackIds.first()
                val updatedPicks = MusicRecommendationEngine.appendRecentAiPick(
                    existingPicks = snapshot.recentAiPickIds,
                    pickedId = firstPickId
                )

                preferencesStore.updateSession { s ->
                    s.copy(
                        playlists = listOf(newPlaylist) + s.playlists,
                        queueOrder = baseOrder,
                        recentAiPickIds = updatedPicks,
                        lastAiPickReason = displayReason,
                        lastAiPlaylistId = newPlaylist.id,
                        lastAiPlaylistMood = moodPlaylist.moodLabel,
                        trackStats = MusicRecommendationEngine.recordPlaylistSave(s.trackStats, moodPlaylist.orderedTrackIds)
                    )
                }
                latestSession = latestSession.copy(
                    playlists = listOf(newPlaylist) + latestSession.playlists.filterNot { it.id == newPlaylist.id },
                    queueOrder = baseOrder,
                    recentAiPickIds = updatedPicks,
                    lastAiPickReason = displayReason,
                    lastAiPlaylistId = newPlaylist.id,
                    lastAiPlaylistMood = moodPlaylist.moodLabel
                )
                shuffleOrder = emptyList()
                rebuildLibraryAndState(applyColdStartRestore = false)

                _state.update {
                    it.copy(
                        isPickingAiSong = false,
                        aiPickReason = displayReason,
                        recentAiPickIds = updatedPicks,
                        clearedUpcomingIds = it.clearedUpcomingIds - moodPlaylist.orderedTrackIds.toSet(),
                        lastCreatedAiPlaylistName = newPlaylist.name,
                        lastCreatedAiPlaylistMood = moodPlaylist.moodLabel,
                        lastCreatedAiPlaylistTrackCount = newPlaylist.trackIds.size,
                        lastCreatedAiPlaylistId = newPlaylist.id,
                        statusBanner = if (activeTrack != null) {
                            "Queued \"${newPlaylist.name}\" (${newPlaylist.trackIds.size} songs) after current track"
                        } else {
                            "Created \"${newPlaylist.name}\" (${newPlaylist.trackIds.size} songs)"
                        }
                    )
                }

                // Keep the currently playing song playing seamlessly! Only start playback if nothing is loaded/playing.
                if (activeTrack == null || (!_state.value.isPlaying && !_state.value.isLoadingFile && !_state.value.isBuffering && _state.value.positionMs == 0L)) {
                    playMusicTrack(
                        trackId = if (activeTrack != null) firstPickId else moodPlaylist.orderedTrackIds.first(),
                        initialSeekMs = 0L,
                        fromNaturalCompletion = false,
                        explicitSkip = false,
                        fromErrorOrAuto = false,
                        trigger = PlaybackTrigger.AI_PICK
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e(TAG, "AI Pick For Me failed", t)
                _state.update {
                    it.copy(
                        isPickingAiSong = false,
                        errorMessage = "Could not build mood playlist: ${t.localizedMessage ?: "unexpected error"}"
                    )
                }
            }
        }
    }

    private fun recordTrackPlayStartInternal(
        trackId: String,
        isManualSelect: Boolean = false,
        isReplay: Boolean = false
    ) {
        val nowMs = System.currentTimeMillis()
        scope.launch {
            preferencesStore.updateSession { s ->
                s.copy(
                    trackStats = MusicRecommendationEngine.recordPlayStart(
                        statsMap = s.trackStats,
                        trackId = trackId,
                        nowMs = nowMs,
                        isManualSelect = isManualSelect,
                        isReplay = isReplay
                    )
                )
            }
        }
    }

    private fun recordTrackListenOutcomeInternal(
        track: MusicTrack,
        positionMs: Long,
        durationMs: Long,
        fromNaturalCompletion: Boolean,
        explicitSkip: Boolean,
        fromErrorOrAuto: Boolean = false
    ) {
        val fraction = when {
            fromNaturalCompletion -> 1.0f
            durationMs > 0L -> (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
        val wasSkipped = !fromNaturalCompletion && explicitSkip && !fromErrorOrAuto &&
            fraction < 0.35f && positionMs < MusicRecommendationEngine.MEANINGFUL_LISTEN_MS
        val nowMs = System.currentTimeMillis()
        scope.launch {
            preferencesStore.updateSession { s ->
                s.copy(
                    trackStats = MusicRecommendationEngine.recordListenOutcome(
                        statsMap = s.trackStats,
                        trackId = track.id,
                        listenFraction = fraction,
                        wasSkipped = wasSkipped,
                        nowMs = nowMs,
                        listenedMs = positionMs,
                        fromErrorOrAuto = fromErrorOrAuto
                    )
                )
            }
        }
    }

    suspend fun addLocalSongs(uris: List<Uri>): Result<Int> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext Result.success(0)
        val newlyAdded = mutableListOf<PersistedLocalTrack>()
        var skippedCount = 0

        for (uri in uris) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            val metaFromResolver = runCatching {
                HashUtils.resolveFileMetadata(context.contentResolver, uri)
            }.getOrNull()
            val canOpen = runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false
            }.getOrDefault(false)

            if (metaFromResolver == null || !canOpen) {
                skippedCount++
                continue
            }

            val id = "local_${shaShort(uri.toString())}"
            val extracted = audioMetadataReader.readMetadataFromUri(
                trackId = id,
                uri = uri,
                displayFilename = metaFromResolver.name
            )
            newlyAdded += PersistedLocalTrack(
                id = id,
                uriString = uri.toString(),
                displayFilename = metaFromResolver.name,
                title = extracted.title,
                artist = extracted.artist,
                albumArtist = extracted.albumArtist,
                album = extracted.album,
                trackNumber = extracted.trackNumber,
                discNumber = extracted.discNumber,
                year = extracted.year,
                genre = extracted.genre,
                mimeType = CloudHiddenFilter.inferMimeType(metaFromResolver.mimeType, metaFromResolver.name),
                fileSizeBytes = metaFromResolver.size.coerceAtLeast(0L),
                durationMs = extracted.durationMs,
                artworkPath = extracted.artworkPath,
                isFavorite = false,
                addedAtMs = System.currentTimeMillis()
            )
        }

        if (newlyAdded.isEmpty()) {
            val msg = if (skippedCount > 0) {
                "Permission denied or unreadable audio file(s)."
            } else {
                "No supported audio files selected."
            }
            _state.update { it.copy(statusBanner = msg) }
            return@withContext Result.failure(IllegalStateException(msg))
        }

        preferencesStore.updateSession { current ->
            val existingById = current.localTracks.associateBy { it.id }
            val combinedLocal = current.localTracks.toMutableList()
            val addedIds = mutableListOf<String>()
            for (item in newlyAdded) {
                if (!existingById.containsKey(item.id)) {
                    combinedLocal.add(item)
                    addedIds.add(item.id)
                }
            }
            val baseOrder = if (current.queueOrder.isNotEmpty()) {
                current.queueOrder
            } else {
                latestCloudTracks.filterNot { it.internalId in current.excludedCloudIds }.map { it.internalId }
            }
            val updatedOrder = (baseOrder + newlyAdded.map { it.id }).distinct()
            current.copy(
                localTracks = combinedLocal,
                queueOrder = updatedOrder
            )
        }

        val banner = buildString {
            append("Added ${newlyAdded.size} song(s) to queue")
            if (skippedCount > 0) append(" ($skippedCount inaccessible skipped)")
        }
        _state.update { it.copy(statusBanner = banner) }
        Result.success(newlyAdded.size)
    }

    fun toggleFavorite(trackId: String) {
        val track = _state.value.musicQueue.find { it.id == trackId } ?: return
        scope.launch {
            if (track.cloudFile != null) {
                cloudOperationsRepository.toggleFavorite(track.id)
                    .onSuccess { fav ->
                        _state.update {
                            it.copy(statusBanner = if (fav) "Added to favourites" else "Removed from favourites")
                        }
                    }
                    .onFailure { err ->
                        _state.update { it.copy(statusBanner = err.message ?: "Could not update favourite") }
                    }
            } else {
                var newFav = false
                preferencesStore.updateSession { s ->
                    s.copy(
                        localTracks = s.localTracks.map { local ->
                            if (local.id == trackId) {
                                newFav = !local.isFavorite
                                local.copy(isFavorite = newFav)
                            } else local
                        }
                    )
                }
                _state.update {
                    it.copy(statusBanner = if (newFav) "Added to favourites" else "Removed from favourites")
                }
            }
        }
    }

    fun toggleKeepOffline(trackId: String) {
        val track = _state.value.musicQueue.find { it.id == trackId } ?: return
        if (trackId in _state.value.offlineSavingIds) return
        scope.launch {
            if (track.cloudFile != null) {
                _state.update { it.copy(offlineSavingIds = it.offlineSavingIds + trackId) }
                val res = storageRepository.toggleOfflinePin(trackId)
                _state.update { it.copy(offlineSavingIds = it.offlineSavingIds - trackId) }
                res.onSuccess { nowPinned ->
                    _state.update {
                        it.copy(statusBanner = if (nowPinned) "Saved offline for playback" else "Removed offline copy")
                    }
                }.onFailure { err ->
                    _state.update {
                        it.copy(statusBanner = err.message ?: "Failed to save offline copy")
                    }
                }
            } else {
                if (track.isOffline && !track.offlineFilePath.isNullOrBlank()) {
                    withContext(Dispatchers.IO) {
                        runCatching { File(track.offlineFilePath).delete() }
                    }
                    preferencesStore.updateSession { s ->
                        s.copy(
                            localTracks = s.localTracks.map {
                                if (it.id == trackId) it.copy(offlineFilePath = null) else it
                            }
                        )
                    }
                    _state.update { it.copy(statusBanner = "Removed offline copy") }
                } else {
                    _state.update { it.copy(offlineSavingIds = it.offlineSavingIds + trackId) }
                    val copyResult = copyLocalTrackOffline(track)
                    _state.update { it.copy(offlineSavingIds = it.offlineSavingIds - trackId) }
                    copyResult.onSuccess { destFile ->
                        preferencesStore.updateSession { s ->
                            s.copy(
                                localTracks = s.localTracks.map {
                                    if (it.id == trackId) {
                                        it.copy(
                                            offlineFilePath = destFile.absolutePath,
                                            fileSizeBytes = destFile.length()
                                        )
                                    } else it
                                }
                            )
                        }
                        _state.update { it.copy(statusBanner = "Saved offline (${HashUtils.formatBytes(destFile.length())})") }
                    }.onFailure { err ->
                        _state.update {
                            it.copy(statusBanner = err.message ?: "Could not save song offline")
                        }
                    }
                }
            }
        }
    }

    private suspend fun copyLocalTrackOffline(track: MusicTrack): Result<File> = withContext(Dispatchers.IO) {
        val uriStr = track.contentUriString
            ?: return@withContext Result.failure(IllegalStateException("Missing audio source URI"))
        val uri = runCatching { Uri.parse(uriStr) }.getOrNull()
            ?: return@withContext Result.failure(IllegalArgumentException("Invalid audio URI"))
        val safeName = HashUtils.sanitizeFilename(track.filename)
        val destFile = File(musicOfflineDir, "${track.id}_$safeName")
        val tempFile = File(musicOfflineDir, "${destFile.name}.${UUID.randomUUID().toString().take(6)}.part")
        return@withContext runCatching {
            val input = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Audio file is unavailable or permission was revoked")
            input.use { stream ->
                FileOutputStream(tempFile).use { out ->
                    stream.copyTo(out)
                }
            }
            if (!tempFile.exists() || tempFile.length() <= 0L) {
                tempFile.delete()
                throw IllegalStateException("Audio file appears empty or corrupted")
            }
            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                tempFile.copyTo(destFile, overwrite = true)
                tempFile.delete()
            }
            destFile
        }.onFailure {
            runCatching { tempFile.delete() }
        }
    }

    fun removeTrackFromPlayerOnly(trackId: String) {
        val cur = _state.value
        val target = cur.musicQueue.find { it.id == trackId } ?: return
        val wasActive = cur.activeMusicTrack?.id == trackId
        val nextTrackAfterDelete = if (wasActive && cur.musicQueue.size > 1) {
            val curIdx = cur.musicQueue.indexOfFirst { it.id == trackId }
            cur.musicQueue.getOrNull(curIdx + 1) ?: cur.musicQueue.firstOrNull { it.id != trackId }
        } else null

        if (wasActive && nextTrackAfterDelete == null) {
            stopPlayback(clearSelection = true)
        }

        scope.launch {
            if (target.cloudFile == null && !target.offlineFilePath.isNullOrBlank()) {
                withContext(Dispatchers.IO) {
                    runCatching { File(target.offlineFilePath).delete() }
                }
            }
            preferencesStore.updateSession { s ->
                val remainingLocal = s.localTracks.filterNot { it.id == trackId }
                val updatedExcluded = if (target.cloudFile != null) s.excludedCloudIds + trackId else s.excludedCloudIds
                val updatedOrder = s.queueOrder.filterNot { it == trackId }
                val updatedLast = if (s.lastTrackId == trackId) nextTrackAfterDelete?.id else s.lastTrackId
                val updatedPos = if (s.lastTrackId == trackId) 0L else s.lastPositionMs
                s.copy(
                    localTracks = remainingLocal,
                    excludedCloudIds = updatedExcluded,
                    queueOrder = updatedOrder,
                    lastTrackId = updatedLast,
                    lastPositionMs = updatedPos
                )
            }
            _state.update { it.copy(statusBanner = "Removed \"${target.title}\" from Music Player") }
            if (wasActive && nextTrackAfterDelete != null) {
                playMusicTrack(nextTrackAfterDelete.id, initialSeekMs = 0L)
            }
        }
    }

    fun stopPlayback(clearSelection: Boolean = false) {
        playRequestGeneration++
        lastEndedGeneration = -1L
        isAutoAdvancing = false
        consecutiveFailureCount = 0
        desiredPlayWhenReady = false
        retryTrackId = null
        retryAttemptCount = 0
        nextTrackPrebufferJob?.cancel()
        nextTrackPrebufferJob = null
        retryJob?.cancel()
        retryJob = null
        loadJob?.cancel()
        stopPositionTicker()
        sleepTimerJob?.cancel()
        storageRepository.setActiveAudioStreamId(null)
        val unpinnedToRelease = activeUnpinnedTrackRef
        activeUnpinnedTrackRef = null
        controller?.run {
            stop()
            clearMediaItems()
        }
        if (unpinnedToRelease != null) {
            scope.launch(Dispatchers.IO) {
                storageRepository.releaseTemporaryViewCache(
                    internalId = unpinnedToRelease.first,
                    explicitTdLibFileId = unpinnedToRelease.second,
                    skipIfActiveAudio = false
                )
            }
        }
        _state.update { current ->
            if (clearSelection) {
                current.copy(
                    activeTrack = null,
                    activeMusicTrack = null,
                    activeIndex = -1,
                    isPlaying = false,
                    isBuffering = false,
                    isLoadingFile = false,
                    positionMs = 0L,
                    durationMs = 0L,
                    activeMeta = null,
                    errorMessage = null
                )
            } else {
                current.copy(
                    isPlaying = false,
                    isBuffering = false,
                    isLoadingFile = false
                )
            }
        }
    }

    private fun updatePersistedLocalMeta(trackId: String, meta: AudioTrackMeta) {
        scope.launch {
            preferencesStore.updateSession { s ->
                s.copy(
                    localTracks = s.localTracks.map { local ->
                        if (local.id == trackId) {
                            local.copy(
                                title = meta.title.takeUnless {
                                    it.isBlank() || AudioMetadataNormalizer.isInternalOrTechnicalCode(it)
                                } ?: local.title,
                                artist = meta.artist ?: local.artist,
                                albumArtist = meta.albumArtist ?: local.albumArtist,
                                album = meta.album ?: local.album,
                                trackNumber = meta.trackNumber ?: local.trackNumber,
                                discNumber = meta.discNumber ?: local.discNumber,
                                year = meta.year ?: local.year,
                                genre = meta.genre ?: local.genre,
                                durationMs = meta.durationMs.takeIf { it > 0L } ?: local.durationMs,
                                artworkPath = meta.artworkPath ?: local.artworkPath
                            )
                        } else local
                    }
                )
            }
        }
    }

    private fun persistLastPositionAsync(trackId: String?, positionMs: Long, durationMs: Long = _state.value.durationMs) {
        val sanitized = PlaybackGuard.sanitizeResumePosition(positionMs, durationMs)
        scope.launch {
            preferencesStore.updateSession { s ->
                s.copy(
                    lastTrackId = trackId,
                    lastPositionMs = sanitized
                )
            }
        }
    }

    fun prewarmController() {
        if (controller?.isConnected == true) return
        scope.launch {
            runCatching { ensureConnectedController() }
        }
    }

    private suspend fun ensureConnectedController(): MediaController = controllerMutex.withLock {
        controller?.let { existing ->
            if (existing.isConnected) return@withLock existing
            // Cleanly release disconnected stale controller before rebuilding.
            runCatching {
                existing.removeListener(playerListener)
                existing.release()
            }
            controller = null
        }
        val token = SessionToken(
            context,
            ComponentName(context, TeleVaultAudioService::class.java)
        )
        val built = suspendCancellableCoroutine<MediaController> { cont ->
            val future = MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(mc: MediaController) {
                        scope.launch {
                            if (controller === mc) {
                                runCatching { mc.removeListener(playerListener) }
                                controller = null
                                desiredPlayWhenReady = false
                                stopPositionTicker()
                                _state.update {
                                    it.copy(
                                        isPlaying = false,
                                        isBuffering = false,
                                        isLoadingFile = false
                                    )
                                }
                            }
                        }
                    }
                })
                .buildAsync()
            future.addListener(
                {
                    try {
                        cont.resume(future.get())
                    } catch (t: Throwable) {
                        if (cont.isActive) cont.resumeWithException(t)
                    }
                },
                ContextCompat.getMainExecutor(context)
            )
            cont.invokeOnCancellation {
                future.cancel(true)
            }
        }
        built.addListener(playerListener)
        controller = built
        built
    }

    private fun startPositionTicker() {
        if (positionTickerJob?.isActive == true) return
        positionTickerJob = scope.launch {
            while (isActive) {
                val ctrl = controller
                val activeId = _state.value.activeMusicTrack?.id
                if (ctrl != null && ctrl.isPlaying && (activeId == null || ctrl.currentMediaItem?.mediaId == activeId)) {
                    val pos = ctrl.currentPosition.coerceAtLeast(0L)
                    val dur = ctrl.duration.takeIf { it > 0L } ?: _state.value.durationMs
                    _state.update { current ->
                        current.copy(
                            positionMs = pos,
                            durationMs = dur
                        )
                    }
                    val now = System.currentTimeMillis()
                    if (pos >= 2_000L && consecutiveFailureCount > 0) {
                        consecutiveFailureCount = 0
                        _state.update { it.copy(consecutivePlaybackFailures = 0) }
                    }
                    if (now - lastPersistedPositionTickMs >= 2_500L) {
                        lastPersistedPositionTickMs = now
                        persistLastPositionAsync(activeId, pos, dur)
                    }
                }
                delay(350L)
            }
        }
    }

    private fun stopPositionTicker() {
        positionTickerJob?.cancel()
        positionTickerJob = null
    }

    private fun scheduleNextTrackPrebuffer() {
        val current = _state.value
        val activeId = current.activeMusicTrack?.id ?: return
        val activeList = current.effectiveQueue
        if (!current.isPlaying || current.isBuffering || activeList.size < 2) return
        val activeIdx = activeList.indexOfFirst { it.id == activeId }.takeIf { it >= 0 } ?: return
        val nextIdx = MusicQueueEngine.computeNextIndex(
            currentIndex = activeIdx,
            queueSize = activeList.size,
            shuffleEnabled = current.shuffleEnabled && current.clearedUpcomingIds.isEmpty(),
            repeatMode = current.repeatMode,
            fromTrackCompletion = false,
            shuffleOrder = shuffleOrder
        ) ?: return
        val nextCloud = activeList.getOrNull(nextIdx)?.cloudFile ?: return
        if (nextCloud.internalId == activeId || nextCloud.isOfflinePinned || nextCloud.isClientEncrypted) return

        nextTrackPrebufferJob?.cancel()
        nextTrackPrebufferJob = scope.launch(Dispatchers.IO) {
            delay(NEXT_TRACK_PREBUFFER_DELAY_MS)
            if (!isActive) return@launch
            val snap = _state.value
            if (!snap.isPlaying || snap.isBuffering || snap.activeMusicTrack?.id != activeId) {
                return@launch
            }
            storageRepository.prebufferStreamHead(nextCloud.internalId, NEXT_TRACK_PREBUFFER_BYTES)
        }
    }

    @OptIn(UnstableApi::class)
    private fun extractHttpStatusCode(error: PlaybackException): Int? {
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

    private fun shaShort(raw: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return bytes.take(10).joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "AudioPlaybackCtrl"
        private const val NEXT_TRACK_PREBUFFER_DELAY_MS = 2_500L
        private const val NEXT_TRACK_PREBUFFER_BYTES = 512L * 1024L
        private const val MAX_MEDIA3_WINDOW_BEFORE = 10
        private const val MAX_MEDIA3_WINDOW_AFTER = 25
    }
}

data class PlaybackErrorDecision(
    val shouldRetryOnce: Boolean,
    val retryDelayMs: Long = 0L,
    val shouldRefreshSource: Boolean = false,
    val statusBanner: String? = null,
    val userMessage: String
)

/**
 * Centralized, bounded playback error classifier preventing endless retry loops,
 * overlapping retries, and app crashes on corrupt or unavailable audio sources.
 */
object AudioPlaybackErrorHandler {
    private const val TRANSIENT_RETRY_DELAY_MS = 650L
    private const val MAX_RETRY_ATTEMPTS = 2
    private val BACKOFF_DELAYS_MS = longArrayOf(800L, 2_000L)

    /**
     * Backwards-compatible single-retry classifier used by unit tests and callers that do not
     * track HTTP status or multi-step refresh attempts.
     */
    fun classify(
        errorCode: Int,
        formatLabel: String?,
        fallbackMessage: String?,
        alreadyRetried: Boolean,
        wantsPlayback: Boolean
    ): PlaybackErrorDecision {
        val fmt = formatLabel?.takeIf { it.isNotBlank() } ?: "this"
        return when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> {
                if (wantsPlayback && !alreadyRetried) {
                    PlaybackErrorDecision(
                        shouldRetryOnce = true,
                        retryDelayMs = TRANSIENT_RETRY_DELAY_MS,
                        statusBanner = "Reconnecting audio stream...",
                        userMessage = "Network interrupted while streaming audio."
                    )
                } else {
                    PlaybackErrorDecision(
                        shouldRetryOnce = false,
                        userMessage = "Network interrupted while streaming audio."
                    )
                }
            }
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
            PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "This device cannot decode $fmt audio natively."
            )
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "Device audio output does not support this $fmt stream format."
            )
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "Audio file could not be found on storage."
            )
            PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "Permission to read this audio file was revoked."
            )
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "Audio stream server returned an error."
            )
            else -> PlaybackErrorDecision(
                shouldRetryOnce = false,
                userMessage = "Playback error: ${fallbackMessage?.takeIf { it.isNotBlank() } ?: "Unsupported or inaccessible $fmt file"}"
            )
        }
    }

    /**
     * Production bounded-retry classifier supporting exponential backoff and one-shot TDLib
     * file/reference refresh on transient IO, expired handles, or 403/404/410 HTTP responses.
     */
    fun classifyAttempt(
        errorCode: Int,
        httpStatusCode: Int?,
        formatLabel: String?,
        fallbackMessage: String?,
        retryAttempt: Int,
        wantsPlayback: Boolean
    ): PlaybackErrorDecision {
        val fmt = formatLabel?.takeIf { it.isNotBlank() } ?: "this"
        val canRetry = wantsPlayback && retryAttempt < MAX_RETRY_ATTEMPTS
        val delayMs = BACKOFF_DELAYS_MS.getOrElse(retryAttempt) { BACKOFF_DELAYS_MS.last() }
        val isExpiredRefHttp = httpStatusCode == 403 || httpStatusCode == 404 || httpStatusCode == 410
        val isTransientHttp = httpStatusCode == 429 || (httpStatusCode != null && httpStatusCode >= 500)

        return when (errorCode) {
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED -> {
                if (canRetry) {
                    PlaybackErrorDecision(
                        shouldRetryOnce = true,
                        retryDelayMs = delayMs,
                        shouldRefreshSource = retryAttempt >= 1,
                        statusBanner = if (retryAttempt >= 1) "Refreshing cloud stream..." else "Reconnecting audio stream...",
                        userMessage = "Network interrupted while streaming audio."
                    )
                } else {
                    PlaybackErrorDecision(
                        shouldRetryOnce = false,
                        userMessage = "Network interrupted while streaming audio. Tap Retry."
                    )
                }
            }
            PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> {
                if (wantsPlayback && retryAttempt == 0) {
                    PlaybackErrorDecision(
                        shouldRetryOnce = true,
                        retryDelayMs = delayMs,
                        shouldRefreshSource = true,
                        statusBanner = "Refreshing expired audio reference...",
                        userMessage = "Audio file could not be found on storage."
                    )
                } else {
                    PlaybackErrorDecision(
                        shouldRetryOnce = false,
                        userMessage = "Audio file could not be found on Telegram or storage."
                    )
                }
            }
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                if ((isExpiredRefHttp && wantsPlayback && retryAttempt == 0) || (isTransientHttp && canRetry)) {
                    PlaybackErrorDecision(
                        shouldRetryOnce = true,
                        retryDelayMs = delayMs,
                        shouldRefreshSource = isExpiredRefHttp,
                        statusBanner = if (isExpiredRefHttp) "Refreshing stream link..." else "Retrying audio stream...",
                        userMessage = "Audio stream server returned an error${httpStatusCode?.let { " ($it)" }.orEmpty()}."
                    )
                } else {
                    PlaybackErrorDecision(
                        shouldRetryOnce = false,
                        userMessage = "Audio stream server returned an error${httpStatusCode?.let { " ($it)" }.orEmpty()}."
                    )
                }
            }
            else -> classify(
                errorCode = errorCode,
                formatLabel = formatLabel,
                fallbackMessage = fallbackMessage,
                alreadyRetried = !canRetry,
                wantsPlayback = wantsPlayback
            )
        }
    }
}

