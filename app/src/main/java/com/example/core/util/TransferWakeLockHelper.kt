package com.example.core.util

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager

/**
 * Acquires bounded partial CPU and high-performance Wi-Fi locks for the duration of active
 * WorkManager transfer execution so background throttling / Doze radio sleep does not stall
 * multi-megabyte Telegram uploads or downloads mid-transfer.
 *
 * Uses reference-counted-false wake locks with a hard safety timeout and always releases in `finally`.
 */
suspend inline fun <T> withTransferWakeLocks(
    context: Context,
    tag: String,
    timeoutMs: Long = 20L * 60_000L,
    block: () -> T
): T {
    val appContext = context.applicationContext
    val powerLock = runCatching {
        val pm = appContext.getSystemService(PowerManager::class.java)
        pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply {
            setReferenceCounted(false)
            acquire(timeoutMs)
        }
    }.getOrNull()

    val wifiLock = runCatching {
        val wm = appContext.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wm?.createWifiLock(mode, tag)?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }.getOrNull()

    return try {
        block()
    } finally {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock.release()
        }
        runCatching {
            if (powerLock?.isHeld == true) powerLock.release()
        }
    }
}
