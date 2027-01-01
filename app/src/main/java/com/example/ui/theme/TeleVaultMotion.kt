package com.example.ui.theme

import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Shared TeleVault motion tokens matching the reference motion specification.
 *
 * All entrance and transition animations animate ONLY GPU-composited properties
 * (`alpha`, `translationX`, `translationY`, `scaleX`, `scaleY`) via `graphicsLayer`.
 */
object TeleVaultMotion {
    // Core curve & timing
    val DefaultEasing: Easing = CubicBezierEasing(0.25f, 1f, 0.5f, 1f)
    val MenuOvershootEasing: Easing = CubicBezierEasing(0.34f, 1.32f, 0.64f, 1f)

    const val ItemEnterMs: Int = 260
    const val MaxStaggeredItems: Int = 10
    val ItemSlideDp: Dp = 16.dp

    // Home
    val HomeHeaderSlideDp: Dp = 10.dp
    const val HomeRingDurationMs: Int = 550
    const val HomeRingDelayMs: Int = 50
    val HomeCardRiseDp: Dp = 17.dp
    const val HomeCardStartScale: Float = 0.96f
    const val HomeCardStartDelayMs: Int = 80
    const val HomeCardStaggerMs: Int = 35

    // Open folder / My Files & Back
    const val FolderFadeMs: Int = 220
    const val FolderSlideMs: Int = 300
    val FolderHeaderSlideDp: Dp = 20.dp
    val FolderRowSlideDp: Dp = 30.dp
    const val FolderRowStaggerMs: Int = 30
    const val BackSlideOutMs: Int = 250

    // Bottom navigation bar
    const val BottomNavPillMs: Int = 280
    const val BottomNavStretchPeak: Float = 0.14f
    const val TabCrossfadeMs: Int = 180

    // Photos
    val PhotosFilterRiseDp: Dp = 10.dp
    const val PhotosThumbStartScale: Float = 0.82f
    const val PhotosThumbBaseDelayMs: Int = 80
    const val PhotosThumbStepMs: Int = 35

    // Videos
    val VideoCardRiseDp: Dp = 37.dp
    const val VideoCardStartScale: Float = 0.95f
    const val VideoCardStaggerMs: Int = 45

    // Others
    val OthersCardRiseDp: Dp = 23.dp
    const val OthersCardStartScale: Float = 0.94f
    const val OthersCardStaggerMs: Int = 50

    // Menu & Modal overlay
    const val MenuOpenMs: Int = 300
    const val MenuCloseMs: Int = 200
    const val MenuStartScale: Float = 0.30f
    val MenuDimColor: Color = Color(0xFF8294B0).copy(alpha = 0.40f)
    val MenuOvershootSpring = spring<Float>(
        dampingRatio = 0.72f,
        stiffness = 380f
    )

    // Dialogs, sheets, controls & theme switch
    const val DialogEnterMs: Int = 260
    const val DialogExitMs: Int = 200
    const val DialogStartScale: Float = 0.94f
    const val SheetEnterMs: Int = 260
    const val SheetExitMs: Int = 200
    const val ToggleDurationMs: Int = 220
    const val ProgressDurationMs: Int = 320
    const val ThemeSwitchMs: Int = 260

    // Tap feedback
    val RippleBlue: Color = Color(0xFF1C5FAA)
    const val RippleDurationMs: Int = 300

    /** Computes capped stagger delay so only the first 8–10 visible items animate sequentially. */
    fun staggerDelay(index: Int, stepMs: Int, baseDelayMs: Int = 0): Int {
        val clamped = index.coerceIn(0, MaxStaggeredItems - 1)
        return baseDelayMs + clamped * stepMs
    }

    /** Computes Photos thumbnail stagger delay: 80ms + (row + column) * 35ms, capped for smooth scrolling. */
    fun photoThumbDelay(row: Int, column: Int): Int {
        val diag = (row + column).coerceIn(0, 7)
        return PhotosThumbBaseDelayMs + diag * PhotosThumbStepMs
    }

    /** Evaluates whether the device's system "Remove animations" setting is currently off. */
    fun isSystemAnimationEnabled(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f
}

/** Provides whether animations are enabled (false when system "remove animations" is active). */
val LocalAnimationsEnabled = compositionLocalOf { true }

/** Reads and observes Android's global animator duration scale so reduced-motion toggles take effect live. */
@Composable
fun rememberSystemAnimationsEnabled(): Boolean {
    val context = LocalContext.current
    fun readEnabled(): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        return TeleVaultMotion.isSystemAnimationEnabled(scale)
    }

    var enabled by remember(context) { mutableStateOf(readEnabled()) }
    DisposableEffect(context) {
        val uri = Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE)
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                enabled = readEnabled()
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(uri, false, observer)
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }
    return enabled
}

/** Standard clipped blue ripple (#1C5FAA) used across TeleVault interactive surfaces. */
@Composable
fun rememberTeleVaultRipple(
    bounded: Boolean = true,
    color: Color = TeleVaultMotion.RippleBlue
): IndicationNodeFactory {
    return remember(bounded, color) {
        ripple(bounded = bounded, color = color)
    }
}

/**
 * Tracks which one-shot entrance keys have already played within the current screen session
 * so scrolling recycled LazyColumn/LazyGrid items or refreshing data never replays entrances.
 */
class EntranceSessionTracker {
    private val playedKeys = HashSet<Any>()

    fun shouldPlay(key: Any): Boolean = playedKeys.add(key)
}

@Composable
fun rememberEntranceSession(sessionKey: Any? = Unit): EntranceSessionTracker {
    return remember(sessionKey) { EntranceSessionTracker() }
}

/**
 * GPU-only one-shot entrance modifier (alpha, translationX, translationY, scale).
 *
 * - Plays once per [entranceKey] (and optionally guarded by [sessionTracker]).
 * - Never animates layout dimensions or blocks pointer input.
 * - Immediately snaps to resting state when [LocalAnimationsEnabled] is false.
 */
fun Modifier.teleVaultEnter(
    entranceKey: Any? = Unit,
    offsetX: Dp = 0.dp,
    offsetY: Dp = 0.dp,
    startScale: Float = 1f,
    startAlpha: Float = 0f,
    durationMs: Int = TeleVaultMotion.ItemEnterMs,
    delayMs: Int = 0,
    easing: Easing = TeleVaultMotion.DefaultEasing,
    transformOrigin: TransformOrigin = TransformOrigin.Center,
    enabled: Boolean = true,
    sessionTracker: EntranceSessionTracker? = null
): Modifier = composed {
    val animationsEnabled = LocalAnimationsEnabled.current && enabled
    val shouldStart = remember(entranceKey, sessionTracker, animationsEnabled) {
        if (!animationsEnabled) {
            false
        } else if (sessionTracker != null && entranceKey != null) {
            sessionTracker.shouldPlay(entranceKey)
        } else {
            true
        }
    }

    val progress = remember(entranceKey, sessionTracker, animationsEnabled) {
        Animatable(if (shouldStart) 0f else 1f)
    }

    LaunchedEffect(progress, shouldStart, durationMs, delayMs, easing) {
        if (shouldStart && progress.value < 1f) {
            if (delayMs > 0) delay(delayMs.toLong())
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = durationMs,
                    easing = easing
                )
            )
        } else if (!shouldStart && progress.value < 1f) {
            progress.snapTo(1f)
        }
    }

    val density = LocalDensity.current
    val offsetXPx = remember(offsetX, density) { with(density) { offsetX.toPx() } }
    val offsetYPx = remember(offsetY, density) { with(density) { offsetY.toPx() } }

    graphicsLayer {
        val p = progress.value
        val inv = 1f - p
        alpha = startAlpha + (1f - startAlpha) * p
        translationX = offsetXPx * inv
        translationY = offsetYPx * inv
        val s = startScale + (1f - startScale) * p
        scaleX = s
        scaleY = s
        this.transformOrigin = transformOrigin
    }
}

/** Smoothly eases progress 0f..1f using the shared TeleVault curve. */
@Composable
fun rememberSweepProgress(
    triggerKey: Any? = Unit,
    durationMs: Int = TeleVaultMotion.HomeRingDurationMs,
    delayMs: Int = TeleVaultMotion.HomeRingDelayMs,
    easing: Easing = TeleVaultMotion.DefaultEasing
): Float {
    val animationsEnabled = LocalAnimationsEnabled.current
    val anim = remember(triggerKey, animationsEnabled) {
        Animatable(if (animationsEnabled) 0f else 1f)
    }
    LaunchedEffect(anim, animationsEnabled, durationMs, delayMs, easing) {
        if (!animationsEnabled) {
            anim.snapTo(1f)
        } else if (anim.value < 1f) {
            if (delayMs > 0) delay(delayMs.toLong())
            anim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = durationMs, easing = easing)
            )
        }
    }
    return anim.value
}
