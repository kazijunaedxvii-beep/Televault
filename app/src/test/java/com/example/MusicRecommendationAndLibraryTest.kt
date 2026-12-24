package com.example

import com.example.audio.AudioEqualizerController
import com.example.audio.LibrarySortMode
import com.example.audio.MusicQueueEngine
import com.example.audio.MusicRecommendationEngine
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.audio.PersistedMusicSession
import com.example.audio.RepeatMode
import com.example.audio.TimeOfDayBucket
import com.example.audio.TrackListeningStats
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicRecommendationAndLibraryTest {

    private fun track(
        id: String,
        title: String = "Track $id",
        artist: String? = "Artist $id",
        album: String? = "Album $id",
        favorite: Boolean = false,
        playCount: Int = 0,
        lastPlayedAtMs: Long = 0L,
        addedAtMs: Long = 0L
    ) = MusicTrack(
        id = id,
        sourceType = MusicSourceType.VAULT_CLOUD,
        title = title,
        artist = artist,
        album = album,
        filename = "$id.mp3",
        mimeType = "audio/mpeg",
        formatLabel = "MP3",
        fileSizeBytes = 3_500_000L,
        durationMs = 210_000L,
        isFavorite = favorite,
        playCount = playCount,
        lastPlayedAtMs = lastPlayedAtMs,
        addedAtMs = addedAtMs
    )

    @Test
    fun recommendation_boostsFavoritesAndSimilarArtistAndGeneratesReason() {
        val now = 10_000_000_000L
        val likedSeed = track("t1", title = "Starlight", artist = "Daft Punk", album = "Discovery", favorite = true)
        val sameArtist = track("t2", title = "Voyager", artist = "Daft Punk", album = "Discovery")
        val unrelated = track("t3", title = "Random Song", artist = "Other Band", album = "Other Album")

        val stats = mapOf(
            "t1" to TrackListeningStats(playCount = 5, totalListenFraction = 4.8f, completionSamples = 5, lastPlayedAtMs = now - 60_000L)
        )

        val picked = MusicRecommendationEngine.pickOffline(
            tracks = listOf(likedSeed, sameArtist, unrelated),
            statsMap = stats,
            recentPickIds = emptyList(),
            currentTrackId = "t1",
            nowMs = now,
            timeBucket = TimeOfDayBucket.EVENING
        )

        assertNotNull(picked)
        assertEquals("t2", picked?.trackId)
        assertTrue(picked?.reason?.contains("Daft Punk") == true)
    }

    @Test
    fun recommendation_penalizesRecentSkipsStronglyComparedToCompletedTrack() {
        val now = 10_000_000_000L
        val skipped = track("s1", title = "Skipped", artist = "Band A")
        val completed = track("c1", title = "Finished", artist = "Band B")

        val stats = mapOf(
            "s1" to TrackListeningStats(
                playCount = 3,
                totalListenFraction = 0.3f,
                completionSamples = 3,
                skipCount = 3,
                lastSkippedAtMs = now - 30_000L,
                lastPlayedAtMs = now - 30_000L
            ),
            "c1" to TrackListeningStats(
                playCount = 3,
                totalListenFraction = 2.9f,
                completionSamples = 3,
                skipCount = 0,
                lastPlayedAtMs = now - 3600_000L * 24
            )
        )

        val scored = MusicRecommendationEngine.scoreCandidates(
            tracks = listOf(skipped, completed),
            statsMap = stats,
            recentPickIds = emptyList(),
            currentTrackId = null,
            nowMs = now
        )

        assertEquals("c1", scored.first().track.id)
        assertTrue(scored.first().score > scored.last().score + 20.0)
    }

    @Test
    fun recommendation_neverRepeatsLast20PicksWhenOtherTracksExist() {
        val now = 10_000_000_000L
        val tracks = (1..25).map { i ->
            track(id = "id_$i", title = "Song $i", favorite = i <= 20)
        }
        val last20 = (1..20).map { "id_$it" }

        val picked = MusicRecommendationEngine.pickOffline(
            tracks = tracks,
            statsMap = emptyMap(),
            recentPickIds = last20,
            currentTrackId = "id_21",
            nowMs = now
        )

        assertNotNull(picked)
        assertFalse(picked!!.trackId in last20)
        assertFalse(picked.trackId == "id_21")
    }

    @Test
    fun appendRecentAiPick_capsAt20AndMovesPickedToFront() {
        val existing = (1..20).map { "t$it" }
        val updated1 = MusicRecommendationEngine.appendRecentAiPick(existing, "t21")
        assertEquals(20, updated1.size)
        assertEquals("t21", updated1.first())
        assertFalse("t20" in updated1)

        val updated2 = MusicRecommendationEngine.appendRecentAiPick(updated1, "t5")
        assertEquals(20, updated2.size)
        assertEquals("t5", updated2.first())
        assertEquals(1, updated2.count { it == "t5" })
    }

    @Test
    fun recommendation_timeOfDayAffinityPrefersMatchingListeningHour() {
        val now = 10_000_000_000L
        val nightTrack = track("n1", title = "Midnight", artist = "Artist N")
        val morningTrack = track("m1", title = "Sunrise", artist = "Artist M")

        val stats = mapOf(
            "n1" to TrackListeningStats(
                playCount = 4,
                totalListenFraction = 3.2f,
                completionSamples = 4,
                lastPlayedAtMs = now - 86_400_000L,
                timeOfDayCounts = mapOf(TimeOfDayBucket.NIGHT to 4)
            ),
            "m1" to TrackListeningStats(
                playCount = 4,
                totalListenFraction = 3.2f,
                completionSamples = 4,
                lastPlayedAtMs = now - 86_400_000L,
                timeOfDayCounts = mapOf(TimeOfDayBucket.MORNING to 4)
            )
        )

        val nightPick = MusicRecommendationEngine.pickOffline(
            tracks = listOf(morningTrack, nightTrack),
            statsMap = stats,
            recentPickIds = emptyList(),
            currentTrackId = null,
            nowMs = now,
            timeBucket = TimeOfDayBucket.NIGHT
        )
        assertEquals("n1", nightPick?.trackId)

        val morningPick = MusicRecommendationEngine.pickOffline(
            tracks = listOf(morningTrack, nightTrack),
            statsMap = stats,
            recentPickIds = emptyList(),
            currentTrackId = null,
            nowMs = now,
            timeBucket = TimeOfDayBucket.MORNING
        )
        assertEquals("m1", morningPick?.trackId)
    }

    @Test
    fun recordPlayStartAndOutcome_updatesStatsCorrectly() {
        val t0 = 5_000_000_000L
        val s1 = MusicRecommendationEngine.recordPlayStart(
            statsMap = emptyMap(),
            trackId = "a",
            nowMs = t0,
            timeBucket = TimeOfDayBucket.EVENING
        )
        val s2 = MusicRecommendationEngine.recordListenOutcome(
            statsMap = s1,
            trackId = "a",
            listenFraction = 0.2f,
            wasSkipped = true,
            nowMs = t0 + 15_000L
        )
        val s3 = MusicRecommendationEngine.recordListenOutcome(
            statsMap = s2,
            trackId = "a",
            listenFraction = 1.0f,
            wasSkipped = false,
            nowMs = t0 + 250_000L
        )

        val stat = s3["a"]!!
        assertEquals(1, stat.playCount)
        assertEquals(1, stat.skipCount)
        assertEquals(2, stat.completionSamples)
        assertEquals(0.6f, stat.averageCompletionRate, 0.001f)
        assertEquals(1, stat.timeOfDayCounts[TimeOfDayBucket.EVENING])
    }

    @Test
    fun filterAndSortLibrary_supportsSearchFavoritesAndAllSortModes() {
        val tracks = listOf(
            track("1", title = "Zebra", artist = "Alpha", favorite = true, playCount = 10, lastPlayedAtMs = 3000L),
            track("2", title = "Apple", artist = "Beta", favorite = false, playCount = 25, lastPlayedAtMs = 1000L),
            track("3", title = "Mango", artist = "Alpha", favorite = true, playCount = 2, lastPlayedAtMs = 5000L)
        )

        assertEquals(
            listOf("3", "1", "2"),
            MusicQueueEngine.filterAndSortLibrary(tracks, "", LibrarySortMode.RECENT, false).map { it.id }
        )
        assertEquals(
            listOf("2", "1", "3"),
            MusicQueueEngine.filterAndSortLibrary(tracks, "", LibrarySortMode.MOST_PLAYED, false).map { it.id }
        )
        assertEquals(
            listOf("2", "3", "1"),
            MusicQueueEngine.filterAndSortLibrary(tracks, "", LibrarySortMode.TITLE, false).map { it.id }
        )
        assertEquals(
            listOf("3", "1"),
            MusicQueueEngine.filterAndSortLibrary(tracks, "alpha", LibrarySortMode.RECENT, true).map { it.id }
        )
    }

    @Test
    fun equalizerPresetsAndSessionRoundTrip_workCleanly() {
        val bassBands = AudioEqualizerController.presetBandsFor("Bass Boost", 5)
        assertEquals(5, bassBands.size)
        assertTrue(bassBands.first() > bassBands.last())

        val original = PersistedMusicSession(
            lastTrackId = "t1",
            lastPositionMs = 42_000L,
            shuffleEnabled = true,
            repeatMode = RepeatMode.ONE,
            sortMode = LibrarySortMode.MOST_PLAYED,
            favoritesOnlyFilter = true,
            recentAiPickIds = listOf("t1", "t2"),
            aiOnlineModeEnabled = true,
            lastAiPickReason = "Because you like Daft Punk",
            equalizerPreset = "Bass Boost",
            equalizerEnabled = true,
            trackStats = mapOf(
                "t1" to TrackListeningStats(
                    playCount = 3,
                    totalListenFraction = 2.7f,
                    completionSamples = 3,
                    timeOfDayCounts = mapOf(TimeOfDayBucket.EVENING to 2)
                )
            )
        )
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val decoded = json.decodeFromString<PersistedMusicSession>(json.encodeToString(original))
        assertEquals(original, decoded)
    }
}
