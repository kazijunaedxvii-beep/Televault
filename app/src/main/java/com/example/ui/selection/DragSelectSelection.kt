package com.example.ui.selection

import kotlin.math.abs

/**
 * Pure Kotlin mode for a single drag-select gesture.
 * Determined once when the gesture engages based on whether the anchor item was already selected.
 */
enum class DragSelectMode {
    SELECT,
    DESELECT
}

/**
 * Reason why an active drag-select gesture terminated or was aborted.
 */
enum class DragSelectAbortReason {
    POINTER_UP,
    POINTER_CANCEL,
    MULTI_TOUCH,
    RESET_TRIGGER,
    NOT_SELECTABLE,
    DISPOSED
}

/**
 * Corner where an item's selection checkbox / badge sits for immediate drag-select in selection mode.
 */
enum class DragSelectCheckboxCorner {
    TOP_START,
    TOP_END,
    CENTER_START,
    CENTER_END
}

/**
 * Pure geometry record for a visible item in container-local content coordinates.
 * Used by both grid and list hit-testing without depending on Android classes.
 */
data class VisibleItemBounds(
    val index: Int,
    val key: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val isSelectable: Boolean = true
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

/**
 * Immutable snapshot of an in-flight drag-select gesture.
 */
data class DragSelectSessionState(
    val isActive: Boolean = false,
    val anchorKey: String? = null,
    val currentTargetKey: String? = null,
    val mode: DragSelectMode = DragSelectMode.SELECT,
    val preDragSelection: Set<String> = emptySet(),
    val lastAbortReason: DragSelectAbortReason? = null
)

/**
 * Pure Kotlin range selection and geometry engine for Google Photos-style swipe/drag
 * multi-selection across dynamic grids and lists. Zero Android dependencies so all edge cases
 * can be verified with fast JVM unit tests.
 */
object DragSelectMath {

    /**
     * Computes the updated selection set for a contiguous range from [anchorKey] to [targetKey]
     * inside [orderedSelectableKeys], ALWAYS deriving from [initialSelection] so that pulling
     * the pointer back toward the anchor cleanly restores each item's pre-drag selection state.
     *
     * Non-selectable entries (headers, dividers, charts, footers) must be omitted from
     * [orderedSelectableKeys]; missing anchor/target keys or empty lists safely return
     * [initialSelection] unchanged.
     */
    fun computeDragSelection(
        initialSelection: Set<String>,
        orderedSelectableKeys: List<String>,
        anchorKey: String?,
        targetKey: String?,
        isSelectMode: Boolean
    ): Set<String> {
        if (orderedSelectableKeys.isEmpty() || anchorKey == null || targetKey == null) {
            return initialSelection
        }
        val anchorIndex = orderedSelectableKeys.indexOf(anchorKey)
        if (anchorIndex < 0) return initialSelection
        val targetIndex = orderedSelectableKeys.indexOf(targetKey)
        if (targetIndex < 0) return initialSelection

        val start = if (anchorIndex <= targetIndex) anchorIndex else targetIndex
        val end = if (anchorIndex <= targetIndex) targetIndex else anchorIndex

        val result = initialSelection.toMutableSet()
        if (isSelectMode) {
            for (i in start..end) {
                result.add(orderedSelectableKeys[i])
            }
        } else {
            for (i in start..end) {
                result.remove(orderedSelectableKeys[i])
            }
        }
        return result
    }

    /**
     * Variant of [computeDragSelection] that accepts a mixed key list containing non-selectable
     * headers/dividers and skips them safely via [selectableKeyPredicate].
     */
    fun computeDragSelectionSkippingNonSelectable(
        initialSelection: Set<String>,
        allOrderedKeys: List<String>,
        anchorKey: String?,
        targetKey: String?,
        isSelectMode: Boolean,
        selectableKeyPredicate: (String) -> Boolean
    ): Set<String> {
        if (allOrderedKeys.isEmpty() || anchorKey == null || targetKey == null) {
            return initialSelection
        }
        if (!selectableKeyPredicate(anchorKey) || !selectableKeyPredicate(targetKey)) {
            return initialSelection
        }
        val filtered = ArrayList<String>(allOrderedKeys.size)
        for (i in allOrderedKeys.indices) {
            val k = allOrderedKeys[i]
            if (selectableKeyPredicate(k)) {
                filtered.add(k)
            }
        }
        return computeDragSelection(
            initialSelection = initialSelection,
            orderedSelectableKeys = filtered,
            anchorKey = anchorKey,
            targetKey = targetKey,
            isSelectMode = isSelectMode
        )
    }

    /**
     * Computes the session and selection result when a drag-select gesture is aborted or completed.
     * On [DragSelectAbortReason.POINTER_UP], the current drag selection is committed.
     * On [DragSelectAbortReason.POINTER_CANCEL] or [DragSelectAbortReason.MULTI_TOUCH], callers
     * can choose whether to restore [DragSelectSessionState.preDragSelection] via
     * [revertOnCancel].
     */
    fun abortSession(
        session: DragSelectSessionState,
        currentSelection: Set<String>,
        reason: DragSelectAbortReason,
        revertOnCancel: Boolean = false
    ): Pair<DragSelectSessionState, Set<String>> {
        val finalSelection = when {
            !session.isActive -> currentSelection
            revertOnCancel && (
                reason == DragSelectAbortReason.POINTER_CANCEL ||
                    reason == DragSelectAbortReason.MULTI_TOUCH
                ) -> session.preDragSelection
            else -> currentSelection
        }
        val endedSession = DragSelectSessionState(
            isActive = false,
            anchorKey = null,
            currentTargetKey = null,
            mode = session.mode,
            preDragSelection = emptySet(),
            lastAbortReason = reason
        )
        return endedSession to finalSelection
    }

    /**
     * Hit-tests a pointer position in container-local content coordinates against visible items.
     *
     * [pointerY] must already be shifted into the layout's content offset space
     * (i.e. `localPointerY + layoutInfo.viewportStartOffset`) so `contentPadding` is accounted for.
     * Non-selectable items (headers, dividers, ads, footers) are always skipped.
     *
     * When [allowTrailingRowOvershoot] is true and the pointer lies horizontally past the last
     * item in a partial trailing row, returns that row's rightmost selectable item so sweeping
     * across a short final row feels natural.
     */
    fun findHitItemKey(
        pointerX: Float,
        pointerY: Float,
        visibleItems: List<VisibleItemBounds>,
        viewportStartOffset: Int,
        viewportEndOffset: Int,
        allowTrailingRowOvershoot: Boolean = true
    ): String? {
        if (visibleItems.isEmpty() || !pointerX.isFinite() || !pointerY.isFinite()) return null

        val clampedY = pointerY.coerceIn(
            viewportStartOffset.toFloat(),
            viewportEndOffset.toFloat().coerceAtLeast(viewportStartOffset.toFloat())
        )

        var bestRowFallback: VisibleItemBounds? = null
        var bestRowDistanceX = Float.MAX_VALUE

        for (i in visibleItems.indices) {
            val item = visibleItems[i]
            if (!item.isSelectable) continue

            val inVertical = clampedY >= item.top && clampedY <= item.bottom
            if (inVertical && pointerX >= item.left && pointerX <= item.right) {
                return item.key
            }

            if (allowTrailingRowOvershoot && inVertical) {
                val distX = when {
                    pointerX < item.left -> item.left - pointerX
                    pointerX > item.right -> pointerX - item.right
                    else -> 0f
                }
                if (distX < bestRowDistanceX) {
                    bestRowDistanceX = distX
                    bestRowFallback = item
                }
            }
        }

        if (bestRowFallback != null) {
            return bestRowFallback.key
        }

        // If user dragged into vertical spacing gap or slightly past the very top/bottom edge
        // of visible selectable items, snap cleanly to the nearest visible selectable item.
        var nearest: VisibleItemBounds? = null
        var bestScore = Float.MAX_VALUE
        for (i in visibleItems.indices) {
            val item = visibleItems[i]
            if (!item.isSelectable) continue
            val dy = when {
                clampedY < item.top -> item.top - clampedY
                clampedY > item.bottom -> clampedY - item.bottom
                else -> 0f
            }
            val dx = when {
                pointerX < item.left -> item.left - pointerX
                pointerX > item.right -> pointerX - item.right
                else -> 0f
            }
            val score = dy * 2f + dx
            if (score < bestScore) {
                bestScore = score
                nearest = item
            }
        }
        // Only snap across small spacing gaps or edge overshoot (within ~half viewport)
        val maxSnapDist = ((viewportEndOffset - viewportStartOffset).coerceAtLeast(120)) * 0.65f
        return if (nearest != null && bestScore <= maxSnapDist) nearest.key else null
    }

    /**
     * Smooth edge auto-scroll velocity in pixels/second.
     * Returns negative speed when inside the top hot zone, positive speed inside the bottom
     * hot zone, and `0f` in the neutral center area.
     */
    fun computeAutoScrollVelocityPxPerSec(
        pointerY: Float,
        viewportTopPx: Float,
        viewportBottomPx: Float,
        hotZonePx: Float,
        maxSpeedPxPerSec: Float
    ): Float {
        if (!pointerY.isFinite() || hotZonePx <= 0f || maxSpeedPxPerSec <= 0f) return 0f
        if (viewportBottomPx <= viewportTopPx) return 0f

        val topThreshold = viewportTopPx + hotZonePx
        val bottomThreshold = viewportBottomPx - hotZonePx

        return when {
            pointerY < topThreshold -> {
                val penetration = ((topThreshold - pointerY) / hotZonePx).coerceIn(0f, 1.35f)
                val eased = penetration * penetration.coerceAtMost(1f)
                -maxSpeedPxPerSec * eased.coerceIn(0.08f, 1.25f)
            }
            pointerY > bottomThreshold -> {
                val penetration = ((pointerY - bottomThreshold) / hotZonePx).coerceIn(0f, 1.35f)
                val eased = penetration * penetration.coerceAtMost(1f)
                maxSpeedPxPerSec * eased.coerceIn(0.08f, 1.25f)
            }
            else -> 0f
        }
    }

    /**
     * True if [pointerX] starts inside the right-edge fast-scroll bar/thumb touch region.
     */
    fun isInFastScrollGuard(
        pointerX: Float,
        containerWidthPx: Float,
        guardWidthPx: Float
    ): Boolean {
        if (guardWidthPx <= 0f || containerWidthPx <= 0f) return false
        return pointerX >= (containerWidthPx - guardWidthPx)
    }

    /**
     * True if [pointerX] starts inside left/right Android system edge back-gesture bands.
     */
    fun isInSystemEdgeGestureGuard(
        pointerX: Float,
        containerWidthPx: Float,
        edgeGuardPx: Float
    ): Boolean {
        if (edgeGuardPx <= 0f || containerWidthPx <= 0f) return false
        return pointerX <= edgeGuardPx || pointerX >= (containerWidthPx - edgeGuardPx)
    }

    /**
     * True if the pointer down landed inside the item's selection checkbox / corner hit zone.
     */
    fun isWithinCheckboxHitZone(
        pointerX: Float,
        pointerY: Float,
        item: VisibleItemBounds,
        corner: DragSelectCheckboxCorner,
        zoneWidthPx: Float,
        zoneHeightPx: Float
    ): Boolean {
        if (!item.isSelectable) return false
        val effW = zoneWidthPx.coerceAtMost(item.width.toFloat())
        val effH = zoneHeightPx.coerceAtMost(item.height.toFloat())
        val inX = when (corner) {
            DragSelectCheckboxCorner.TOP_START,
            DragSelectCheckboxCorner.CENTER_START -> pointerX in item.left.toFloat()..(item.left + effW)
            DragSelectCheckboxCorner.TOP_END,
            DragSelectCheckboxCorner.CENTER_END -> pointerX in (item.right - effW)..item.right.toFloat()
        }
        val inY = when (corner) {
            DragSelectCheckboxCorner.TOP_START,
            DragSelectCheckboxCorner.TOP_END -> pointerY in item.top.toFloat()..(item.top + effH)
            DragSelectCheckboxCorner.CENTER_START,
            DragSelectCheckboxCorner.CENTER_END -> {
                val midY = (item.top + item.bottom) * 0.5f
                pointerY in (midY - effH * 0.5f)..(midY + effH * 0.5f)
            }
        }
        return inX && inY
    }

    /**
     * True if the delta represents a deliberate horizontal swipe rather than vertical scrolling.
     */
    fun isHorizontalSwipeIntent(dx: Float, dy: Float, touchSlopPx: Float): Boolean {
        val absX = abs(dx)
        val absY = abs(dy)
        return absX > touchSlopPx && absX > absY * 1.15f
    }

    /**
     * Determines whether a drag-select gesture should enter SELECT or DESELECT mode based on
     * whether the anchor item is currently selected.
     */
    fun resolveInitialMode(anchorKey: String, currentSelection: Set<String>): DragSelectMode =
        if (anchorKey in currentSelection) DragSelectMode.DESELECT else DragSelectMode.SELECT

    /**
     * Applies a safe per-item toggle diff from [currentSelection] to [desiredSelection].
     * Returns the ordered list of keys to toggle so duplicate screens enforcing per-group
     * keep-at-least-one rules can delegate safely to their existing `toggleSelection(key)`.
     */
    fun computeToggleDelta(
        currentSelection: Set<String>,
        desiredSelection: Set<String>,
        orderedSelectableKeys: List<String>
    ): Pair<List<String>, List<String>> {
        if (currentSelection == desiredSelection) return emptyList<String>() to emptyList()
        val toAdd = ArrayList<String>()
        val toRemove = ArrayList<String>()
        for (i in orderedSelectableKeys.indices) {
            val k = orderedSelectableKeys[i]
            val wasIn = k in currentSelection
            val wantIn = k in desiredSelection
            if (!wasIn && wantIn) toAdd.add(k)
            else if (wasIn && !wantIn) toRemove.add(k)
        }
        return toAdd to toRemove
    }
}
