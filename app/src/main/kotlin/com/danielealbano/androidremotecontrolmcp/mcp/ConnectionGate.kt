package com.danielealbano.androidremotecontrolmcp.mcp

import android.util.Log
import io.netty.channel.Channel
import io.netty.channel.ChannelHandler
import io.netty.channel.ChannelHandlerContext
import io.netty.channel.ChannelInboundHandlerAdapter
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Handler of a listening channel that closes a new connection before a byte of it is read (TLS included), unless
 * [accepts] takes the address of the device it arrived at.
 */
@ChannelHandler.Sharable
internal class ConnectionGate(
    private val accepts: (InetAddress) -> Boolean,
) : ChannelInboundHandlerAdapter() {
    override fun channelRead(
        context: ChannelHandlerContext,
        message: Any,
    ) {
        val connection = message as Channel
        val arrivedAt = (connection.localAddress() as? InetSocketAddress)?.address
        if (arrivedAt != null && accepts(arrivedAt)) {
            context.fireChannelRead(message)
        } else {
            Log.w(TAG, "Refused a connection that did not arrive over a local network")
            // Not registered with an event loop yet, so it cannot be closed the usual way
            connection.unsafe().closeForcibly()
        }
    }

    private companion object {
        const val TAG = "MCP:ConnectionGate"
    }
}
