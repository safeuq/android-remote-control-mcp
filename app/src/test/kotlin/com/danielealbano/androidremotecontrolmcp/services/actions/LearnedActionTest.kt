package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

@DisplayName("LearnedAction and its store")
class LearnedActionTest {
    @TempDir
    lateinit var folder: File

    private val action =
        LearnedAction(
            name = "set_description",
            description = "Set the description of a flow",
            packageId = "com.example.app",
            parameters = listOf("flow"),
            steps = listOf(ActionStep("click_node", ActionSelector("text", "{flow}"))),
            verify = ActionSelector("text", "Saved", exactMatch = false),
        )

    @Test
    fun `an optional step waits for each optional step after it and for the first that is always done`() {
        val first = ActionStep("click_node", ActionSelector("text", "Allow {flow}"), option = "{accept}")
        val second = first.copy(target = ActionSelector("text", "Really"))
        val open = action.steps.single()
        val steps = listOf(first, second, open.copy(tool = "scroll_to_node"), open)

        assertEquals(listOf(second, steps[2]), action.copy(steps = steps).nextWithout(0))
        assertEquals(listOf(action.verify), action.copy(steps = steps.take(2)).nextWithout(1)?.map { it.target })
        assertEquals(setOf("accept"), action.copy(steps = steps).options)
        assertNull(action.copy(steps = listOf(first, ActionStep("press_back"))).nextWithout(0))
    }

    @Test
    fun `an action saved before steps could be optional is still read`() {
        val old =
            """{"name":"old","description":"d","packageId":"p","parameters":[],
            "steps":[{"tool":"press_back"}],"verify":{"by":"text","value":"v"}}"""
        File(folder, "old.json").writeText(old)

        assertEquals(listOf(ActionStep("press_back")), LearnedActionStore(folder).find("old")?.steps)
    }

    @Test
    fun `a longer example wins over a shorter one inside it`() {
        val examples = mapOf("flow" to "Test", "text" to "Test text")

        assertEquals("{text} of {flow}", toTemplate("Test text of Test", examples))
    }

    @Test
    fun `a value that looks like a parameter is not filled in again`() {
        val values = mapOf("flow" to "{text}", "text" to "secret")

        assertEquals("{text} / secret / {other}", fillTemplate("{flow} / {text} / {other}", values))
    }

    @Test
    fun `a saved action is read back, replaced and deleted`() {
        val store = LearnedActionStore(File(folder, "actions"))
        assertEquals(emptyList<LearnedAction>(), store.list())

        store.save(action)
        assertEquals(action, LearnedActionStore(File(folder, "actions")).find(action.name))

        val changed = action.copy(description = "Changed")
        store.save(changed)
        assertEquals(listOf(changed), store.list())

        assertTrue(store.delete(action.name))
        assertFalse(store.delete(action.name))
        assertNull(store.find(action.name))
    }

    @Test
    fun `a name cannot leave the folder`() {
        val store = LearnedActionStore(File(folder, "actions"))

        listOf("../config", "a/b", "", "Name", "a".repeat(65)).forEach { name ->
            assertThrows(McpToolException.InvalidParams::class.java) { store.find(name) }
            assertThrows(McpToolException.InvalidParams::class.java) { store.delete(name) }
            assertThrows(McpToolException.InvalidParams::class.java) { store.save(action.copy(name = name)) }
        }
    }

    @Test
    fun `a broken file is an error, not a missing action`() {
        File(folder, "broken.json").writeText("{")

        assertThrows(McpToolException.InternalError::class.java) { LearnedActionStore(folder).find("broken") }
    }

    @Test
    fun `switches are kept until the action or the last one of its app is deleted`() {
        val directory = File(folder, "actions")
        val store = LearnedActionStore(directory)
        val other = action.copy(name = "other")
        listOf(action, other).forEach(store::save)

        store.setOn(setOf(action.name, action.packageId), false)
        assertEquals(setOf(action.name, action.packageId), LearnedActionStore(directory).switchedOff())
        assertEquals(2, store.list().size)

        store.delete(action.name)
        assertEquals(setOf(action.packageId), store.switchedOff())

        store.delete(other.name)
        assertEquals(emptySet<String>(), store.switchedOff())
    }

    @Test
    fun `an app stays off when another action cannot be read`() {
        val store = LearnedActionStore(folder)
        store.save(action)
        store.setOn(setOf(action.packageId), false)
        File(folder, "broken.json").writeText("{")

        assertTrue(store.delete(action.name))
        assertEquals(setOf(action.packageId), store.switchedOff())
    }
}
