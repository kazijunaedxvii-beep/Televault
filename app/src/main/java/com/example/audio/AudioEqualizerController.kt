package com.example.audio

import android.media.audiofx.Equalizer
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

private const val EQ_TAG = "AudioEqualizerCtrl"

/**
 * Manages a real hardware/software Android [Equalizer] effect attached to ExoPlayer's
 * audio session ID, with preset selection, per-band adjustment, and graceful fallback
 * on emulators/devices that don't expose an audio session equalizer.
 */
@Singleton
class AudioEqualizerController @Inject constructor() {

    private var equalizer: Equalizer? = null
    private var attachedSessionId: Int = 0

    private val _state = MutableStateFlow(defaultSoftwareState())
    val state: StateFlow<EqualizerState> = _state.asStateFlow()

    private fun defaultSoftwareState(
        enabled: Boolean = false,
        presetName: String = "Flat"
    ): EqualizerState = EqualizerState(
        enabled = enabled,
        presetName = presetName,
        bandLevelsMb = presetBandsFor(presetName, 5),
        minLevelMb = -1500,
        maxLevelMb = 1500,
        bandFrequenciesHz = listOf(60, 230, 910, 3600, 14000),
        presets = DEFAULT_PRESETS,
        isHardwareSupported = false
    )

    fun attachToSession(sessionId: Int, savedEnabled: Boolean, savedPreset: String) {
        if (sessionId <= 0) {
            release()
            _state.value = defaultSoftwareState(savedEnabled, savedPreset)
            return
        }
        if (sessionId == attachedSessionId && equalizer != null) {
            return
        }
        release()
        attachedSessionId = sessionId
        try {
            val eq = Equalizer(0, sessionId)
            val bands = eq.numberOfBands.toInt().coerceAtLeast(0)
            val range = eq.bandLevelRange
            val minMb = range.getOrNull(0)?.toInt() ?: -1500
            val maxMb = range.getOrNull(1)?.toInt() ?: 1500
            val freqs = (0 until bands).map { idx ->
                (eq.getCenterFreq(idx.toShort()) / 1000).coerceAtLeast(20)
            }
            val presetCount = eq.numberOfPresets.toInt()
            val hwPresets = (0 until presetCount).mapNotNull { idx ->
                eq.getPresetName(idx.toShort())?.takeIf { it.isNotBlank() }
            }.ifEmpty { DEFAULT_PRESETS }

            equalizer = eq
            val resolvedPreset = if (savedEnabled) {
                eq.enabled = true
                applyPresetInternal(eq, hwPresets, savedPreset, minMb, maxMb)
            } else {
                eq.enabled = false
                savedPreset.ifBlank { "Flat" }
            }
            val currentLevels = if (savedEnabled) {
                (0 until bands).map { idx -> eq.getBandLevel(idx.toShort()).toInt() }
            } else {
                presetBandsFor(resolvedPreset, bands.coerceAtLeast(1))
            }
            _state.value = EqualizerState(
                enabled = savedEnabled,
                presetName = resolvedPreset,
                bandLevelsMb = currentLevels,
                minLevelMb = minMb,
                maxLevelMb = maxMb,
                bandFrequenciesHz = freqs,
                presets = hwPresets,
                isHardwareSupported = true
            )
        } catch (t: Throwable) {
            Log.w(EQ_TAG, "Hardware equalizer unavailable for session $sessionId", t)
            equalizer = null
            _state.value = defaultSoftwareState(savedEnabled, savedPreset)
        }
    }

    fun setEnabled(enabled: Boolean) {
        runCatching { equalizer?.enabled = enabled }
            .onFailure { Log.w(EQ_TAG, "Failed to toggle equalizer enabled=$enabled", it) }
        _state.update { it.copy(enabled = enabled) }
    }

    fun selectPreset(presetName: String) {
        val eq = equalizer
        if (eq != null) {
            runCatching {
                val cur = _state.value
                val applied = applyPresetInternal(eq, cur.presets, presetName, cur.minLevelMb, cur.maxLevelMb)
                val bands = eq.numberOfBands.toInt()
                val levels = (0 until bands).map { idx -> eq.getBandLevel(idx.toShort()).toInt() }
                _state.update { it.copy(presetName = applied, bandLevelsMb = levels) }
            }.onFailure {
                Log.w(EQ_TAG, "Failed to apply preset $presetName", it)
            }
        } else {
            val bandsCount = _state.value.bandFrequenciesHz.size.coerceAtLeast(5)
            _state.update {
                it.copy(
                    presetName = presetName,
                    bandLevelsMb = presetBandsFor(presetName, bandsCount)
                )
            }
        }
    }

    fun setBandLevel(bandIndex: Int, levelMb: Int) {
        val cur = _state.value
        val clamped = levelMb.coerceIn(cur.minLevelMb, cur.maxLevelMb)
        if (bandIndex !in cur.bandLevelsMb.indices) return
        val eq = equalizer
        if (eq != null) {
            runCatching {
                eq.setBandLevel(bandIndex.toShort(), clamped.toShort())
            }.onFailure {
                Log.w(EQ_TAG, "Failed to set band $bandIndex level $clamped", it)
            }
        }
        val updated = cur.bandLevelsMb.toMutableList().apply { this[bandIndex] = clamped }
        _state.update { it.copy(bandLevelsMb = updated, presetName = "Custom") }
    }

    fun release() {
        runCatching { equalizer?.release() }
        equalizer = null
        attachedSessionId = 0
    }

    private fun applyPresetInternal(
        eq: Equalizer,
        availablePresets: List<String>,
        requestedPreset: String,
        minMb: Int,
        maxMb: Int
    ): String {
        val exactIdx = availablePresets.indexOfFirst { it.equals(requestedPreset, ignoreCase = true) }
        if (exactIdx >= 0 && exactIdx < eq.numberOfPresets.toInt()) {
            eq.usePreset(exactIdx.toShort())
            return availablePresets[exactIdx]
        }
        if (requestedPreset.equals("Flat", ignoreCase = true) || requestedPreset.equals("Custom", ignoreCase = true)) {
            for (i in 0 until eq.numberOfBands.toInt()) {
                eq.setBandLevel(i.toShort(), 0.toShort())
            }
            return "Flat"
        }
        val profile = presetBandsFor(requestedPreset, eq.numberOfBands.toInt())
        profile.forEachIndexed { idx, level ->
            if (idx < eq.numberOfBands.toInt()) {
                eq.setBandLevel(idx.toShort(), level.coerceIn(minMb, maxMb).toShort())
            }
        }
        return requestedPreset
    }

    companion object {
        val DEFAULT_PRESETS = listOf("Flat", "Bass Boost", "Vocal", "Rock", "Pop", "Jazz", "Classical")

        fun presetBandsFor(preset: String, bandCount: Int): List<Int> {
            val base5 = when (preset.lowercase()) {
                "bass boost" -> listOf(750, 450, 0, -50, 0)
                "vocal" -> listOf(-150, 100, 500, 400, 50)
                "rock" -> listOf(450, 200, -150, 250, 500)
                "pop" -> listOf(-100, 250, 450, 200, -100)
                "jazz" -> listOf(300, 150, -100, 200, 350)
                "classical" -> listOf(350, 200, -50, 250, 400)
                else -> listOf(0, 0, 0, 0, 0)
            }
            if (bandCount <= 5) return base5.take(bandCount.coerceAtLeast(1))
            return List(bandCount) { idx ->
                val mapped = (idx.toFloat() / (bandCount - 1).coerceAtLeast(1) * (base5.size - 1)).toInt()
                base5[mapped.coerceIn(0, base5.lastIndex)]
            }
        }
    }
}
