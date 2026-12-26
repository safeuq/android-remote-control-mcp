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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@DisplayName("SharedFileOpener")
class SharedFileOpenerTest {
    @TempDir
    lateinit var folder: File

    private val keyguard = mockk<KeyguardManager>()
    private val context = mockk<Context>()
    private val denials = mockk<IntentDenialExplainer>()
    private val fileUri = mockk<Uri>()
    private val opener = SharedFileOpener(context, denials)
    private lateinit var shared: File

    @BeforeEach
    fun setUp() {
        shared = File(folder, "shared").apply { mkdir() }
        File(shared, "Download").mkdir()
        File(shared, FLOW).writeText("flow")
        File(folder, "secret.txt").writeText("secret")

        mockkStatic(Log::class)
        every { Log.w(any<String>(), any<String>(), any()) } returns 0
        mockkStatic(Environment::class)
        every { Environment.isExternalStorageManager() } returns true
        every { Environment.getExternalStorageDirectory() } returns shared
        mockkStatic(FileProvider::class)
        every { FileProvider.getUriForFile(any(), any(), any()) } returns fileUri
        mockkStatic(Uri::class)
        every { Uri.fromParts(any(), any(), any()) } returns mockk()
        mockkStatic(ComponentName::class)
        every { ComponentName.createRelative(any<String>(), any()) } returns mockk()
        mockkConstructor(Intent::class)
        every { anyConstructed<Intent>().setDataAndType(any(), any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setPackage(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().setComponent(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().addFlags(any()) } answers { self as Intent }
        every { anyConstructed<Intent>().type } returns FLOW_TYPE
        every { context.packageName } returns "com.example.arc"
        every { context.startActivity(any()) } just Runs
        every { context.getSystemService(KeyguardManager::class.java) } returns keyguard
        every { keyguard.isKeyguardLocked } returns false
    }

    @AfterEach
    fun tearDown() = unmockkAll()

    @Test
    fun `the app gets read access to the file and to nothing else`() {
        opener.open(FLOW, APP, ".ImportActivity", FLOW_TYPE)

        verify { FileProvider.getUriForFile(context, "com.example.arc.sharedfiles", File(shared, FLOW).canonicalFile) }
        verify { anyConstructed<Intent>().setDataAndType(fileUri, FLOW_TYPE) }
        verify { anyConstructed<Intent>().setPackage(APP) }
        verify { ComponentName.createRelative(APP, ".ImportActivity") }
        verify {
            anyConstructed<Intent>().addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
        }
        verify(exactly = 1) { context.startActivity(any()) }
    }

    @Test
    fun `a path that leaves the shared storage is refused and asks for nothing`() {
        every { Environment.isExternalStorageManager() } returns false

        listOf("../secret.txt", "Download/../../secret.txt", "../shared-other/file").forEach { path ->
            assertThrows(McpToolException.InvalidParams::class.java) { opener.open(path, APP, null, null) }
        }
        verify(exactly = 0) { context.startActivity(any()) }
    }

    @Test
    fun `a link in the shared storage does not lead out of it`() {
        java.nio.file.Files.createSymbolicLink(
            File(shared, "link.txt").toPath(),
            File(folder, "secret.txt").toPath(),
        )

        assertThrows(McpToolException.InvalidParams::class.java) { opener.open("link.txt", APP, null, null) }
    }

    @Test
    fun `a missing file and a folder are refused without naming them`() {
        listOf("Download/none.flo", "Download").forEach { path ->
            val failure =
                assertThrows(McpToolException.ActionFailed::class.java) { opener.open(path, APP, null, null) }
            assertTrue(failure.message.orEmpty().startsWith("There is no such file"))
            assertFalse(failure.message.orEmpty().contains("none.flo"))
        }
    }

    @Test
    fun `an app that cannot open the file is named in the error`() {
        every { context.startActivity(any()) } throws ActivityNotFoundException()

        val failure = assertThrows(McpToolException.ActionFailed::class.java) { opener.open(FLOW, APP, null, null) }

        assertTrue(failure.message.orEmpty().contains(APP))
    }

    @Test
    fun `without the access Android's page opens and no file is sent`() {
        every { Environment.isExternalStorageManager() } returns false

        assertThrows(McpToolException.PermissionDenied::class.java) { opener.open(FLOW, APP, null, null) }

        verify { Uri.fromParts("package", "com.example.arc", null) }
        verify(exactly = 1) { context.startActivity(any()) }
        verify(exactly = 0) { FileProvider.getUriForFile(any(), any(), any()) }
    }

    @Test
    fun `on a locked device the page waits behind a notification`() {
        val manager = lockedDevice(notifications = PackageManager.PERMISSION_GRANTED)

        val failure = assertThrows(McpToolException.PermissionDenied::class.java) { opener.open(FLOW, APP, null, null) }

        assertTrue(failure.message.orEmpty().contains("shows a notification"))
        verify { manager.notify(SharedFileOpener.NOTIFICATION_ID, any()) }
        verify(exactly = 0) { context.startActivity(any()) }
    }

    @Test
    fun `on a locked device without notifications the error claims no request`() {
        val manager = lockedDevice(notifications = PackageManager.PERMISSION_DENIED)

        val failure = assertThrows(McpToolException.PermissionDenied::class.java) { opener.open(FLOW, APP, null, null) }

        assertTrue(failure.message.orEmpty().contains("could not show the request"))
        verify(exactly = 0) { manager.notify(any(), any()) }
    }

    private fun lockedDevice(notifications: Int): NotificationManagerCompat {
        every { Environment.isExternalStorageManager() } returns false
        every { keyguard.isKeyguardLocked } returns true
        every { context.getString(any()) } returns "text"
        val manager = mockk<NotificationManagerCompat>(relaxed = true)
        mockkStatic(ContextCompat::class, NotificationManagerCompat::class, PendingIntent::class)
        every { ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) } returns
            notifications
        every { NotificationManagerCompat.from(context) } returns manager
        every { PendingIntent.getActivity(any(), any(), any(), any()) } returns mockk()
        mockkConstructor(NotificationCompat.Builder::class)
        every { anyConstructed<NotificationCompat.Builder>().build() } returns mockk()
        return manager
    }

    private companion object {
        const val APP = "com.example.app"
        const val FLOW = "Download/Charge control.flo"
        const val FLOW_TYPE = "application/vnd.example.flow"
    }
}
