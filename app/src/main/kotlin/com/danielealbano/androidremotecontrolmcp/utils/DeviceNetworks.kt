package com.danielealbano.androidremotecontrolmcp.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The networks other devices may reach this one through: Wi-Fi, a hotspot, tethering, a cable and VPNs, never mobile
 * data. A network is mobile data when Android says so or when its interface has the name of a modem's: Android shows
 * an app neither the mobile networks it keeps for itself (calls, MMS) nor, for a hotspot, any network at all.
 *
 * It follows the networks for as long as the process lives. [interfaceOf] names the interface holding an address,
 * null when none does; [interfaces] lists the interfaces with their IPv4 addresses.
 */
@Singleton
class DeviceNetworks internal constructor(
    connectivity: ConnectivityManager,
    private val interfaceOf: (InetAddress) -> String?,
    private val interfaces: () -> List<NetworkInterfaceInfo>,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(
        context.getSystemService(ConnectivityManager::class.java),
        { NetworkInterface.getByInetAddress(it)?.name },
        NetworkUtils::getNetworkInterfaces,
    )

    private val mobileNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val interfaceNames = ConcurrentHashMap<Network, String>()
    private val currentAddresses = MutableStateFlow<List<String>>(emptyList())

    /** [reachableAddresses], updated when a network of the device appears, goes or changes. */
    val addresses: StateFlow<List<String>> = currentAddresses.asStateFlow()

    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities,
            ) {
                // A VPN also has the transports of the networks under it
                val mobile =
                    networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                        !networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                if (mobile) mobileNetworks.add(network) else mobileNetworks.remove(network)
                refresh()
            }

            override fun onLinkPropertiesChanged(
                network: Network,
                linkProperties: LinkProperties,
            ) {
                val name = linkProperties.interfaceName
                if (name == null) interfaceNames.remove(network) else interfaceNames[network] = name
                refresh()
            }

            override fun onLost(network: Network) {
                mobileNetworks.remove(network)
                interfaceNames.remove(network)
                refresh()
            }
        }

    init {
        refresh()
        connectivity.registerNetworkCallback(NetworkRequest.Builder().clearCapabilities().build(), callback)
    }

    /**
     * Whether a connection that arrived at [localAddress], an address of the device, may be served: not over mobile
     * data, nor when the interface it came through is not known.
     */
    fun accepts(localAddress: InetAddress): Boolean {
        if (localAddress.isLoopbackAddress) return true
        val name =
            try {
                interfaceOf(localAddress)
            } catch (e: SocketException) {
                Log.w(TAG, "Cannot find the interface of a connection", e)
                null
            }
        return name != null && !isMobile(name)
    }

    /**
     * The IPv4 addresses other devices can reach this one at right now, those of a VPN last.
     * shortcut: IPv4 only, add IPv6 when a network without IPv4 has to work.
     */
    fun reachableAddresses(): List<String> =
        try {
            interfaces()
                .filterNot { it.isLoopback || it.address.startsWith(IPV4_LINK_LOCAL) || isMobile(it.name) }
                .sortedBy { VPN_INTERFACE.containsMatchIn(it.name) }
                .map { it.address }
        } catch (e: SocketException) {
            Log.w(TAG, "Cannot list the network interfaces", e)
            emptyList()
        }

    private fun refresh() {
        currentAddresses.value = reachableAddresses()
    }

    private fun isMobile(interfaceName: String): Boolean =
        MOBILE_INTERFACE.containsMatchIn(interfaceName) ||
            mobileNetworks.any { interfaceNames[it] == interfaceName.removePrefix(CLAT_PREFIX) }

    private companion object {
        const val TAG = "MCP:DeviceNetworks"
        const val IPV4_LINK_LOCAL = "169.254."

        /** The interface giving an IPv6-only network IPv4 is named after the network's own: `v4-rmnet_data0`. */
        const val CLAT_PREFIX = "v4-"

        /** Interfaces of the modems of Qualcomm, MediaTek, Unisoc, Samsung and older or USB modems. */
        val MOBILE_INTERFACE = Regex("^(v4-)?(r_)?(rmnet|ccmni|cc3mni|sipa_|seth_|pdp|wwan|qmi|cdma)")
        val VPN_INTERFACE = Regex("^(tun|wg|ppp|ipsec|tailscale)")
    }
}
