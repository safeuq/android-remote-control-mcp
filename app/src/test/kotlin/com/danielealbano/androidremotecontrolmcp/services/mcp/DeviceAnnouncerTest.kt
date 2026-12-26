package com.danielealbano.androidremotecontrolmcp.services.mcp

import android.content.Context
import android.net.nsd.NsdManager
import android.net.wifi.WifiManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

@DisplayName("DeviceAnnouncer")
class DeviceAnnouncerTest {
    private val discovery = mockk<NsdManager>(relaxed = true)
    private val lock = mockk<WifiManager.MulticastLock>(relaxed = true)
    private val context =
        mockk<Context> {
            every { getSystemService(NsdManager::class.java) } returns discovery
            every { getSystemService(WifiManager::class.java) } returns
                mockk<WifiManager> { every { createMulticastLock(any()) } returns lock }
        }
    private val announcer = DeviceAnnouncer(context)

    @Test
    fun `the phone can be found from start to stop, and stopping twice does nothing`() {
        announcer.stop()
        announcer.start("Phone", "id", 8080)

        val listener = slot<NsdManager.RegistrationListener>()
        verify(exactly = 1) { discovery.registerService(any(), NsdManager.PROTOCOL_DNS_SD, capture(listener)) }
        verify(exactly = 1) { lock.acquire() }
        assertThrows<IllegalStateException> { announcer.start("Phone", "id", 8080) }

        repeat(2) { announcer.stop() }
        verify(exactly = 1) { discovery.unregisterService(listener.captured) }
        verify(exactly = 1) { lock.release() }
    }

    @Test
    fun `an announcement Android refused is not taken back, which would throw`() {
        announcer.start("Phone", "id", 8080)
        val listener = slot<NsdManager.RegistrationListener>()
        verify { discovery.registerService(any(), NsdManager.PROTOCOL_DNS_SD, capture(listener)) }

        listener.captured.onRegistrationFailed(mockk(), NsdManager.FAILURE_INTERNAL_ERROR)
        announcer.stop()

        verify(exactly = 0) { discovery.unregisterService(any()) }
        verify(exactly = 1) { lock.release() }
    }
}
