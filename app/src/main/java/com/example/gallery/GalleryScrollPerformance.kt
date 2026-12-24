package com.example.gallery

import java.util.Collections
import java.util.LinkedHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Thread-safe bounded access-order LRU cache.
 * Evicts only the single least-recently-used entry when [maxSize] is exceeded,
 * preventing the clear-all thrashing cliffs that hurt 10,000–50,000+ item galleries.
 */
class BoundedLruCache<K, V>(
    private val maxSize: Int
) {
    private val map = object : LinkedHashMap<K, V>(
        minOf(maxSize, 256).coerceAtLeast(16),
        0.75f,
        true
    ) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean =
            size > maxSize
    }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    fun put(key: K, value: V): V? = map.put(key, value)

    @Synchronized
    fun putIfAbsent(key: K, value: V): V? {
        val existing = map[key]
        if (existing != null) return existing
        map[key] = value
        return null
    }

    @Synchronized
    fun remove(key: K): V? = map.remove(key)

    @Synchronized
    fun size(): Int = map.size

    @Synchronized
    fun clear() {
        map.clear()
    }

    /**
     * Trims the oldest entries down to [targetSize], keeping the hottest items resident.
     */
    @Synchronized
    fun trimToSize(targetSize: Int) {
        val safeTarget = targetSize.coerceAtLeast(0)
        if (safeTarget == 0) {
            map.clear()
            return
        }
        val iter = map.entries.iterator()
        while (map.size > safeTarget && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }

    @Synchronized
    fun snapshotKeys(): Set<K> = Collections.unmodifiableSet(LinkedHashSet(map.keys))
}

/**
 * Bounded TTL negative cache for cloud items whose Telegram thumbnail is confirmed unavailable
 * or transiently failed. Prevents repeated API/download storms while scrolling back and forth.
 */
class NegativeThumbnailCache(
    private val maxEntries: Int = 4_096,
    private val defaultTtlMs: Long = TimeUnit.MINUTES.toMillis(5),
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private data class Entry(val expiresAtMs: Long, val reason: String)

    private val entries = BoundedLruCache<String, Entry>(maxEntries)

    fun markUnavailable(key: String, reason: String = "missing", ttlMs: Long = defaultTtlMs) {
        if (key.isBlank() || ttlMs <= 0L) return
        entries.put(key, Entry(expiresAtMs = clockMs() + ttlMs, reason = reason))
    }

    fun isSuppressed(key: String): Boolean {
        val entry = entries[key] ?: return false
        if (clockMs() >= entry.expiresAtMs) {
            entries.remove(key)
            return false
        }
        return true
    }

    fun clearKey(key: String) {
        entries.remove(key)
    }

    fun clear() {
        entries.clear()
    }

    fun size(): Int = entries.size()
}

/**
 * Discrete scroll speed tiers driving adaptive thumbnail prefetching and decode throttling.
 */
enum class ScrollVelocityTier {
    IDLE,
    SLOW,
    MEDIUM,
    FAST_FLING
}

data class ScrollVelocitySample(
    val tier: ScrollVelocityTier,
    val itemsPerSecond: Float,
    val scrollingUp: Boolean,
    val directionReversed: Boolean,
    val indexDelta: Int
)

/**
 * Tracks smoothed gallery scroll speed (items/second) and direction reversals from
 * [androidx.compose.foundation.lazy.grid.LazyGridState] emissions.
 * Zero allocations on the hot path.
 */
class GalleryScrollVelocityTracker(
    private val slowThresholdItemsPerSec: Float = 18f,
    private val mediumThresholdItemsPerSec: Float = 55f,
    private val fastFlingThresholdItemsPerSec: Float = 110f,
    private val smoothingAlpha: Float = 0.42f
) {
    private var lastIndex: Int = 0
    private var lastTimestampMs: Long = 0L
    private var smoothedItemsPerSec: Float = 0f
    private var lastDirectionUp: Boolean = false
    private var initialized: Boolean = false

    fun reset(initialIndex: Int = 0, timestampMs: Long = 0L) {
        lastIndex = initialIndex
        lastTimestampMs = timestampMs
        smoothedItemsPerSec = 0f
        lastDirectionUp = false
        initialized = timestampMs > 0L
    }

    fun record(
        firstVisibleIndex: Int,
        isScrolling: Boolean,
        timestampMs: Long
    ): ScrollVelocitySample {
        if (!initialized) {
            lastIndex = firstVisibleIndex
            lastTimestampMs = timestampMs
            initialized = true
            return ScrollVelocitySample(
                tier = if (isScrolling) ScrollVelocityTier.SLOW else ScrollVelocityTier.IDLE,
                itemsPerSecond = 0f,
                scrollingUp = false,
                directionReversed = false,
                indexDelta = 0
            )
        }

        val rawDelta = firstVisibleIndex - lastIndex
        val absDelta = abs(rawDelta)
        val dtMs = (timestampMs - lastTimestampMs).coerceAtLeast(1L)
        lastIndex = firstVisibleIndex
        lastTimestampMs = timestampMs

        val scrollingUp = when {
            rawDelta < 0 -> true
            rawDelta > 0 -> false
            else -> lastDirectionUp
        }
        val directionReversed = rawDelta != 0 && scrollingUp != lastDirectionUp
        lastDirectionUp = scrollingUp

        if (!isScrolling && absDelta == 0) {
            smoothedItemsPerSec = 0f
            return ScrollVelocitySample(
                tier = ScrollVelocityTier.IDLE,
                itemsPerSecond = 0f,
                scrollingUp = scrollingUp,
                directionReversed = false,
                indexDelta = 0
            )
        }

        val instantSpeed = (absDelta * 1_000f) / dtMs.toFloat()
        smoothedItemsPerSec = if (directionReversed || smoothedItemsPerSec == 0f) {
            instantSpeed
        } else {
            (smoothingAlpha * instantSpeed) + ((1f - smoothingAlpha) * smoothedItemsPerSec)
        }

        val tier = when {
            !isScrolling && absDelta <= 1 -> ScrollVelocityTier.IDLE
            smoothedItemsPerSec >= fastFlingThresholdItemsPerSec || absDelta >= 28 -> ScrollVelocityTier.FAST_FLING
            smoothedItemsPerSec >= mediumThresholdItemsPerSec || absDelta >= 12 -> ScrollVelocityTier.MEDIUM
            smoothedItemsPerSec >= slowThresholdItemsPerSec || absDelta > 0 -> ScrollVelocityTier.SLOW
            else -> ScrollVelocityTier.IDLE
        }

        return ScrollVelocitySample(
            tier = tier,
            itemsPerSecond = smoothedItemsPerSec,
            scrollingUp = scrollingUp,
            directionReversed = directionReversed,
            indexDelta = absDelta
        )
    }
}

/**
 * Velocity-scaled lookahead window plan returned by [computeAdaptiveLookaheadPlan].
 */
data class AdaptiveLookaheadPlan(
    val visibleIndices: List<Int>,
    val aheadIndices: List<Int>,
    val behindIndices: List<Int>,
    val maxEnqueuePerPass: Int,
    val shouldThrottleCloudFetches: Boolean,
    val shouldDeferOffscreenDecodes: Boolean
) {
    fun orderedAll(): List<Int> {
        val total = visibleIndices.size + aheadIndices.size + behindIndices.size
        if (total == 0) return emptyList()
        val out = ArrayList<Int>(total)
        out.addAll(visibleIndices)
        out.addAll(aheadIndices)
        out.addAll(behindIndices)
        return out
    }
}

/**
 * Computes direction-aware, velocity-adaptive lookahead ranges:
 * - IDLE: generous ahead + behind buffers so the next swipe is instantaneous.
 * - SLOW: focused ahead buffer with moderate trailing buffer.
 * - MEDIUM: tighter ahead buffer in active direction; minimal trailing buffer.
 * - FAST_FLING: defer offscreen decodes & throttle cloud API work so GPU frames stay smooth;
 *   only return visible items so landing tiles start sharp immediately once scrolling slows.
 */
fun computeAdaptiveLookaheadPlan(
    totalSize: Int,
    firstVisibleIndex: Int,
    visibleCount: Int,
    columnCount: Int,
    scrollingUp: Boolean,
    velocityTier: ScrollVelocityTier
): AdaptiveLookaheadPlan {
    if (totalSize <= 0) {
        return AdaptiveLookaheadPlan(
            visibleIndices = emptyList(),
            aheadIndices = emptyList(),
            behindIndices = emptyList(),
            maxEnqueuePerPass = 0,
            shouldThrottleCloudFetches = false,
            shouldDeferOffscreenDecodes = false
        )
    }
    val cols = columnCount.coerceAtLeast(1)
    val visCount = visibleCount.coerceAtLeast(cols)
    val safeFirst = firstVisibleIndex.coerceIn(0, totalSize - 1)
    val safeLast = (safeFirst + visCount - 1).coerceIn(safeFirst, totalSize - 1)

    val visible = ArrayList<Int>(safeLast - safeFirst + 1)
    if (scrollingUp) {
        for (i in safeLast downTo safeFirst) visible.add(i)
    } else {
        for (i in safeFirst..safeLast) visible.add(i)
    }

    val (aheadRows, behindRows, maxPerPass, throttleCloud, deferOffscreen) = when (velocityTier) {
        ScrollVelocityTier.IDLE -> LookaheadTuning(aheadRows = 6, behindRows = 2, maxPerPass = 18, throttleCloud = false, deferOffscreen = false)
        ScrollVelocityTier.SLOW -> LookaheadTuning(aheadRows = 5, behindRows = 2, maxPerPass = 14, throttleCloud = false, deferOffscreen = false)
        ScrollVelocityTier.MEDIUM -> LookaheadTuning(aheadRows = 3, behindRows = 1, maxPerPass = 8, throttleCloud = true, deferOffscreen = false)
        ScrollVelocityTier.FAST_FLING -> LookaheadTuning(aheadRows = 0, behindRows = 0, maxPerPass = 0, throttleCloud = true, deferOffscreen = true)
    }

    val aheadCount = cols * aheadRows
    val behindCount = cols * behindRows

    val ahead = if (aheadCount > 0) ArrayList<Int>(aheadCount) else emptyList()
    val behind = if (behindCount > 0) ArrayList<Int>(behindCount) else emptyList()

    if (ahead is ArrayList<Int>) {
        if (scrollingUp) {
            val start = (safeFirst - aheadCount).coerceAtLeast(0)
            for (i in (safeFirst - 1) downTo start) ahead.add(i)
        } else {
            val end = (safeLast + aheadCount).coerceAtMost(totalSize - 1)
            for (i in (safeLast + 1)..end) ahead.add(i)
        }
    }

    if (behind is ArrayList<Int>) {
        if (scrollingUp) {
            val end = (safeLast + behindCount).coerceAtMost(totalSize - 1)
            for (i in (safeLast + 1)..end) behind.add(i)
        } else {
            val start = (safeFirst - behindCount).coerceAtLeast(0)
            for (i in (safeFirst - 1) downTo start) behind.add(i)
        }
    }

    return AdaptiveLookaheadPlan(
        visibleIndices = visible,
        aheadIndices = ahead,
        behindIndices = behind,
        maxEnqueuePerPass = maxPerPass,
        shouldThrottleCloudFetches = throttleCloud,
        shouldDeferOffscreenDecodes = deferOffscreen
    )
}

private data class LookaheadTuning(
    val aheadRows: Int,
    val behindRows: Int,
    val maxPerPass: Int,
    val throttleCloud: Boolean,
    val deferOffscreen: Boolean
)
