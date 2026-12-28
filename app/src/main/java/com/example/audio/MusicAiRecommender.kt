package com.example.audio

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.util.Calendar
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

data class AiTrackRecommendation(
    val trackId: String,
    val title: String,
    val reason: String,
    val score: Double,
    val usedOnlineModel: Boolean = false
)

data class ScoredTrackCandidate(
    val track: MusicTrack,
    val score: Double,
    val reason: String
)

enum class MusicMood(val label: String) {
    ROCK("Rock"),
    CHILL("Chill"),
    ROMANTIC("Romantic"),
    ENERGETIC("Energetic"),
    MELANCHOLIC("Melancholic"),
    FOCUS("Focus"),
    LATE_NIGHT("Late Night"),
    FEEL_GOOD("Feel Good"),
    DESI_VIBES("Desi Vibes")
}

data class AiMoodPlaylistResult(
    val name: String,
    val moodLabel: String,
    val reason: String,
    val anchorTrackId: String?,
    val orderedTrackIds: List<String>,
    val usedOnlineModel: Boolean = false
)

/**
 * Deterministic offline mood, vibe, and language cue classifier working across mixed libraries
 * (English, Bengali, Hindi/Urdu, etc.) with zero network dependency.
 */
object MusicMoodClassifier {

    private val BENGALI_SCRIPT_REGEX = Regex("[\\u0980-\\u09FF]")
    private val DEVANAGARI_SCRIPT_REGEX = Regex("[\\u0900-\\u097F]")

    private val BENGALI_ROMAN_CUES = setOf(
        "bhalobasa", "valobasa", "bhalobasha", "tumi", "ami", "mon", "dekona", "aamay", "amay",
        "shono", "chokh", "bristi", "brishti", "megla", "meghla", "kobita", "gaan", "preme",
        "bhule", "haway", "prithibi", "shoroter", "akash", "jochona", "pakhi", "bondhu", "shotti"
    )
    private val HINDI_ROMAN_CUES = setOf(
        "pyar", "pyaar", "ishq", "dil", "aaj", "raat", "ki", "tera", "mera", "tere", "mere",
        "tum", "hum", "aadat", "yaad", "zindagi", "mohabbat", "jaan", "sanam", "khuda", "duniya",
        "pal", "sapna", "chaahat", "saath", "hawa", "barish", "tu", "naina", "deewana", "shayad"
    )

    private val ROCK_KEYWORDS = setOf(
        "rock", "metal", "punk", "grunge", "alt", "alternative", "indie", "band", "guitar",
        "heavy", "hard", "progressive", "prog", "acoustic rock", "classic rock", "artcell",
        "warface", "warfaze", "aurthohin", "nemesis", "level five", "shironamhin", "linkin",
        "metallica", "nirvana", "radiohead", "oasis", "coldplay", "led zeppelin", "pink floyd"
    )
    private val ROMANTIC_KEYWORDS = setOf(
        "love", "romance", "romantic", "heart", "valentine", "bhalobasa", "valobasa", "pyar",
        "ishq", "dil", "sweet", "darling", "baby", "kiss", "forever", "yours", "dekona", "aamay",
        "saath", "mohabbat", "chaahat", "jaan", "sanam", "habib", "arjit", "arijit", "shreya",
        "atif", "aadat"
    )
    private val ENERGETIC_KEYWORDS = setOf(
        "party", "dance", "club", "edm", "electro", "trap", "hip hop", "hip-hop", "rap",
        "pop", "banger", "remix", "fast", "upbeat", "apt", "night out", "beat", "bass",
        "workout", "gym", "run", "power", "fire", "raat", "aaj ki raat", "groove", "funk",
        "disco", "house", "techno"
    )
    private val MELANCHOLIC_KEYWORDS = setOf(
        "sad", "cry", "alone", "lonely", "broken", "tear", "tears", "pain", "miss", "goodbye",
        "fade", "lost", "rain", "bristi", "brishti", "yaad", "dard", "tanhai", "bewafa",
        "empty", "hollow", "memories", "ghost", "blue", "melancholy", "sorrow", "hurt", "sorry"
    )
    private val CHILL_KEYWORDS = setOf(
        "chill", "lofi", "lo-fi", "ambient", "acoustic", "calm", "soft", "relax", "breeze",
        "slow", "sunset", "ocean", "drift", "cloud", "dream", "easy", "unplugged", "mellow",
        "peace", "quiet", "jazz", "bossa", "soul", "r&b", "rnb"
    )
    private val FOCUS_KEYWORDS = setOf(
        "instrumental", "piano", "classical", "study", "focus", "score", "symphony", "violin",
        "cello", "flute", "meditation", "soundtrack", "theme", "orchestra", "solo", "minimal"
    )
    private val LATE_NIGHT_KEYWORDS = setOf(
        "night", "midnight", "late", "moon", "star", "stars", "dark", "shadow", "neon",
        "drive", "sleep", "lullaby", "raat", "jochona", "chand", "after hours", "3am", "2am"
    )

    fun detectLanguageCue(track: MusicTrack): String {
        val raw = listOfNotNull(track.title, track.artist, track.album, track.genre, track.filename)
            .joinToString(" ")
        if (BENGALI_SCRIPT_REGEX.containsMatchIn(raw)) return "bn"
        if (DEVANAGARI_SCRIPT_REGEX.containsMatchIn(raw)) return "hi"
        val tokens = tokenize(raw)
        val bnHits = tokens.count { it in BENGALI_ROMAN_CUES }
        val hiHits = tokens.count { it in HINDI_ROMAN_CUES }
        return when {
            bnHits > 0 && bnHits >= hiHits -> "bn"
            hiHits > 0 -> "hi"
            else -> "en"
        }
    }

    fun classifyMood(track: MusicTrack, timeBucket: TimeOfDayBucket? = null): MusicMood {
        val combined = listOfNotNull(
            track.genre,
            track.title,
            track.artist.takeUnless { MusicRecommendationEngine.isGenericOrPlaceholderArtist(it) },
            track.album,
            track.filename
        ).joinToString(" ").lowercase()
        val tokens = tokenize(combined)

        fun hits(keywords: Set<String>): Int = keywords.count { kw ->
            if (' ' in kw || '-' in kw) combined.contains(kw) else kw in tokens
        }

        val scores = linkedMapOf(
            MusicMood.ROCK to (hits(ROCK_KEYWORDS) * 3 + if (track.durationMs in 240_000L..480_000L) 1 else 0),
            MusicMood.ROMANTIC to hits(ROMANTIC_KEYWORDS) * 3,
            MusicMood.ENERGETIC to (hits(ENERGETIC_KEYWORDS) * 3 + if (track.durationMs in 90_000L..210_000L) 1 else 0),
            MusicMood.MELANCHOLIC to hits(MELANCHOLIC_KEYWORDS) * 3,
            MusicMood.CHILL to (hits(CHILL_KEYWORDS) * 3 + if (track.durationMs in 210_000L..360_000L) 1 else 0),
            MusicMood.FOCUS to (hits(FOCUS_KEYWORDS) * 3 + if (track.durationMs > 300_000L) 1 else 0),
            MusicMood.LATE_NIGHT to (hits(LATE_NIGHT_KEYWORDS) * 3 + if (timeBucket == TimeOfDayBucket.NIGHT) 1 else 0)
        )

        val best = scores.maxByOrNull { it.value }
        if (best != null && best.value >= 2) {
            return best.key
        }
        val lang = detectLanguageCue(track)
        if (lang == "bn" || lang == "hi") {
            return MusicMood.DESI_VIBES
        }
        return when (timeBucket) {
            TimeOfDayBucket.NIGHT -> MusicMood.LATE_NIGHT
            TimeOfDayBucket.MORNING -> MusicMood.FEEL_GOOD
            TimeOfDayBucket.EVENING -> MusicMood.CHILL
            else -> MusicMood.FEEL_GOOD
        }
    }

    private fun tokenize(text: String): Set<String> =
        text.lowercase()
            .split(Regex("[^a-z0-9\\u0980-\\u09FF\\u0900-\\u097F]+"))
            .filter { it.length >= 2 }
            .toSet()
}

/**
 * Pure on-device taste scoring and mood auto-playlist engine for "AI Pick For Me".
 * Filters out generic placeholder artists ("Various Artists", "Unknown Artist", etc.)
 * and works 100% offline.
 */
object MusicRecommendationEngine {

    const val MAX_RECENT_PICKS = 20
    const val MEANINGFUL_LISTEN_MS = 30_000L
    const val MEANINGFUL_LISTEN_FRACTION = 0.50f
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val SKIP_DECAY_WINDOW_MS = 7L * DAY_MS

    // Weights tuned so favorites, completion rate, meaningful listens, and real artist/album similarity dominate,
    // while manual early skips strongly suppress a track (error/auto skips are never penalized).
    private const val WEIGHT_FAVORITE = 38.0
    private const val WEIGHT_COMPLETION = 24.0
    private const val WEIGHT_MEANINGFUL_LISTEN = 14.0
    private const val WEIGHT_MANUAL_SELECT = 10.0
    private const val WEIGHT_REPLAY = 12.0
    private const val WEIGHT_PLAYLIST_SAVE = 10.0
    private const val WEIGHT_SEARCH_HIT = 8.0
    private const val WEIGHT_ARTIST_AFFINITY = 22.0
    private const val WEIGHT_ALBUM_AFFINITY = 16.0
    private const val WEIGHT_TIME_OF_DAY = 12.0
    private const val WEIGHT_FRESHNESS = 10.0
    private const val WEIGHT_POPULARITY = 8.0
    private const val WEIGHT_MOOD_MATCH = 28.0
    private const val WEIGHT_LANGUAGE_MATCH = 16.0
    private const val WEIGHT_ERA_MATCH = 10.0
    private const val WEIGHT_DURATION_MATCH = 8.0
    private const val PENALTY_HISTORICAL_SKIP = 8.0
    private const val PENALTY_RECENT_SKIP_MAX = 40.0

    private val GENERIC_ARTIST_VALUES = setOf(
        "various artists",
        "various artist",
        "various",
        "va",
        "v/a",
        "v.a.",
        "v.a",
        "unknown artist",
        "unknown",
        "audio track",
        "track",
        "untitled",
        "artist",
        "none",
        "n/a",
        "na",
        "null",
        "compilation",
        "soundtrack",
        "ost",
        "original soundtrack"
    )

    /**
     * Returns true when [raw] is blank, an internal/technical code, or a generic placeholder
     * like "Various Artists" / "Unknown Artist" that must NEVER poison recommendations or pills.
     */
    fun isGenericOrPlaceholderArtist(raw: String?): Boolean {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return true
        val lower = cleaned.lowercase().replace(Regex("\\s+"), " ")
        if (lower in GENERIC_ARTIST_VALUES) return true
        if (lower.startsWith("various artist")) return true
        if (lower.startsWith("unknown artist")) return true
        if (AudioMetadataNormalizer.isInternalOrTechnicalCode(cleaned)) return true
        return false
    }

    /**
     * Returns a clean real artist name suitable for preference indexing and UI pills,
     * or `null` if missing or generic/placeholder.
     */
    fun realArtistOrNull(track: MusicTrack): String? {
        val primary = track.artist?.trim()
        if (!isGenericOrPlaceholderArtist(primary)) return primary
        val albumArtist = track.albumArtist?.trim()
        if (!isGenericOrPlaceholderArtist(albumArtist)) return albumArtist
        return null
    }

    fun realAlbumOrNull(track: MusicTrack): String? {
        val cleaned = track.album?.trim().orEmpty()
        if (cleaned.isEmpty()) return null
        val lower = cleaned.lowercase()
        if (lower in setOf("unknown album", "unknown", "none", "n/a", "untitled", "single")) return null
        if (AudioMetadataNormalizer.isInternalOrTechnicalCode(cleaned)) return null
        return cleaned
    }

    fun currentTimeBucket(nowMs: Long = System.currentTimeMillis()): TimeOfDayBucket {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return TimeOfDayBucket.fromHourOfDay(cal.get(Calendar.HOUR_OF_DAY))
    }

    fun recordPlayStart(
        statsMap: Map<String, TrackListeningStats>,
        trackId: String,
        nowMs: Long,
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs),
        isManualSelect: Boolean = false,
        isReplay: Boolean = false
    ): Map<String, TrackListeningStats> {
        val existing = statsMap[trackId] ?: TrackListeningStats()
        val updatedBuckets = existing.timeOfDayCounts.toMutableMap()
        updatedBuckets[timeBucket] = (updatedBuckets[timeBucket] ?: 0) + 1
        return statsMap + (trackId to existing.copy(
            playCount = existing.playCount + 1,
            lastPlayedAtMs = nowMs,
            timeOfDayCounts = updatedBuckets,
            manualSelectCount = existing.manualSelectCount + if (isManualSelect) 1 else 0,
            replayCount = existing.replayCount + if (isReplay) 1 else 0
        ))
    }

    fun recordListenOutcome(
        statsMap: Map<String, TrackListeningStats>,
        trackId: String,
        listenFraction: Float,
        wasSkipped: Boolean,
        nowMs: Long,
        listenedMs: Long = 0L,
        fromErrorOrAuto: Boolean = false
    ): Map<String, TrackListeningStats> {
        val clampedFraction = listenFraction.coerceIn(0f, 1f)
        val existing = statsMap[trackId] ?: TrackListeningStats()
        // Never penalize error-driven or automated skips.
        val countAsManualSkip = wasSkipped && !fromErrorOrAuto
        val isMeaningfulListen = !countAsManualSkip &&
            (clampedFraction >= MEANINGFUL_LISTEN_FRACTION || listenedMs >= MEANINGFUL_LISTEN_MS)
        val updated = existing.copy(
            totalListenFraction = existing.totalListenFraction + if (fromErrorOrAuto) 0f else clampedFraction,
            completionSamples = existing.completionSamples + if (fromErrorOrAuto) 0 else 1,
            skipCount = if (countAsManualSkip) existing.skipCount + 1 else existing.skipCount,
            lastSkippedAtMs = if (countAsManualSkip) nowMs else existing.lastSkippedAtMs,
            lastPlayedAtMs = maxOf(existing.lastPlayedAtMs, nowMs),
            meaningfulListenCount = existing.meaningfulListenCount + if (isMeaningfulListen) 1 else 0
        )
        return statsMap + (trackId to updated)
    }

    fun recordPlaylistSave(
        statsMap: Map<String, TrackListeningStats>,
        trackIds: Collection<String>
    ): Map<String, TrackListeningStats> {
        if (trackIds.isEmpty()) return statsMap
        val mutable = statsMap.toMutableMap()
        for (id in trackIds) {
            val existing = mutable[id] ?: TrackListeningStats()
            mutable[id] = existing.copy(playlistSaveCount = existing.playlistSaveCount + 1)
        }
        return mutable
    }

    fun recordSearchHits(
        statsMap: Map<String, TrackListeningStats>,
        trackIds: Collection<String>
    ): Map<String, TrackListeningStats> {
        if (trackIds.isEmpty()) return statsMap
        val mutable = statsMap.toMutableMap()
        for (id in trackIds.take(15)) {
            val existing = mutable[id] ?: TrackListeningStats()
            mutable[id] = existing.copy(searchHitCount = existing.searchHitCount + 1)
        }
        return mutable
    }

    fun appendRecentAiPick(existingPicks: List<String>, pickedId: String): List<String> {
        return (listOf(pickedId) + existingPicks.filterNot { it == pickedId }).take(MAX_RECENT_PICKS)
    }

    fun scoreCandidates(
        tracks: List<MusicTrack>,
        statsMap: Map<String, TrackListeningStats>,
        recentPickIds: List<String>,
        currentTrackId: String?,
        nowMs: Long,
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs),
        anchorTrack: MusicTrack? = null
    ): List<ScoredTrackCandidate> {
        if (tracks.isEmpty()) return emptyList()

        // Exclude last 20 AI picks and the currently playing track when alternatives exist.
        val blockedRecent = recentPickIds.take(MAX_RECENT_PICKS).toSet()
        val primaryPool = tracks.filter { it.id !in blockedRecent && it.id != currentTrackId }
        val pool = when {
            primaryPool.isNotEmpty() -> primaryPool
            tracks.any { it.id != currentTrackId } -> {
                val nonCurrent = tracks.filter { it.id != currentTrackId }
                val mostRecentCutoff = (nonCurrent.size / 2).coerceAtLeast(1)
                val veryRecent = recentPickIds.take(mostRecentCutoff).toSet()
                nonCurrent.filter { it.id !in veryRecent }.ifEmpty { nonCurrent }
            }
            else -> tracks
        }

        val resolvedAnchor = anchorTrack ?: currentTrackId?.let { id -> tracks.firstOrNull { it.id == id } }
        val anchorMood = resolvedAnchor?.let { MusicMoodClassifier.classifyMood(it, timeBucket) }
        val anchorLang = resolvedAnchor?.let { MusicMoodClassifier.detectLanguageCue(it) }
        val anchorYear = resolvedAnchor?.year?.takeIf { it in 1900..2100 }
        val anchorDurMs = resolvedAnchor?.durationMs?.takeIf { it > 0L }

        // Build affinity maps from user's favorited & meaningfully listened tracks (NEVER generic artists).
        val artistAffinity = mutableMapOf<String, Pair<Double, String>>() // normalized -> (score, display)
        val albumAffinity = mutableMapOf<String, Pair<Double, String>>()
        val maxPlayCount = tracks.maxOfOrNull { statsMap[it.id]?.playCount ?: 0 }?.coerceAtLeast(1) ?: 1

        for (track in tracks) {
            val stats = statsMap[track.id] ?: continue
            val seedWeight = (if (track.isFavorite) 1.4 else 0.0) +
                (stats.averageCompletionRate * 1.1) +
                (stats.meaningfulListenCount.coerceAtMost(5) * 0.22) +
                (stats.manualSelectCount.coerceAtMost(4) * 0.15) +
                (stats.replayCount.coerceAtMost(4) * 0.18) +
                (stats.playlistSaveCount.coerceAtMost(3) * 0.16) +
                (stats.playCount.toDouble() / maxPlayCount.toDouble() * 0.5) -
                (stats.skipCount * 0.18)
            if (seedWeight <= 0.25) continue

            val artistName = realArtistOrNull(track)
            if (artistName != null) {
                val artistKey = artistName.lowercase()
                val prev = artistAffinity[artistKey]?.first ?: 0.0
                artistAffinity[artistKey] = (prev + seedWeight) to artistName
            }
            val albumName = realAlbumOrNull(track)
            if (albumName != null) {
                val albumKey = albumName.lowercase()
                val prev = albumAffinity[albumKey]?.first ?: 0.0
                albumAffinity[albumKey] = (prev + seedWeight) to albumName
            }
        }
        // Include favorited tracks even if they have zero playback stats yet.
        for (track in tracks) {
            if (!track.isFavorite) continue
            val artistName = realArtistOrNull(track)
            if (artistName != null) {
                val artistKey = artistName.lowercase()
                if (artistKey !in artistAffinity) {
                    artistAffinity[artistKey] = 1.4 to artistName
                }
            }
            val albumName = realAlbumOrNull(track)
            if (albumName != null) {
                val albumKey = albumName.lowercase()
                if (albumKey !in albumAffinity) {
                    albumAffinity[albumKey] = 1.2 to albumName
                }
            }
        }

        val maxArtistAffinity = artistAffinity.values.maxOfOrNull { it.first }?.coerceAtLeast(1.0) ?: 1.0
        val maxAlbumAffinity = albumAffinity.values.maxOfOrNull { it.first }?.coerceAtLeast(1.0) ?: 1.0

        return pool.map { track ->
            val stats = statsMap[track.id]
            val artistReal = realArtistOrNull(track)
            val albumReal = realAlbumOrNull(track)
            val artistKey = artistReal?.lowercase()
            val albumKey = albumReal?.lowercase()

            val favoriteScore = if (track.isFavorite) WEIGHT_FAVORITE else 0.0
            val completionScore = (stats?.averageCompletionRate ?: 0.45f).toDouble() * WEIGHT_COMPLETION
            val meaningfulScore = ((stats?.meaningfulListenCount ?: 0).coerceAtMost(6) / 6.0) * WEIGHT_MEANINGFUL_LISTEN
            val manualScore = ((stats?.manualSelectCount ?: 0).coerceAtMost(5) / 5.0) * WEIGHT_MANUAL_SELECT
            val replayScore = ((stats?.replayCount ?: 0).coerceAtMost(5) / 5.0) * WEIGHT_REPLAY
            val saveScore = ((stats?.playlistSaveCount ?: 0).coerceAtMost(4) / 4.0) * WEIGHT_PLAYLIST_SAVE
            val searchScore = ((stats?.searchHitCount ?: 0).coerceAtMost(4) / 4.0) * WEIGHT_SEARCH_HIT

            val artistHit = artistKey?.let { artistAffinity[it] }
            val hasOtherTrackByArtist = artistHit != null && tracks.any {
                it.id != track.id && realArtistOrNull(it)?.lowercase() == artistKey &&
                    (it.isFavorite || (statsMap[it.id]?.averageCompletionRate ?: 0f) >= 0.55f ||
                        (statsMap[it.id]?.meaningfulListenCount ?: 0) > 0)
            }
            val artistScore = if (hasOtherTrackByArtist && artistHit != null) {
                (artistHit.first / maxArtistAffinity).coerceIn(0.0, 1.0) * WEIGHT_ARTIST_AFFINITY
            } else 0.0

            val albumHit = albumKey?.let { albumAffinity[it] }
            val hasOtherTrackOnAlbum = albumHit != null && tracks.any {
                it.id != track.id && realAlbumOrNull(it)?.lowercase() == albumKey &&
                    (it.isFavorite || (statsMap[it.id]?.averageCompletionRate ?: 0f) >= 0.55f)
            }
            val albumScore = if (hasOtherTrackOnAlbum && albumHit != null) {
                (albumHit.first / maxAlbumAffinity).coerceIn(0.0, 1.0) * WEIGHT_ALBUM_AFFINITY
            } else 0.0

            val totalBucketPlays = stats?.timeOfDayCounts?.values?.sum() ?: 0
            val bucketPlays = stats?.timeOfDayCounts?.get(timeBucket) ?: 0
            val timeOfDayScore = if (totalBucketPlays > 0) {
                (bucketPlays.toDouble() / totalBucketPlays.toDouble()) * WEIGHT_TIME_OF_DAY
            } else 0.0

            val freshnessScore = if (stats == null || stats.lastPlayedAtMs <= 0L) {
                WEIGHT_FRESHNESS * 0.85
            } else {
                val ageMs = (nowMs - stats.lastPlayedAtMs).coerceAtLeast(0L)
                (ageMs.toDouble() / (3.0 * DAY_MS.toDouble())).coerceIn(0.0, 1.0) * WEIGHT_FRESHNESS
            }

            val popularityScore = if (stats != null && stats.playCount > 0) {
                (stats.playCount.toDouble() / maxPlayCount.toDouble()).coerceIn(0.0, 1.0) * WEIGHT_POPULARITY
            } else 0.0

            // Mood / language / era / duration similarity against the currently playing anchor
            val candidateMood = MusicMoodClassifier.classifyMood(track, timeBucket)
            val moodMatch = anchorMood != null && candidateMood == anchorMood
            val moodScore = if (moodMatch) WEIGHT_MOOD_MATCH else 0.0
            val langScore = if (anchorLang != null && MusicMoodClassifier.detectLanguageCue(track) == anchorLang) {
                WEIGHT_LANGUAGE_MATCH
            } else 0.0
            val eraScore = if (anchorYear != null && track.year != null && track.year in 1900..2100) {
                val diff = abs(anchorYear - track.year)
                when {
                    diff <= 4 -> WEIGHT_ERA_MATCH
                    diff <= 10 -> WEIGHT_ERA_MATCH * 0.5
                    else -> 0.0
                }
            } else 0.0
            val durScore = if (anchorDurMs != null && track.durationMs > 0L) {
                val ratioDiff = abs(anchorDurMs - track.durationMs).toDouble() / anchorDurMs.toDouble()
                when {
                    ratioDiff <= 0.25 -> WEIGHT_DURATION_MATCH
                    ratioDiff <= 0.45 -> WEIGHT_DURATION_MATCH * 0.5
                    else -> 0.0
                }
            } else 0.0

            val skipPenalty = if (stats != null && stats.skipCount > 0) {
                val basePenalty = (stats.skipCount * PENALTY_HISTORICAL_SKIP).coerceAtMost(32.0)
                val recentPenalty = if (stats.lastSkippedAtMs > 0L) {
                    val sinceSkipMs = (nowMs - stats.lastSkippedAtMs).coerceAtLeast(0L)
                    if (sinceSkipMs < SKIP_DECAY_WINDOW_MS) {
                        val recency = 1.0 - (sinceSkipMs.toDouble() / SKIP_DECAY_WINDOW_MS.toDouble())
                        recency * PENALTY_RECENT_SKIP_MAX
                    } else 0.0
                } else 0.0
                basePenalty + recentPenalty
            } else 0.0

            val finalScore = favoriteScore + completionScore + meaningfulScore + manualScore +
                replayScore + saveScore + searchScore + artistScore + albumScore +
                timeOfDayScore + freshnessScore + popularityScore +
                moodScore + langScore + eraScore + durScore - skipPenalty

            val reason = buildReason(
                track = track,
                stats = stats,
                artistHit = if (hasOtherTrackByArtist) artistHit?.second else null,
                albumHit = if (hasOtherTrackOnAlbum) albumHit?.second else null,
                anchorTrack = resolvedAnchor,
                mood = if (moodMatch) candidateMood else null,
                timeBucket = timeBucket,
                timeOfDayScore = timeOfDayScore,
                completionScore = completionScore
            )

            ScoredTrackCandidate(
                track = track,
                score = finalScore,
                reason = reason
            )
        }.sortedWith(
            compareByDescending<ScoredTrackCandidate> { it.score }
                .thenBy { abs(it.track.id.hashCode()) }
        )
    }

    /**
     * Generates a cohesive, deduplicated, artist-varied mood auto-playlist anchored to the
     * currently playing song (or user's top affinity when nothing is playing).
     */
    fun generateMoodAutoPlaylist(
        tracks: List<MusicTrack>,
        statsMap: Map<String, TrackListeningStats>,
        recentPickIds: List<String>,
        anchorTrack: MusicTrack?,
        nowMs: Long = System.currentTimeMillis(),
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs),
        maxTracks: Int = 12
    ): AiMoodPlaylistResult? {
        if (tracks.isEmpty()) return null
        val distinctTracks = tracks.distinctBy { it.id }
        val resolvedAnchor = anchorTrack ?: distinctTracks.maxByOrNull { t ->
            val st = statsMap[t.id]
            (if (t.isFavorite) 3 else 0) + (st?.meaningfulListenCount ?: 0) * 2 + (st?.playCount ?: 0)
        }
        val mood = resolvedAnchor?.let { MusicMoodClassifier.classifyMood(it, timeBucket) }
            ?: MusicMoodClassifier.classifyMood(distinctTracks.first(), timeBucket)

        val candidates = scoreCandidates(
            tracks = distinctTracks,
            statsMap = statsMap,
            recentPickIds = emptyList(), // Allow broader variety across the library for a full playlist
            currentTrackId = resolvedAnchor?.id,
            nowMs = nowMs,
            timeBucket = timeBucket,
            anchorTrack = resolvedAnchor
        )

        // Balance variety: limit tracks per real artist so the mix never clusters on one artist.
        val picked = ArrayList<MusicTrack>(maxTracks)
        val seenIds = HashSet<String>()
        resolvedAnchor?.id?.let { seenIds.add(it) }
        val artistCounts = HashMap<String, Int>()
        val deferred = ArrayList<ScoredTrackCandidate>()
        var lastArtistKey: String? = resolvedAnchor?.let { realArtistOrNull(it)?.lowercase() }

        for (candidate in candidates) {
            if (picked.size >= maxTracks) break
            if (candidate.track.id in seenIds) continue
            val artistKey = realArtistOrNull(candidate.track)?.lowercase()
            val count = artistKey?.let { artistCounts[it] ?: 0 } ?: 0
            val sameAsLast = artistKey != null && artistKey == lastArtistKey
            if (artistKey != null && (count >= 2 || (sameAsLast && candidates.size > maxTracks))) {
                deferred.add(candidate)
                continue
            }
            picked.add(candidate.track)
            seenIds.add(candidate.track.id)
            if (artistKey != null) {
                artistCounts[artistKey] = count + 1
                lastArtistKey = artistKey
            }
        }
        // Fill remaining slots from deferred candidates if the library is small
        for (candidate in deferred) {
            if (picked.size >= maxTracks) break
            if (seenIds.add(candidate.track.id)) {
                picked.add(candidate.track)
            }
        }

        val anchorTitle = resolvedAnchor?.displayTitle?.take(22)?.trim()?.takeIf { it.isNotBlank() }
        val playlistName = if (anchorTitle != null) {
            "${mood.label} Mix • $anchorTitle"
        } else {
            "${mood.label} Mix"
        }
        val reason = if (anchorTitle != null) {
            "Mood: ${mood.label} • Based on $anchorTitle"
        } else {
            "Mood: ${mood.label} • Matched to your taste"
        }

        val orderedIds = picked.map { it.id }
        if (orderedIds.isEmpty()) {
            val fallbackId = resolvedAnchor?.id ?: return null
            return AiMoodPlaylistResult(
                name = playlistName,
                moodLabel = mood.label,
                reason = reason,
                anchorTrackId = resolvedAnchor?.id,
                orderedTrackIds = listOf(fallbackId),
                usedOnlineModel = false
            )
        }

        return AiMoodPlaylistResult(
            name = playlistName,
            moodLabel = mood.label,
            reason = reason,
            anchorTrackId = resolvedAnchor?.id,
            orderedTrackIds = orderedIds,
            usedOnlineModel = false
        )
    }

    fun pickOffline(
        tracks: List<MusicTrack>,
        statsMap: Map<String, TrackListeningStats>,
        recentPickIds: List<String>,
        currentTrackId: String?,
        nowMs: Long = System.currentTimeMillis(),
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs)
    ): AiTrackRecommendation? {
        val scored = scoreCandidates(tracks, statsMap, recentPickIds, currentTrackId, nowMs, timeBucket)
        val top = scored.firstOrNull() ?: return null
        return AiTrackRecommendation(
            trackId = top.track.id,
            title = top.track.title,
            reason = top.reason,
            score = top.score,
            usedOnlineModel = false
        )
    }

    private fun buildReason(
        track: MusicTrack,
        stats: TrackListeningStats?,
        artistHit: String?,
        albumHit: String?,
        anchorTrack: MusicTrack?,
        mood: MusicMood?,
        timeBucket: TimeOfDayBucket,
        timeOfDayScore: Double,
        completionScore: Double
    ): String {
        val bucketLabel = when (timeBucket) {
            TimeOfDayBucket.MORNING -> "morning"
            TimeOfDayBucket.AFTERNOON -> "afternoon"
            TimeOfDayBucket.EVENING -> "evening"
            TimeOfDayBucket.NIGHT -> "late-night"
        }
        val safeArtist = artistHit?.takeUnless { isGenericOrPlaceholderArtist(it) }
        val safeAlbum = albumHit?.takeIf { it.isNotBlank() }
        val anchorTitle = anchorTrack?.displayTitle?.take(22)?.trim()?.takeIf { it.isNotBlank() }
        return when {
            safeArtist != null -> "Because you play $safeArtist"
            mood != null && anchorTitle != null -> "Mood: ${mood.label} • Based on $anchorTitle"
            safeAlbum != null -> "Because you enjoyed $safeAlbum"
            mood != null -> "Mood: ${mood.label} • Matches current vibe"
            track.isFavorite && timeOfDayScore >= 6.0 -> "A favorite for your $bucketLabel listening"
            track.isFavorite -> "From your favorites you replay most"
            stats != null && stats.completionSamples > 0 && completionScore >= 17.0 ->
                "Because you listen all the way through"
            timeOfDayScore >= 6.0 -> "Matches your $bucketLabel listening habit"
            stats == null || stats.playCount == 0 -> "Fresh discovery from your library"
            else -> "Matches current vibe"
        }
    }
}

private const val AI_RECOMMENDER_TAG = "MusicAiRecommender"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_PHRASES = listOf(
    "unavailable", "overloaded", "high demand", "resource exhausted",
    "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
)

/**
 * Optional online Gemini recommender powered by Firebase AI Logic (`Firebase.ai`),
 * called only when the user enables the Online AI setting.
 */
@Singleton
class OnlineMusicAiRecommender @Inject constructor() {

    private val pickSchema = Schema.obj(
        properties = mapOf(
            "trackId" to Schema.string(description = "Exact ID of the chosen song from the candidates list"),
            "reason" to Schema.string(description = "Short friendly reason under 9 words, never say Various Artists or Unknown")
        )
    )

    private fun buildConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = pickSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = buildConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = buildConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val msg = e.message.orEmpty().lowercase()
            if ("app check" in msg || NON_TRANSIENT_HTTP_REGEX.containsMatchIn(msg)) return false
            return TRANSIENT_HTTP_REGEX.containsMatchIn(msg) || TRANSIENT_PHRASES.any { it in msg }
        }
        return false
    }

    private suspend fun <T> runWithFallback(block: suspend (GenerativeModel) -> T): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(AI_RECOMMENDER_TAG, "Primary model timed out; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientFailure(e)) throw e
            Log.w(AI_RECOMMENDER_TAG, "Primary model transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun pickOnline(
        candidates: List<ScoredTrackCandidate>,
        favorites: List<MusicTrack>,
        recentlySkipped: List<MusicTrack>,
        timeBucket: TimeOfDayBucket
    ): Result<AiTrackRecommendation> {
        if (candidates.isEmpty()) {
            return Result.failure(IllegalStateException("No candidate songs available"))
        }
        val topCandidates = candidates.take(25)
        val candidateMap = topCandidates.associateBy { it.track.id }

        fun safeArtistLabel(t: MusicTrack): String =
            MusicRecommendationEngine.realArtistOrNull(t) ?: "Independent"

        val prompt = buildString {
            appendLine("You are a personal music DJ for TeleVault.")
            appendLine("Pick EXACTLY ONE song from the eligible candidates below.")
            appendLine("Time of day: ${timeBucket.name.lowercase()}")
            appendLine("NEVER mention 'Various Artists' or 'Unknown Artist' in the reason.")
            if (favorites.isNotEmpty()) {
                appendLine("User favorites: ${favorites.take(10).joinToString("; ") { "${it.title} by ${safeArtistLabel(it)}" }}")
            }
            if (recentlySkipped.isNotEmpty()) {
                appendLine("Recently skipped (avoid similar vibe if possible): ${recentlySkipped.take(8).joinToString("; ") { "${it.title} by ${safeArtistLabel(it)}" }}")
            }
            appendLine("Eligible candidates (id | title | artist | album | localScore):")
            topCandidates.forEach { c ->
                val album = MusicRecommendationEngine.realAlbumOrNull(c.track).orEmpty()
                appendLine("${c.track.id} | ${c.track.title} | ${safeArtistLabel(c.track)} | $album | ${"%.1f".format(c.score)}")
            }
            appendLine("Return JSON with trackId (exact match from list) and a short reason under 9 words.")
        }

        return try {
            val rawJson = runWithFallback { model ->
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    val text = chunk.text
                    if (!text.isNullOrEmpty()) {
                        buffer.append(text)
                    }
                }
                buffer.toString()
            }
            if (rawJson.isBlank()) {
                return Result.failure(IllegalStateException("Online AI returned an empty response."))
            }
            val parsed = JSONObject(rawJson)
            val pickedId = parsed.optString("trackId", "").trim()
            val rawReason = parsed.optString("reason", "").trim()
            val pickedReason = if (
                rawReason.isBlank() ||
                rawReason.contains("various artist", ignoreCase = true) ||
                rawReason.contains("unknown artist", ignoreCase = true)
            ) {
                "Matches current vibe"
            } else {
                rawReason
            }
            val matched = candidateMap[pickedId]
                ?: return Result.failure(IllegalStateException("Online AI picked an ineligible track ID."))
            Result.success(
                AiTrackRecommendation(
                    trackId = matched.track.id,
                    title = matched.track.title,
                    reason = pickedReason,
                    score = matched.score,
                    usedOnlineModel = true
                )
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(AI_RECOMMENDER_TAG, "Online AI pick timed out", e)
            Result.failure(e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(AI_RECOMMENDER_TAG, "Online AI pick failed", e)
            Result.failure(e)
        }
    }
}
