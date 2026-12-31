package com.example.ui.selection

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Lightweight non-reactive bounds registry for grouped LazyColumn screens (such as Cloud Duplicates
 * and Device Duplicates) where multiple selectable rows live inside each group card.
 *
 * Updates happen inside a plain HashMap during layout with zero Compose state writes or extra
 * recompositions during scrolling.
 */
class DragSelectBoundsRegistry {
    private val boundsByKey = HashMap<String, Rect>()

    fun update(key: String, windowBounds: Rect) {
        boundsByKey[key] = windowBounds
    }

    fun remove(key: String) {
        boundsByKey.remove(key)
    }

    fun clear() {
        boundsByKey.clear()
    }

    fun snapshotVisibleBounds(
        containerOriginInWindow: Offset,
        isSelectableKey: (String) -> Boolean
    ): List<VisibleItemBounds> {
        if (boundsByKey.isEmpty()) return emptyList()
        val result = ArrayList<VisibleItemBounds>(boundsByKey.size)
        for ((key, rect) in boundsByKey) {
            if (!isSelectableKey(key)) continue
            result.add(
                VisibleItemBounds(
                    index = result.size,
                    key = key,
                    left = (rect.left - containerOriginInWindow.x).toInt(),
                    top = (rect.top - containerOriginInWindow.y).toInt(),
                    right = (rect.right - containerOriginInWindow.x).toInt(),
                    bottom = (rect.bottom - containerOriginInWindow.y).toInt(),
                    isSelectable = true
                )
            )
        }
        return result
    }
}

/**
 * Tracks a nested selectable row's window bounds inside a [DragSelectBoundsRegistry].
 * Cleans up automatically when the row leaves composition.
 */
@Composable
fun Modifier.registerDragSelectBounds(
    registry: DragSelectBoundsRegistry,
    key: String
): Modifier {
    DisposableEffect(registry, key) {
        onDispose { registry.remove(key) }
    }
    return this.onGloballyPositioned { coords ->
        if (coords.isAttached) {
            registry.update(key, coords.boundsInWindow())
        }
    }
}

private const val HAPTIC_TICK_THROTTLE_NS = 35_000_000L // 35ms

private fun AwaitPointerEventScope.findChangeById(
    changes: List<PointerInputChange>,
    id: PointerId
): PointerInputChange? {
    for (i in changes.indices) {
        val c = changes[i]
        if (c.id == id) return c
    }
    return null
}

/**
 * Google Photos-style swipe/drag multi-selection for any [LazyGridState] (dynamic 2-5+ columns).
 *
 * - Not in selection mode: long-press on a selectable item enters selection mode, fires
 *   [HapticFeedbackType.LongPress], and continuing to drag immediately sweeps.
 * - In selection mode: long-press anywhere sweeps; touching & dragging starting on the checkbox
 *   corner hit zone OR making a clear horizontal swipe starts an immediate select/deselect drag.
 * - Plain vertical drag outside the checkbox zone scrolls normally.
 * - Single tap toggles via item's existing click handler.
 * - Smooth frame-driven edge auto-scroll inside top/bottom hot zones (respecting toolbar insets).
 * - Immediately yields/aborts on multi-touch (pinch-to-zoom), right-edge fast-scroll bar,
 *   system back-gesture edges, UP/CANCEL, and [resetKey] changes.
 *
 * Never keys `pointerInput` on changing `selectedKeys` or `orderedSelectableKeys`!
 */
@Composable
fun Modifier.dragSelectForGrid(
    gridState: LazyGridState,
    orderedSelectableKeysProvider: () -> List<String>,
    selectedKeysProvider: () -> Set<String>,
    isSelectionModeProvider: () -> Boolean,
    onSelectionChanged: (Set<String>) -> Unit,
    onSelectionStarted: () -> Unit = {},
    onDragSelectActiveChanged: (Boolean) -> Unit = {},
    isSelectableKey: (String) -> Boolean = { true },
    resetKey: Any? = Unit,
    enabled: Boolean = true,
    topInsetDp: Dp = 0.dp,
    bottomInsetDp: Dp = 0.dp,
    fastScrollGuardDp: Dp = 0.dp,
    systemEdgeGuardDp: Dp = 18.dp,
    checkboxCorner: DragSelectCheckboxCorner = DragSelectCheckboxCorner.TOP_END,
    checkboxHitZoneDp: Dp = 48.dp,
    enableCheckboxImmediateDrag: Boolean = true,
    enableHorizontalSwipeInSelectionMode: Boolean = true,
    hotZoneDp: Dp = 64.dp,
    maxAutoScrollDpPerSec: Dp = 900.dp,
    revertOnCancel: Boolean = false
): Modifier {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val latestOrderedKeys by rememberUpdatedState(orderedSelectableKeysProvider)
    val latestSelectedKeys by rememberUpdatedState(selectedKeysProvider)
    val latestIsSelectionMode by rememberUpdatedState(isSelectionModeProvider)
    val latestOnSelectionChanged by rememberUpdatedState(onSelectionChanged)
    val latestOnSelectionStarted by rememberUpdatedState(onSelectionStarted)
    val latestOnActiveChanged by rememberUpdatedState(onDragSelectActiveChanged)
    val latestIsSelectableKey by rememberUpdatedState(isSelectableKey)

    val topInsetPx by rememberUpdatedState(with(density) { topInsetDp.toPx() })
    val bottomInsetPx by rememberUpdatedState(with(density) { bottomInsetDp.toPx() })
    val fastScrollGuardPx by rememberUpdatedState(with(density) { fastScrollGuardDp.toPx() })
    val systemEdgeGuardPx by rememberUpdatedState(with(density) { systemEdgeGuardDp.toPx() })
    val checkboxHitZonePx by rememberUpdatedState(with(density) { checkboxHitZoneDp.toPx() })
    val hotZonePx by rememberUpdatedState(with(density) { hotZoneDp.toPx() })
    val maxScrollSpeedPx by rememberUpdatedState(with(density) { maxAutoScrollDpPerSec.toPx() })

    val activeAutoScrollJob = remember { arrayOfNulls<Job>(1) }
    DisposableEffect(resetKey, enabled, gridState) {
        onDispose {
            activeAutoScrollJob[0]?.cancel()
            activeAutoScrollJob[0] = null
            latestOnActiveChanged(false)
        }
    }

    return this.pointerInput(gridState, enabled, resetKey) {
        if (!enabled) return@pointerInput

        val touchSlop = viewConfig.touchSlop
        val longPressTimeoutMs = viewConfig.longPressTimeoutMillis

        fun snapshotGridItems(): List<VisibleItemBounds> {
            val infos = gridState.layoutInfo.visibleItemsInfo
            val out = ArrayList<VisibleItemBounds>(infos.size)
            for (i in infos.indices) {
                val info = infos[i]
                val key = info.key as? String ?: continue
                if (!latestIsSelectableKey(key)) continue
                out.add(
                    VisibleItemBounds(
                        index = info.index,
                        key = key,
                        left = info.offset.x,
                        top = info.offset.y,
                        right = info.offset.x + info.size.width,
                        bottom = info.offset.y + info.size.height,
                        isSelectable = true
                    )
                )
            }
            return out
        }

        fun hitTestGrid(localPos: Offset): VisibleItemBounds? {
            val layoutInfo = gridState.layoutInfo
            val contentY = localPos.y + layoutInfo.viewportStartOffset
            val items = snapshotGridItems()
            val key = DragSelectMath.findHitItemKey(
                pointerX = localPos.x,
                pointerY = contentY,
                visibleItems = items,
                viewportStartOffset = layoutInfo.viewportStartOffset,
                viewportEndOffset = layoutInfo.viewportEndOffset,
                allowTrailingRowOvershoot = true
            ) ?: return null
            return items.firstOrNull { it.key == key }
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val widthPx = size.width.toFloat()
            val heightPx = size.height.toFloat()

            // Respect right-edge fast-scroll bar and Android edge back-gesture bands.
            if (DragSelectMath.isInFastScrollGuard(down.position.x, widthPx, fastScrollGuardPx)) {
                return@awaitEachGesture
            }
            if (DragSelectMath.isInSystemEdgeGestureGuard(down.position.x, widthPx, systemEdgeGuardPx)) {
                return@awaitEachGesture
            }

            val anchorBounds = hitTestGrid(down.position) ?: return@awaitEachGesture
            val anchorKey = anchorBounds.key
            val downContentY = down.position.y + gridState.layoutInfo.viewportStartOffset
            val startedInSelection = latestIsSelectionMode()
            val startedOnCheckbox = startedInSelection && enableCheckboxImmediateDrag &&
                DragSelectMath.isWithinCheckboxHitZone(
                    pointerX = down.position.x,
                    pointerY = downContentY,
                    item = anchorBounds,
                    corner = checkboxCorner,
                    zoneWidthPx = checkboxHitZonePx,
                    zoneHeightPx = checkboxHitZonePx
                )

            val pointerId = down.id
            var engaged = false
            var abortedBeforeEngage = false

            // Wait up to longPressTimeoutMs for either:
            // (a) long-press hold,
            // (b) checkbox-zone drag in selection mode, or
            // (c) clear horizontal swipe in selection mode.
            val earlyEvent = withTimeoutOrNull<PointerInputChange?>(longPressTimeoutMs) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size > 1) {
                        abortedBeforeEngage = true
                        return@withTimeoutOrNull null
                    }
                    val change = findChangeById(event.changes, pointerId)
                    if (change == null || !change.pressed) {
                        abortedBeforeEngage = true
                        return@withTimeoutOrNull null
                    }
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    val moved = abs(dx) > touchSlop || abs(dy) > touchSlop
                    if (moved) {
                        val engageImmediate = startedOnCheckbox || (
                            startedInSelection && enableHorizontalSwipeInSelectionMode &&
                                DragSelectMath.isHorizontalSwipeIntent(dx, dy, touchSlop)
                            )
                        if (engageImmediate) {
                            engaged = true
                            change.consume()
                            return@withTimeoutOrNull change
                        } else {
                            // Normal vertical scroll/fling — bail without consuming.
                            abortedBeforeEngage = true
                            return@withTimeoutOrNull null
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }

            if (abortedBeforeEngage) return@awaitEachGesture

            // Timeout expired while single finger stayed down inside touch slop -> long-press!
            if (earlyEvent == null) {
                engaged = true
            }
            if (!engaged) return@awaitEachGesture

            val preDragSelection = latestSelectedKeys()
            val mode = DragSelectMath.resolveInitialMode(anchorKey, preDragSelection)
            val isSelectMode = mode == DragSelectMode.SELECT
            var session = DragSelectSessionState(
                isActive = true,
                anchorKey = anchorKey,
                currentTargetKey = anchorKey,
                mode = mode,
                preDragSelection = preDragSelection
            )
            var currentSelection = preDragSelection
            var lastPointerPos = earlyEvent?.position ?: down.position
            var lastHapticNs = 0L

            if (preDragSelection.isEmpty()) {
                latestOnSelectionStarted()
            }
            val initialUpdated = DragSelectMath.computeDragSelection(
                initialSelection = preDragSelection,
                orderedSelectableKeys = latestOrderedKeys(),
                anchorKey = anchorKey,
                targetKey = anchorKey,
                isSelectMode = isSelectMode
            )
            currentSelection = initialUpdated
            latestOnSelectionChanged(initialUpdated)
            latestOnActiveChanged(true)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            lastHapticNs = System.nanoTime()

            fun applyTargetAt(localPos: Offset) {
                val hit = hitTestGrid(localPos) ?: return
                if (hit.key == session.currentTargetKey) return
                session = session.copy(currentTargetKey = hit.key)
                val next = DragSelectMath.computeDragSelection(
                    initialSelection = session.preDragSelection,
                    orderedSelectableKeys = latestOrderedKeys(),
                    anchorKey = session.anchorKey,
                    targetKey = hit.key,
                    isSelectMode = isSelectMode
                )
                if (next != currentSelection) {
                    currentSelection = next
                    latestOnSelectionChanged(next)
                }
                val nowNs = System.nanoTime()
                if (nowNs - lastHapticNs >= HAPTIC_TICK_THROTTLE_NS) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    lastHapticNs = nowNs
                }
            }

            // If immediate drag already moved past touch slop, update target right away.
            if (earlyEvent != null) {
                applyTargetAt(earlyEvent.position)
            }

            // Start frame-driven edge auto-scroll loop tied to this gesture only.
            activeAutoScrollJob[0]?.cancel()
            val scrollJob = scope.launch {
                var lastFrameNs = 0L
                while (session.isActive) {
                    val frameNs = withFrameNanos { it }
                    val dtSec = if (lastFrameNs == 0L) 1f / 60f
                    else ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    lastFrameNs = frameNs

                    val vpTop = topInsetPx
                    val vpBottom = (heightPx - bottomInsetPx).coerceAtLeast(vpTop + 1f)
                    val velocity = DragSelectMath.computeAutoScrollVelocityPxPerSec(
                        pointerY = lastPointerPos.y,
                        viewportTopPx = vpTop,
                        viewportBottomPx = vpBottom,
                        hotZonePx = hotZonePx,
                        maxSpeedPxPerSec = maxScrollSpeedPx
                    )
                    if (velocity != 0f) {
                        val canMove = if (velocity < 0f) gridState.canScrollBackward else gridState.canScrollForward
                        if (canMove) {
                            gridState.scrollBy(velocity * dtSec)
                            applyTargetAt(lastPointerPos)
                        }
                    }
                }
            }
            activeAutoScrollJob[0] = scrollJob

            var abortReason = DragSelectAbortReason.POINTER_UP
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size > 1) {
                        // Immediately yield to multi-touch / pinch-to-zoom without consuming.
                        abortReason = DragSelectAbortReason.MULTI_TOUCH
                        break
                    }
                    if (pressed.isEmpty()) {
                        event.changes.forEach { it.consume() }
                        abortReason = DragSelectAbortReason.POINTER_UP
                        break
                    }
                    val change = findChangeById(event.changes, pointerId) ?: pressed.first()
                    lastPointerPos = change.position
                    if (change.positionChanged()) {
                        applyTargetAt(change.position)
                    }
                    change.consume()
                }
            } catch (_: Throwable) {
                abortReason = DragSelectAbortReason.POINTER_CANCEL
            } finally {
                scrollJob.cancel()
                if (activeAutoScrollJob[0] === scrollJob) {
                    activeAutoScrollJob[0] = null
                }
                val (ended, finalSel) = DragSelectMath.abortSession(
                    session = session,
                    currentSelection = currentSelection,
                    reason = abortReason,
                    revertOnCancel = revertOnCancel
                )
                session = ended
                if (finalSel != currentSelection) {
                    latestOnSelectionChanged(finalSel)
                }
                latestOnActiveChanged(false)
            }
        }
    }
}

/**
 * Google Photos-style swipe/drag multi-selection for any [LazyListState].
 * Shares the exact same [DragSelectMath] engine, hot-zone auto-scroll, haptics, and guards
 * as [dragSelectForGrid].
 */
@Composable
fun Modifier.dragSelectForList(
    listState: LazyListState,
    orderedSelectableKeysProvider: () -> List<String>,
    selectedKeysProvider: () -> Set<String>,
    isSelectionModeProvider: () -> Boolean,
    onSelectionChanged: (Set<String>) -> Unit,
    onSelectionStarted: () -> Unit = {},
    onDragSelectActiveChanged: (Boolean) -> Unit = {},
    isSelectableKey: (String) -> Boolean = { true },
    resetKey: Any? = Unit,
    enabled: Boolean = true,
    topInsetDp: Dp = 0.dp,
    bottomInsetDp: Dp = 0.dp,
    fastScrollGuardDp: Dp = 0.dp,
    systemEdgeGuardDp: Dp = 18.dp,
    checkboxCorner: DragSelectCheckboxCorner = DragSelectCheckboxCorner.CENTER_START,
    checkboxHitZoneDp: Dp = 56.dp,
    enableCheckboxImmediateDrag: Boolean = true,
    enableHorizontalSwipeInSelectionMode: Boolean = false,
    hotZoneDp: Dp = 64.dp,
    maxAutoScrollDpPerSec: Dp = 900.dp,
    revertOnCancel: Boolean = false
): Modifier {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val latestOrderedKeys by rememberUpdatedState(orderedSelectableKeysProvider)
    val latestSelectedKeys by rememberUpdatedState(selectedKeysProvider)
    val latestIsSelectionMode by rememberUpdatedState(isSelectionModeProvider)
    val latestOnSelectionChanged by rememberUpdatedState(onSelectionChanged)
    val latestOnSelectionStarted by rememberUpdatedState(onSelectionStarted)
    val latestOnActiveChanged by rememberUpdatedState(onDragSelectActiveChanged)
    val latestIsSelectableKey by rememberUpdatedState(isSelectableKey)

    val topInsetPx by rememberUpdatedState(with(density) { topInsetDp.toPx() })
    val bottomInsetPx by rememberUpdatedState(with(density) { bottomInsetDp.toPx() })
    val fastScrollGuardPx by rememberUpdatedState(with(density) { fastScrollGuardDp.toPx() })
    val systemEdgeGuardPx by rememberUpdatedState(with(density) { systemEdgeGuardDp.toPx() })
    val checkboxHitZonePx by rememberUpdatedState(with(density) { checkboxHitZoneDp.toPx() })
    val hotZonePx by rememberUpdatedState(with(density) { hotZoneDp.toPx() })
    val maxScrollSpeedPx by rememberUpdatedState(with(density) { maxAutoScrollDpPerSec.toPx() })

    val activeAutoScrollJob = remember { arrayOfNulls<Job>(1) }
    DisposableEffect(resetKey, enabled, listState) {
        onDispose {
            activeAutoScrollJob[0]?.cancel()
            activeAutoScrollJob[0] = null
            latestOnActiveChanged(false)
        }
    }

    return this.pointerInput(listState, enabled, resetKey) {
        if (!enabled) return@pointerInput

        val touchSlop = viewConfig.touchSlop
        val longPressTimeoutMs = viewConfig.longPressTimeoutMillis

        fun snapshotListItems(): List<VisibleItemBounds> {
            val infos = listState.layoutInfo.visibleItemsInfo
            val widthPx = size.width
            val out = ArrayList<VisibleItemBounds>(infos.size)
            for (i in infos.indices) {
                val info = infos[i]
                val key = info.key as? String ?: continue
                if (!latestIsSelectableKey(key)) continue
                out.add(
                    VisibleItemBounds(
                        index = info.index,
                        key = key,
                        left = 0,
                        top = info.offset,
                        right = widthPx,
                        bottom = info.offset + info.size,
                        isSelectable = true
                    )
                )
            }
            return out
        }

        fun hitTestList(localPos: Offset): VisibleItemBounds? {
            val layoutInfo = listState.layoutInfo
            val contentY = localPos.y + layoutInfo.viewportStartOffset
            val items = snapshotListItems()
            val key = DragSelectMath.findHitItemKey(
                pointerX = localPos.x,
                pointerY = contentY,
                visibleItems = items,
                viewportStartOffset = layoutInfo.viewportStartOffset,
                viewportEndOffset = layoutInfo.viewportEndOffset,
                allowTrailingRowOvershoot = true
            ) ?: return null
            return items.firstOrNull { it.key == key }
        }

        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val widthPx = size.width.toFloat()
            val heightPx = size.height.toFloat()

            if (DragSelectMath.isInFastScrollGuard(down.position.x, widthPx, fastScrollGuardPx)) {
                return@awaitEachGesture
            }
            if (DragSelectMath.isInSystemEdgeGestureGuard(down.position.x, widthPx, systemEdgeGuardPx)) {
                return@awaitEachGesture
            }

            val anchorBounds = hitTestList(down.position) ?: return@awaitEachGesture
            val anchorKey = anchorBounds.key
            val downContentY = down.position.y + listState.layoutInfo.viewportStartOffset
            val startedInSelection = latestIsSelectionMode()
            val startedOnCheckbox = startedInSelection && enableCheckboxImmediateDrag &&
                DragSelectMath.isWithinCheckboxHitZone(
                    pointerX = down.position.x,
                    pointerY = downContentY,
                    item = anchorBounds,
                    corner = checkboxCorner,
                    zoneWidthPx = checkboxHitZonePx,
                    zoneHeightPx = anchorBounds.height.toFloat()
                )

            val pointerId = down.id
            var engaged = false
            var abortedBeforeEngage = false

            val earlyEvent = withTimeoutOrNull<PointerInputChange?>(longPressTimeoutMs) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size > 1) {
                        abortedBeforeEngage = true
                        return@withTimeoutOrNull null
                    }
                    val change = findChangeById(event.changes, pointerId)
                    if (change == null || !change.pressed) {
                        abortedBeforeEngage = true
                        return@withTimeoutOrNull null
                    }
                    val dx = change.position.x - down.position.x
                    val dy = change.position.y - down.position.y
                    val moved = abs(dx) > touchSlop || abs(dy) > touchSlop
                    if (moved) {
                        val engageImmediate = startedOnCheckbox || (
                            startedInSelection && enableHorizontalSwipeInSelectionMode &&
                                DragSelectMath.isHorizontalSwipeIntent(dx, dy, touchSlop)
                            )
                        if (engageImmediate) {
                            engaged = true
                            change.consume()
                            return@withTimeoutOrNull change
                        } else {
                            abortedBeforeEngage = true
                            return@withTimeoutOrNull null
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }

            if (abortedBeforeEngage) return@awaitEachGesture
            if (earlyEvent == null) engaged = true
            if (!engaged) return@awaitEachGesture

            val preDragSelection = latestSelectedKeys()
            val mode = DragSelectMath.resolveInitialMode(anchorKey, preDragSelection)
            val isSelectMode = mode == DragSelectMode.SELECT
            var session = DragSelectSessionState(
                isActive = true,
                anchorKey = anchorKey,
                currentTargetKey = anchorKey,
                mode = mode,
                preDragSelection = preDragSelection
            )
            var currentSelection = preDragSelection
            var lastPointerPos = earlyEvent?.position ?: down.position
            var lastHapticNs = 0L

            if (preDragSelection.isEmpty()) {
                latestOnSelectionStarted()
            }
            val initialUpdated = DragSelectMath.computeDragSelection(
                initialSelection = preDragSelection,
                orderedSelectableKeys = latestOrderedKeys(),
                anchorKey = anchorKey,
                targetKey = anchorKey,
                isSelectMode = isSelectMode
            )
            currentSelection = initialUpdated
            latestOnSelectionChanged(initialUpdated)
            latestOnActiveChanged(true)
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            lastHapticNs = System.nanoTime()

            fun applyTargetAt(localPos: Offset) {
                val hit = hitTestList(localPos) ?: return
                if (hit.key == session.currentTargetKey) return
                session = session.copy(currentTargetKey = hit.key)
                val next = DragSelectMath.computeDragSelection(
                    initialSelection = session.preDragSelection,
                    orderedSelectableKeys = latestOrderedKeys(),
                    anchorKey = session.anchorKey,
                    targetKey = hit.key,
                    isSelectMode = isSelectMode
                )
                if (next != currentSelection) {
                    currentSelection = next
                    latestOnSelectionChanged(next)
                }
                val nowNs = System.nanoTime()
                if (nowNs - lastHapticNs >= HAPTIC_TICK_THROTTLE_NS) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    lastHapticNs = nowNs
                }
            }

            if (earlyEvent != null) {
                applyTargetAt(earlyEvent.position)
            }

            activeAutoScrollJob[0]?.cancel()
            val scrollJob = scope.launch {
                var lastFrameNs = 0L
                while (session.isActive) {
                    val frameNs = withFrameNanos { it }
                    val dtSec = if (lastFrameNs == 0L) 1f / 60f
                    else ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                    lastFrameNs = frameNs

                    val vpTop = topInsetPx
                    val vpBottom = (heightPx - bottomInsetPx).coerceAtLeast(vpTop + 1f)
                    val velocity = DragSelectMath.computeAutoScrollVelocityPxPerSec(
                        pointerY = lastPointerPos.y,
                        viewportTopPx = vpTop,
                        viewportBottomPx = vpBottom,
                        hotZonePx = hotZonePx,
                        maxSpeedPxPerSec = maxScrollSpeedPx
                    )
                    if (velocity != 0f) {
                        val canMove = if (velocity < 0f) listState.canScrollBackward else listState.canScrollForward
                        if (canMove) {
                            listState.scrollBy(velocity * dtSec)
                            applyTargetAt(lastPointerPos)
                        }
                    }
                }
            }
            activeAutoScrollJob[0] = scrollJob

            var abortReason = DragSelectAbortReason.POINTER_UP
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.filter { it.pressed }
                    if (pressed.size > 1) {
                        abortReason = DragSelectAbortReason.MULTI_TOUCH
                        break
                    }
                    if (pressed.isEmpty()) {
                        event.changes.forEach { it.consume() }
                        abortReason = DragSelectAbortReason.POINTER_UP
                        break
                    }
                    val change = findChangeById(event.changes, pointerId) ?: pressed.first()
                    lastPointerPos = change.position
                    if (change.positionChanged()) {
                        applyTargetAt(change.position)
                    }
                    change.consume()
                }
            } catch (_: Throwable) {
                abortReason = DragSelectAbortReason.POINTER_CANCEL
            } finally {
                scrollJob.cancel()
                if (activeAutoScrollJob[0] === scrollJob) {
                    activeAutoScrollJob[0] = null
                }
                val (ended, finalSel) = DragSelectMath.abortSession(
                    session = session,
                    currentSelection = currentSelection,
                    reason = abortReason,
                    revertOnCancel = revertOnCancel
                )
                session = ended
                if (finalSel != currentSelection) {
                    latestOnSelectionChanged(finalSel)
                }
                latestOnActiveChanged(false)
            }
        }
    }
}

/**
 * Shared drag-select modifier for grouped [LazyColumn] screens (Cloud Duplicates, Device Duplicates)
 * where multiple selectable rows live inside each group card.
 *
 * Uses [DragSelectBoundsRegistry] for O(visible) hit-testing and routes every selection flip
 * through [onToggleKey] (via [DragSelectMath.computeToggleDelta]) so per-group keep-best /
 * at-least-one-copy-kept safety invariants remain strictly enforced by the screen's engine.
 */
@Composable
fun Modifier.dragSelectForGroupedList(
    listState: LazyListState,
    boundsRegistry: DragSelectBoundsRegistry,
    orderedSelectableKeysProvider: () -> List<String>,
    selectedKeysProvider: () -> Set<String>,
    onToggleKey: (String) -> Unit,
    isSelectableKey: (String) -> Boolean = { true },
    resetKey: Any? = Unit,
    enabled: Boolean = true,
    topInsetDp: Dp = 0.dp,
    bottomInsetDp: Dp = 0.dp,
    systemEdgeGuardDp: Dp = 18.dp,
    hotZoneDp: Dp = 64.dp,
    maxAutoScrollDpPerSec: Dp = 800.dp
): Modifier {
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val viewConfig = LocalViewConfiguration.current
    val scope = rememberCoroutineScope()

    val latestOrderedKeys by rememberUpdatedState(orderedSelectableKeysProvider)
    val latestSelectedKeys by rememberUpdatedState(selectedKeysProvider)
    val latestOnToggleKey by rememberUpdatedState(onToggleKey)
    val latestIsSelectableKey by rememberUpdatedState(isSelectableKey)

    val topInsetPx by rememberUpdatedState(with(density) { topInsetDp.toPx() })
    val bottomInsetPx by rememberUpdatedState(with(density) { bottomInsetDp.toPx() })
    val systemEdgeGuardPx by rememberUpdatedState(with(density) { systemEdgeGuardDp.toPx() })
    val hotZonePx by rememberUpdatedState(with(density) { hotZoneDp.toPx() })
    val maxScrollSpeedPx by rememberUpdatedState(with(density) { maxAutoScrollDpPerSec.toPx() })

    val originHolder = remember { arrayOf(Offset.Zero) }
    val activeAutoScrollJob = remember { arrayOfNulls<Job>(1) }
    DisposableEffect(resetKey, enabled, listState) {
        onDispose {
            activeAutoScrollJob[0]?.cancel()
            activeAutoScrollJob[0] = null
        }
    }

    return this
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                originHolder[0] = coords.positionInWindow()
            }
        }
        .pointerInput(listState, boundsRegistry, enabled, resetKey) {
            if (!enabled) return@pointerInput

            val touchSlop = viewConfig.touchSlop
            val longPressTimeoutMs = viewConfig.longPressTimeoutMillis

            fun hitTestGrouped(localPos: Offset): VisibleItemBounds? {
                val items = boundsRegistry.snapshotVisibleBounds(
                    containerOriginInWindow = originHolder[0],
                    isSelectableKey = latestIsSelectableKey
                )
                val key = DragSelectMath.findHitItemKey(
                    pointerX = localPos.x,
                    pointerY = localPos.y,
                    visibleItems = items,
                    viewportStartOffset = 0,
                    viewportEndOffset = size.height,
                    allowTrailingRowOvershoot = false
                ) ?: return null
                return items.firstOrNull { it.key == key }
            }

            fun applyDelta(ordered: List<String>, desired: Set<String>) {
                val current = latestSelectedKeys()
                val (toAdd, toRemove) = DragSelectMath.computeToggleDelta(
                    currentSelection = current,
                    desiredSelection = desired,
                    orderedSelectableKeys = ordered
                )
                for (i in toRemove.indices) {
                    latestOnToggleKey(toRemove[i])
                }
                for (i in toAdd.indices) {
                    latestOnToggleKey(toAdd[i])
                }
            }

            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                if (DragSelectMath.isInSystemEdgeGestureGuard(down.position.x, size.width.toFloat(), systemEdgeGuardPx)) {
                    return@awaitEachGesture
                }
                val anchor = hitTestGrouped(down.position) ?: return@awaitEachGesture
                val pointerId = down.id
                var aborted = false

                val early = withTimeoutOrNull<Boolean?>(longPressTimeoutMs) {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size > 1) {
                            aborted = true
                            return@withTimeoutOrNull null
                        }
                        val change = findChangeById(event.changes, pointerId)
                        if (change == null || !change.pressed) {
                            aborted = true
                            return@withTimeoutOrNull null
                        }
                        val dx = change.position.x - down.position.x
                        val dy = change.position.y - down.position.y
                        if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                            aborted = true
                            return@withTimeoutOrNull null
                        }
                    }
                    @Suppress("UNREACHABLE_CODE")
                    null
                }
                if (aborted || early != null) return@awaitEachGesture

                val orderedSnapshot = latestOrderedKeys()
                val preDragSelection = latestSelectedKeys()
                val mode = DragSelectMath.resolveInitialMode(anchor.key, preDragSelection)
                val isSelectMode = mode == DragSelectMode.SELECT
                var session = DragSelectSessionState(
                    isActive = true,
                    anchorKey = anchor.key,
                    currentTargetKey = anchor.key,
                    mode = mode,
                    preDragSelection = preDragSelection
                )
                var lastPointerPos = down.position
                var lastHapticNs = System.nanoTime()

                val initialDesired = DragSelectMath.computeDragSelection(
                    initialSelection = preDragSelection,
                    orderedSelectableKeys = orderedSnapshot,
                    anchorKey = anchor.key,
                    targetKey = anchor.key,
                    isSelectMode = isSelectMode
                )
                applyDelta(orderedSnapshot, initialDesired)
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)

                fun applyTargetAt(localPos: Offset) {
                    val hit = hitTestGrouped(localPos) ?: return
                    if (hit.key == session.currentTargetKey) return
                    session = session.copy(currentTargetKey = hit.key)
                    val ordered = latestOrderedKeys()
                    val desired = DragSelectMath.computeDragSelection(
                        initialSelection = session.preDragSelection,
                        orderedSelectableKeys = ordered,
                        anchorKey = session.anchorKey,
                        targetKey = hit.key,
                        isSelectMode = isSelectMode
                    )
                    applyDelta(ordered, desired)
                    val nowNs = System.nanoTime()
                    if (nowNs - lastHapticNs >= HAPTIC_TICK_THROTTLE_NS) {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        lastHapticNs = nowNs
                    }
                }

                activeAutoScrollJob[0]?.cancel()
                val heightPx = size.height.toFloat()
                val scrollJob = scope.launch {
                    var lastFrameNs = 0L
                    while (session.isActive) {
                        val frameNs = withFrameNanos { it }
                        val dtSec = if (lastFrameNs == 0L) 1f / 60f
                        else ((frameNs - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                        lastFrameNs = frameNs
                        val vpTop = topInsetPx
                        val vpBottom = (heightPx - bottomInsetPx).coerceAtLeast(vpTop + 1f)
                        val velocity = DragSelectMath.computeAutoScrollVelocityPxPerSec(
                            pointerY = lastPointerPos.y,
                            viewportTopPx = vpTop,
                            viewportBottomPx = vpBottom,
                            hotZonePx = hotZonePx,
                            maxSpeedPxPerSec = maxScrollSpeedPx
                        )
                        if (velocity != 0f) {
                            val canMove = if (velocity < 0f) listState.canScrollBackward else listState.canScrollForward
                            if (canMove) {
                                listState.scrollBy(velocity * dtSec)
                                applyTargetAt(lastPointerPos)
                            }
                        }
                    }
                }
                activeAutoScrollJob[0] = scrollJob

                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size > 1) break
                        if (pressed.isEmpty()) {
                            event.changes.forEach { it.consume() }
                            break
                        }
                        val change = findChangeById(event.changes, pointerId) ?: pressed.first()
                        lastPointerPos = change.position
                        if (change.positionChanged()) {
                            applyTargetAt(change.position)
                        }
                        change.consume()
                    }
                } finally {
                    session = session.copy(isActive = false)
                    scrollJob.cancel()
                    if (activeAutoScrollJob[0] === scrollJob) {
                        activeAutoScrollJob[0] = null
                    }
                }
            }
        }
}
