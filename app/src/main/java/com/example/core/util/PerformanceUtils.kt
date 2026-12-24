package com.example.core.util

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.ui.theme.GlassSurface
import com.example.ui.theme.LocalVaultColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Lock-free, thread-safe java.time formatters replacing per-row Calendar & SimpleDateFormat allocations.
 */
object FastDateFormatter {
    private val weekdayFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEEE", Locale.getDefault())
    private val shortDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    private val fullMonthDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("d MMMM", Locale.getDefault())
    private val photoDayFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.getDefault())
    private val photoMonthFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
    private val photoYearFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy", Locale.getDefault())
    private val fileSubtitleDateFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

    private data class DayPairBucket(
        val minuteBucket: Long,
        val zoneId: ZoneId,
        val today: LocalDate,
        val yesterday: LocalDate
    )

    @Volatile
    private var cachedDayBucket: DayPairBucket? = null

    private fun resolveTodayAndYesterday(nowMs: Long, zoneId: ZoneId): Pair<LocalDate, LocalDate> {
        val minuteBucket = nowMs / 60_000L
        val existing = cachedDayBucket
        if (existing != null && existing.minuteBucket == minuteBucket && existing.zoneId == zoneId) {
            return existing.today to existing.yesterday
        }
        val today = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val yesterday = today.minusDays(1L)
        cachedDayBucket = DayPairBucket(minuteBucket, zoneId, today, yesterday)
        return today to yesterday
    }

    fun formatRelativeFileDate(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (timestampMs <= 0L) return "today"
        val (today, yesterday) = resolveTodayAndYesterday(nowMs, zoneId)
        val itemZoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
        val itemDate = itemZoned.toLocalDate()
        return when {
            itemDate == today -> "today"
            itemDate == yesterday -> "yesterday"
            nowMs - timestampMs in 0L..(6L * 86_400_000L) -> weekdayFormatter.format(itemZoned)
            else -> shortDateFormatter.format(itemZoned)
        }
    }

    fun formatHomeMosaicDateLabel(
        timestampMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (timestampMs <= 0L) return "Today"
        val (today, yesterday) = resolveTodayAndYesterday(nowMs, zoneId)
        val itemZoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
        val itemDate = itemZoned.toLocalDate()
        return when (itemDate) {
            today -> "Today"
            yesterday -> "Yesterday"
            else -> fullMonthDateFormatter.format(itemZoned)
        }
    }

    fun formatPhotoDayHeader(
        timestampMs: Long,
        today: LocalDate,
        yesterday: LocalDate,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        if (timestampMs <= 0L) return "Today"
        val itemZoned = Instant.ofEpochMilli(timestampMs).atZone(zoneId)
        return when (itemZoned.toLocalDate()) {
            today -> "Today"
            yesterday -> "Yesterday"
            else -> photoDayFormatter.format(itemZoned)
        }
    }

    fun formatPhotoMonthHeader(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String = photoMonthFormatter.format(Instant.ofEpochMilli(timestampMs.coerceAtLeast(0L)).atZone(zoneId))

    fun formatPhotoYearHeader(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String = photoYearFormatter.format(Instant.ofEpochMilli(timestampMs.coerceAtLeast(0L)).atZone(zoneId))

    fun formatShortFileDate(
        timestampMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String = fileSubtitleDateFormatter.format(Instant.ofEpochMilli(timestampMs.coerceAtLeast(0L)).atZone(zoneId))
}

/**
 * In-memory cache of recently verified local file/thumbnail paths so LazyColumn/LazyVerticalGrid
 * items never execute synchronous File.exists()/length() syscalls on the UI thread during scrolling.
 */
object VerifiedMediaPathCache {
    private val verifiedCache = ConcurrentHashMap<String, Boolean>(512)

    fun peekIfKnownValid(path: String?): Boolean? {
        if (path.isNullOrBlank()) return false
        return verifiedCache[path]
    }

    fun markValidity(path: String, isValid: Boolean) {
        if (verifiedCache.size > 2048) {
            verifiedCache.clear()
        }
        verifiedCache[path] = isValid
    }

    fun invalidate(path: String?) {
        if (!path.isNullOrBlank()) {
            verifiedCache.remove(path)
        }
    }

    fun clear() {
        verifiedCache.clear()
    }
}

/**
 * Resolves the first existing non-empty candidate path without blocking the UI thread.
 * Uses VerifiedMediaPathCache synchronously if cached; otherwise verifies off-main on Dispatchers.IO.
 */
@Composable
fun rememberVerifiedMediaFile(
    identityKey: Any,
    vararg candidatePaths: String?
): File? {
    val nonBlankPaths = remember(identityKey, *candidatePaths) {
        candidatePaths.filterNotNull().filter { it.isNotBlank() }
    }
    val fastCachedFile = remember(identityKey, nonBlankPaths) {
        nonBlankPaths.firstOrNull { path ->
            VerifiedMediaPathCache.peekIfKnownValid(path) == true
        }?.let(::File)
    }

    val verifiedState = remember(identityKey, nonBlankPaths) {
        mutableStateOf(fastCachedFile)
    }

    androidx.compose.runtime.LaunchedEffect(identityKey, nonBlankPaths) {
        if (nonBlankPaths.isEmpty()) {
            verifiedState.value = null
            return@LaunchedEffect
        }
        if (fastCachedFile != null) {
            verifiedState.value = fastCachedFile
            return@LaunchedEffect
        }
        val resolved = withContext(Dispatchers.IO) {
            var found: File? = null
            for (path in nonBlankPaths) {
                val f = File(path)
                val valid = f.exists() && f.length() > 0L
                VerifiedMediaPathCache.markValidity(path, valid)
                if (valid) {
                    found = f
                    break
                }
            }
            found
        }
        verifiedState.value = resolved
    }
    return verifiedState.value
}

/**
 * Zero-composition GPU-accelerated press micro-interaction using ModifierNodeElement
 * (avoids per-item composed{} allocations and idle animation observers in lists/grids).
 */
fun Modifier.pressScale(
    enabled: Boolean = true,
    pressedScale: Float = 0.97f
): Modifier = if (!enabled) {
    this
} else {
    this.then(PressScaleElement(pressedScale))
}

private class PressScaleElement(
    private val pressedScale: Float
) : ModifierNodeElement<PressScaleNode>() {
    override fun create(): PressScaleNode = PressScaleNode(pressedScale)

    override fun update(node: PressScaleNode) {
        node.pressedScale = pressedScale
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "pressScale"
        properties["pressedScale"] = pressedScale
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is PressScaleElement && other.pressedScale == pressedScale)

    override fun hashCode(): Int = pressedScale.hashCode()
}

private class PressScaleNode(
    var pressedScale: Float
) : Modifier.Node(), PointerInputModifierNode, LayoutModifierNode {

    private var isPressed = false
    private val scaleAnim = Animatable(1f)
    private var animJob: Job? = null

    private fun setPressed(pressed: Boolean) {
        if (isPressed == pressed) return
        isPressed = pressed
        if (!isAttached) return
        animJob?.cancel()
        animJob = coroutineScope.launch {
            scaleAnim.animateTo(
                targetValue = if (pressed) pressedScale else 1f,
                animationSpec = tween(durationMillis = 105, easing = FastOutSlowInEasing)
            )
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        if (pass != PointerEventPass.Initial) return
        when (pointerEvent.type) {
            PointerEventType.Press -> setPressed(true)
            PointerEventType.Release,
            PointerEventType.Exit -> {
                if (pointerEvent.changes.none { it.pressed }) {
                    setPressed(false)
                }
            }
            else -> {
                if (isPressed && pointerEvent.changes.none { it.pressed }) {
                    setPressed(false)
                }
            }
        }
    }

    override fun onCancelPointerInput() {
        setPressed(false)
    }

    override fun onDetach() {
        animJob?.cancel()
        animJob = null
        isPressed = false
        super.onDetach()
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val s = scaleAnim.value
            if (s == 1f) {
                placeable.place(0, 0)
            } else {
                placeable.placeWithLayer(0, 0) {
                    scaleX = s
                    scaleY = s
                }
            }
        }
    }
}

@Composable
fun LiquidGlassSkeletonList(
    count: Int = 5,
    modifier: Modifier = Modifier
) {
    val colors = com.example.ui.theme.TeleVaultTheme.colors
    val infiniteTransition = rememberInfiniteTransition(label = "skeleton_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 0.65f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "skeleton_alpha"
    )
    val shimmerColor = colors.shadowDark.copy(alpha = pulseAlpha)

    Column(
        verticalArrangement = Arrangement.spacedBy(com.example.ui.theme.TeleVaultTheme.Spacing.SectionGap),
        modifier = modifier.fillMaxWidth()
    ) {
        repeat(count) {
            GlassSurface(
                shape = RoundedCornerShape(com.example.ui.theme.TeleVaultTheme.Radii.Card),
                useBackdropBlur = false,
                elevation = com.example.ui.theme.TeleVaultTheme.Shadows.RaisedOffset,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(com.example.ui.theme.TeleVaultTheme.Spacing.CardPadding)
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(com.example.ui.theme.TeleVaultTheme.Radii.IconWell))
                            .background(shimmerColor)
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.62f)
                                .height(14.dp)
                                .clip(RoundedCornerShape(7.dp))
                                .background(shimmerColor)
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(0.38f)
                                .height(11.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(shimmerColor)
                        )
                    }
                }
            }
        }
    }
}
