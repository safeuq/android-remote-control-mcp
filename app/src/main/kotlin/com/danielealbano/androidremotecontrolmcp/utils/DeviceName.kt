package com.danielealbano.androidremotecontrolmcp.utils

import android.os.Build
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig

/** The name this device is announced with: the one the user gave it, else its model. */
internal fun ServerConfig.announcedName(): String =
    deviceName.ifEmpty { Build.MODEL.orEmpty().takeUtf8Bytes(ServerConfig.MAX_DEVICE_NAME_BYTES) }

/** The longest start of this text that fits in [maxBytes] bytes of UTF-8, without cutting a character in two. */
internal fun String.takeUtf8Bytes(maxBytes: Int): String {
    var end = length
    while (substring(0, end).toByteArray().size > maxBytes) {
        end = offsetByCodePoints(end, -1)
    }
    return substring(0, end)
}
