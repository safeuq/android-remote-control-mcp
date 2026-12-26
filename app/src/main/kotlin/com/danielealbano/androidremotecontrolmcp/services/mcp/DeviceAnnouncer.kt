package com.danielealbano.androidremotecontrolmcp.services.mcp

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Announces the running server on the local networks, so that computers find this device without its address. */
@Singleton
class DeviceAnnouncer
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private var registration: Registration? = null

        /** Android drops most questions that go to every device while the screen is off, unless an app holds this. */
        private val multicastLock by lazy {
            context
                .getSystemService(WifiManager::class.java)
                .createMulticastLock(TAG)
                .apply { setReferenceCounted(false) }
        }

        /** Announces the device as [deviceName] with its permanent [deviceId] and the server's [port]. */
        @Synchronized
        fun start(
            deviceName: String,
            deviceId: String,
            port: Int,
        ) {
            check(registration == null) { "Already announcing" }
            val service =
                NsdServiceInfo().apply {
                    serviceName = deviceName
                    serviceType = SERVICE_TYPE
                    setPort(port)
                    setAttribute("id", deviceId)
                }
            val listener = Registration()
            context.getSystemService(NsdManager::class.java).registerService(
                service,
                NsdManager.PROTOCOL_DNS_SD,
                listener,
            )
            registration = listener
            multicastLock.acquire()
        }

        /** Stops announcing. Nothing when not announcing. */
        @Synchronized
        fun stop() {
            val listener = registration ?: return
            registration = null
            multicastLock.release()
            context.getSystemService(NsdManager::class.java).unregisterService(listener)
        }

        /** A refused announcement is over: Android throws when it is taken back. */
        @Synchronized
        private fun refused(listener: Registration) {
            if (registration !== listener) return
            registration = null
            multicastLock.release()
        }

        private inner class Registration : NsdManager.RegistrationListener {
            override fun onServiceRegistered(service: NsdServiceInfo) {
                Log.i(TAG, "Announced")
            }

            override fun onRegistrationFailed(
                service: NsdServiceInfo,
                errorCode: Int,
            ) {
                Log.e(TAG, "Cannot announce this device, error $errorCode")
                refused(this)
            }

            override fun onServiceUnregistered(service: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(
                service: NsdServiceInfo,
                errorCode: Int,
            ) {
                Log.w(TAG, "Cannot take the announcement back, error $errorCode")
            }
        }

        private companion object {
            const val TAG = "MCP:DeviceAnnouncer"
            const val SERVICE_TYPE = "_android-mcp._tcp"
        }
    }
