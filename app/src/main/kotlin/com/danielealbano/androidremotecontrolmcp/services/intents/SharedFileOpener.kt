package com.danielealbano.androidremotecontrolmcp.services.intents

import android.Manifest
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.danielealbano.androidremotecontrolmcp.McpApplication
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.storage.MimeTypeUtils
import com.danielealbano.androidremotecontrolmcp.utils.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/**
 * Opens a file of the shared storage in another app, which gets read access to that file and nothing else.
 *
 * Reading files other apps made needs Android's "All files access": it is asked for when a file is to be opened
 * without it, never before. The errors do not name the file, whose real name may be hidden by Privacy Mode.
 */
class SharedFileOpener
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val denials: IntentDenialExplainer,
    ) {
        /**
         * Opens the file at [path], relative to the shared storage, in the app [packageName].
         *
         * @param activity The class of the screen that opens it, null to let the app choose.
         * @param mimeType The type of the file, null to go by its name.
         */
        fun open(
            path: String,
            packageName: String,
            activity: String?,
            mimeType: String?,
        ) {
            val file = sharedFile(path)
            if (!Environment.isExternalStorageManager()) {
                throw McpToolException.PermissionDenied("$ACCESS_NEEDED. ${askForAccess()}. $ACCESS_WARNING")
            }
            if (!file.isFile) {
                throw McpToolException.ActionFailed(
                    "There is no such file. The path starts in the shared storage, like Download/report.pdf, and " +
                        "Android keeps the files under Android/data and Android/obb to their own apps",
                )
            }
            val uri = FileProvider.getUriForFile(context, authority(context), file)
            val intent =
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mimeType ?: MimeTypeUtils.guessMimeType(file.name))
                    .setPackage(packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (activity != null) intent.setComponent(ComponentName.createRelative(packageName, activity))
            start(intent, packageName)
        }

        private fun start(
            intent: Intent,
            packageName: String,
        ) {
            try {
                context.startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Logger.w(TAG, "No screen of $packageName opens the file", e)
                throw McpToolException.ActionFailed(
                    "'$packageName' is not installed or has no screen that opens files of type '${intent.type}'. " +
                        "Give the mime_type the app expects, or the activity that opens the file",
                )
            } catch (e: SecurityException) {
                Logger.w(TAG, "Android refused to open the file in $packageName", e)
                throw McpToolException.ActionFailed(
                    denials.explain(e, "Permission denied: Android does not let the app open this file"),
                )
            }
        }

        private fun sharedFile(path: String): File {
            val root = Environment.getExternalStorageDirectory().canonicalFile
            // A path Android cannot resolve, such as one with a zero character, leads nowhere either
            val file = runCatching { File(root, path).canonicalFile }.getOrNull()
            if (file == null || !file.startsWith(root)) {
                throw McpToolException.InvalidParams("The path leaves the shared storage")
            }
            return file
        }

        // Tells where the user can give it. Android's page cannot show over the lock screen, so then a notification
        // that opens it waits for the user
        private fun askForAccess(): String {
            val page =
                Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.fromParts("package", context.packageName, null),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                return if (notifyAccessNeeded(page)) ASKED_BY_NOTIFICATION else NOT_ASKED
            }
            return try {
                context.startActivity(page)
                ASKED_ON_SCREEN
            } catch (e: ActivityNotFoundException) {
                Logger.w(TAG, "This device has no All files access page for a single app", e)
                NOT_ASKED
            }
        }

        private fun notifyAccessNeeded(page: Intent): Boolean {
            val permission = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            if (permission != PackageManager.PERMISSION_GRANTED) return false
            val body = context.getString(R.string.notification_all_files_access_body)
            val notification =
                NotificationCompat
                    .Builder(context, McpApplication.OAUTH_APPROVAL_CHANNEL_ID)
                    .setContentTitle(context.getString(R.string.notification_all_files_access_title))
                    .setContentText(body)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                    .setSmallIcon(R.drawable.ic_notification)
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(context, 0, page, PendingIntent.FLAG_IMMUTABLE))
                    .setGroup(McpApplication.OAUTH_APPROVAL_CHANNEL_ID)
                    .build()
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
            return true
        }

        companion object {
            private const val TAG = "MCP:SharedFileOpener"
            internal const val NOTIFICATION_ID = 1009
            private const val ACCESS_NEEDED = "This tool needs Android's \"All files access\" for this app"
            private const val ACCESS_WARNING =
                "Tell the user that shell commands run by this app, if those tools are switched on, can then read, " +
                    "change and delete every file in the shared storage"
            private const val ASKED_ON_SCREEN =
                "Its page is open on the device: ask the user to switch it on, then call the tool again"
            private const val ASKED_BY_NOTIFICATION =
                "The device is locked and shows a notification that opens its page: ask the user to switch it on, " +
                    "then call the tool again"
            private const val NOT_ASKED =
                "The device could not show the request: ask the user to switch it on in Android's settings, under " +
                    "Special app access, then call the tool again"

            /** The authority of the provider in the manifest that hands out the files. */
            internal fun authority(context: Context): String = context.packageName + ".sharedfiles"
        }
    }
