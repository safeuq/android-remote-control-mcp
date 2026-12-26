package com.danielealbano.androidremotecontrolmcp.utils

import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.slot
import io.mockk.unmockkAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetAddress
import java.net.SocketException

@DisplayName("DeviceNetworks")
class DeviceNetworksTest {
    private val callback = slot<ConnectivityManager.NetworkCallback>()
    private val connectivity = mockk<ConnectivityManager>()
    private var interfaces = listOf(NetworkInterfaceInfo("lo", "127.0.0.1", isLoopback = true))

    @BeforeEach
    fun setUp() {
        mockkConstructor(NetworkRequest.Builder::class)
        val builder = mockk<NetworkRequest.Builder> { every { build() } returns mockk() }
        every { anyConstructed<NetworkRequest.Builder>().clearCapabilities() } returns builder
        every { connectivity.registerNetworkCallback(any(), capture(callback)) } returns Unit
    }

    @AfterEach
    fun tearDown() = unmockkAll()

    private fun networks() =
        DeviceNetworks(
            connectivity,
            { address -> interfaces.firstOrNull { it.address == address.hostAddress }?.name },
            { interfaces },
        )

    private fun has(
        name: String,
        address: String,
    ) {
        interfaces = interfaces + NetworkInterfaceInfo(name, address, isLoopback = false)
    }

    private fun announce(
        interfaceName: String,
        vararg transports: Int,
    ): Network {
        val network = mockk<Network>()
        val capabilities =
            mockk<NetworkCapabilities> { every { hasTransport(any()) } answers { firstArg<Int>() in transports } }
        val properties = mockk<LinkProperties> { every { this@mockk.interfaceName } returns interfaceName }
        callback.captured.onCapabilitiesChanged(network, capabilities)
        callback.captured.onLinkPropertiesChanged(network, properties)
        return network
    }

    private fun DeviceNetworks.accepts(address: String) = accepts(InetAddress.getByName(address))

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["wlan0", "swlan0", "ap0", "rndis0", "ncm0", "bt-pan", "eth0", "tun0", "wg0"])
    fun `Wi-Fi, a hotspot, tethering, a cable and VPNs are served`(name: String) {
        has(name, ADDRESS)

        assertTrue(networks().accepts(ADDRESS))
        assertEquals(listOf(ADDRESS), networks().reachableAddresses())
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["rmnet_data0", "v4-rmnet_data0", "r_rmnet_data0", "ccmni1", "sipa_eth0", "pdp_ip0"])
    fun `mobile data Android does not report is refused by the name of its interface`(name: String) {
        has(name, ADDRESS)

        assertFalse(networks().accepts(ADDRESS))
        assertEquals(emptyList<String>(), networks().reachableAddresses())
    }

    @Test
    fun `mobile data on an interface of any name is refused, with the IPv4 interface on top of it`() {
        has("modem7", ADDRESS)
        has("v4-modem7", OTHER_ADDRESS)
        val networks = networks()
        assertTrue(networks.accepts(ADDRESS))

        val mobile = announce("modem7", NetworkCapabilities.TRANSPORT_CELLULAR)
        assertFalse(networks.accepts(ADDRESS))
        assertFalse(networks.accepts(OTHER_ADDRESS))
        assertEquals(emptyList<String>(), networks.addresses.value)

        // Lost: the name says nothing any more
        callback.captured.onLost(mobile)
        assertTrue(networks.accepts(ADDRESS))
    }

    @Test
    fun `a VPN over mobile data is served`() {
        has("tun0", ADDRESS)
        val networks = networks()

        announce("tun0", NetworkCapabilities.TRANSPORT_VPN, NetworkCapabilities.TRANSPORT_CELLULAR)

        assertTrue(networks.accepts(ADDRESS))
        assertEquals(listOf(ADDRESS), networks.addresses.value)
    }

    @Test
    fun `this device is served, an address of no interface is not`() {
        assertTrue(networks().accepts("127.0.0.1"))
        assertTrue(networks().accepts("::1"))
        assertFalse(networks().accepts(ADDRESS))
        assertFalse(DeviceNetworks(connectivity, { throw SocketException("gone") }, { emptyList() }).accepts(ADDRESS))
    }

    @Test
    fun `the addresses follow the networks, a VPN last and without link-local ones`() {
        val networks = networks()
        assertEquals(emptyList<String>(), networks.addresses.value)

        has("tun0", OTHER_ADDRESS)
        has("wlan0", ADDRESS)
        has("eth0", "169.254.3.4")
        announce("wlan0", NetworkCapabilities.TRANSPORT_WIFI)

        assertEquals(listOf(ADDRESS, OTHER_ADDRESS), networks.addresses.value)
    }

    private companion object {
        const val ADDRESS = "192.168.0.102"
        const val OTHER_ADDRESS = "100.64.0.7"
    }
}
