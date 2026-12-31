package com.example

import com.example.ui.selection.DragSelectAbortReason
import com.example.ui.selection.DragSelectCheckboxCorner
import com.example.ui.selection.DragSelectMath
import com.example.ui.selection.DragSelectMode
import com.example.ui.selection.DragSelectSessionState
import com.example.ui.selection.VisibleItemBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DragSelectSelectionTest {

    private val sampleKeys = listOf("a0", "a1", "a2", "a3", "a4", "a5", "a6")

    // 1. Forward sweep
    @Test
    fun forwardSweep_selectsContiguousRange() {
        val result = DragSelectMath.computeDragSelection(
            initialSelection = emptySet(),
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a1",
            targetKey = "a4",
            isSelectMode = true
        )
        assertEquals(setOf("a1", "a2", "a3", "a4"), result)
    }

    // 2. Backward sweep
    @Test
    fun backwardSweep_selectsContiguousRange() {
        val result = DragSelectMath.computeDragSelection(
            initialSelection = emptySet(),
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a4",
            targetKey = "a1",
            isSelectMode = true
        )
        assertEquals(setOf("a1", "a2", "a3", "a4"), result)
    }

    // 3. Forward sweep then pull-back restoration
    @Test
    fun forwardThenPullBack_restoresPreDragStateForRetreatedItems() {
        val preDrag = setOf("a3") // a3 was already selected before the drag began
        val expanded = DragSelectMath.computeDragSelection(
            initialSelection = preDrag,
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a1",
            targetKey = "a4",
            isSelectMode = true
        )
        assertEquals(setOf("a1", "a2", "a3", "a4"), expanded)

        // Pulling back to a2 must drop a4 (was unselected) and restore a3 (was pre-selected)
        val pulledBack = DragSelectMath.computeDragSelection(
            initialSelection = preDrag,
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a1",
            targetKey = "a2",
            isSelectMode = true
        )
        assertEquals(setOf("a1", "a2", "a3"), pulledBack)
    }

    // 4. Deselect drag
    @Test
    fun deselectDrag_removesRangeAndPreservesOutsideSelections() {
        val preDrag = setOf("a0", "a1", "a2", "a3", "a6")
        assertEquals(DragSelectMode.DESELECT, DragSelectMath.resolveInitialMode("a2", preDrag))

        val result = DragSelectMath.computeDragSelection(
            initialSelection = preDrag,
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a1",
            targetKey = "a3",
            isSelectMode = false
        )
        assertEquals(setOf("a0", "a6"), result)

        // Pulling back from a3 to a2 restores a3
        val pulledBack = DragSelectMath.computeDragSelection(
            initialSelection = preDrag,
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a1",
            targetKey = "a2",
            isSelectMode = false
        )
        assertEquals(setOf("a0", "a3", "a6"), pulledBack)
    }

    // 5. Preserving pre-existing selection outside range
    @Test
    fun selectDrag_preservesPreExistingSelectionsOutsideRange() {
        val preDrag = setOf("a0", "a6")
        val result = DragSelectMath.computeDragSelection(
            initialSelection = preDrag,
            orderedSelectableKeys = sampleKeys,
            anchorKey = "a2",
            targetKey = "a4",
            isSelectMode = true
        )
        assertEquals(setOf("a0", "a2", "a3", "a4", "a6"), result)
    }

    // 6. Skipping non-selectable headers / dividers
    @Test
    fun mixedKeysAndHitTest_skipsNonSelectableHeadersAndDividers() {
        val mixed = listOf("header_jan", "a0", "a1", "divider_1", "a2", "header_feb", "a3")
        val isSelectable: (String) -> Boolean = { !it.startsWith("header_") && !it.startsWith("divider_") }

        val selected = DragSelectMath.computeDragSelectionSkippingNonSelectable(
            initialSelection = emptySet(),
            allOrderedKeys = mixed,
            anchorKey = "a0",
            targetKey = "a3",
            isSelectMode = true,
            selectableKeyPredicate = isSelectable
        )
        assertEquals(setOf("a0", "a1", "a2", "a3"), selected)

        // Non-selectable anchor or target safely returns initialSelection unchanged
        val untouched = DragSelectMath.computeDragSelectionSkippingNonSelectable(
            initialSelection = setOf("a1"),
            allOrderedKeys = mixed,
            anchorKey = "header_jan",
            targetKey = "a2",
            isSelectMode = true,
            selectableKeyPredicate = isSelectable
        )
        assertEquals(setOf("a1"), untouched)

        // Hit test skips non-selectable header and snaps to nearest selectable item
        val visible = listOf(
            VisibleItemBounds(0, "header_jan", 0, 0, 300, 50, isSelectable = false),
            VisibleItemBounds(1, "a0", 0, 60, 150, 200, isSelectable = true),
            VisibleItemBounds(2, "a1", 150, 60, 300, 200, isSelectable = true)
        )
        val hitOverHeader = DragSelectMath.findHitItemKey(
            pointerX = 80f,
            pointerY = 25f,
            visibleItems = visible,
            viewportStartOffset = 0,
            viewportEndOffset = 500
        )
        assertEquals("a0", hitOverHeader)

        // Trailing partial row overshoot selects rightmost item in that row
        val partialRow = listOf(
            VisibleItemBounds(0, "a0", 0, 0, 100, 100, isSelectable = true),
            VisibleItemBounds(1, "a1", 110, 0, 210, 100, isSelectable = true)
        )
        val overshootHit = DragSelectMath.findHitItemKey(
            pointerX = 290f,
            pointerY = 50f,
            visibleItems = partialRow,
            viewportStartOffset = 0,
            viewportEndOffset = 500,
            allowTrailingRowOvershoot = true
        )
        assertEquals("a1", overshootHit)
    }

    // 7. Empty / missing / single-item safety
    @Test
    fun edgeCases_emptyMissingAndSingleItemHandledSafely() {
        val existing = setOf("a1")
        assertEquals(
            existing,
            DragSelectMath.computeDragSelection(existing, emptyList(), "a1", "a2", true)
        )
        assertEquals(
            existing,
            DragSelectMath.computeDragSelection(existing, sampleKeys, null, "a2", true)
        )
        assertEquals(
            existing,
            DragSelectMath.computeDragSelection(existing, sampleKeys, "a1", null, true)
        )
        assertEquals(
            existing,
            DragSelectMath.computeDragSelection(existing, sampleKeys, "missing", "a2", true)
        )
        assertEquals(
            existing,
            DragSelectMath.computeDragSelection(existing, sampleKeys, "a1", "missing", true)
        )
        assertEquals(
            setOf("only"),
            DragSelectMath.computeDragSelection(emptySet(), listOf("only"), "only", "only", true)
        )
        assertEquals(
            emptySet<String>(),
            DragSelectMath.computeDragSelection(setOf("only"), listOf("only"), "only", "only", false)
        )
        assertNull(
            DragSelectMath.findHitItemKey(50f, 50f, emptyList(), 0, 500)
        )
    }

    // 8. Cancel / multi-touch abort safety
    @Test
    fun abortSession_commitsOnPointerUpAndRespectsRevertOnCancelOrMultiTouch() {
        val preDrag = setOf("a0")
        val inFlight = setOf("a0", "a1", "a2", "a3")
        val activeSession = DragSelectSessionState(
            isActive = true,
            anchorKey = "a1",
            currentTargetKey = "a3",
            mode = DragSelectMode.SELECT,
            preDragSelection = preDrag
        )

        // POINTER_UP always commits current selection even when revertOnCancel = true
        val (upSession, upSel) = DragSelectMath.abortSession(
            session = activeSession,
            currentSelection = inFlight,
            reason = DragSelectAbortReason.POINTER_UP,
            revertOnCancel = true
        )
        assertFalse(upSession.isActive)
        assertEquals(DragSelectAbortReason.POINTER_UP, upSession.lastAbortReason)
        assertEquals(inFlight, upSel)

        // POINTER_CANCEL reverts when revertOnCancel = true
        val (cancelRevertSession, cancelRevertSel) = DragSelectMath.abortSession(
            session = activeSession,
            currentSelection = inFlight,
            reason = DragSelectAbortReason.POINTER_CANCEL,
            revertOnCancel = true
        )
        assertFalse(cancelRevertSession.isActive)
        assertEquals(DragSelectAbortReason.POINTER_CANCEL, cancelRevertSession.lastAbortReason)
        assertEquals(preDrag, cancelRevertSel)

        // MULTI_TOUCH commits when revertOnCancel = false and reverts when revertOnCancel = true
        val (_, multiCommitSel) = DragSelectMath.abortSession(
            session = activeSession,
            currentSelection = inFlight,
            reason = DragSelectAbortReason.MULTI_TOUCH,
            revertOnCancel = false
        )
        assertEquals(inFlight, multiCommitSel)

        val (_, multiRevertSel) = DragSelectMath.abortSession(
            session = activeSession,
            currentSelection = inFlight,
            reason = DragSelectAbortReason.MULTI_TOUCH,
            revertOnCancel = true
        )
        assertEquals(preDrag, multiRevertSel)
    }

    // Geometry, hot-zone auto-scroll, conflict guards, and toggle delta helpers
    @Test
    fun helpers_autoScrollGuardsCheckboxAndToggleDelta() {
        val topVel = DragSelectMath.computeAutoScrollVelocityPxPerSec(
            pointerY = 10f, viewportTopPx = 0f, viewportBottomPx = 1000f,
            hotZonePx = 100f, maxSpeedPxPerSec = 800f
        )
        val midVel = DragSelectMath.computeAutoScrollVelocityPxPerSec(
            pointerY = 500f, viewportTopPx = 0f, viewportBottomPx = 1000f,
            hotZonePx = 100f, maxSpeedPxPerSec = 800f
        )
        val botVel = DragSelectMath.computeAutoScrollVelocityPxPerSec(
            pointerY = 990f, viewportTopPx = 0f, viewportBottomPx = 1000f,
            hotZonePx = 100f, maxSpeedPxPerSec = 800f
        )
        assertTrue(topVel < 0f)
        assertEquals(0f, midVel, 0.0001f)
        assertTrue(botVel > 0f)

        assertTrue(DragSelectMath.isInFastScrollGuard(980f, 1000f, 48f))
        assertFalse(DragSelectMath.isInFastScrollGuard(900f, 1000f, 48f))

        assertTrue(DragSelectMath.isInSystemEdgeGestureGuard(10f, 1000f, 18f))
        assertTrue(DragSelectMath.isInSystemEdgeGestureGuard(990f, 1000f, 18f))
        assertFalse(DragSelectMath.isInSystemEdgeGestureGuard(500f, 1000f, 18f))

        val tile = VisibleItemBounds(0, "a0", 100, 100, 300, 300, isSelectable = true)
        assertTrue(
            DragSelectMath.isWithinCheckboxHitZone(280f, 120f, tile, DragSelectCheckboxCorner.TOP_END, 56f, 56f)
        )
        assertFalse(
            DragSelectMath.isWithinCheckboxHitZone(120f, 280f, tile, DragSelectCheckboxCorner.TOP_END, 56f, 56f)
        )

        assertTrue(DragSelectMath.isHorizontalSwipeIntent(dx = 40f, dy = 5f, touchSlopPx = 16f))
        assertFalse(DragSelectMath.isHorizontalSwipeIntent(dx = 20f, dy = 40f, touchSlopPx = 16f))

        val (toAdd, toRemove) = DragSelectMath.computeToggleDelta(
            currentSelection = setOf("a0", "a2"),
            desiredSelection = setOf("a1", "a2", "a3"),
            orderedSelectableKeys = listOf("a0", "a1", "a2", "a3")
        )
        assertEquals(listOf("a1", "a3"), toAdd)
        assertEquals(listOf("a0"), toRemove)
    }
}
