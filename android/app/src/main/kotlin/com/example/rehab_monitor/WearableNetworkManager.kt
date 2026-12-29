package com.example.rehab_monitor

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicLong

sealed interface WearableNetworkState {
    object Idle : WearableNetworkState
    object CheckingPermissions : WearableNetworkState
    object RequestingSoftAp : WearableNetworkState
    data class Connected(
        val network: Network,
        val interfaceName: String?,
        val localAddress: String?
    ) : WearableNetworkState
    data class Reconnecting(val attempt: Int, val nextRetryMs: Long, val reason: String) : WearableNetworkState
    data class Disconnected(val reason: String) : WearableNetworkState
    data class Failed(val errorCode: String, val errorMessage: String) : WearableNetworkState
}

class WearableNetworkManager(
    private val context: Context,
    private val targetSsid: String = "REHAB",
    private val targetPassphrase: String = "rehab1234"
) {
    private val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

    private val _networkState = MutableStateFlow<WearableNetworkState>(WearableNetworkState.Idle)
    val networkState: StateFlow<WearableNetworkState> = _networkState.asStateFlow()

    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var boundNetwork: Network? = null
    private val generation = AtomicLong(0L)

    val currentNetwork: Network?
        get() = boundNetwork

    fun isPermissionGranted(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun isWifiRadioEnabled(): Boolean = wifi.isWifiEnabled

    fun isLocationServiceEnabled(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
        val location = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            location.isLocationEnabled
        } else {
            location.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    /**
     * Connects to the Wearable SoftAP network and binds the process.
     */
    fun requestWearableNetwork(
        onConnected: (Network) -> Unit = {},
        onFailure: (String, String) -> Unit = { _, _ -> }
    ) {
        val currentToken = generation.incrementAndGet()

        if (!isWifiRadioEnabled()) {
            val code = "wifi_disabled"
            val msg = "Turn on Wi-Fi and retry."
            _networkState.value = WearableNetworkState.Failed(code, msg)
            onFailure(code, msg)
            return
        }

        if (!isPermissionGranted()) {
            val code = "permission_denied"
            val msg = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                "Allow nearby Wi-Fi access to connect."
            } else {
                "Allow precise location to connect to wearable Wi-Fi."
            }
            _networkState.value = WearableNetworkState.Failed(code, msg)
            onFailure(code, msg)
            return
        }

        if (!isLocationServiceEnabled()) {
            val code = "location_disabled"
            val msg = "Turn on Location services to allow Wi-Fi connection on this Android version."
            _networkState.value = WearableNetworkState.Failed(code, msg)
            onFailure(code, msg)
            return
        }

        _networkState.value = WearableNetworkState.RequestingSoftAp

        // Check if device is already connected to target SSID
        val existingNetwork = findExistingWearableNetwork()
        if (existingNetwork != null) {
            bindAndNotify(existingNetwork, onConnected)
            return
        }

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val specifier = WifiNetworkSpecifier.Builder()
                .setSsid(targetSsid)
                .setWpa2Passphrase(targetPassphrase)
                .build()
            request.setNetworkSpecifier(specifier)
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (generation.get() != currentToken) return
                bindAndNotify(network, onConnected)
            }

            override fun onUnavailable() {
                if (generation.get() != currentToken) return
                val code = "network_unavailable"
                val msg = "Wi-Fi connection was declined or timed out. Open Wi-Fi settings, join $targetSsid, then retry."
                _networkState.value = WearableNetworkState.Failed(code, msg)
                onFailure(code, msg)
                releaseNetwork()
            }

            override fun onLost(network: Network) {
                if (generation.get() != currentToken || boundNetwork != network) return
                _networkState.value = WearableNetworkState.Disconnected("Wearable Wi-Fi disconnected.")
                unbindProcess()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (generation.get() != currentToken || boundNetwork != network) return
                val ipv4 = linkProperties.linkAddresses.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
                _networkState.value = WearableNetworkState.Connected(
                    network = network,
                    interfaceName = linkProperties.interfaceName,
                    localAddress = ipv4
                )
            }
        }

        networkCallback = callback

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                connectivity.requestNetwork(request.build(), callback)
            } else {
                connectivity.registerNetworkCallback(request.build(), callback)
            }
        } catch (e: SecurityException) {
            _networkState.value = WearableNetworkState.Failed("permission_denied", "Security exception requesting Wi-Fi.")
            onFailure("permission_denied", e.message ?: "Permission denied")
        } catch (e: RuntimeException) {
            _networkState.value = WearableNetworkState.Failed("network_unavailable", "Could not start Wi-Fi request.")
            onFailure("network_unavailable", e.message ?: "Network unavailable")
        }
    }

    private fun bindAndNotify(network: Network, onConnected: (Network) -> Unit) {
        boundNetwork = network
        val bound = runCatching { connectivity.bindProcessToNetwork(network) }.getOrDefault(false)
        Log.i("WearableNetworkManager", "Process bound to network $network: $bound")

        val linkProps = runCatching { connectivity.getLinkProperties(network) }.getOrNull()
        val ipv4 = linkProps?.linkAddresses?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
        _networkState.value = WearableNetworkState.Connected(
            network = network,
            interfaceName = linkProps?.interfaceName,
            localAddress = ipv4
        )
        onConnected(network)
    }

    private fun unbindProcess() {
        runCatching { connectivity.bindProcessToNetwork(null) }
        boundNetwork = null
    }

    fun releaseNetwork() {
        generation.incrementAndGet()
        unbindProcess()
        networkCallback?.let {
            try {
                connectivity.unregisterNetworkCallback(it)
            } catch (_: IllegalArgumentException) {}
        }
        networkCallback = null
        _networkState.value = WearableNetworkState.Idle
    }

    private fun findExistingWearableNetwork(): Network? {
        val allNets = runCatching { connectivity.allNetworks }.getOrNull() ?: return null
        val wifiNetworks = allNets.mapNotNull { net ->
            runCatching { connectivity.getNetworkCapabilities(net) }.getOrNull()?.takeIf {
                it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            }?.let { net to it }
        }

        return wifiNetworks.firstOrNull { (net, caps) ->
            val ssid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (caps.transportInfo as? WifiInfo)?.ssid
            } else if (wifiNetworks.size == 1) {
                runCatching { wifi.connectionInfo?.ssid }.getOrNull()
            } else null

            ssid == targetSsid || ssid == "\"$targetSsid\""
        }?.first
    }
}
