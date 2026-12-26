package com.danielealbano.androidremotecontrolmcp.services.mcp

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.danielealbano.androidremotecontrolmcp.McpApplication
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.data.model.BindingAddress
import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import com.danielealbano.androidremotecontrolmcp.ui.MainActivity
import com.danielealbano.androidremotecontrolmcp.utils.NetworkUtils

/** The ongoing notification of the foreground service: where the server is reached, and Stop. */
internal fun mcpServerNotification(
    context: Context,
    status: ServerStatus,
    deviceIp: String?,
): Notification {
    val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    val openIntent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
    val stop = Intent(context, McpServerService::class.java).apply { action = McpServerService.ACTION_STOP }
    return NotificationCompat
        .Builder(context, McpApplication.MCP_SERVER_CHANNEL_ID)
        .setContentTitle(context.getString(R.string.notification_mcp_server_title))
        .setContentText(runningAddress(status, deviceIp))
        .setSmallIcon(R.drawable.ic_notification)
        .setContentIntent(openIntent)
        .addAction(0, context.getString(R.string.server_action_stop), PendingIntent.getService(context, 0, stop, flags))
        .setOngoing(true)
        .build()
}

/**
 * Where a running server is reached, `192.168.0.102:8080`: the address it listens on, or [deviceIp] when it listens
 * on all of them. Null when it does not run or the device has no address.
 */
internal fun runningAddress(
    status: ServerStatus,
    deviceIp: String?,
): String? {
    if (status !is ServerStatus.Running) return null
    val host = if (status.bindingAddress == BindingAddress.NETWORK.address) deviceIp else status.bindingAddress
    return host?.let { "${NetworkUtils.urlHost(it)}:${status.port}" }
}
