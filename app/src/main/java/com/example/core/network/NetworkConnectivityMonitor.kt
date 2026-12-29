package com.example.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import com.example.telegram.TdNetworkType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Abstraction for querying live device network connectivity so production code delegates to Android
 * [ConnectivityManager] without false-positive offline gating, and unit tests can deterministically
 * control connectivity transitions.
 */
interface NetworkConnectivityMonitor {
    val networkTypeFlow: StateFlow<TdNetworkType>
    val isConnectedFlow: StateFlow<Boolean>
    val networkRegainEvents: Flow<TdNetworkType>

    fun currentTdNetworkType(): TdNetworkType
    fun isOnline(wifiOnly: Boolean = false): Boolean
    fun isUnmetered(): Boolean
}

@Singleton
class AndroidNetworkConnectivityMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) : NetworkConnectivityMonitor {

    private val _networkTypeFlow = MutableStateFlow(refreshTdNetworkType())
    override val networkTypeFlow: StateFlow<TdNetworkType> = _networkTypeFlow.asStateFlow()

    private val _isConnectedFlow = MutableStateFlow(isOnline(wifiOnly = false))
    override val isConnectedFlow: StateFlow<Boolean> = _isConnectedFlow.asStateFlow()

    private val _networkRegainEvents = MutableSharedFlow<TdNetworkType>(extraBufferCapacity = 16)
    override val networkRegainEvents: Flow<TdNetworkType> = _networkRegainEvents.asSharedFlow()

    init {
        registerSystemCallback()
    }

    private fun connectivityManagerOrNull(): ConnectivityManager? =
        runCatching { context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager }.getOrNull()

    private fun registerSystemCallback() {
        val cm = connectivityManagerOrNull() ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        val wasOnline = _isConnectedFlow.value
                        val prevType = _networkTypeFlow.value
                        val nowType = refreshState()
                        if (!wasOnline || (nowType != TdNetworkType.NONE && nowType != prevType)) {
                            _networkRegainEvents.tryEmit(nowType)
                        }
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities
                    ) {
                        val wasOnline = _isConnectedFlow.value
                        val prevType = _networkTypeFlow.value
                        val nowType = refreshState()
                        if (nowType != TdNetworkType.NONE && (!wasOnline || nowType != prevType)) {
                            _networkRegainEvents.tryEmit(nowType)
                        }
                    }

                    override fun onLost(network: Network) {
                        refreshState()
                    }

                    override fun onUnavailable() {
                        refreshState()
                    }
                }
            )
        }
    }

    private fun refreshState(): TdNetworkType {
        val online = isOnline(wifiOnly = false)
        val type = refreshTdNetworkType()
        _isConnectedFlow.value = online
        _networkTypeFlow.value = type
        return type
    }

    override fun isOnline(wifiOnly: Boolean): Boolean {
        val cm = connectivityManagerOrNull() ?: return true
        return try {
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return false
            }
            // Do not gate permanently on transient NET_CAPABILITY_VALIDATED drops;
            // healthy tunnels/VPNs and re-probing Wi-Fi links temporarily clear VALIDATED.
            if (wifiOnly && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
                return false
            }
            true
        } catch (_: SecurityException) {
            true
        }
    }

    override fun isUnmetered(): Boolean {
        val cm = connectivityManagerOrNull() ?: return true
        return try {
            val activeNetwork = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        } catch (_: SecurityException) {
            true
        }
    }

    override fun currentTdNetworkType(): TdNetworkType = refreshTdNetworkType()

    private fun refreshTdNetworkType(): TdNetworkType {
        val cm = connectivityManagerOrNull() ?: return TdNetworkType.OTHER
        return try {
            val active = cm.activeNetwork ?: return TdNetworkType.NONE
            val caps = cm.getNetworkCapabilities(active) ?: return TdNetworkType.NONE
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                return TdNetworkType.NONE
            }
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> TdNetworkType.WIFI
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> {
                    val isRoaming = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
                        !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING)
                    if (isRoaming) TdNetworkType.MOBILE_ROAMING else TdNetworkType.MOBILE
                }
                else -> TdNetworkType.OTHER
            }
        } catch (_: SecurityException) {
            TdNetworkType.OTHER
        }
    }
}
