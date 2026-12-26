package com.danielealbano.androidremotecontrolmcp.services.mcp

import com.danielealbano.androidremotecontrolmcp.data.model.BindingAddress
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ToolNamePrefixTest {
    @Test
    fun `the slug is in the tools' names, except with Auto-discovery`() {
        val config = ServerConfig(deviceSlug = "redmi")

        assertEquals("android_redmi_", toolNamePrefixOf(config))
        assertEquals("", toolNamePrefixOf(config.copy(bindingAddress = BindingAddress.AUTO_DISCOVERY)))
    }
}
