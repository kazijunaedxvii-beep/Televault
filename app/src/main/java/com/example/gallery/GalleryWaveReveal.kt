package com.example.gallery

import androidx.compose.runtime.Stable

/**
 * Coordinates strictly ordered row-major staggered wave reveals for gallery thumbnails.
 *
 * Design guarantees:
 * - Row-major reading order: slotIndex = (row - firstVisibleRow) * columnCount + col.
 * - Base stagger step is 40ms, dynamically capped so the full visible viewport sweep
 *   (including the 200ms alpha fade) never exceeds 750ms even on 4-5 column grids.
 * - Anti-blocking: each slot is scheduled independently from waveStartMs so a single
 *   slow or failing Telegram thumbnail never stalls subsequent ready tiles.
 * - Memory-cached tiles reveal instantly (alpha = 1f) during normal scrolling, while
 *   initial load and filter tab switches wave smoothly in reading order.
 * - Bounded LRU tracking ensures already-revealed tiles never re-animate and memory
 *   stays flat on 50,000+ item galleries.
 */
@Stable
class GalleryWaveRevealCoordinator(
    private val maxRevealedEntries: Int = 8_192,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000L }
) {
    private val lock = Any()
    private val revealedKeys = BoundedLruCache<String, Boolean>(maxRevealedEntries)
    private val activeSlots = HashMap<String, Int>()
    private var waveStartMs: Long = 0L
    private var waveStepMs: Long = BASE_STEP_MS
    private var waveGeneration: Long = 0L
    private var isWaveActive: Boolean = false
    private var isInitialOrFilterWave: Boolean = true
    private var suspended: Boolean = false

    fun isAlreadyRevealed(key: String): Boolean = revealedKeys[key] == true

    fun markRevealed(key: String) {
        if (key.isNotBlank()) {
            revealedKeys.put(key, true)
        }
    }

    fun setSuspended(isSuspended: Boolean) {
        synchronized(lock) {
            if (suspended == isSuspended) return
            suspended = isSuspended
            if (isSuspended) {
                cancelPendingWaveLocked()
            }
        }
    }

    fun isSuspended(): Boolean = synchronized(lock) { suspended }

    /**
     * Marks the next settled viewport wave as an initial or filter-tab transition wave so
     * visible tiles (including memory-cached hits) sweep in cleanly in strict reading order.
     */
    fun resetForFilterOrScopeChange() {
        synchronized(lock) {
            cancelPendingWaveLocked()
            isInitialOrFilterWave = true
        }
    }

    /**
     * Starts a new reading-order wave for the currently visible media tile keys
     * (expected strictly sorted top-to-bottom, left-to-right).
     */
    fun beginViewportWave(
        orderedVisibleKeys: List<String>,
        forceInitialWave: Boolean = false
    ): Long {
        synchronized(lock) {
            if (suspended || orderedVisibleKeys.isEmpty()) return waveGeneration
            val useInitialWave = forceInitialWave || isInitialOrFilterWave
            val candidates = ArrayList<String>(orderedVisibleKeys.size)
            for (key in orderedVisibleKeys) {
                if (key.isBlank()) continue
                if (useInitialWave || revealedKeys[key] != true) {
                    candidates.add(key)
                }
            }
            if (candidates.isEmpty()) {
                isInitialOrFilterWave = false
                return waveGeneration
            }

            waveGeneration += 1L
            waveStartMs = clockMs()
            waveStepMs = computeStepMs(candidates.size)
            isWaveActive = true
            isInitialOrFilterWave = useInitialWave
            activeSlots.clear()
            for (i in candidates.indices) {
                activeSlots[candidates[i]] = i
            }
            return waveGeneration
        }
    }

    fun cancelPendingWave() {
        synchronized(lock) {
            cancelPendingWaveLocked()
        }
    }

    private fun cancelPendingWaveLocked() {
        waveGeneration += 1L
        activeSlots.clear()
        isWaveActive = false
        isInitialOrFilterWave = false
    }

    data class RevealDecision(
        val instant: Boolean,
        val delayMs: Long,
        val generation: Long
    )

    /**
     * Returns whether a newly ready thumbnail should snap to alpha=1f immediately or wait
     * [RevealDecision.delayMs] before playing the 200ms FastOutSlowInEasing fade-in.
     *
     * Never blocks waiting on an earlier slow/missing slot: late tiles fade immediately
     * when they finish decoding.
     */
    fun computeRevealDecision(
        key: String,
        isFromMemoryCache: Boolean,
        forceInstant: Boolean
    ): RevealDecision {
        synchronized(lock) {
            val gen = waveGeneration
            if (forceInstant || suspended) {
                revealedKeys.put(key, true)
                return RevealDecision(instant = true, delayMs = 0L, generation = gen)
            }

            val slotIndex = activeSlots[key]
            val alreadyRevealed = revealedKeys[key] == true

            // During normal scrolling, already-revealed tiles and memory cache hits snap instantly.
            if (alreadyRevealed && !(isInitialOrFilterWave && slotIndex != null)) {
                return RevealDecision(instant = true, delayMs = 0L, generation = gen)
            }
            if (isFromMemoryCache && !(isInitialOrFilterWave && slotIndex != null)) {
                revealedKeys.put(key, true)
                return RevealDecision(instant = true, delayMs = 0L, generation = gen)
            }

            if (isWaveActive && slotIndex != null) {
                val nowMs = clockMs()
                val targetMs = waveStartMs + slotIndex.toLong() * waveStepMs
                val rawDelay = (targetMs - nowMs).coerceIn(0L, MAX_VIEWPORT_SWEEP_MS)
                return RevealDecision(instant = false, delayMs = rawDelay, generation = gen)
            }

            // Tile arrived outside an active wave: fade smoothly with zero stagger stall.
            return RevealDecision(instant = false, delayMs = 0L, generation = gen)
        }
    }

    fun consumeInitialWaveIfActive() {
        synchronized(lock) {
            if (!isInitialOrFilterWave) return
            val elapsedMs = clockMs() - waveStartMs
            val expectedSweepMs = if (activeSlots.size <= 1) 0L else (activeSlots.size - 1).toLong() * waveStepMs
            if (!isWaveActive || elapsedMs >= expectedSweepMs) {
                isInitialOrFilterWave = false
            }
        }
    }

    fun currentGeneration(): Long = synchronized(lock) { waveGeneration }

    companion object {
        const val BASE_STEP_MS: Long = 40L
        const val FADE_DURATION_MS: Int = 200
        const val MAX_VIEWPORT_SWEEP_MS: Long = 750L
        const val MIN_STEP_MS: Long = 10L

        /**
         * Dynamic stagger step ensuring the full visible viewport sweep (including the 200ms
         * fade-in) completes within ~750ms across 2-5 column layouts.
         */
        fun computeStepMs(visibleCount: Int): Long {
            if (visibleCount <= 1) return 0L
            val stepBudget = (MAX_VIEWPORT_SWEEP_MS - FADE_DURATION_MS).coerceAtLeast(0L)
            val maxAllowed = (stepBudget / (visibleCount - 1).toLong()).coerceAtLeast(MIN_STEP_MS)
            return minOf(BASE_STEP_MS, maxAllowed)
        }
    }
}
