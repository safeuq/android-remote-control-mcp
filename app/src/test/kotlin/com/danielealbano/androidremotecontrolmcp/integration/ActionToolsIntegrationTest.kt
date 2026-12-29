package com.danielealbano.androidremotecontrolmcp.integration

import android.os.SystemClock
import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityNodeData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.BoundsData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementFinder
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ScreenInfo
import com.danielealbano.androidremotecontrolmcp.services.accessibility.WindowData
import com.danielealbano.androidremotecontrolmcp.services.intents.SendIntentRequest
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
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
    private lateinit var shown: AccessibilityNodeData
    private var warns = false
    private var looksBeforeWarning = 0
    private var noteOf: (Int) -> String = { "note $it" }
    private var done = 0
    private var switches = 1
    private val opened = mutableListOf<String>()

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
            nodeId.startsWith("row_") -> showFlow(flows[nodeId.removePrefix("row_").toInt()]).also { opened += nodeId }
            nodeId.startsWith("switch_") && warns -> showWarning(nodeId.removePrefix("switch_"))
            nodeId.startsWith("switch_") -> showFlow(nodeId.removePrefix("switch_").also(switchedOn::add))
            nodeId == "done" -> done++
            nodeId.startsWith("yes_") -> showFlow(nodeId.removePrefix("yes_").also(switchedOn::add))
        }
    }

    private fun showList() =
        show(
            flows.mapIndexed {
                index,
                flow,
                ->
                val title = node("title_$index", text = flow, child = node("note_$index", text = noteOf(index)))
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
                node("other", clickable = true, contentDescription = if (switches > 1) switchLabel else null),
                node("done", clickable = true, contentDescription = "Done"),
            ),
        )

    /** The warning comes up only after the screen before it was read [looksBeforeWarning] times. */
    private fun showWarning(flow: String) {
        showFlow(flow)
        val before = shown
        show(listOf(node("warning", text = "Really?"), node("yes_$flow", clickable = true, resourceId = "app:id/yes")))
        val after = shown
        var looks = 0
        every { deps.treeParser.parseTree(any(), any(), any()) } answers {
            if (looks++ < looksBeforeWarning) before else after
        }
    }

    private fun show(nodes: List<AccessibilityNodeData>) {
        shown = node("root").copy(children = nodes)
        McpIntegrationTestHelper.setupMultiWindowMock(deps, shown, SCREEN, packageName = PACKAGE)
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

    private suspend fun Client.startLearning(flow: String) =
        ok(
            "learn_start",
            "name" to "switch_on",
            "description" to "Switch a flow on",
            "package_id" to PACKAGE,
            "parameters" to mapOf("flow" to flow),
        )

    private suspend fun Client.learnSwitchOn() {
        startLearning("Test flow")
        ok("click_node", "node_id" to "row_0")
        ok("click_node", "node_id" to "switch_Test flow")
        ok(
            "learn_save",
            "verify_by" to "text",
            "verify_value" to "Test flow is on",
            "index_steps" to mapOf("1" to "which_flow", "2" to "which_switch"),
        )
    }

    @Test
    fun `an action that is switched off, alone or with its app, is hidden and cannot be used`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                val run = arrayOf("name" to "switch_on", "arguments" to mapOf("flow" to "Water plants"))
                listOf("switch_on", PACKAGE).forEach { name ->
                    deps.learnedActionStore.setOn(setOf(name), false)

                    assertEquals("[]", client.ok("list_actions"))
                    assertTrue(client.refused("run_action", *run).contains("switched"))
                    client.refused("delete_action", "name" to "switch_on")
                    client.refused(
                        "learn_start",
                        "name" to "switch_on",
                        "from_step" to 1,
                        "parameters" to mapOf("flow" to "Test flow"),
                    )

                    deps.learnedActionStore.setOn(setOf(name), true)
                }
                assertEquals(listOf("Test flow"), switchedOn)
                client.ok("run_action", *run)
            }
        }

    @Test
    fun `nothing is learned in an app that is switched off`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                deps.learnedActionStore.setOn(setOf(PACKAGE), false)

                client.refused("learn_start", "name" to "new", "description" to "d", "package_id" to PACKAGE)

                assertEquals("Nothing was being recorded.", client.ok("learn_cancel"))
            }
        }

    @Test
    fun `a title is saved, listed and kept by a repair that gives none`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                assertFalse(client.ok("list_actions").contains("title"))

                val examples = mapOf("flow" to "Test flow")
                val repair = arrayOf("name" to "switch_on", "from_step" to 3, "parameters" to examples)
                val verify = arrayOf("verify_by" to "text", "verify_value" to "Test flow is on")
                client.ok("learn_start", *repair)
                client.ok("learn_save", *verify, "title" to "Switch a flow on")
                client.ok("learn_start", *repair)
                client.ok("learn_save", *verify)

                assertTrue(client.ok("list_actions").contains("\"title\":\"Switch a flow on\""))
            }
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
    fun `an optional step is done when shown and allowed, and skipped when not shown`() =
        runTest {
            warns = true
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.startLearning("Test flow")
                client.ok("click_node", "node_id" to "row_0")
                client.ok("click_node", "node_id" to "switch_Test flow")
                client.ok("click_node", "node_id" to "yes_Test flow")
                val verify = arrayOf("verify_by" to "text", "verify_value" to "Test flow is on")
                listOf("4" to "accept", "x" to "accept", "3" to "flow").forEach { step ->
                    client.refused("learn_save", *verify, "optional_steps" to mapOf(step))
                }
                client.ok("learn_save", *verify, "optional_steps" to mapOf("3" to "accept"))
                assertTrue(client.ok("list_actions").contains("\"options\":[\"accept\"]"))
                switchedOn.clear()
                val water = mapOf("flow" to "Water plants")

                val text = client.refused("run_action", "name" to "switch_on", "arguments" to water)
                assertTrue(text.contains("only done with 'accept' set to true"), text)
                assertEquals(emptyList<String>(), switchedOn)

                client.ok("run_action", "name" to "switch_on", "arguments" to water + ("accept" to "true"))
                assertEquals(listOf("Water plants"), switchedOn)

                warns = false
                switchedOn.clear()
                client.ok("run_action", "name" to "switch_on", "arguments" to water)
                assertEquals(listOf("Water plants"), switchedOn)
                client.refused("run_action", "name" to "switch_on", "arguments" to water + ("accept" to "maybe"))
            }
        }

    @Test
    fun `a warning that comes up late stops the run before the next step, which is on both screens`() =
        runTest {
            warns = true
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.startLearning("Test flow")
                client.ok("click_node", "node_id" to "row_0")
                client.ok("click_node", "node_id" to "switch_Test flow")
                client.ok("click_node", "node_id" to "yes_Test flow")
                client.ok("click_node", "node_id" to "done")
                val verify = arrayOf("verify_by" to "text", "verify_value" to "Test flow")
                client.ok("learn_save", *verify, "optional_steps" to mapOf("3" to "accept"))
                looksBeforeWarning = LOOKS_BEFORE_LATE_WARNING
                done = 0
                val water = mapOf("flow" to "Water plants")

                val text = client.refused("run_action", "name" to "switch_on", "arguments" to water)
                assertTrue(text.contains("only done with 'accept' set to true"), text)
                assertEquals(0, done)

                warns = false
                client.ok("run_action", "name" to "switch_on", "arguments" to water)
                assertEquals(1, done)

                val repair = client.ok("learn_start", "name" to "switch_on", "parameters" to water, "from_step" to 2)
                assertTrue(repair.contains("3 (click_node, accept)"), repair)
            }
        }

    @Test
    fun `a row that matches twice counts once`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                noteOf = { flows[it] }
                opened.clear()

                val water = mapOf("flow" to "Water plants")
                client.ok("run_action", "name" to "switch_on", "arguments" to water)

                assertEquals(listOf("row_1"), opened)
            }
        }

    @Test
    fun `an index picks one of several matches, which are listed without it`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.learnSwitchOn()
                flows = listOf("Water plants", "Test flow", "Water plants")
                opened.clear()
                val water = mapOf("flow" to "Water plants")

                val text = client.refused("run_action", "name" to "switch_on", "arguments" to water)
                assertTrue(text.contains("'which_flow' set to the number"), text)
                assertTrue(text.contains("0: Water plants, note 0\n1: Water plants, note 2"), text)
                listOf("2", "-1", "x").forEach { number ->
                    val wrong = water + ("which_flow" to number)
                    client.refused("run_action", "name" to "switch_on", "arguments" to wrong)
                }
                assertEquals(emptyList<String>(), opened)

                client.ok("run_action", "name" to "switch_on", "arguments" to water + ("which_flow" to "1"))
                assertEquals(listOf("row_2"), opened)
                assertTrue(client.ok("list_actions").contains("\"indexes\":[\"which_flow\",\"which_switch\"]"))
            }
        }

    @Test
    fun `each step has its own index, and a saved step gets one without being recorded again`() =
        runTest {
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.startLearning("Test flow")
                client.ok("click_node", "node_id" to "row_0")
                client.ok("click_node", "node_id" to "switch_Test flow")
                val verify = arrayOf("verify_by" to "text", "verify_value" to "Test flow is on")
                client.ok("learn_save", *verify)
                flows = listOf("Water plants", "Water plants")
                switches = 2
                opened.clear()
                val water = mapOf("flow" to "Water plants")

                val text = client.refused("run_action", "name" to "switch_on", "arguments" to water)
                assertTrue(text.contains("takes no number"), text)

                showFlow("Test flow")
                client.ok(
                    "learn_start",
                    "name" to "switch_on",
                    "parameters" to mapOf("flow" to "Test flow"),
                    "from_step" to 3,
                )
                listOf("3" to "a", "1" to "flow").forEach { mark ->
                    client.refused("learn_save", *verify, "index_steps" to mapOf(mark))
                }
                client.refused("learn_save", *verify, "index_steps" to mapOf("1" to "which", "2" to "which"))
                client.ok("learn_save", *verify, "index_steps" to mapOf("1" to "which_flow", "2" to "which_switch"))
                switchedOn.clear()

                val numbers = mapOf("which_flow" to "1", "which_switch" to "0")
                client.ok("run_action", "name" to "switch_on", "arguments" to water + numbers)
                assertEquals(listOf("row_1"), opened)
                assertEquals(listOf("Water plants"), switchedOn)
            }
        }

    @Test
    fun `opening a file is two steps, and the second gets the address the first one returned`() =
        runTest {
            every { deps.sharedFileOpener.uriFor(any(), any(), null) } answers { "content://" + secondArg<String>() }
            coEvery { deps.intentDispatcher.sendIntent(any()) } answers {
                val data = firstArg<SendIntentRequest>().data.orEmpty()
                showFlow(data.removePrefix("content://Download/").removeSuffix(".flo"))
                Result.success(Unit)
            }
            McpIntegrationTestHelper.withTestApplication(deps) { client, _ ->
                client.ok(
                    "learn_start",
                    "name" to "import",
                    "description" to "Import a flow",
                    "package_id" to PACKAGE,
                    "parameters" to mapOf("flow" to "Test flow"),
                )
                val file = "path" to "Download/Test flow.flo"
                val intent = arrayOf("type" to "activity", "package" to PACKAGE)
                client.refused("send_intent", *intent, "data" to "content://Download/Test flow.flo")
                client.ok("open_file", file)
                client.refused("send_intent", *intent)
                // As a repair does, which has the step but not the address: no second step
                client.ok("open_file", file)
                client.ok("send_intent", *intent, "data" to "content://Download/Test flow.flo")
                client.ok("learn_save", "verify_by" to "text", "verify_value" to "Test flow")

                val steps =
                    deps.learnedActionStore
                        .find("import")
                        ?.steps
                        .orEmpty()
                val outputs = steps.map { it.tool to it.output }
                assertEquals(listOf("open_file" to "file_uri", "send_intent" to null), outputs)
                assertEquals(JsonPrimitive("{file_uri}"), steps[1].arguments["data"])

                client.ok("run_action", "name" to "import", "arguments" to mapOf("flow" to "Water plants"))

                coVerify {
                    deps.intentDispatcher.sendIntent(
                        SendIntentRequest(
                            type = "activity",
                            data = "content://Download/Water plants.flo",
                            packageName = PACKAGE,
                        ),
                    )
                }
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
        const val LOOKS_BEFORE_LATE_WARNING = 4
        val SCREEN = ScreenInfo(width = 1080, height = 2400, densityDpi = 420, orientation = "portrait")
    }
}
