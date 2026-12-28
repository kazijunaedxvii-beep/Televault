package com.example

import com.example.audio.MusicMood
import com.example.audio.MusicMoodClassifier
import com.example.audio.MusicRecommendationEngine
import com.example.audio.MusicSourceType
import com.example.audio.MusicTrack
import com.example.audio.PlaybackGuard
import com.example.audio.TimeOfDayBucket
import com.example.audio.TrackListeningStats
import com.example.core.prefs.AppSettings
import com.example.ui.theme.ThemePreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackGuardThemeAndAiMixTest {

    private fun sampleTrack(
        id: String,
        title: String,
        artist: String? = null,
        albumArtist: String? = null,
        album: String? = null,
        genre: String? = null,
        durationMs: Long = 220_000L,
        isFavorite: Boolean = false
    ): MusicTrack = MusicTrack(
        id = id,
        sourceType = MusicSourceType.VAULT_CLOUD,
        title = title,
        artist = artist,
        albumArtist = albumArtist,
        album = album,
        genre = genre,
        filename = "$title.flac",
        mimeType = "audio/flac",
        formatLabel = "FLAC",
        fileSizeBytes = 25_000_000L,
        durationMs = durationMs,
        isFavorite = isFavorite
    )

    @Test
    fun playbackGuard_blocksPrematureEndAndTripsCircuitBreaker() {
        // Normal 5:23 FLAC ending at 0:00 or 1:00s is premature EOF
        assertTrue(PlaybackGuard.isPrematureEnd(positionMs = 0L, durationMs = 323_000L))
        assertTrue(PlaybackGuard.isPrematureEnd(positionMs = 1_200L, durationMs = 323_000L))
        // Legitimate near-end completion is allowed
        assertFalse(PlaybackGuard.isPrematureEnd(positionMs = 321_000L, durationMs = 323_000L))
        // Very short clips (<10s) are exempt
        assertFalse(PlaybackGuard.isPrematureEnd(positionMs = 500L, durationMs = 4_000L))

        // Circuit breaker stops cascading after MAX_CONSECUTIVE_FAILURES
        assertFalse(PlaybackGuard.shouldTripCircuitBreaker(1))
        assertFalse(PlaybackGuard.shouldTripCircuitBreaker(2))
        assertTrue(PlaybackGuard.shouldTripCircuitBreaker(PlaybackGuard.MAX_CONSECUTIVE_FAILURES))
        assertTrue(PlaybackGuard.shouldTripCircuitBreaker(5))
    }

    @Test
    fun playbackGuard_sanitizesNearEofResumePosition() {
        // Fixes the 2:49 / 2:49 flash on APT.
        assertEquals(0L, PlaybackGuard.sanitizeResumePosition(positionMs = 169_000L, durationMs = 169_000L))
        assertEquals(0L, PlaybackGuard.sanitizeResumePosition(positionMs = 168_000L, durationMs = 169_000L))
        // Normal mid-track resume stays intact
        assertEquals(74_000L, PlaybackGuard.sanitizeResumePosition(positionMs = 74_000L, durationMs = 169_000L))
        // Negative positions clamp to 0
        assertEquals(0L, PlaybackGuard.sanitizeResumePosition(positionMs = -500L, durationMs = 169_000L))
    }

    @Test
    fun themePreference_keepsExactlyThreeThemesWithBlackDefault() {
        assertEquals(3, ThemePreference.entries.size)
        assertEquals(
            listOf(ThemePreference.PURE_BLACK, ThemePreference.MIDNIGHT_DIM, ThemePreference.SOFT_LIGHT),
            ThemePreference.entries
        )
        assertEquals("Black", ThemePreference.PURE_BLACK.displayName)
        assertEquals(ThemePreference.PURE_BLACK, AppSettings().themePreference)

        // Removed themes and unknown/empty values safely migrate to Black
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("LIGHT"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("LIGHT_NEUMORPHIC"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("SYSTEM"))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue(null))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue(""))
        assertEquals(ThemePreference.PURE_BLACK, ThemePreference.fromStoredValue("LEGACY_UNKNOWN"))
        assertEquals(ThemePreference.MIDNIGHT_DIM, ThemePreference.fromStoredValue("DARK"))
        assertEquals(ThemePreference.SOFT_LIGHT, ThemePreference.fromStoredValue("SOFT_LIGHT"))
    }

    @Test
    fun aiRecommender_blocksVariousArtistsAndUnknownPlaceholders() {
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("Various Artists"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("various artist"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("Unknown Artist"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("VA"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("V/A"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("OST"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist("Audio Track"))
        assertTrue(MusicRecommendationEngine.isGenericOrPlaceholderArtist(null))
        assertFalse(MusicRecommendationEngine.isGenericOrPlaceholderArtist("Level Five"))
        assertFalse(MusicRecommendationEngine.isGenericOrPlaceholderArtist("Habib Wahid"))

        val t1 = sampleTrack("t1", "Song One", artist = "Various Artists", isFavorite = true)
        val t2 = sampleTrack("t2", "Song Two", artist = "Various Artists")
        val t3 = sampleTrack("t3", "Song Three", artist = "Unknown Artist")
        val stats = mapOf(
            "t1" to TrackListeningStats(playCount = 5, totalListenFraction = 4.5f, completionSamples = 5, meaningfulListenCount = 4)
        )
        val scored = MusicRecommendationEngine.scoreCandidates(
            tracks = listOf(t1, t2, t3),
            statsMap = stats,
            recentPickIds = emptyList(),
            currentTrackId = "t1",
            nowMs = 1_700_000_000_000L,
            timeBucket = TimeOfDayBucket.EVENING,
            anchorTrack = t1
        )
        assertTrue(scored.isNotEmpty())
        scored.forEach { candidate ->
            assertFalse(
                "Reason leaked generic artist: ${candidate.reason}",
                candidate.reason.contains("Various Artists", ignoreCase = true)
            )
            assertFalse(
                "Reason leaked unknown artist: ${candidate.reason}",
                candidate.reason.contains("Unknown Artist", ignoreCase = true)
            )
        }
    }

    @Test
    fun moodClassifier_detectsEnglishBengaliAndHindiCues() {
        val rockTrack = sampleTrack("r1", "60's Love", artist = "Level Five", genre = "Rock", durationMs = 323_000L)
        assertEquals(MusicMood.ROCK, MusicMoodClassifier.classifyMood(rockTrack))

        val banglaRoman = sampleTrack("b1", "Bhalobasa Dao", artist = "Habib Wahid")
        assertEquals("bn", MusicMoodClassifier.detectLanguageCue(banglaRoman))
        assertEquals(MusicMood.ROMANTIC, MusicMoodClassifier.classifyMood(banglaRoman))

        val banglaScript = sampleTrack("b2", "মন আমার", artist = "Unknown Artist")
        assertEquals("bn", MusicMoodClassifier.detectLanguageCue(banglaScript))

        val hindiRoman = sampleTrack("h1", "Aaj Ki Raat", artist = "Various Artists")
        assertEquals("hi", MusicMoodClassifier.detectLanguageCue(hindiRoman))

        val energetic = sampleTrack("e1", "APT.", artist = "ROSÉ", durationMs = 169_000L)
        assertEquals(MusicMood.ENERGETIC, MusicMoodClassifier.classifyMood(energetic))
    }

    @Test
    fun generateMoodAutoPlaylist_excludesAnchorDeduplicatesAndBalancesArtists() {
        val anchor = sampleTrack("anchor", "60's Love", artist = "Level Five", genre = "Rock", durationMs = 323_000L)
        val library = listOf(
            anchor,
            sampleTrack("a1", "Guitar Echo", artist = "Artcell", genre = "Rock", durationMs = 300_000L),
            sampleTrack("a2", "Heavy Dawn", artist = "Artcell", genre = "Rock", durationMs = 310_000L),
            sampleTrack("a3", "Third Artcell", artist = "Artcell", genre = "Rock", durationMs = 315_000L),
            sampleTrack("n1", "Night Highway", artist = "Nemesis", genre = "Rock", durationMs = 290_000L),
            sampleTrack("w1", "Storm Line", artist = "Warfaze", genre = "Rock", durationMs = 305_000L),
            sampleTrack("p1", "Soft Rain", artist = "Habib Wahid", genre = "Romantic", durationMs = 240_000L)
        )
        val playlist = MusicRecommendationEngine.generateMoodAutoPlaylist(
            tracks = library + library.first(), // duplicate entry
            statsMap = emptyMap(),
            recentPickIds = emptyList(),
            anchorTrack = anchor,
            nowMs = 1_700_000_000_000L,
            timeBucket = TimeOfDayBucket.NIGHT,
            maxTracks = 5
        )
        assertNotNull(playlist)
        val result = playlist!!
        assertEquals("Rock", result.moodLabel)
        assertFalse(result.orderedTrackIds.contains("anchor"))
        assertEquals(result.orderedTrackIds.distinct().size, result.orderedTrackIds.size)
        assertEquals(5, result.orderedTrackIds.size)
        assertFalse(result.reason.contains("Various Artists", ignoreCase = true))
    }

    @Test
    fun recordListenOutcome_ignoresErrorSkipsAndCountsMeaningfulListens() {
        // Error/auto skip MUST NOT increment skipCount or completionSamples
        val afterError = MusicRecommendationEngine.recordListenOutcome(
            statsMap = emptyMap(),
            trackId = "flac_1",
            listenFraction = 0.02f,
            wasSkipped = true,
            nowMs = 10_000L,
            listenedMs = 1_500L,
            fromErrorOrAuto = true
        )
        val errStats = afterError.getValue("flac_1")
        assertEquals(0, errStats.skipCount)
        assertEquals(0, errStats.completionSamples)
        assertEquals(0, errStats.meaningfulListenCount)

        // Manual early skip counts as a skip
        val afterManualSkip = MusicRecommendationEngine.recordListenOutcome(
            statsMap = afterError,
            trackId = "flac_1",
            listenFraction = 0.08f,
            wasSkipped = true,
            nowMs = 20_000L,
            listenedMs = 10_000L,
            fromErrorOrAuto = false
        )
        assertEquals(1, afterManualSkip.getValue("flac_1").skipCount)

        // Listening >= 30s counts as meaningful even if track is long
        val afterMeaningful = MusicRecommendationEngine.recordListenOutcome(
            statsMap = afterManualSkip,
            trackId = "flac_1",
            listenFraction = 0.15f,
            wasSkipped = false,
            nowMs = 50_000L,
            listenedMs = 35_000L,
            fromErrorOrAuto = false
        )
        assertEquals(1, afterMeaningful.getValue("flac_1").meaningfulListenCount)
    }
}
