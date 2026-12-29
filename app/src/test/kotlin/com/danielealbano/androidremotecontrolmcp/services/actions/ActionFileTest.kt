package com.danielealbano.androidremotecontrolmcp.services.actions

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ActionFile")
class ActionFileTest {
    private val flow = ActionSelector("text", "{flow}", index = "{which}")
    private val target = ActionSelector("text", "OK")
    private val action =
        LearnedAction(
            name = "delete_flow",
            description = "Delete a flow",
            packageId = "com.example.app",
            parameters = listOf("flow"),
            steps =
                listOf(
                    ActionStep("click_node", flow, option = "{accept}"),
                    ActionStep("click_node", target),
                    ActionStep("press_back"),
                ),
            verify = ActionSelector("text", "Deleted", exactMatch = false),
            title = "Delete a flow",
        )

    private fun decoded(vararg actions: LearnedAction) = ActionFile.decode(ActionFile.encode(actions.toList()))

    @Test
    fun `exported actions are read back the same`() {
        val untitled = action.copy(name = "other", title = null)

        assertEquals(listOf(action, untitled), decoded(action, untitled))
    }

    @Test
    fun `an intent may only open a file of a step before it`() {
        val open = ActionStep("open_file", arguments = arguments("path" to "Download/a.txt"), output = "file_uri")
        val send = ActionStep("send_intent", arguments = arguments("type" to "activity", "data" to "{file_uri}"))
        val plain = arguments("type" to "activity", "action" to "android.settings.SETTINGS")
        val refused =
            listOf(
                listOf(send),
                listOf(send, open),
                listOf(open.copy(output = null)),
                listOf(open, send.copy(arguments = plain)),
                listOf(open, send.copy(arguments = arguments("data" to "content://{file_uri}"))),
                listOf(open, send.copy(arguments = JsonObject(send.arguments + ("extras" to plain)))),
                listOf(open, send, open),
                listOf(open.copy(output = "../a")),
                listOf(ActionStep("press_back", output = "file_uri")),
            )

        val opening = action.copy(steps = listOf(open, send))
        assertEquals(listOf(opening), decoded(opening))
        refused.forEach { assertNull(decoded(action.copy(steps = it)), "$it") }
    }

    private fun arguments(vararg values: Pair<String, String>) =
        JsonObject(values.associate { (key, value) -> key to JsonPrimitive(value) })

    @Test
    fun `an action that could not have been recorded is refused`() {
        val refused =
            mapOf(
                "a tool that recording refuses" to action.copy(steps = listOf(ActionStep("shell_exec"))),
                "the same with a target" to action.copy(steps = listOf(ActionStep("shell_exec", target))),
                "a node tool without a target" to action.copy(steps = listOf(ActionStep("click_node"))),
                "no steps" to action.copy(steps = emptyList()),
                "a name that leaves the folder" to action.copy(name = "../config"),
                "an app that is no package name" to action.copy(packageId = "com.example\ncom.other"),
                "an unknown selector" to action.copy(verify = ActionSelector("xpath", "x")),
                "an option that is no name" to
                    action.copy(steps = listOf(ActionStep("click_node", target, option = "true"), action.steps[1])),
                "a name used twice" to action.copy(parameters = listOf("flow", "accept")),
            )

        assertNotNull(decoded(action))
        refused.forEach { (reason, wrong) -> assertNull(decoded(action.copy(name = "fine"), wrong), reason) }
    }

    @Test
    fun `a file without actions, with one twice or that is no such file is refused`() {
        assertNull(decoded())
        assertNull(decoded(action, action))
        listOf("", "{}", "hello", "[1]", "[{\"name\":\"a\"}]").forEach { assertNull(ActionFile.decode(it), it) }
    }
}
