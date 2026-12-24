package com.example.core.display

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager

data class DisplayModeCandidate(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float
)

object DisplayRefreshRateOptimizer {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    /**
     * Selects the highest supported display refresh rate (>= [minRefreshRate] where available,
     * automatically picking 90Hz / 120Hz / 144Hz instead of capping at 60Hz) matching the active
     * physical resolution.
     */
    fun findBestHighRefreshDisplayMode(
        modes: List<DisplayModeCandidate>,
        currentWidth: Int,
        currentHeight: Int,
        minRefreshRate: Float = 60f
    ): DisplayModeCandidate? {
        if (modes.isEmpty()) return null
        val sameResolutionModes = modes.filter {
            it.physicalWidth == currentWidth && it.physicalHeight == currentHeight
        }
        val pool = sameResolutionModes.ifEmpty { modes }
        val smoothPool = pool.filter { it.refreshRate >= (minRefreshRate - 0.5f) }
        val effectivePool = smoothPool.ifEmpty { pool }
        return effectivePool.maxWithOrNull(
            compareBy<DisplayModeCandidate> { it.refreshRate }
                .thenBy { it.physicalWidth.toLong() * it.physicalHeight.toLong() }
        )
    }

    fun applyHighRefreshRate(activity: Activity) {
        if (activity.isFinishing || activity.isDestroyed) return
        val display = resolveDisplay(activity) ?: return
        val currentMode = display.mode
        val candidates = display.supportedModes.map { mode ->
            DisplayModeCandidate(
                modeId = mode.modeId,
                physicalWidth = mode.physicalWidth,
                physicalHeight = mode.physicalHeight,
                refreshRate = mode.refreshRate
            )
        }
        val best = findBestHighRefreshDisplayMode(
            modes = candidates,
            currentWidth = currentMode.physicalWidth,
            currentHeight = currentMode.physicalHeight
        ) ?: return

        val window = activity.window ?: return
        val attrs: WindowManager.LayoutParams = window.attributes
        val needsModeUpdate = attrs.preferredDisplayModeId != best.modeId ||
            attrs.preferredRefreshRate != best.refreshRate
        if (needsModeUpdate) {
            attrs.preferredDisplayModeId = best.modeId
            attrs.preferredRefreshRate = best.refreshRate
            window.attributes = attrs
        }
    }

    fun registerRefreshRateListener(activity: Activity): () -> Unit {
        applyHighRefreshRate(activity)
        val dm = activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            ?: return {}
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                applyHighRefreshRate(activity)
            }

            override fun onDisplayRemoved(displayId: Int) = Unit

            override fun onDisplayChanged(displayId: Int) {
                applyHighRefreshRate(activity)
            }
        }
        dm.registerDisplayListener(listener, mainHandler)
        return {
            runCatching { dm.unregisterDisplayListener(listener) }
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveDisplay(activity: Activity): Display? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display ?: activity.windowManager.defaultDisplay
        } else {
            activity.windowManager.defaultDisplay
        }
    }
}
