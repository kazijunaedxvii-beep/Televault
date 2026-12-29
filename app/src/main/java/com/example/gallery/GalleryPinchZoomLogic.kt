package com.example.gallery

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Pure, framework-independent math and state helpers for TeleVault's gallery pinch-to-zoom grid.
 *
 * Kept free of Android UI and Compose dependencies so every edge case (NaN/Infinity inputs,
 * hysteresis dead-zone, anchor-lock non-negative scroll offsets, section headers, empty/shrinking
 * lists, and shared thumbnail bucket sizing) can be verified directly by fast JVM unit tests.
 */
object GalleryPinchZoomLogic {

    const val MIN_COLUMNS: Int = 2
    const val MAX_COLUMNS: Int = 5
    const val DEFAULT_COLUMNS: Int = 3

    /**
     * Fixed thumbnail decode buckets shared across all column counts (2..5).
     * Both values exist in [ViewerImageCacheHelper.THUMB_LOOKUP_BUCKETS] so full-screen viewer
     * `placeholderMemoryCacheKey` transitions remain zero-flash and cache-hit friendly.
     */
    const val SHARED_THUMB_BUCKET_PHONE_PX: Int = 360
    const val SHARED_THUMB_BUCKET_TABLET_PX: Int = 420
    const val TABLET_BUCKET_WIDTH_THRESHOLD_PX: Float = 1100f

    /** Logarithmic scale ratio (~22% spread/pinch) required to trigger one column step. */
    val STEP_LOG_THRESHOLD: Float = ln(1.22f)

    /** Extra logarithmic dead-zone required to immediately reverse direction after a step. */
    const val REVERSE_HYSTERESIS_LOG: Float = 0.06f

    /** Clamp for accumulated log-scale so continuous edge pinching never overflows or underflows. */
    const val MAX_ABS_LOG_SCALE: Float = 0.45f

    /** Safe fallback touch slop (px) if caller cannot supply ViewConfiguration.scaledTouchSlop. */
    const val DEFAULT_MIN_SPAN_SLOP_PX: Float = 24f

    /** Safe minimum distance ratio between two fingers before trusting pinch span deltas. */
    const val MIN_VALID_SPAN_PX: Float = 12f

    /**
     * Returns one fixed shared thumbnail bucket for the container width, completely independent
     * of the active [columnCount] so pinching between 2..5 columns reuses the exact same Coil
     * memory/disk cache keys with zero re-decodes and zero placeholder flashing.
     */
    fun computeSharedThumbnailBucketPx(containerWidthPx: Float): Int {
        if (!containerWidthPx.isFinite() || containerWidthPx <= 0f) {
            return SHARED_THUMB_BUCKET_PHONE_PX
        }
        return if (containerWidthPx >= TABLET_BUCKET_WIDTH_THRESHOLD_PX) {
            SHARED_THUMB_BUCKET_TABLET_PX
        } else {
            SHARED_THUMB_BUCKET_PHONE_PX
        }
    }

    /** Clamps any column count strictly to [MIN_COLUMNS]..[MAX_COLUMNS]. */
    fun clampColumns(columns: Int): Int = columns.coerceIn(MIN_COLUMNS, MAX_COLUMNS)

    /** Computes finite two-finger span distance, or `null` if any coordinate is invalid. */
    fun computeFingerSpan(x1: Float, y1: Float, x2: Float, y2: Float): Float? {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return null
        val span = hypot((x2 - x1).toDouble(), (y2 - y1).toDouble()).toFloat()
        if (!span.isFinite() || span <= 0f) return null
        return span
    }

    /** Computes finite midpoint centroid between two fingers, or `null` if invalid. */
    fun computeCentroid(x1: Float, y1: Float, x2: Float, y2: Float): Pair<Float, Float>? {
        if (!x1.isFinite() || !y1.isFinite() || !x2.isFinite() || !y2.isFinite()) return null
        val cx = (x1 + x2) * 0.5f
        val cy = (y1 + y2) * 0.5f
        if (!cx.isFinite() || !cy.isFinite()) return null
        return cx to cy
    }

    const val MIN_PREVIEW_SCALE: Float = 0.88f
    const val MAX_PREVIEW_SCALE: Float = 1.12f

    /** Clamps any preview or transition scale strictly finite and positive so layers can never flip or collapse. */
    fun clampPreviewScale(scale: Float): Float {
        if (!scale.isFinite() || scale <= 0f) return 1f
        return scale.coerceIn(MIN_PREVIEW_SCALE, MAX_PREVIEW_SCALE)
    }

    /** Normalizes a Y coordinate to a safe transform-origin pivot inside `[0.12f, 0.88f]`. */
    fun computeSafePivot(position: Float, containerSize: Float): Float {
        if (!position.isFinite() || !containerSize.isFinite() || containerSize <= 0f) return 0.5f
        val raw = position / containerSize
        if (!raw.isFinite()) return 0.5f
        return raw.coerceIn(0.12f, 0.88f)
    }

    /** Sanitizes an existing normalized pivot fraction so TransformOrigin never receives NaN or Infinity. */
    fun sanitizePivot(pivot: Float): Float {
        if (!pivot.isFinite()) return 0.5f
        return pivot.coerceIn(0.12f, 0.88f)
    }

    private val SETTLED_TILE_BUCKETS_PX = intArrayOf(240, 320, 360, 420, 560)

    /**
     * Computes a bucketed pixel decode target matched to the settled grid column width so
     * 2-column grids render sharper thumbnails while 4-5 column grids save RAM and decode time.
     * Kept separate from [computeSharedThumbnailBucketPx] to preserve existing contracts.
     */
    fun computeSettledTileBucketPx(containerWidthPx: Float, columnCount: Int): Int {
        if (!containerWidthPx.isFinite() || containerWidthPx <= 0f) {
            return SHARED_THUMB_BUCKET_PHONE_PX
        }
        val safeCols = clampColumns(columnCount)
        val rawTilePx = containerWidthPx / safeCols.toFloat()
        return SETTLED_TILE_BUCKETS_PX.firstOrNull { it >= rawTilePx }
            ?: SETTLED_TILE_BUCKETS_PX.last()
    }

    /**
     * Returns ordered resolution buckets to probe in Coil's memory cache when building a
     * `placeholderMemoryCacheKey` during or after a column resize (`5 <-> 2`), ensuring
     * zooming never flashes blank while a sharper decode finishes in the background.
     */
    fun buildPlaceholderTierCandidates(
        containerWidthPx: Float,
        activeColumns: Int,
        previousColumns: Int?
    ): List<Int> {
        val ordered = LinkedHashSet<Int>(6)
        val activeBucket = computeSettledTileBucketPx(containerWidthPx, activeColumns)
        if (previousColumns != null) {
            ordered.add(computeSettledTileBucketPx(containerWidthPx, previousColumns))
        }
        ordered.add(activeBucket)
        ordered.add(computeSharedThumbnailBucketPx(containerWidthPx))
        for (bucket in SETTLED_TILE_BUCKETS_PX) {
            ordered.add(bucket)
        }
        return ordered.toList()
    }

    /** GPU-only proportional scale & crossfade transforms for dual-grid column morphs. */
    data class DualMorphTransform(
        val outgoingScale: Float,
        val outgoingAlpha: Float,
        val incomingScale: Float,
        val incomingAlpha: Float
    )

    /**
     * Computes synchronized reciprocal scale and crossfade values between [fromColumns] and
     * [toColumns] at normalized progress [progress] in `[0f, 1f]` (no overshoot).
     *
     * At every progress frame, outgoing and incoming tile world sizes stay closely aligned:
     * - `3 -> 2`: outgoing grows `1.0 -> 1.5` (fading out), incoming grows `0.667 -> 1.0` (fading in).
     * - `2 -> 3`: outgoing shrinks `1.0 -> 0.667` (fading out), incoming shrinks `1.5 -> 1.0` (fading in).
     */
    fun computeDualMorphTransform(
        fromColumns: Int,
        toColumns: Int,
        progress: Float,
        outgoingStartScale: Float = 1f
    ): DualMorphTransform {
        val safeFrom = clampColumns(fromColumns).toFloat()
        val safeTo = clampColumns(toColumns).toFloat()
        val p = if (progress.isFinite()) progress.coerceIn(0f, 1f) else 1f
        val startOut = if (outgoingStartScale.isFinite() && outgoingStartScale > 0f) {
            outgoingStartScale.coerceIn(0.8f, 1.25f)
        } else {
            1f
        }
        val targetOutScale = (safeFrom / safeTo).coerceIn(0.4f, 2.5f)
        val startInScale = (safeTo / safeFrom).coerceIn(0.4f, 2.5f)
        return DualMorphTransform(
            outgoingScale = (startOut + (targetOutScale - startOut) * p).coerceIn(0.4f, 2.5f),
            outgoingAlpha = (1f - p).coerceIn(0f, 1f),
            incomingScale = (startInScale + (1f - startInScale) * p).coerceIn(0.4f, 2.5f),
            incomingAlpha = p.coerceIn(0f, 1f)
        )
    }

    /**
     * Tracks two-finger pinch engagement, span touch-slop gating, and logarithmic column stepping
     * with hysteresis so accidental resting fingers never trigger zoom and boundary jitter never
     * oscillates between adjacent column counts.
     */
    class PinchStepTracker(
        private val minSpanSlopPx: Float = DEFAULT_MIN_SPAN_SLOP_PX
    ) {
        var isEngaged: Boolean = false
            private set

        var logScale: Float = 0f
            private set

        /** -1 = last step widened columns (pinched in), +1 = narrowed columns (spread out), 0 = none. */
        var lastStepDirection: Int = 0
            private set

        private var initialSpanPx: Float = -1f
        private var previousSpanPx: Float = -1f

        private val effectiveSlopPx: Float
            get() = if (minSpanSlopPx.isFinite() && minSpanSlopPx > 0f) minSpanSlopPx else DEFAULT_MIN_SPAN_SLOP_PX

        fun reset() {
            isEngaged = false
            logScale = 0f
            lastStepDirection = 0
            initialSpanPx = -1f
            previousSpanPx = -1f
        }

        /**
         * Feeds the current two-finger span in pixels.
         *
         * @return [StepResult] describing whether pinch is engaged, any discrete column step
         * (`newColumns != currentColumns`), and the draw-phase preview scale.
         */
        fun onTwoFingerSpan(spanPx: Float, currentColumns: Int): StepResult {
            val safeCols = clampColumns(currentColumns)
            if (!spanPx.isFinite() || spanPx < MIN_VALID_SPAN_PX) {
                return StepResult(
                    engaged = isEngaged,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = computePreviewScale(safeCols, logScale)
                )
            }

            if (initialSpanPx <= 0f) {
                initialSpanPx = spanPx
                previousSpanPx = spanPx
                return StepResult(
                    engaged = isEngaged,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = computePreviewScale(safeCols, logScale)
                )
            }

            if (!isEngaged) {
                val deltaFromStart = abs(spanPx - initialSpanPx)
                if (deltaFromStart < effectiveSlopPx) {
                    return StepResult(
                        engaged = false,
                        newColumns = safeCols,
                        stepped = false,
                        previewScale = 1f
                    )
                }
                isEngaged = true
                // Start cleanly from the span at engagement so initial slop doesn't cause a jump.
                previousSpanPx = spanPx
                logScale = 0f
                lastStepDirection = 0
                return StepResult(
                    engaged = true,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = 1f
                )
            }

            val prev = previousSpanPx
            previousSpanPx = spanPx
            if (!prev.isFinite() || prev < MIN_VALID_SPAN_PX) {
                return StepResult(
                    engaged = true,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = computePreviewScale(safeCols, logScale)
                )
            }

            val ratio = spanPx / prev
            if (!ratio.isFinite() || ratio <= 0f) {
                return StepResult(
                    engaged = true,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = computePreviewScale(safeCols, logScale)
                )
            }

            val deltaLog = ln(ratio)
            if (!deltaLog.isFinite()) {
                return StepResult(
                    engaged = true,
                    newColumns = safeCols,
                    stepped = false,
                    previewScale = computePreviewScale(safeCols, logScale)
                )
            }

            logScale = (logScale + deltaLog).coerceIn(-MAX_ABS_LOG_SCALE, MAX_ABS_LOG_SCALE)

            val spreadThreshold = STEP_LOG_THRESHOLD +
                if (lastStepDirection < 0) REVERSE_HYSTERESIS_LOG else 0f
            val pinchInThreshold = -(STEP_LOG_THRESHOLD +
                if (lastStepDirection > 0) REVERSE_HYSTERESIS_LOG else 0f)

            return when {
                logScale >= spreadThreshold && safeCols > MIN_COLUMNS -> {
                    val nextCols = clampColumns(safeCols - 1)
                    logScale = (logScale - spreadThreshold).coerceIn(-0.08f, 0.08f)
                    lastStepDirection = +1
                    StepResult(
                        engaged = true,
                        newColumns = nextCols,
                        stepped = true,
                        previewScale = 1f
                    )
                }

                logScale <= pinchInThreshold && safeCols < MAX_COLUMNS -> {
                    val nextCols = clampColumns(safeCols + 1)
                    logScale = (logScale - pinchInThreshold).coerceIn(-0.08f, 0.08f)
                    lastStepDirection = -1
                    StepResult(
                        engaged = true,
                        newColumns = nextCols,
                        stepped = true,
                        previewScale = 1f
                    )
                }

                else -> {
                    StepResult(
                        engaged = true,
                        newColumns = safeCols,
                        stepped = false,
                        previewScale = computePreviewScale(safeCols, logScale)
                    )
                }
            }
        }

        /** Called when pointer count drops below 2 before next frame so span re-anchors cleanly. */
        fun onPointersReleasedToSingleOrNone() {
            initialSpanPx = -1f
            previousSpanPx = -1f
        }
    }

    data class StepResult(
        val engaged: Boolean,
        val newColumns: Int,
        val stepped: Boolean,
        val previewScale: Float
    )

    /** Computes a bounded, smooth draw-phase preview scale with soft rubber-banding at 2 and 5. */
    fun computePreviewScale(currentColumns: Int, logScale: Float): Float {
        if (!logScale.isFinite()) return 1f
        val safeCols = clampColumns(currentColumns)
        val clampedLog = logScale.coerceIn(-MAX_ABS_LOG_SCALE, MAX_ABS_LOG_SCALE)
        val raw = exp(clampedLog.toDouble()).toFloat()
        if (!raw.isFinite() || raw <= 0f) return 1f

        val atMinColsSpread = safeCols <= MIN_COLUMNS && raw > 1f
        val atMaxColsPinch = safeCols >= MAX_COLUMNS && raw < 1f
        return when {
            atMinColsSpread -> (1f + (raw - 1f).coerceIn(0f, 0.45f) * 0.14f).coerceIn(1f, 1.07f)
            atMaxColsPinch -> (1f + (raw - 1f).coerceIn(-0.35f, 0f) * 0.14f).coerceIn(0.93f, 1f)
            else -> raw.coerceIn(0.90f, 1.10f)
        }
    }

    /** Lightweight snapshot of a laid-out visible grid item for anchor selection. */
    data class AnchorCandidate(
        val index: Int,
        val key: String,
        val isMediaTile: Boolean,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int
    )

    /** Stable anchor captured before a column-count transition. */
    data class AnchorSnapshot(
        val key: String,
        val fallbackIndex: Int,
        val topOffsetY: Int,
        val isMediaTile: Boolean
    )

    /** Resolved atomic scroll target guaranteed safe for `LazyGridState.requestScrollToItem`. */
    data class ScrollTarget(
        val index: Int,
        val scrollOffset: Int
    )

    /**
     * Picks the best visible item under `(centroidX, contentCentroidY)`, strongly preferring
     * media tiles over full-span month headers so headers never hijack vertical anchoring.
     *
     * Note: `contentCentroidY` should already have `contentPaddingTopPx` subtracted so it
     * matches `LazyGridItemInfo.offset.y` coordinate space directly.
     */
    fun selectAnchor(
        visibleItems: List<AnchorCandidate>,
        centroidX: Float,
        contentCentroidY: Float
    ): AnchorSnapshot? {
        if (visibleItems.isEmpty()) return null
        val safeX = if (centroidX.isFinite()) centroidX else 0f
        val safeY = if (contentCentroidY.isFinite()) contentCentroidY else 0f

        val mediaOnly = visibleItems.filter { it.isMediaTile }
        val pool = if (mediaOnly.isNotEmpty()) mediaOnly else visibleItems

        val directHit = pool.firstOrNull { info ->
            val left = info.x.toFloat()
            val right = (info.x + info.width).toFloat()
            val top = info.y.toFloat()
            val bottom = (info.y + info.height).toFloat()
            safeX in left..right && safeY in top..bottom
        }

        val chosen = directHit ?: pool.minByOrNull { info ->
            val centerY = info.y + info.height * 0.5f
            val centerX = info.x + info.width * 0.5f
            val dy = abs(centerY - safeY)
            val dx = abs(centerX - safeX)
            dy * 1000f + dx
        } ?: return null

        return AnchorSnapshot(
            key = chosen.key,
            fallbackIndex = chosen.index,
            topOffsetY = chosen.y,
            isMediaTile = chosen.isMediaTile
        )
    }

    /**
     * Builds an O(1) lookup map from grid key to index strictly over the currently loaded
     * neighborhood around [centerIndex] using [peekKey] (never triggers Paging page loads).
     */
    fun buildLoadedKeyIndexMap(
        totalCount: Int,
        centerIndex: Int,
        windowRadius: Int = 36,
        peekKey: (Int) -> String?
    ): Map<String, Int> {
        if (totalCount <= 0) return emptyMap()
        val safeCenter = centerIndex.coerceIn(0, totalCount - 1)
        val safeRadius = windowRadius.coerceAtLeast(0)
        val start = (safeCenter - safeRadius).coerceAtLeast(0)
        val end = (safeCenter + safeRadius).coerceAtMost(totalCount - 1)
        val map = HashMap<String, Int>((end - start + 1).coerceAtLeast(1))
        for (i in start..end) {
            val key = peekKey(i)
            if (key != null && !map.containsKey(key)) {
                map[key] = i
            }
        }
        return map
    }

    /**
     * Resolves the anchor's current index after optional background sync updates, staying valid
     * for empty or shrunk lists.
     */
    fun resolveAnchorIndex(
        anchor: AnchorSnapshot,
        totalCount: Int,
        loadedKeyToIndex: Map<String, Int>
    ): Int? {
        if (totalCount <= 0) return null
        val byKey = loadedKeyToIndex[anchor.key]
        if (byKey != null && byKey in 0 until totalCount) return byKey
        return anchor.fallbackIndex.coerceIn(0, totalCount - 1)
    }

    /**
     * Computes an atomic, **always non-negative** `(index, scrollOffset)` pair for
     * `LazyGridState.requestScrollToItem(index, scrollOffset)` that preserves [desiredTopOffsetY]
     * for [anchorIndex] under [newColumns], using O(log M) section lookup via [monthSections].
     *
     * Because Compose's `LazyGridState.requestScrollToItem` throws `IllegalArgumentException` on
     * negative `scrollOffset`, whenever the anchor sits below the top edge (`desiredTopOffsetY > 0`)
     * this walks backward row-by-row until it crosses `desiredTopOffsetY` and converts the residual
     * into a strictly non-negative offset on that higher row.
     */
    fun computeScrollTarget(
        anchorIndex: Int,
        desiredTopOffsetY: Int,
        totalCount: Int,
        newColumns: Int,
        gridWidthPx: Float,
        horizontalSpacingPx: Float,
        verticalSpacingPx: Float,
        headerHeightPx: Float,
        monthSections: List<GalleryMonthJumpEntry>
    ): ScrollTarget? {
        if (totalCount <= 0) return null
        val safeCols = clampColumns(newColumns)
        val safeAnchor = anchorIndex.coerceIn(0, totalCount - 1)
        val safeHSpacing = if (horizontalSpacingPx.isFinite() && horizontalSpacingPx >= 0f) horizontalSpacingPx else 0f
        val safeVSpacing = if (verticalSpacingPx.isFinite() && verticalSpacingPx >= 0f) verticalSpacingPx else 0f
        val safeHeaderH = if (headerHeightPx.isFinite() && headerHeightPx > 0f) headerHeightPx else 120f
        val usableWidth = if (gridWidthPx.isFinite() && gridWidthPx > 0f) {
            (gridWidthPx - safeHSpacing * (safeCols - 1)).coerceAtLeast(safeCols.toFloat())
        } else {
            360f * safeCols
        }
        val tileSizePx = (usableWidth / safeCols).coerceAtLeast(1f)
        val mediaRowStepPx = tileSizePx + safeVSpacing
        val headerRowStepPx = safeHeaderH + safeVSpacing

        if (monthSections.isEmpty()) {
            val rowStart = (safeAnchor / safeCols) * safeCols
            if (desiredTopOffsetY <= 0) {
                return ScrollTarget(
                    index = rowStart.coerceIn(0, totalCount - 1),
                    scrollOffset = (-desiredTopOffsetY).coerceAtLeast(0)
                )
            }
            var currentRowStart = rowStart
            var distAbove = 0f
            while (distAbove < desiredTopOffsetY && currentRowStart > 0) {
                currentRowStart = (currentRowStart - safeCols).coerceAtLeast(0)
                distAbove += mediaRowStepPx
            }
            val offset = if (distAbove >= desiredTopOffsetY) {
                (distAbove - desiredTopOffsetY).roundToInt().coerceAtLeast(0)
            } else {
                0
            }
            return ScrollTarget(
                index = currentRowStart.coerceIn(0, totalCount - 1),
                scrollOffset = offset
            )
        }

        // Binary-search the section containing safeAnchor: O(log M).
        var secIdx = findSectionIndex(monthSections, safeAnchor)
        var section = monthSections[secIdx]
        var atHeader = safeAnchor == section.headerGridIndex
        var rowInSection = if (atHeader) {
            0
        } else {
            ((safeAnchor - section.headerGridIndex - 1).coerceAtLeast(0)) / safeCols
        }
        var currentRowStart = if (atHeader) {
            section.headerGridIndex
        } else {
            section.headerGridIndex + 1 + rowInSection * safeCols
        }

        if (desiredTopOffsetY <= 0) {
            return ScrollTarget(
                index = currentRowStart.coerceIn(0, totalCount - 1),
                scrollOffset = (-desiredTopOffsetY).coerceAtLeast(0)
            )
        }

        var distAbove = 0f
        var guardIterations = 0
        while (distAbove < desiredTopOffsetY && currentRowStart > 0 && guardIterations < 128) {
            guardIterations++
            if (!atHeader) {
                if (rowInSection > 0) {
                    rowInSection -= 1
                    currentRowStart = section.headerGridIndex + 1 + rowInSection * safeCols
                    distAbove += mediaRowStepPx
                } else {
                    atHeader = true
                    currentRowStart = section.headerGridIndex
                    distAbove += headerRowStepPx
                }
            } else {
                if (secIdx <= 0) {
                    currentRowStart = 0
                    break
                }
                secIdx -= 1
                section = monthSections[secIdx]
                if (section.itemCount > 0) {
                    atHeader = false
                    rowInSection = (section.itemCount - 1) / safeCols
                    currentRowStart = section.headerGridIndex + 1 + rowInSection * safeCols
                    distAbove += mediaRowStepPx
                } else {
                    atHeader = true
                    rowInSection = 0
                    currentRowStart = section.headerGridIndex
                    distAbove += headerRowStepPx
                }
            }
        }

        val offset = if (distAbove >= desiredTopOffsetY) {
            (distAbove - desiredTopOffsetY).roundToInt().coerceAtLeast(0)
        } else {
            0
        }
        return ScrollTarget(
            index = currentRowStart.coerceIn(0, totalCount - 1),
            scrollOffset = offset
        )
    }

    private fun findSectionIndex(
        sections: List<GalleryMonthJumpEntry>,
        gridIndex: Int
    ): Int {
        var low = 0
        var high = sections.lastIndex
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (sections[mid].headerGridIndex <= gridIndex) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best
    }
}
