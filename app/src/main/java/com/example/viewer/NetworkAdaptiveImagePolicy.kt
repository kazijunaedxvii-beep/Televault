package com.example.viewer

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/**
 * Classifies current device connectivity so photo viewing can adapt target decode/preload
 * resolution for fast responsiveness on slow networks while promoting to original resolution
 * when zoomed or on strong connections.
 */
enum class NetworkQualityTier {
    OFFLINE,
    SLOW,
    MEDIUM,
    FAST
}

object NetworkAdaptiveImagePolicy {
    private const val FAST_DOWNSTREAM_KBPS = 5_000
    private const val MEDIUM_DOWNSTREAM_KBPS = 1_500

    fun resolveTier(
        isConnected: Boolean,
        isMetered: Boolean,
        isWifiOrEthernet: Boolean,
        downstreamKbps: Int
    ): NetworkQualityTier {
        if (!isConnected) return NetworkQualityTier.OFFLINE
        if (isWifiOrEthernet && (downstreamKbps <= 0 || downstreamKbps >= MEDIUM_DOWNSTREAM_KBPS)) {
            return if (downstreamKbps in 1 until FAST_DOWNSTREAM_KBPS && isMetered) {
                NetworkQualityTier.MEDIUM
            } else {
                NetworkQualityTier.FAST
            }
        }
        return when {
            downstreamKbps >= FAST_DOWNSTREAM_KBPS -> if (isMetered) NetworkQualityTier.MEDIUM else NetworkQualityTier.FAST
            downstreamKbps >= MEDIUM_DOWNSTREAM_KBPS -> NetworkQualityTier.MEDIUM
            downstreamKbps > 0 -> NetworkQualityTier.SLOW
            isMetered -> NetworkQualityTier.MEDIUM
            else -> NetworkQualityTier.FAST
        }
    }

    /**
     * Resolves viewer decode target size in pixels based on network tier.
     * Zooming in or explicit original requests always promote to full [baseMaxPx].
     */
    fun resolveViewerTargetPx(
        baseMaxPx: Int,
        tier: NetworkQualityTier,
        isZoomedOrFullRequested: Boolean = false
    ): Int {
        val safeBase = baseMaxPx.coerceIn(720, 2400)
        if (isZoomedOrFullRequested) return safeBase
        return when (tier) {
            NetworkQualityTier.FAST -> safeBase
            NetworkQualityTier.MEDIUM -> minOf(safeBase, 1600)
            NetworkQualityTier.SLOW -> minOf(safeBase, 1080)
            NetworkQualityTier.OFFLINE -> minOf(safeBase, 1080)
        }
    }

    fun detectNetworkTier(context: Context): NetworkQualityTier {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return NetworkQualityTier.FAST
            val network = cm.activeNetwork ?: return NetworkQualityTier.OFFLINE
            val caps = cm.getNetworkCapabilities(network) ?: return NetworkQualityTier.OFFLINE
            val connected = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            val isMetered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val isWifiOrEthernet = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            val downstreamKbps = caps.linkDownstreamBandwidthKbps
            resolveTier(
                isConnected = connected,
                isMetered = isMetered,
                isWifiOrEthernet = isWifiOrEthernet,
                downstreamKbps = downstreamKbps
            )
        }.getOrDefault(NetworkQualityTier.FAST)
    }
}
