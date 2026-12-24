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

/**
 * Pure on-device taste scoring engine for "AI Pick For Me".
 * Logs no external calls and works 100% offline.
 */
object MusicRecommendationEngine {

    const val MAX_RECENT_PICKS = 20
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val SKIP_DECAY_WINDOW_MS = 7L * DAY_MS

    // Weights tuned so favorites, completion rate, and artist/album similarity dominate,
    // while recent skips strongly suppress a track.
    private const val WEIGHT_FAVORITE = 38.0
    private const val WEIGHT_COMPLETION = 26.0
    private const val WEIGHT_ARTIST_AFFINITY = 22.0
    private const val WEIGHT_ALBUM_AFFINITY = 16.0
    private const val WEIGHT_TIME_OF_DAY = 12.0
    private const val WEIGHT_FRESHNESS = 10.0
    private const val WEIGHT_POPULARITY = 8.0
    private const val PENALTY_HISTORICAL_SKIP = 8.0
    private const val PENALTY_RECENT_SKIP_MAX = 40.0

    fun currentTimeBucket(nowMs: Long = System.currentTimeMillis()): TimeOfDayBucket {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return TimeOfDayBucket.fromHourOfDay(cal.get(Calendar.HOUR_OF_DAY))
    }

    fun recordPlayStart(
        statsMap: Map<String, TrackListeningStats>,
        trackId: String,
        nowMs: Long,
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs)
    ): Map<String, TrackListeningStats> {
        val existing = statsMap[trackId] ?: TrackListeningStats()
        val updatedBuckets = existing.timeOfDayCounts.toMutableMap()
        updatedBuckets[timeBucket] = (updatedBuckets[timeBucket] ?: 0) + 1
        return statsMap + (trackId to existing.copy(
            playCount = existing.playCount + 1,
            lastPlayedAtMs = nowMs,
            timeOfDayCounts = updatedBuckets
        ))
    }

    fun recordListenOutcome(
        statsMap: Map<String, TrackListeningStats>,
        trackId: String,
        listenFraction: Float,
        wasSkipped: Boolean,
        nowMs: Long
    ): Map<String, TrackListeningStats> {
        val clampedFraction = listenFraction.coerceIn(0f, 1f)
        val existing = statsMap[trackId] ?: TrackListeningStats()
        val updated = existing.copy(
            totalListenFraction = existing.totalListenFraction + clampedFraction,
            completionSamples = existing.completionSamples + 1,
            skipCount = if (wasSkipped) existing.skipCount + 1 else existing.skipCount,
            lastSkippedAtMs = if (wasSkipped) nowMs else existing.lastSkippedAtMs,
            lastPlayedAtMs = maxOf(existing.lastPlayedAtMs, nowMs)
        )
        return statsMap + (trackId to updated)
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
        timeBucket: TimeOfDayBucket = currentTimeBucket(nowMs)
    ): List<ScoredTrackCandidate> {
        if (tracks.isEmpty()) return emptyList()

        // Exclude last 20 AI picks and the currently playing track when alternatives exist.
        val blockedRecent = recentPickIds.take(MAX_RECENT_PICKS).toSet()
        val primaryPool = tracks.filter { it.id !in blockedRecent && it.id != currentTrackId }
        val pool = when {
            primaryPool.isNotEmpty() -> primaryPool
            tracks.any { it.id != currentTrackId && it.id !in blockedRecent } ->
                tracks.filter { it.id != currentTrackId && it.id !in blockedRecent }
            tracks.any { it.id != currentTrackId } -> {
                // Library has <= 20 songs: prefer tracks least recently picked (furthest back in recentPickIds).
                val nonCurrent = tracks.filter { it.id != currentTrackId }
                val mostRecentCutoff = (nonCurrent.size / 2).coerceAtLeast(1)
                val veryRecent = recentPickIds.take(mostRecentCutoff).toSet()
                nonCurrent.filter { it.id !in veryRecent }.ifEmpty { nonCurrent }
            }
            else -> tracks
        }

        // Build affinity maps from user's favorited & well-completed tracks.
        val artistAffinity = mutableMapOf<String, Pair<Double, String>>() // normalized -> (score, display)
        val albumAffinity = mutableMapOf<String, Pair<Double, String>>()
        val maxPlayCount = tracks.maxOfOrNull { statsMap[it.id]?.playCount ?: 0 }?.coerceAtLeast(1) ?: 1

        for (track in tracks) {
            val stats = statsMap[track.id] ?: continue
            val seedWeight = (if (track.isFavorite) 1.4 else 0.0) +
                (stats.averageCompletionRate * 1.2) +
                (stats.playCount.toDouble() / maxPlayCount.toDouble() * 0.6) -
                (stats.skipCount * 0.15)
            if (seedWeight <= 0.25) continue

            val artistName = track.artist?.trim()?.takeIf { it.isNotBlank() }
            if (artistName != null) {
                val artistKey = artistName.lowercase()
                val prev = artistAffinity[artistKey]?.first ?: 0.0
                artistAffinity[artistKey] = (prev + seedWeight) to artistName
            }
            val albumName = track.album?.trim()?.takeIf { it.isNotBlank() }
            if (albumName != null) {
                val albumKey = albumName.lowercase()
                val prev = albumAffinity[albumKey]?.first ?: 0.0
                albumAffinity[albumKey] = (prev + seedWeight) to albumName
            }
        }
        // Include favorited tracks even if they have zero playback stats yet.
        for (track in tracks) {
            if (!track.isFavorite) continue
            val artistName = track.artist?.trim()?.takeIf { it.isNotBlank() }
            if (artistName != null) {
                val artistKey = artistName.lowercase()
                if (artistKey !in artistAffinity) {
                    artistAffinity[artistKey] = 1.4 to artistName
                }
            }
            val albumName = track.album?.trim()?.takeIf { it.isNotBlank() }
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
            val artistKey = track.artist?.trim()?.lowercase()
            val albumKey = track.album?.trim()?.lowercase()

            val favoriteScore = if (track.isFavorite) WEIGHT_FAVORITE else 0.0
            val completionScore = (stats?.averageCompletionRate ?: 0.45f).toDouble() * WEIGHT_COMPLETION

            val artistHit = artistKey?.let { artistAffinity[it] }
            val hasOtherTrackByArtist = artistHit != null && tracks.any {
                it.id != track.id && it.artist?.trim()?.lowercase() == artistKey &&
                    (it.isFavorite || (statsMap[it.id]?.averageCompletionRate ?: 0f) >= 0.65f)
            }
            val artistScore = if (hasOtherTrackByArtist && artistHit != null) {
                (artistHit.first / maxArtistAffinity).coerceIn(0.0, 1.0) * WEIGHT_ARTIST_AFFINITY
            } else 0.0

            val albumHit = albumKey?.let { albumAffinity[it] }
            val hasOtherTrackOnAlbum = albumHit != null && tracks.any {
                it.id != track.id && it.album?.trim()?.lowercase() == albumKey &&
                    (it.isFavorite || (statsMap[it.id]?.averageCompletionRate ?: 0f) >= 0.65f)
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

            val finalScore = favoriteScore + completionScore + artistScore + albumScore +
                timeOfDayScore + freshnessScore + popularityScore - skipPenalty

            val reason = buildReason(
                track = track,
                stats = stats,
                artistHit = if (hasOtherTrackByArtist) artistHit?.second else null,
                albumHit = if (hasOtherTrackOnAlbum) albumHit?.second else null,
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
        return when {
            artistHit != null -> "Because you like $artistHit"
            albumHit != null -> "Because you enjoyed $albumHit"
            track.isFavorite && timeOfDayScore >= 6.0 -> "A favorite for your $bucketLabel listening"
            track.isFavorite -> "From your favorites you replay most"
            stats != null && stats.completionSamples > 0 && completionScore >= 19.0 ->
                "Because you listen all the way through"
            timeOfDayScore >= 6.0 -> "Matches your $bucketLabel listening habit"
            stats == null || stats.playCount == 0 -> "Fresh discovery from your library"
            else -> "Matched to your listening taste"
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
            "reason" to Schema.string(description = "Short friendly reason under 9 words, e.g. Because you like Artist")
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

        val prompt = buildString {
            appendLine("You are a personal music DJ for TeleVault.")
            appendLine("Pick EXACTLY ONE song from the eligible candidates below.")
            appendLine("Time of day: ${timeBucket.name.lowercase()}")
            if (favorites.isNotEmpty()) {
                appendLine("User favorites: ${favorites.take(10).joinToString("; ") { "${it.title} by ${it.artist ?: "Unknown"}" }}")
            }
            if (recentlySkipped.isNotEmpty()) {
                appendLine("Recently skipped (avoid similar vibe if possible): ${recentlySkipped.take(8).joinToString("; ") { "${it.title} by ${it.artist ?: "Unknown"}" }}")
            }
            appendLine("Eligible candidates (id | title | artist | album | localScore):")
            topCandidates.forEach { c ->
                appendLine("${c.track.id} | ${c.track.title} | ${c.track.artist ?: "Unknown"} | ${c.track.album ?: ""} | ${"%.1f".format(c.score)}")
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
            val pickedReason = parsed.optString("reason", "").trim()
                .ifBlank { "Matched to your listening taste" }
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
