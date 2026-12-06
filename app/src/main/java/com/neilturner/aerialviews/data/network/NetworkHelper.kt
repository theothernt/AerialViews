@file:Suppress("unused")

package com.neilturner.aerialviews.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.Locale

/**
 * What kind of network the device is on, as far as the platform will tell us.
 * See [NetworkHelper.getNetworkState].
 */
enum class NetworkState(
    /** Human-readable name, used in logs and diagnostics. */
    val label: String,
) {
    WIFI("Wi-Fi"),
    ETHERNET("Ethernet"),
    CELLULAR("Cellular"),
    OTHER("Other"),
    DISCONNECTED("Disconnected"),

    /** The platform could not answer: missing service, no permission, or a broken ROM. */
    UNKNOWN("Unknown"),
    ;

    /**
     * Whether wi-fi-only mode should exclude remote providers in this state.
     *
     * [UNKNOWN] is deliberately permissive: if the platform cannot tell us (some ROMs throw
     * from ConnectivityService), filtering would hide every remote source instead of
     * protecting the user's mobile data.
     */
    val shouldFilterRemote: Boolean
        get() =
            when (this) {
                WIFI, ETHERNET, UNKNOWN -> false
                CELLULAR, OTHER, DISCONNECTED -> true
            }
}

object NetworkHelper {
    /**
     * Always use the application context here. ConnectivityManager caches the last created
     * instance (and its context) in a static field, so asking for it with an Activity context
     * leaks that Activity for the lifetime of the process.
     */
    private fun getConnectivityManager(context: Context): ConnectivityManager? =
        context.applicationContext
            .getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /**
     * Get network capabilities for the active network.
     * Returns null if no active network or capabilities cannot be determined.
     *
     * This is a best-effort lookup — it feeds logging and the "wi-fi only" filter — so it must
     * never throw. Some ROMs (dual-app / app-clone containers, secondary users and modified
     * builds) answer the binder call with a [SecurityException] from ConnectivityService
     * ("Package android does not belong to <uid>") instead of returning capabilities.
     */
    @Suppress("DEPRECATION")
    fun getActiveNetworkCapabilities(context: Context): NetworkCapabilities? {
        val connectivityManager = getConnectivityManager(context) ?: return null
        return try {
            val network = connectivityManager.activeNetwork ?: return null
            connectivityManager.getNetworkCapabilities(network)
        } catch (ex: Exception) {
            Timber.w(ex, "Unable to read network capabilities: ${ex.message}")
            null
        }
    }

    /**
     * Best-effort answer to "what network are we on?".
     *
     * Distinguishes "we could not ask" ([NetworkState.UNKNOWN]) from "there is no network"
     * ([NetworkState.DISCONNECTED]), because the wi-fi-only filter treats them differently.
     */
    @Suppress("DEPRECATION")
    fun getNetworkState(context: Context): NetworkState {
        val connectivityManager = getConnectivityManager(context) ?: return NetworkState.UNKNOWN
        return try {
            val network = connectivityManager.activeNetwork ?: return NetworkState.DISCONNECTED
            val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return NetworkState.UNKNOWN
            when {
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkState.WIFI
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> NetworkState.ETHERNET
                capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> NetworkState.CELLULAR
                else -> NetworkState.OTHER
            }
        } catch (ex: Exception) {
            Timber.w(ex, "Unable to determine network state: ${ex.message}")
            NetworkState.UNKNOWN
        }
    }

    @Suppress("DEPRECATION")
    fun isInternetAvailable(context: Context): Boolean {
        val actNw = getActiveNetworkCapabilities(context) ?: return false
        return when {
            actNw.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> true
            actNw.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> true
            actNw.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> true
            else -> false
        }
    }

    fun isNetworkAvailable(context: Context): Boolean {
        val capabilities = getActiveNetworkCapabilities(context) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun isOnWifiOrEthernet(context: Context): Boolean =
        when (getNetworkState(context)) {
            NetworkState.WIFI, NetworkState.ETHERNET -> true
            else -> false
        }

    fun getNetworkType(context: Context): String = getNetworkState(context).label

    fun getIPAddress(context: Context): String {
        // Try modern method first (Android 10+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val modernIP = getIPAddressModern(context)
            if (modernIP.isNotEmpty()) {
                return modernIP
            }
        }

        // Try Wi-Fi IP address (legacy method)
        val wifiIP = getWifiIPAddressLegacy(context)
        if (wifiIP.isNotEmpty()) {
            return wifiIP
        }

        // Fallback to network interface enumeration
        return getNetworkInterfaceIPAddress()
    }

    @Suppress("DEPRECATION")
    private fun getIPAddressModern(context: Context): String {
        try {
            val networkCapabilities = getActiveNetworkCapabilities(context) ?: return ""

            if (networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            ) {
                val connectivityManager = getConnectivityManager(context) ?: return ""
                val activeNetwork = connectivityManager.activeNetwork ?: return ""
                val linkProperties = connectivityManager.getLinkProperties(activeNetwork) ?: return ""

                for (linkAddress in linkProperties.linkAddresses) {
                    val address = linkAddress.address
                    if (address is Inet4Address && !address.isLoopbackAddress) {
                        return address.hostAddress ?: ""
                    }
                }
            }
        } catch (e: Exception) {
            // Ignore and try fallback method
        }
        return ""
    }

    @Suppress("DEPRECATION")
    private fun getWifiIPAddressLegacy(context: Context): String {
        try {
            val wifiManager =
                context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val wifiInfo = wifiManager.connectionInfo
            val ip = wifiInfo.ipAddress

            if (ip != 0) {
                return String.format(
                    Locale.getDefault(),
                    "%d.%d.%d.%d",
                    (ip and 0xff),
                    (ip shr 8 and 0xff),
                    (ip shr 16 and 0xff),
                    (ip shr 24 and 0xff),
                )
            }
        } catch (e: Exception) {
            // Ignore and try alternative method
        }
        return ""
    }

    private fun getNetworkInterfaceIPAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            for (networkInterface in interfaces) {
                if (networkInterface.isLoopback || !networkInterface.isUp) {
                    continue
                }

                val addresses = networkInterface.inetAddresses
                for (address in addresses) {
                    if (address is Inet4Address && !address.isLoopbackAddress) {
                        return address.hostAddress ?: ""
                    }
                }
            }
        } catch (e: Exception) {
            // Return empty if failed
        }
        return "Unable to determine IP"
    }

    suspend fun isHostReachable(
        hostname: String,
        port: Int,
    ): Boolean =
        withContext(Dispatchers.IO) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(hostname, port), 3000)
                    true
                }
            } catch (e: Exception) {
                Timber.e(e, "ServerCheck: Failed to connect to $hostname")
                false
            }
        }

    suspend fun sendWakeOnLan(macAddress: String) {
        if (macAddress.isBlank()) {
            Timber.e("WOL: MAC address is empty")
            return
        }

        try {
            withContext(Dispatchers.IO) {
                val macBytes = getMacBytes(macAddress)
                val bytes = ByteArray(6 + 16 * macBytes.size)
                for (i in 0..5) {
                    bytes[i] = 0xff.toByte()
                }
                for (i in 6 until bytes.size step macBytes.size) {
                    System.arraycopy(macBytes, 0, bytes, i, macBytes.size)
                }

                val address = InetAddress.getByName("255.255.255.255")
                val packet = DatagramPacket(bytes, bytes.size, address, 9)
                DatagramSocket().use { socket ->
                    socket.send(packet)
                }
            }
            Timber.i("WOL: Packet sent to $macAddress")
        } catch (e: Exception) {
            Timber.e(e, "WOL: Failed to send packet")
        }
    }

    fun isValidMacAddress(macAddress: String): Boolean =
        try {
            getMacBytes(macAddress)
            true
        } catch (e: IllegalArgumentException) {
            false
        }

    private fun getMacBytes(macStr: String): ByteArray {
        val bytes = ByteArray(6)
        val hex = macStr.split(":", "-")
        if (hex.size != 6) {
            throw IllegalArgumentException("Invalid MAC address")
        }
        try {
            for (i in 0..5) {
                bytes[i] = Integer.parseInt(hex[i], 16).toByte()
            }
        } catch (e: NumberFormatException) {
            throw IllegalArgumentException("Invalid hex digit in MAC address")
        }
        return bytes
    }
}
