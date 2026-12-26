package com.danielealbano.androidremotecontrolmcp.integration

import android.os.SystemClock
import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityNodeData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.BoundsData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementFinder
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ScreenInfo
import com.danielealbano.androidremotecontrolmcp.services.accessibility.WindowData
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

/**
 * Learned actions against a small made-up app: a list of flows, a page per flow with its state, and a menu that
 * switches the flow on. Everything but the screen itself is real.
 */
@DisplayName("Learned action tools")
class ActionToolsIntegrationTest {
    private val deps = McpIntegrationTestHelper.createMockDependencies().copy(elementFinder = ElementFinder())
    private var clock = 0L

    private var flows = listOf("Test flow", "Water plants")
    private val switchedOn = mutableListOf<String>()
    private var switchLabel = "Switch on"

    @BeforeEach
    fun setUp() {
        McpIntegrationTestHelper.mockAndroidLog()
        mockkStatic(SystemClock::class)
        // Time jumps at every look at the clock, so waiting for a still screen ends at once
        every { SystemClock.elapsedRealtime() } answers { (clock + CLOCK_STEP_MS).also { clock = it } }
        coEvery { deps.appManager.openApp(PACKAGE, true) } answers {
            showList()
            Result.success(Unit)
        }
        coEvery { deps.actionExecutor.clickNode(any(), any<List<WindowData>>()) } answers {
            click(firstArg())
            Result.success(Unit)
        }
    }

    @AfterEach
    fun tearDown() {
        unmockkStatic(SystemClock::class)
        McpIntegrationTestHelper.unmockAndroidLog()
        deps.learnedActionStore.list().forEach { deps.learnedActionStore.delete(it.name) }
    }

    private fun click(nodeId: String) {
        when {
            nodeId.startsWith("row_") -> showFlow(flows[nodeId.removePrefix("row_").toInt()])
            nodeId.startsWith("switch_") -> showFlow(nodeId.removePrefix("switch_").also(switchedOn::add))
        }
    }

    private fun showList() =
        show(
            flows.mapIndexed {
                index,
                flow,
                ->
                val title = node("title_$index", text = flow)
                node("row_$index", clickable = true, resourceId = "app:id/row", child = title)
            },
        )

    private fun showFlow(flow: String) =
        show(
            listOf(
                node("name", text = flow),
                node("state", text = if (flow in switchedOn) "$flow is on" else "Off"),
                node("switch_$flow", clickable = true, contentDescription = switchLabel),
                node("plain_a", clickable = true),
            ),
        )

    private fun show(nodes: List<AccessibilityNodeData>) {
        val root = node("root").copy(children = nodes)
        McpIntegrationTestHelper.setupMultiWindowMock(deps, root, SCREEN, packageName = PACKAGE)
    }

    @Suppress("LongParameterList")
    private fun node(
        id: String,
        text: String? = null,
        contentDescription: String? = null,
        resourceId: String? = null,
        clickable: Boolean = false,
        child: AccessibilityNodeData? = null,
    ) = AccessibilityNodeData(
        id = id,
        className = "android.view.View",
        text = text,
        contentDescription = contentDescription,
        resourceId = resourceId,
        bounds = BoundsData(0, 0, 100, 100),
        clickable = clickable,
        enabled = true,
        visible = true,
        children = listOfNotNull(child),
    )

    private suspend fun Client.call(
        tool: String,
        vararg arguments: Pair<String, Any?>,
    ): Pair<Boolean, String> {
        val result = callTool(name = "android_$tool", arguments = mapOf(*arguments))
        return (result.isError != true) to (result.content.first() as TextContent).text
    }

    private suspend fun Client.ok(
        tool: String,
        vararg arguments: Pair<String, Any?>,
    ): String {
        val (worked, text) = call(tool, *arguments)
        assertTrue(worked, "$tool: $text")
        return text
    }

    private suspend fun Client.refused(
        tool: String,
        vararg arguments: Pair<String, Any?>,
    ): String {
        val (worked, text) = call(tool, *arguments)
        assertFalse(worked, "$tool should have failed: $text")
        return text
    }

    private suspend fun Client.learnSwitchOn() {
        ok(
            "learn_start",
            "name" to "switch_on",
            "description" to "Switch a flow on",
            "package_id" to PACKAGE,
            "parameters" to mapOf("flow" to "Test flow"),
        )
        ok("click_node", "node_id" to "row_0")
        ok("click_node", "node_id" to "switch_Test flow")
        ok("learn_save", "verify_by" to "text", "verify_value" to "Test flow is on")
    }

    @Test
    fun `an action learned with one flow runs with another`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                // The other flow is now in another place in the list
                flows = listOf("New first", "Water plants", "Test flow")

                val values = mapOf("flow" to "Water plants")
                val text = client.ok("run_action", "name" to "switch_on", "arguments" to values)

                assertTrue(text.contains("is done"), text)
                assertEquals(listOf("Test flow", "Water plants"), switchedOn)
                assertTrue(client.ok("list_actions", "package_id" to PACKAGE).contains("\"parameters\":[\"flow\"]"))
                assertEquals("[]", client.ok("list_actions", "package_id" to "com.other"))
            }
        }

    @Test
    fun `opening a file is a step whose path takes a parameter`() =
        runTest {
            every { deps.sharedFileOpener.open(any(), PACKAGE, null, null) } answers {
                showFlow(firstArg<String>().removePrefix("Download/").removeSuffix(".flo"))
            }
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.ok(
                    "learn_start",
                    "name" to "import",
                    "description" to "Import a flow",
                    "package_id" to PACKAGE,
                    "parameters" to mapOf("flow" to "Test flow"),
                )
                client.ok("open_file", "path" to "Download/Test flow.flo", "app" to PACKAGE)
                client.ok("learn_save", "verify_by" to "text", "verify_value" to "Test flow")

                client.ok("run_action", "name" to "import", "arguments" to mapOf("flow" to "Water plants"))

                verify { deps.sharedFileOpener.open("Download/Water plants.flo", PACKAGE, null, null) }
            }
        }

    @Test
    fun `the only row of a list is still found by its label, not by its resource id`() =
        runTest {
            flows = listOf("Test flow")
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()

                assertEquals(
                    listOf("text" to "{flow}", "content_desc" to "Switch on"),
                    deps.learnedActionStore
                        .find("switch_on")
                        ?.steps
                        ?.map { it.target?.by to it.target?.value },
                )
            }
        }

    @Test
    fun `a changed app stops the run at the changed step, which can be repaired`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                switchLabel = "Enable"
                val values = mapOf("flow" to "Water plants")

                val text = client.refused("run_action", "name" to "switch_on", "arguments" to values)
                assertTrue(text.contains("Step 2 of 2 (click_node) failed"), text)
                assertEquals(listOf("Test flow"), switchedOn)

                client.ok("learn_start", "name" to "switch_on", "parameters" to values, "from_step" to 2)
                client.ok("click_node", "by" to "content_desc", "value" to "Enable")
                client.ok("learn_save", "verify_by" to "text", "verify_value" to "Water plants is on")

                client.ok("run_action", "name" to "switch_on", "arguments" to mapOf("flow" to "Test flow"))
                assertEquals(listOf("Test flow", "Water plants", "Test flow"), switchedOn)
            }
        }

    @Test
    fun `a run whose result is not on screen fails, and its steps are not run again`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                val saved = requireNotNull(deps.learnedActionStore.find("switch_on"))
                deps.learnedActionStore.save(saved.copy(verify = saved.verify.copy(value = "Never shown")))

                val text =
                    client.refused("run_action", "name" to "switch_on", "arguments" to mapOf("flow" to "Water plants"))

                assertTrue(text.contains("expected result is not on screen"), text)
                assertEquals(listOf("Test flow", "Water plants"), switchedOn)
            }
        }

    @Test
    fun `what cannot be repeated is refused while recording, before it touches the phone`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.ok("learn_start", "name" to "a", "description" to "b", "package_id" to PACKAGE)
                client.refused("tap", "x" to 1, "y" to 1)
                client.refused("shell_exec", "command" to "true")
                client.refused("run_action", "name" to "a")
                client.refused("learn_start", "name" to "c", "description" to "b", "package_id" to PACKAGE)
                client.refused("learn_save", "verify_by" to "text", "verify_value" to "Test flow")
                client.ok("click_node", "node_id" to "row_0")
                val text = client.refused("click_node", "node_id" to "plain_a")

                assertTrue(text.contains("cannot be recorded"), text)
                coVerify(exactly = 0) { deps.actionExecutor.tap(any(), any()) }
                coVerify(exactly = 0) { deps.actionExecutor.clickNode("plain_a", any<List<WindowData>>()) }
                client.refused("learn_save", "verify_by" to "text", "verify_value" to "Not on screen")

                client.ok("learn_cancel")
                assertEquals("[]", client.ok("list_actions"))
                client.ok("click_node", "node_id" to "plain_a")
            }
        }

    @Test
    fun `wrong parameters are refused before the app is opened`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                client.refused("run_action", "name" to "switch_on")
                client.refused("run_action", "name" to "switch_on", "arguments" to mapOf("flw" to "Water plants"))
                client.refused("run_action", "name" to "missing")
                client.refused(
                    "learn_start",
                    "name" to "short",
                    "description" to "b",
                    "package_id" to PACKAGE,
                    "parameters" to mapOf("flow" to "ab"),
                )

                coVerify(exactly = 1) { deps.appManager.openApp(PACKAGE, true) }
                client.ok("delete_action", "name" to "switch_on")
                assertEquals("[]", client.ok("list_actions"))
            }
        }

    @Test
    fun `a step whose tool is switched off fails`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ -> client.learnSwitchOn() }
            val perms = ToolPermissionsConfig(disabledTools = setOf("click_node"))
            McpIntegrationTestHelper.withTestApplication(deps, perms = perms) { client, _ ->
                val text =
                    client.refused("run_action", "name" to "switch_on", "arguments" to mapOf("flow" to "Water plants"))

                assertTrue(text.contains("switched off"), text)
                assertEquals(listOf("Test flow"), switchedOn)
            }
        }

    private companion object {
        const val PACKAGE = "com.example.app"
        const val CLOCK_STEP_MS = 5_000L
        val SCREEN = ScreenInfo(width = 1080, height = 2400, densityDpi = 420, orientation = "portrait")
    }
}
