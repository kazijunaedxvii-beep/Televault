package com.example

import com.example.audio.AudioMetadataReader
import com.example.audio.AudioTrackMeta
import com.example.audio.MusicQueueEngine
import com.example.audio.MusicSourceType
import com.example.audio.PersistedLocalTrack
import com.example.audio.PersistedMusicSession
import com.example.audio.PreviousTrackAction
import com.example.audio.RepeatMode
import com.example.audio.SleepTimerOption
import com.example.database.CloudFileEntity
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MusicPlayerLogicTest {

    private fun cloudTrack(
        id: String,
        name: String = "$id.mp3",
        mime: String = "audio/mpeg",
        favorite: Boolean = false,
        durationSec: Int = 180
    ) = CloudFileEntity(
        internalId = id,
        telegramChannelId = 100L,
        telegramMessageId = id.hashCode().toLong(),
        originalFilename = name,
        mimeType = mime,
        fileSize = 4_200_000L,
        sha256Hash = "sha_$id",
        uploadTimestamp = 1_700_000_000L,
        durationSeconds = durationSec,
        isFavorite = favorite
    )

    private fun localTrack(
        id: String,
        name: String = "$id.flac",
        favorite: Boolean = false
    ) = PersistedLocalTrack(
        id = id,
        uriString = "content://media/external/audio/media/$id",
        displayFilename = name,
        title = name.substringBeforeLast('.'),
        artist = "Local Artist",
        mimeType = "audio/flac",
        fileSizeBytes = 24_000_000L,
        durationMs = 245_000L,
        isFavorite = favorite,
        addedAtMs = 1_700_000_000L
    )

    @Test
    fun mergeAndOrderTracks_combinesCloudAndLocalAndExcludesPlayerDeletedCloudTracks() {
        val c1 = cloudTrack("c1", "Track One.mp3", favorite = true)
        val c2 = cloudTrack("c2", "Artist Two - Song Two.m4a", mime = "audio/mp4")
        val l1 = localTrack("l1", "Studio Master.flac", favorite = true)

        val merged = MusicQueueEngine.mergeAndOrderTracks(
            cloudTracks = listOf(c1, c2),
            localTracks = listOf(l1),
            excludedCloudIds = setOf("c2"),
            queueOrder = listOf("l1", "c1"),
            metadataMap = mapOf(
                "c1" to AudioTrackMeta(
                    internalId = "c1",
                    title = "Track One",
                    artist = "Cloud Artist",
                    durationMs = 192_000L
                )
            )
        )

        assertEquals(listOf("l1", "c1"), merged.map { it.id })
        assertEquals("FLAC", merged[0].formatLabel)
        assertEquals(MusicSourceType.DEVICE_URI, merged[0].sourceType)
        assertTrue(merged[0].isFavorite)
        assertEquals("MP3", merged[1].formatLabel)
        assertEquals("Cloud Artist", merged[1].artist)
        assertEquals(192_000L, merged[1].durationMs)
    }

    @Test
    fun previousAction_restartsCurrentWhenOverThreeSecondsOtherwiseSkipsPrevious() {
        assertEquals(
            PreviousTrackAction.RestartCurrent,
            MusicQueueEngine.computePreviousAction(
                currentPositionMs = 3_001L,
                currentIndex = 2,
                queueSize = 5,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF
            )
        )

        assertEquals(
            PreviousTrackAction.JumpToIndex(1),
            MusicQueueEngine.computePreviousAction(
                currentPositionMs = 3_000L,
                currentIndex = 2,
                queueSize = 5,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF
            )
        )

        assertEquals(
            PreviousTrackAction.JumpToIndex(4),
            MusicQueueEngine.computePreviousAction(
                currentPositionMs = 500L,
                currentIndex = 0,
                queueSize = 5,
                shuffleEnabled = false,
                repeatMode = RepeatMode.ALL
            )
        )

        assertEquals(
            PreviousTrackAction.NoOp,
            MusicQueueEngine.computePreviousAction(
                currentPositionMs = 0L,
                currentIndex = -1,
                queueSize = 0,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF
            )
        )
    }

    @Test
    fun nextIndex_respectsRepeatOffAllOneAndShuffle() {
        // Repeat OFF stops at end of queue on automatic completion
        assertNull(
            MusicQueueEngine.computeNextIndex(
                currentIndex = 3,
                queueSize = 4,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF,
                fromTrackCompletion = true
            )
        )
        // Manual Next wraps to start cleanly
        assertEquals(
            0,
            MusicQueueEngine.computeNextIndex(
                currentIndex = 3,
                queueSize = 4,
                shuffleEnabled = false,
                repeatMode = RepeatMode.OFF,
                fromTrackCompletion = false
            )
        )
        // Repeat ONE repeats current track on completion, advances on manual next
        assertEquals(
            2,
            MusicQueueEngine.computeNextIndex(
                currentIndex = 2,
                queueSize = 4,
                shuffleEnabled = false,
                repeatMode = RepeatMode.ONE,
                fromTrackCompletion = true
            )
        )
        assertEquals(
            3,
            MusicQueueEngine.computeNextIndex(
                currentIndex = 2,
                queueSize = 4,
                shuffleEnabled = false,
                repeatMode = RepeatMode.ONE,
                fromTrackCompletion = false
            )
        )
        // Repeat ALL wraps on completion
        assertEquals(
            0,
            MusicQueueEngine.computeNextIndex(
                currentIndex = 3,
                queueSize = 4,
                shuffleEnabled = false,
                repeatMode = RepeatMode.ALL,
                fromTrackCompletion = true
            )
        )

        // Shuffle order navigation
        val shuffleOrder = MusicQueueEngine.buildShuffleOrder(queueSize = 5, anchorIndex = 2, random = Random(42))
        assertEquals(2, shuffleOrder.first())
        assertEquals(5, shuffleOrder.toSet().size)
        val expectedSecond = shuffleOrder[1]
        assertEquals(
            expectedSecond,
            MusicQueueEngine.computeNextIndex(
                currentIndex = 2,
                queueSize = 5,
                shuffleEnabled = true,
                repeatMode = RepeatMode.OFF,
                fromTrackCompletion = true,
                shuffleOrder = shuffleOrder
            )
        )
    }

    @Test
    fun seekDelta_clampsMinus10AndPlus10WithinTrackBounds() {
        assertEquals(0L, MusicQueueEngine.clampSeekDelta(currentMs = 4_500L, deltaMs = -10_000L, durationMs = 120_000L))
        assertEquals(15_000L, MusicQueueEngine.clampSeekDelta(currentMs = 25_000L, deltaMs = -10_000L, durationMs = 120_000L))
        assertEquals(120_000L, MusicQueueEngine.clampSeekDelta(currentMs = 115_000L, deltaMs = 10_000L, durationMs = 120_000L))
        assertEquals(55_000L, MusicQueueEngine.clampSeekDelta(currentMs = 45_000L, deltaMs = 10_000L, durationMs = 120_000L))
    }

    @Test
    fun speedAndSleepOptions_clampAndCycleProperly() {
        assertEquals(0.75f, MusicQueueEngine.clampPlaybackSpeed(0.5f), 0.001f)
        assertEquals(1.25f, MusicQueueEngine.clampPlaybackSpeed(1.22f), 0.001f)
        assertEquals("1x", MusicQueueEngine.formatSpeedChipLabel(1.0f))
        assertEquals("1.5x", MusicQueueEngine.formatSpeedChipLabel(1.5f))

        assertEquals(RepeatMode.ALL, RepeatMode.OFF.next())
        assertEquals(RepeatMode.ONE, RepeatMode.ALL.next())
        assertEquals(RepeatMode.OFF, RepeatMode.ONE.next())

        assertEquals(15L * 60_000L, SleepTimerOption.MIN_15.durationMs)
        assertEquals(30L * 60_000L, SleepTimerOption.MIN_30.durationMs)
        assertEquals(60L * 60_000L, SleepTimerOption.MIN_60.durationMs)
    }

    @Test
    fun formatInferenceAndFilenameParsing_coverCommonAudioTypes() {
        assertEquals("MP3", MusicQueueEngine.inferAudioFormatLabel("song.mp3", "audio/mpeg"))
        assertEquals("OPUS", MusicQueueEngine.inferAudioFormatLabel("voice_note", "audio/opus"))
        assertEquals("M4A", MusicQueueEngine.inferAudioFormatLabel("track", "audio/mp4"))
        assertEquals("Daft Punk" to "Get Lucky", AudioMetadataReader.parseArtistAndTitleFromFilename("Daft Punk - Get Lucky.flac"))
    }

    @Test
    fun persistedMusicSession_roundTripSerializesAllPlayerPreferences() {
        val original = PersistedMusicSession(
            localTracks = listOf(localTrack("song1", "My Song.mp3", favorite = true)),
            queueOrder = listOf("song1", "cloud_9"),
            excludedCloudIds = setOf("cloud_removed"),
            lastTrackId = "song1",
            lastPositionMs = 48_500L,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ALL,
            playbackSpeed = 1.25f
        )
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val encoded = json.encodeToString(original)
        val decoded = json.decodeFromString<PersistedMusicSession>(encoded)

        assertEquals(original, decoded)
        assertFalse("cloud_removed" in decoded.queueOrder)
    }
}
