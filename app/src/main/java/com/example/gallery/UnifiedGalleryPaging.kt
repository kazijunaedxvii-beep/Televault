package com.example.gallery

import androidx.compose.runtime.Immutable
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.insertSeparators
import androidx.paging.map
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Immutable
data class GalleryMonthJumpEntry(
    val sectionKey: String,
    val label: String,
    val headerGridIndex: Int,
    val itemCount: Int
)

/**
 * Compact, immutable index of month headers inside a paged gallery timeline.
 * Allows O(log M) date-label lookup for the sticky month pill and fast-scrollbar bubble,
 * plus exact jump positions even when the target page is not yet loaded in memory.
 */
@Immutable
data class GalleryTimelineIndex(
    val totalEntries: Int = 0,
    val totalItems: Int = 0,
    val monthSections: List<GalleryMonthJumpEntry> = emptyList()
) {
    fun resolveLabelForGridIndex(gridIndex: Int): String? {
        if (monthSections.isEmpty() || totalEntries <= 0) return null
        val clamped = gridIndex.coerceIn(0, totalEntries - 1)
        var low = 0
        var high = monthSections.lastIndex
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val sectionStart = monthSections[mid].headerGridIndex
            if (sectionStart <= clamped) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return monthSections[best].label
    }

    fun resolveHeaderIndexForSection(sectionKey: String): Int? =
        monthSections.firstOrNull { it.sectionKey == sectionKey }?.headerGridIndex
}

/**
 * Index-based Paging 3 [PagingSource] over pre-sorted/grouped gallery grid entries.
 *
 * Uses `enablePlaceholders = true` with accurate `itemsBefore` and `itemsAfter` counts so:
 * - Only the visible window + prefetch window are bound to Compose at any time.
 * - The fast scrollbar remains strictly proportional to the entire library (3,000–50,000+ items).
 * - Jumping to any month/date immediately loads the page centered around that index.
 */
class UnifiedGalleryGridPagingSource(
    private val entries: List<UnifiedGalleryGridEntry>
) : PagingSource<Int, UnifiedGalleryGridEntry>() {

    override val jumpingSupported: Boolean = true

    override fun getRefreshKey(state: PagingState<Int, UnifiedGalleryGridEntry>): Int? {
        val anchor = state.anchorPosition ?: return null
        val pageSize = state.config.pageSize.coerceAtLeast(1)
        return (anchor - pageSize / 2).coerceAtLeast(0)
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, UnifiedGalleryGridEntry> {
        val total = entries.size
        if (total == 0) {
            return LoadResult.Page(
                data = emptyList(),
                prevKey = null,
                nextKey = null,
                itemsBefore = 0,
                itemsAfter = 0
            )
        }
        val loadSize = params.loadSize.coerceAtLeast(1)
        val rawStart = params.key ?: 0
        val start = rawStart.coerceIn(0, total)
        val endExclusive = (start + loadSize).coerceAtMost(total)

        val pageData = if (start < endExclusive) {
            entries.subList(start, endExclusive).toList()
        } else {
            emptyList()
        }

        val prevKey = if (start > 0) (start - loadSize).coerceAtLeast(0) else null
        val nextKey = if (endExclusive < total) endExclusive else null

        return LoadResult.Page(
            data = pageData,
            prevKey = prevKey,
            nextKey = nextKey,
            itemsBefore = start,
            itemsAfter = (total - endExclusive).coerceAtLeast(0)
        )
    }
}

object UnifiedGalleryPagerFactory {
    const val DEFAULT_PAGE_SIZE = 60
    const val DEFAULT_PREFETCH_DISTANCE = 30
    const val DEFAULT_INITIAL_LOAD_SIZE = 120
    const val DEFAULT_MAX_SIZE = 360

    fun createGridPager(
        entries: List<UnifiedGalleryGridEntry>,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        prefetchDistance: Int = DEFAULT_PREFETCH_DISTANCE,
        initialLoadSize: Int = DEFAULT_INITIAL_LOAD_SIZE,
        maxSize: Int = DEFAULT_MAX_SIZE
    ): Pager<Int, UnifiedGalleryGridEntry> {
        val safePageSize = pageSize.coerceAtLeast(15)
        val safePrefetch = prefetchDistance.coerceAtLeast(1)
        val safeInitial = initialLoadSize.coerceAtLeast(safePageSize)
        val safeMax = maxOf(maxSize, safePageSize + 2 * safePrefetch)
        return Pager(
            config = PagingConfig(
                pageSize = safePageSize,
                prefetchDistance = safePrefetch,
                initialLoadSize = safeInitial,
                maxSize = safeMax,
                enablePlaceholders = true,
                jumpThreshold = safePageSize * 2
            ),
            pagingSourceFactory = { UnifiedGalleryGridPagingSource(entries) }
        )
    }

    /**
     * Stable Pager holder that survives incremental background sync diffs.
     * Calling [updateEntries] swaps the backing snapshot atomically and invalidates only
     * the current [PagingSource], so Paging 3 refreshes around the anchor scroll position
     * instead of resetting the entire grid or losing scroll offset.
     */
    class StableGridPagerController(
        initialEntries: List<UnifiedGalleryGridEntry>,
        pageSize: Int = DEFAULT_PAGE_SIZE,
        prefetchDistance: Int = DEFAULT_PREFETCH_DISTANCE,
        initialLoadSize: Int = DEFAULT_INITIAL_LOAD_SIZE,
        maxSize: Int = DEFAULT_MAX_SIZE,
        initialVersionToken: Long? = null
    ) {
        @Volatile
        private var currentEntries: List<UnifiedGalleryGridEntry> = initialEntries
        @Volatile
        private var currentVersionToken: Long? = initialVersionToken
        @Volatile
        private var activeSource: UnifiedGalleryGridPagingSource? = null

        private val safePageSize = pageSize.coerceAtLeast(15)
        private val safePrefetch = prefetchDistance.coerceAtLeast(1)
        private val safeInitial = initialLoadSize.coerceAtLeast(safePageSize)
        private val safeMax = maxOf(maxSize, safePageSize + 2 * safePrefetch)

        val pager: Pager<Int, UnifiedGalleryGridEntry> = Pager(
            config = PagingConfig(
                pageSize = safePageSize,
                prefetchDistance = safePrefetch,
                initialLoadSize = safeInitial,
                maxSize = safeMax,
                enablePlaceholders = true,
                jumpThreshold = safePageSize * 2
            ),
            pagingSourceFactory = {
                UnifiedGalleryGridPagingSource(currentEntries).also { activeSource = it }
            }
        )

        fun updateEntries(
            nextEntries: List<UnifiedGalleryGridEntry>,
            versionToken: Long? = null
        ): Boolean {
            if (nextEntries === currentEntries) {
                if (versionToken != null) currentVersionToken = versionToken
                return false
            }
            if (versionToken != null && currentVersionToken != null &&
                versionToken == currentVersionToken && nextEntries.size == currentEntries.size
            ) {
                return false
            }
            if (nextEntries.size == currentEntries.size && nextEntries == currentEntries) {
                if (versionToken != null) currentVersionToken = versionToken
                return false
            }
            currentEntries = nextEntries
            currentVersionToken = versionToken
            activeSource?.invalidate()
            return true
        }
    }

    fun buildTimelineIndex(entries: List<UnifiedGalleryGridEntry>): GalleryTimelineIndex {
        if (entries.isEmpty()) return GalleryTimelineIndex()
        val sections = ArrayList<GalleryMonthJumpEntry>(24)
        var totalItems = 0
        for (i in entries.indices) {
            when (val entry = entries[i]) {
                is UnifiedGalleryGridEntry.MonthHeader -> {
                    sections.add(
                        GalleryMonthJumpEntry(
                            sectionKey = entry.sectionKey,
                            label = entry.label,
                            headerGridIndex = i,
                            itemCount = entry.itemCount
                        )
                    )
                }
                is UnifiedGalleryGridEntry.MediaTile -> totalItems++
            }
        }
        return GalleryTimelineIndex(
            totalEntries = entries.size,
            totalItems = totalItems,
            monthSections = sections
        )
    }

    /**
     * Inserts month/year divider headers into any raw [PagingData] stream of sorted
     * [UnifiedGalleryItem]s using Paging 3's built-in `insertSeparators` operator.
     */
    fun insertMonthHeaderSeparators(
        pagingData: PagingData<UnifiedGalleryItem>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): PagingData<UnifiedGalleryGridEntry> {
        val currentYear = Instant.ofEpochMilli(nowMs).atZone(zoneId).year
        val sameYearFormatter = DateTimeFormatter.ofPattern("MMMM", Locale.getDefault())
        val withYearFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())

        fun yearMonthOf(item: UnifiedGalleryItem): YearMonth =
            YearMonth.from(Instant.ofEpochMilli(item.sortTimestampMs.coerceAtLeast(0L)).atZone(zoneId).toLocalDate())

        fun formatLabel(ym: YearMonth): String {
            val sampleDate = ym.atDay(1)
            return if (ym.year == currentYear) {
                sameYearFormatter.format(sampleDate)
            } else {
                withYearFormatter.format(sampleDate)
            }
        }

        val mapped: PagingData<UnifiedGalleryGridEntry> = pagingData.map { item ->
            val ym = yearMonthOf(item)
            val sectionKey = "${ym.year}-${ym.monthValue}"
            UnifiedGalleryGridEntry.MediaTile(
                gridKey = item.stableKey,
                sectionKey = sectionKey,
                sectionLabel = formatLabel(ym),
                item = item
            )
        }
        return mapped.insertSeparators { before: UnifiedGalleryGridEntry?, after: UnifiedGalleryGridEntry? ->
            val afterTile = after as? UnifiedGalleryGridEntry.MediaTile ?: return@insertSeparators null
            val beforeTile = before as? UnifiedGalleryGridEntry.MediaTile
            if (beforeTile == null || beforeTile.sectionKey != afterTile.sectionKey) {
                UnifiedGalleryGridEntry.MonthHeader(
                    gridKey = "header_${afterTile.sectionKey}",
                    sectionKey = afterTile.sectionKey,
                    label = afterTile.sectionLabel,
                    itemCount = 0,
                    itemKeys = emptyList()
                )
            } else {
                null
            }
        }
    }
}
