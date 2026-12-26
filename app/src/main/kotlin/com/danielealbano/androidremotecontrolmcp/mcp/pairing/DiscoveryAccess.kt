package com.danielealbano.androidremotecontrolmcp.mcp.pairing

import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputers

/** What the main listener needs with Auto-discovery, where only approved computers may connect to it. */
class DiscoveryAccess(
    val deviceId: String,
    val deviceName: String,
    val pairing: Pairing,
    val computers: PairedComputers,
    val addresses: () -> List<String>,
)
