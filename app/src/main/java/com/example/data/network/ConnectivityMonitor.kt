package com.example.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.domain.model.ConnectivityLevel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket
import javax.inject.Inject
import javax.inject.Singleton

data class ConnectivitySnapshot(
    val level: ConnectivityLevel,
    val transportLabel: String,
    val detail: String,
    val lastCheckedMs: Long = System.currentTimeMillis(),
) {
    val hasUsableInternet: Boolean
        get() = level == ConnectivityLevel.ONLINE_VALIDATED
}

/**
 * Monitors real Android network state and distinguishes between:
 *  - No network (Wi-Fi and mobile data off / airplane mode)
 *  - Connected without validated internet (captive portal / offline router)
 *  - Validated internet access
 */
@Singleton
class ConnectivityMonitor @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val _state = MutableStateFlow(evaluateCurrentNetwork())
    val state: StateFlow<ConnectivitySnapshot> = _state.asStateFlow()

    private var callbackRegistered = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            refresh()
        }

        override fun onLost(network: Network) {
            refresh()
        }

        override fun onUnavailable() {
            refresh()
        }

        override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            refresh()
        }
    }

    init {
        registerCallback()
    }

    private fun registerCallback() {
        val manager = connectivityManager ?: return
        if (callbackRegistered) return
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            manager.registerNetworkCallback(request, networkCallback)
            callbackRegistered = true
        } catch (_: Exception) {
            callbackRegistered = false
        }
    }

    fun refresh(): ConnectivitySnapshot {
        val snapshot = evaluateCurrentNetwork()
        _state.value = snapshot
        return snapshot
    }

    /**
     * Performs a real internet usability check right before sending any cloud Gemini request.
     * Distinguishes "no network" / "connected without internet" from Gemini server errors.
     */
    suspend fun verifyUsableInternet(): ConnectivitySnapshot = withContext(Dispatchers.IO) {
        val current = evaluateCurrentNetwork()
        if (current.level == ConnectivityLevel.NO_NETWORK) {
            _state.value = current
            return@withContext current
        }
        if (current.level == ConnectivityLevel.ONLINE_VALIDATED) {
            _state.value = current
            return@withContext current
        }
        // Connected but Android hasn't validated internet yet — probe DNS TCP reachability briefly.
        val reachable = probeInternetReachability()
        val updated = if (reachable) {
            current.copy(
                level = ConnectivityLevel.ONLINE_VALIDATED,
                detail = "${current.transportLabel} connected and reachable.",
                lastCheckedMs = System.currentTimeMillis(),
            )
        } else {
            current.copy(
                level = ConnectivityLevel.CONNECTED_NO_INTERNET,
                detail = "${current.transportLabel} is connected, but no usable internet access was detected.",
                lastCheckedMs = System.currentTimeMillis(),
            )
        }
        _state.value = updated
        updated
    }

    private fun evaluateCurrentNetwork(): ConnectivitySnapshot {
        val manager = connectivityManager
            ?: return ConnectivitySnapshot(
                level = ConnectivityLevel.NO_NETWORK,
                transportLabel = "None",
                detail = "ConnectivityManager unavailable.",
            )

        val active = manager.activeNetwork
            ?: return ConnectivitySnapshot(
                level = ConnectivityLevel.NO_NETWORK,
                transportLabel = "Offline",
                detail = OFFLINE_AI_MESSAGE,
            )

        val caps = manager.getNetworkCapabilities(active)
            ?: return ConnectivitySnapshot(
                level = ConnectivityLevel.NO_NETWORK,
                transportLabel = "Offline",
                detail = OFFLINE_AI_MESSAGE,
            )

        val transport = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> "Bluetooth Tethering"
            else -> "Network"
        }

        val hasInternetCap = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val isValidated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)

        return when {
            !hasInternetCap -> ConnectivitySnapshot(
                level = ConnectivityLevel.NO_NETWORK,
                transportLabel = transport,
                detail = OFFLINE_AI_MESSAGE,
            )
            isValidated -> ConnectivitySnapshot(
                level = ConnectivityLevel.ONLINE_VALIDATED,
                transportLabel = transport,
                detail = "$transport connected with validated internet access.",
            )
            else -> ConnectivitySnapshot(
                level = ConnectivityLevel.CONNECTED_NO_INTERNET,
                transportLabel = transport,
                detail = "$transport connected without validated internet (captive portal or no data).",
            )
        }
    }

    private fun probeInternetReachability(): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("8.8.8.8", 53), 1_500)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun release() {
        val manager = connectivityManager ?: return
        if (callbackRegistered) {
            try {
                manager.unregisterNetworkCallback(networkCallback)
            } catch (_: Exception) {
            }
            callbackRegistered = false
        }
    }

    companion object {
        // EXACT mandatory offline message required by product specification.
        const val OFFLINE_AI_MESSAGE =
            "Your internet connection is off. Please turn on mobile data or Wi-Fi to use AI."
    }
}
