package com.danielealbano.androidremotecontrolmcp.utils

import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("Device name")
class DeviceNameTest {
    @Test
    fun `a name is cut to the bytes that fit, never inside a character`() {
        assertEquals("a".repeat(63), "a".repeat(70).takeUtf8Bytes(63))
        assertEquals("Phone", "Phone".takeUtf8Bytes(63))
        assertEquals("aé", "aéé".takeUtf8Bytes(4))
        assertEquals("a", "a😀".takeUtf8Bytes(4))
    }

    @Test
    fun `the name the user gave is the one announced`() {
        assertEquals("Kitchen", ServerConfig(deviceName = "Kitchen").announcedName())
    }
}
