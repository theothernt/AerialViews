package com.neilturner.aerialviews.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

internal class NetworkHelperTest {
    private val context = mockk<Context>()
    private val connectivityManager = mockk<ConnectivityManager>()
    private val network = mockk<android.net.Network>()

    @Test
    fun `getNetworkState reports Wi-Fi`() {
        givenActiveNetwork(wifi = true)

        assertEquals(NetworkState.WIFI, NetworkHelper.getNetworkState(context))
        assertEquals("Wi-Fi", NetworkHelper.getNetworkType(context))
        assertTrue(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `getNetworkState reports Ethernet`() {
        givenActiveNetwork(ethernet = true)

        assertEquals(NetworkState.ETHERNET, NetworkHelper.getNetworkState(context))
        assertEquals("Ethernet", NetworkHelper.getNetworkType(context))
        assertTrue(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `getNetworkState reports cellular`() {
        givenActiveNetwork(cellular = true)

        assertEquals(NetworkState.CELLULAR, NetworkHelper.getNetworkState(context))
        assertEquals("Cellular", NetworkHelper.getNetworkType(context))
        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `getNetworkState reports other for an unrecognised transport`() {
        givenActiveNetwork()

        assertEquals(NetworkState.OTHER, NetworkHelper.getNetworkState(context))
        assertEquals("Other", NetworkHelper.getNetworkType(context))
        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `an empty network and an unreadable one are distinguished`() {
        givenConnectivityManager()
        every { connectivityManager.activeNetwork } returns null
        assertEquals(NetworkState.DISCONNECTED, NetworkHelper.getNetworkState(context))
        assertEquals("Disconnected", NetworkHelper.getNetworkType(context))

        givenActiveNetwork()
        every { connectivityManager.getNetworkCapabilities(network) } returns null
        assertEquals(NetworkState.UNKNOWN, NetworkHelper.getNetworkState(context))
        assertEquals("Unknown", NetworkHelper.getNetworkType(context))
    }

    @Test
    fun `getNetworkState reports unknown when the connectivity service is missing`() {
        every { context.applicationContext } returns context
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns null

        assertEquals(NetworkState.UNKNOWN, NetworkHelper.getNetworkState(context))
        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `capability lookup that throws is treated as unknown instead of crashing`() {
        givenActiveNetwork()
        // Some ROMs throw this from ConnectivityService instead of answering the call.
        every { connectivityManager.getNetworkCapabilities(network) } throws
            SecurityException("Package android does not belong to 10083")

        assertEquals(NetworkState.UNKNOWN, NetworkHelper.getNetworkState(context))
        assertEquals("Unknown", NetworkHelper.getNetworkType(context))
        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
        assertNull(NetworkHelper.getActiveNetworkCapabilities(context))
        assertFalse(NetworkHelper.isNetworkAvailable(context))
        assertFalse(NetworkHelper.isInternetAvailable(context))
    }

    @Test
    fun `capability lookup that throws from the active network getter is treated as unknown`() {
        givenConnectivityManager()
        every { connectivityManager.activeNetwork } throws SecurityException("Package android does not belong to 10083")

        assertEquals(NetworkState.UNKNOWN, NetworkHelper.getNetworkState(context))
        assertNull(NetworkHelper.getActiveNetworkCapabilities(context))
        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
    }

    @Test
    fun `wi-fi only keeps remote sources on wifi, ethernet and unknown`() {
        // Reading a broken platform as "filter everything" would leave those devices with an
        // empty screensaver, so only states we can actually identify as not-a-LAN filter.
        val expected =
            mapOf(
                NetworkState.WIFI to false,
                NetworkState.ETHERNET to false,
                NetworkState.UNKNOWN to false,
                NetworkState.CELLULAR to true,
                NetworkState.OTHER to true,
                NetworkState.DISCONNECTED to true,
            )

        assertEquals(expected, NetworkState.entries.associateWith { it.shouldFilterRemote })
    }

    @Test
    fun `network lookups use the application context so activities are not retained`() {
        val applicationContext = mockk<Context>()
        every { context.applicationContext } returns applicationContext
        every { applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
        every { connectivityManager.activeNetwork } returns null

        assertFalse(NetworkHelper.isOnWifiOrEthernet(context))
        verify(exactly = 0) { context.getSystemService(Context.CONNECTIVITY_SERVICE) }
    }

    private fun givenConnectivityManager() {
        every { context.applicationContext } returns context
        every { context.getSystemService(Context.CONNECTIVITY_SERVICE) } returns connectivityManager
    }

    private fun givenActiveNetwork(
        wifi: Boolean = false,
        ethernet: Boolean = false,
        cellular: Boolean = false,
    ) {
        givenConnectivityManager()
        every { connectivityManager.activeNetwork } returns network

        val capabilities = mockk<NetworkCapabilities>()
        every { connectivityManager.getNetworkCapabilities(network) } returns capabilities
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) } returns wifi
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) } returns ethernet
        every { capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) } returns cellular
    }
}
