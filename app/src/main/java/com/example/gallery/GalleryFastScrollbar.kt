package com.example.gallery

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.RobotoBoldFontFamily
import com.example.ui.theme.TeleVaultTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.roundToInt

/**
 * Pure, O(1) math helpers for the Google Photos-style dynamic vertical scrollbar.
 * All index <-> fraction mappings avoid allocations so large libraries (thousands of items)
 * stay smooth at 60–120fps.
 */
object GalleryFastScrollMath {

    fun computeScrollFraction(
        firstVisibleIndex: Int,
        totalEntries: Int,
        visibleCount: Int,
        canScrollBackward: Boolean = firstVisibleIndex > 0,
        canScrollForward: Boolean = true
    ): Float {
        if (totalEntries <= 1) return 0f
        if (!canScrollBackward) return 0f
        if (!canScrollForward) return 1f
        val safeFirst = firstVisibleIndex.coerceIn(0, totalEntries - 1)
        val effectiveVisible = visibleCount.coerceAtLeast(1)
        val scrollableSpan = (totalEntries - effectiveVisible).coerceAtLeast(1)
        val raw = safeFirst.toFloat() / scrollableSpan.toFloat()
        return if (raw.isFinite()) raw.coerceIn(0f, 1f) else 0f
    }

    fun computeTargetEntryIndex(
        fraction: Float,
        totalEntries: Int,
        visibleCount: Int
    ): Int {
        if (totalEntries <= 1 || fraction.isNaN()) return 0
        val clamped = when {
            fraction == Float.POSITIVE_INFINITY || fraction >= 1f -> 1f
            fraction == Float.NEGATIVE_INFINITY || fraction <= 0f -> 0f
            else -> fraction
        }
        if (clamped <= 0.002f) return 0
        val effectiveVisible = visibleCount.coerceAtLeast(1)
        val maxStartIndex = (totalEntries - effectiveVisible).coerceAtLeast(0).coerceAtMost(totalEntries - 1)
        if (clamped >= 0.995f) return maxStartIndex
        return (clamped * maxStartIndex.toFloat()).roundToInt().coerceIn(0, maxStartIndex)
    }

    fun resolveDateLabel(
        entries: List<UnifiedGalleryGridEntry>,
        entryIndex: Int
    ): String? {
        if (entries.isEmpty()) return null
        return UnifiedGalleryMerger.resolveStickyHeaderLabel(entries, entryIndex)
    }
}

/**
 * Google Photos-style protruding right-edge fast-scroll thumb + floating top-center date pill.
 *
 * Designed specifically not to block normal tile taps or vertical grid scrolling, and keeps the
 * floating month pill centered at the top edge so it never overlaps right-column video badges.
 */
@Composable
fun GalleryVerticalFastScrollbar(
    gridState: LazyGridState,
    gridEntries: List<UnifiedGalleryGridEntry>,
    bottomPadding: Dp,
    onDraggingChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    GalleryVerticalFastScrollbar(
        gridState = gridState,
        totalEntries = gridEntries.size,
        resolveDateLabel = { idx -> GalleryFastScrollMath.resolveDateLabel(gridEntries, idx) },
        bottomPadding = bottomPadding,
        onDraggingChanged = onDraggingChanged,
        modifier = modifier
    )
}

@Composable
fun GalleryVerticalFastScrollbar(
    gridState: LazyGridState,
    totalEntries: Int,
    resolveDateLabel: (Int) -> String?,
    bottomPadding: Dp,
    onDraggingChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (totalEntries <= 15) return

    val colors = TeleVaultTheme.colors
    val density = LocalDensity.current
    val latestResolveDateLabel by androidx.compose.runtime.rememberUpdatedState(resolveDateLabel)

    val canScrollVertically by remember(gridState) {
        derivedStateOf { gridState.canScrollBackward || gridState.canScrollForward }
    }
    if (!canScrollVertically) return

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var isRecentlyActive by remember { mutableStateOf(false) }
    var showDatePillRecently by remember { mutableStateOf(false) }

    LaunchedEffect(isDragging) {
        onDraggingChanged(isDragging)
    }

    // Thumb stays visible briefly; floating month pill fades promptly once scroll stops.
    LaunchedEffect(gridState, isDragging) {
        snapshotFlow { gridState.isScrollInProgress || isDragging }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (active) {
                    isRecentlyActive = true
                    showDatePillRecently = true
                } else {
                    delay(550L)
                    showDatePillRecently = false
                    delay(450L)
                    isRecentlyActive = false
                }
            }
    }

    val scrollFractionState = remember(gridState, totalEntries) {
        derivedStateOf {
            GalleryFastScrollMath.computeScrollFraction(
                firstVisibleIndex = gridState.firstVisibleItemIndex,
                totalEntries = totalEntries,
                visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6),
                canScrollBackward = gridState.canScrollBackward,
                canScrollForward = gridState.canScrollForward
            )
        }
    }
    val dragTargetFlow = remember { MutableStateFlow<Int?>(null) }

    // Conflated seeker prevents coroutine pileup when dragging quickly at 120Hz.
    LaunchedEffect(gridState, totalEntries) {
        dragTargetFlow.collectLatest { targetIdx ->
            if (targetIdx != null && isDragging && totalEntries > 0) {
                val layoutTotal = gridState.layoutInfo.totalItemsCount
                val upperBound = if (layoutTotal > 0) minOf(totalEntries, layoutTotal) - 1 else totalEntries - 1
                if (upperBound >= 0) {
                    runCatching {
                        gridState.scrollToItem(targetIdx.coerceIn(0, upperBound))
                    }
                }
            }
        }
    }

    val activeEntryIndex by remember(totalEntries, isDragging, gridState) {
        derivedStateOf {
            if (totalEntries <= 0) {
                0
            } else if (isDragging) {
                val frac = if (dragFraction.isFinite()) dragFraction.coerceIn(0f, 1f) else 0f
                GalleryFastScrollMath.computeTargetEntryIndex(
                    fraction = frac,
                    totalEntries = totalEntries,
                    visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
                )
            } else {
                val visibleInfos = gridState.layoutInfo.visibleItemsInfo
                val meaningful = visibleInfos.firstOrNull { info ->
                    val h = info.size.height
                    if (h <= 0) true else (info.offset.y + h) > (h * 0.25f)
                }?.index ?: gridState.firstVisibleItemIndex
                meaningful.coerceIn(0, totalEntries - 1)
            }
        }
    }

    val dateLabel by remember(totalEntries, gridState) {
        derivedStateOf {
            if (totalEntries <= 0) null
            else runCatching {
                latestResolveDateLabel(activeEntryIndex.coerceIn(0, totalEntries - 1))
            }.getOrNull()
        }
    }

    val thumbHeightDp = 44.dp
    val thumbWidthDp = 36.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }.let {
        if (it.isFinite() && it > 0f) it else 1f
    }
    val showHandle by remember(gridState) {
        derivedStateOf { isRecentlyActive || isDragging || gridState.isScrollInProgress }
    }
    val showDatePill by remember(gridState) {
        derivedStateOf {
            (isDragging ||
                (gridState.isScrollInProgress && gridState.canScrollBackward) ||
                (showDatePillRecently && gridState.canScrollBackward)) &&
                !dateLabel.isNullOrBlank()
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .padding(top = 12.dp, bottom = bottomPadding + 16.dp)
            .testTag("gallery_fast_scrollbar")
    ) {
        val rawTrackHeightPx = with(density) { maxHeight.toPx() }
        val trackHeightPx = if (rawTrackHeightPx.isFinite() && rawTrackHeightPx > 0f) rawTrackHeightPx else 1f
        val usableTravelPx = (trackHeightPx - thumbHeightPx).coerceAtLeast(1f)

        // Right-edge 48dp gesture strip aligned at End so normal grid tiles remain 100% unobstructed.
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(48.dp)
                .fillMaxHeight()
                .pointerInput(totalEntries, usableTravelPx, thumbHeightPx) {
                    detectVerticalDragGestures(
                        onDragStart = { offset ->
                            if (totalEntries <= 0) return@detectVerticalDragGestures
                            isDragging = true
                            isRecentlyActive = true
                            showDatePillRecently = true
                            val rawFraction = (offset.y - thumbHeightPx / 2f) / usableTravelPx
                            val fraction = if (rawFraction.isFinite()) rawFraction.coerceIn(0f, 1f) else 0f
                            dragFraction = fraction
                            val visible = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
                            dragTargetFlow.value = GalleryFastScrollMath.computeTargetEntryIndex(
                                fraction = fraction,
                                totalEntries = totalEntries,
                                visibleCount = visible
                            )
                        },
                        onVerticalDrag = { change, _ ->
                            if (totalEntries <= 0) return@detectVerticalDragGestures
                            change.consume()
                            val rawFraction = (change.position.y - thumbHeightPx / 2f) / usableTravelPx
                            val fraction = if (rawFraction.isFinite()) rawFraction.coerceIn(0f, 1f) else 0f
                            dragFraction = fraction
                            val visible = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
                            dragTargetFlow.value = GalleryFastScrollMath.computeTargetEntryIndex(
                                fraction = fraction,
                                totalEntries = totalEntries,
                                visibleCount = visible
                            )
                        },
                        onDragEnd = {
                            isDragging = false
                            dragTargetFlow.value = null
                        },
                        onDragCancel = {
                            isDragging = false
                            dragTargetFlow.value = null
                        }
                    )
                }
        )

        // Floating month pill centered horizontally at top so it never overlaps right-column video duration badges.
        AnimatedVisibility(
            visible = showDatePill,
            enter = fadeIn(tween(110, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(180, easing = FastOutSlowInEasing)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 4.dp, start = 48.dp, end = 64.dp)
        ) {
            Box(
                modifier = Modifier
                    .shadow(elevation = 6.dp, shape = RoundedCornerShape(999.dp))
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.surface)
                    .padding(horizontal = 16.dp, vertical = 7.dp)
                    .testTag("gallery_fast_scroll_date_pill")
            ) {
                Text(
                    text = dateLabel.orEmpty(),
                    fontFamily = RobotoBoldFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.text,
                    maxLines = 1
                )
            }
        }

        // Protruding circular/pill handle matching Google Photos right-edge thumb (no nested AnimatedVisibility).
        AnimatedVisibility(
            visible = showHandle,
            enter = fadeIn(tween(150, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(280, easing = FastOutSlowInEasing)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .graphicsLayer {
                        val rawFraction = if (isDragging) dragFraction else scrollFractionState.value
                        val clamped = if (rawFraction.isFinite()) rawFraction.coerceIn(0f, 1f) else 0f
                        val rawY = clamped * usableTravelPx
                        translationY = if (rawY.isFinite()) rawY.coerceIn(0f, usableTravelPx) else 0f
                    }
                    .minimumInteractiveComponentSize()
                    .width(thumbWidthDp)
                    .height(thumbHeightDp)
                    .shadow(
                        elevation = if (isDragging) 8.dp else 5.dp,
                        shape = RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp)
                    )
                    .clip(RoundedCornerShape(topStart = 22.dp, bottomStart = 22.dp))
                    .background(if (isDragging) colors.accent else colors.surface)
                    .semantics { contentDescription = "Fast scroll timeline" }
                    .testTag("gallery_fast_scroll_thumb")
            ) {
                Icon(
                    imageVector = Icons.Rounded.UnfoldMore,
                    contentDescription = "Drag to fast scroll",
                    tint = if (isDragging) colors.onAccent else colors.text,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
