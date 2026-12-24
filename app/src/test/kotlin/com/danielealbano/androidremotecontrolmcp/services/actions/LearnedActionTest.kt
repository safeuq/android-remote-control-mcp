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
}
