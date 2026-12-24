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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.IntOffset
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
        val effectiveVisible = visibleCount.coerceAtLeast(1)
        val scrollableSpan = (totalEntries - effectiveVisible).coerceAtLeast(1)
        return (firstVisibleIndex.toFloat() / scrollableSpan.toFloat()).coerceIn(0f, 1f)
    }

    fun computeTargetEntryIndex(
        fraction: Float,
        totalEntries: Int,
        visibleCount: Int
    ): Int {
        if (totalEntries <= 1) return 0
        val clamped = fraction.coerceIn(0f, 1f)
        if (clamped <= 0.002f) return 0
        val effectiveVisible = visibleCount.coerceAtLeast(1)
        val maxStartIndex = (totalEntries - effectiveVisible).coerceAtLeast(0)
        if (clamped >= 0.995f) return maxStartIndex
        return (clamped * maxStartIndex.toFloat()).roundToInt().coerceIn(0, totalEntries - 1)
    }

    fun resolveDateLabel(
        entries: List<UnifiedGalleryGridEntry>,
        entryIndex: Int
    ): String? = UnifiedGalleryMerger.resolveStickyHeaderLabel(entries, entryIndex)
}

/**
 * Google Photos-style protruding right-edge fast-scroll thumb + live date/month bubble.
 *
 * Designed specifically not to block normal tile taps or vertical grid scrolling:
 * only a compact 48dp strip along the extreme right edge intercepts vertical fast-scroll drags.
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

    val canScrollVertically by remember(gridState) {
        derivedStateOf { gridState.canScrollBackward || gridState.canScrollForward }
    }
    if (!canScrollVertically) return

    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var isRecentlyActive by remember { mutableStateOf(false) }

    LaunchedEffect(isDragging) {
        onDraggingChanged(isDragging)
    }

    // Auto-appear on scroll or drag and smoothly fade out after 1.2s of inactivity.
    LaunchedEffect(gridState, isDragging) {
        snapshotFlow { gridState.isScrollInProgress || isDragging }
            .distinctUntilChanged()
            .collectLatest { active ->
                if (active) {
                    isRecentlyActive = true
                } else {
                    delay(1_200L)
                    isRecentlyActive = false
                }
            }
    }

    val scrollFraction by remember(gridState, totalEntries) {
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

    val activeFraction = if (isDragging) dragFraction else scrollFraction
    val dragTargetFlow = remember { MutableStateFlow<Int?>(null) }

    // Conflated seeker prevents coroutine pileup when dragging quickly at 120Hz.
    LaunchedEffect(gridState, totalEntries) {
        dragTargetFlow.collectLatest { targetIdx ->
            if (targetIdx != null && isDragging && totalEntries > 0) {
                gridState.scrollToItem(targetIdx.coerceIn(0, totalEntries - 1))
            }
        }
    }

    val activeEntryIndex by remember(totalEntries, isDragging, activeFraction, gridState) {
        derivedStateOf {
            if (isDragging) {
                GalleryFastScrollMath.computeTargetEntryIndex(
                    fraction = activeFraction,
                    totalEntries = totalEntries,
                    visibleCount = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
                )
            } else {
                gridState.firstVisibleItemIndex.coerceIn(0, (totalEntries - 1).coerceAtLeast(0))
            }
        }
    }

    val dateLabel by remember(totalEntries, activeEntryIndex, resolveDateLabel) {
        derivedStateOf {
            resolveDateLabel(activeEntryIndex)
        }
    }

    val thumbHeightDp = 44.dp
    val thumbWidthDp = 36.dp
    val thumbHeightPx = with(density) { thumbHeightDp.toPx() }
    val showHandle = isRecentlyActive || isDragging || gridState.isScrollInProgress

    BoxWithConstraints(
        modifier = modifier
            .padding(top = 12.dp, bottom = bottomPadding + 16.dp)
            .testTag("gallery_fast_scrollbar")
    ) {
        val trackHeightPx = with(density) { maxHeight.toPx() }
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
                            isDragging = true
                            isRecentlyActive = true
                            val fraction = ((offset.y - thumbHeightPx / 2f) / usableTravelPx).coerceIn(0f, 1f)
                            dragFraction = fraction
                            val visible = gridState.layoutInfo.visibleItemsInfo.size.coerceAtLeast(6)
                            dragTargetFlow.value = GalleryFastScrollMath.computeTargetEntryIndex(
                                fraction = fraction,
                                totalEntries = totalEntries,
                                visibleCount = visible
                            )
                        },
                        onVerticalDrag = { change, _ ->
                            change.consume()
                            val fraction = ((change.position.y - thumbHeightPx / 2f) / usableTravelPx).coerceIn(0f, 1f)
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

        AnimatedVisibility(
            visible = showHandle,
            enter = fadeIn(tween(150, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(320, easing = FastOutSlowInEasing)),
            modifier = Modifier.align(Alignment.TopEnd)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.graphicsLayer {
                    translationY = ((if (isDragging) dragFraction else scrollFraction) * usableTravelPx)
                        .coerceIn(0f, usableTravelPx)
                }
            ) {
                AnimatedVisibility(
                    visible = (isDragging || gridState.isScrollInProgress) && !dateLabel.isNullOrBlank(),
                    enter = fadeIn(tween(110, easing = FastOutSlowInEasing)),
                    exit = fadeOut(tween(180, easing = FastOutSlowInEasing))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .shadow(elevation = 6.dp, shape = RoundedCornerShape(999.dp))
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.surface)
                                .padding(horizontal = 14.dp, vertical = 7.dp)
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
                        Spacer(modifier = Modifier.width(10.dp))
                    }
                }

                // Protruding circular/pill handle matching Google Photos right-edge thumb
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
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
}
