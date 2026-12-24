package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityNodeData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.BoundsData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementFinder
import com.danielealbano.androidremotecontrolmcp.services.accessibility.WindowData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ActionNodes")
class ActionNodesTest {
    private val actionNodes = ActionNodes(ElementFinder())
    private val examples = mapOf("text" to "Example")

    private fun node(
        id: String,
        className: String = "View",
    ) = AccessibilityNodeData(id = id, className = className, bounds = BoundsData(0, 0, 1, 1), visible = true)

    private fun field(id: String) = node(id, "EditText").copy(editable = true, text = "Example")

    private fun screen(vararg nodes: AccessibilityNodeData): List<WindowData> {
        val root = node("root").copy(children = nodes.toList())
        return listOf(WindowData(windowId = 0, windowType = "APPLICATION", tree = root))
    }

    @Test
    fun `a field is never found by what it holds`() {
        val field = field("a")

        val selector = actionNodes.selectorFor(screen(field), field, "type_clear_text", examples, given = null)

        assertEquals(ActionSelector("class_name", "EditText"), selector)
    }

    @Test
    fun `one of two fields without a name has no selector`() {
        val field = field("a")

        assertNull(actionNodes.selectorFor(screen(field, field("b")), field, "type_clear_text", examples, given = null))
    }

    @Test
    fun `a label outside the clickable node does not stand for it`() {
        val button = node("button").copy(clickable = true)
        val label = node("label").copy(text = "Save")

        assertNull(actionNodes.selectorFor(screen(button, label), button, "click_node", examples, given = null))
        assertEquals(
            ActionSelector("text", "Save"),
            button.copy(children = listOf(label)).let {
                actionNodes.selectorFor(screen(it), it, "click_node", examples, given = null)
            },
        )
    }
}
