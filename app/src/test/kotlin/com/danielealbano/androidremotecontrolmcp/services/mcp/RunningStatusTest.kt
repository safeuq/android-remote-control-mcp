package com.danielealbano.androidremotecontrolmcp.services.mcp

import com.danielealbano.androidremotecontrolmcp.data.model.BindingAddress
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("runningStatus")
class RunningStatusTest {
    @Test
    @DisplayName("carries where the server listens and the settings it started with")
    fun carriesTheStartedSettings() {
        val config =
            ServerConfig(
                port = 9090,
                bindingAddress = BindingAddress.SPECIFIC,
                specificBindAddress = "192.168.1.20",
                httpsEnabled = true,
                oauthEnabled = false,
                publicUrlOverride = "https://phone.example.org",
            )

        assertEquals(
            ServerStatus.Running(
                port = 9090,
                bindingAddress = "192.168.1.20",
                httpsEnabled = true,
                oauthEnabled = false,
                publicUrlOverride = "https://phone.example.org",
            ),
            runningStatus(config),
        )
    }

    @Test
    @DisplayName("with the default settings: OAuth on, no override, HTTPS off")
    fun defaultSettings() {
        val status = runningStatus(ServerConfig())

        assertEquals(ServerConfig.DEFAULT_PORT, status.port)
        assertEquals(ServerConfig().bindHost, status.bindingAddress)
        assertEquals(true, status.oauthEnabled)
        assertEquals("", status.publicUrlOverride)
        assertEquals(false, status.httpsEnabled)
    }

    @Test
    @DisplayName("the notification shows the address it listens on, or the device's own when it listens on all")
    fun addressOfTheNotification() {
        fun shown(
            host: String,
            deviceIp: String?,
        ) = runningAddress(ServerStatus.Running(8080, host, oauthEnabled = true, publicUrlOverride = ""), deviceIp)

        assertEquals("192.168.0.102:8080", shown("0.0.0.0", "192.168.0.102"))
        assertNull(shown("0.0.0.0", null))
        assertEquals("127.0.0.1:8080", shown("127.0.0.1", "192.168.0.102"))
        assertEquals("[2001:db8::20]:8080", shown("2001:db8::20", "192.168.0.102"))
        assertNull(runningAddress(ServerStatus.Starting, "192.168.0.102"))
    }
}
