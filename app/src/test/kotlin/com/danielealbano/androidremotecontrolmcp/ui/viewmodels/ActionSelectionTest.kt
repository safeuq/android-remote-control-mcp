package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

@DisplayName("ActionSelection")
class ActionSelectionTest {
    // Two opened apps and a closed one between them
    private val rows =
        listOf(
            SelectableRow("app.one", listOf("a", "b", "c"), opened = true),
            SelectableRow("a", listOf("a")),
            SelectableRow("b", listOf("b")),
            SelectableRow("c", listOf("c")),
            SelectableRow("app.two", listOf("d", "e")),
            SelectableRow("app.three", listOf("f", "g"), opened = true),
            SelectableRow("f", listOf("f")),
            SelectableRow("g", listOf("g")),
        )

    private fun from(
        start: String,
        end: String,
    ) = ActionSelection().extendedTo(start, rows).extendedTo(end, rows).picked

    @Test
    fun `a range takes the rows between its ends, both ways, and a closed app with all of its actions`() {
        assertEquals(setOf("c", "d", "e", "f"), from("c", "f"))
        assertEquals(setOf("c", "d", "e", "f"), from("f", "c"))
    }

    @Test
    fun `a range that ends on an opened app takes all of its actions`() {
        assertEquals(setOf("c", "d", "e", "f", "g"), from("c", "app.three"))
    }

    @Test
    fun `a row that is gone starts no range`() {
        val selection = ActionSelection(setOf("x"), "x")

        assertEquals(setOf("x", "b"), selection.extendedTo("b", rows).picked)
        assertEquals(selection, selection.extendedTo("y", rows))
    }

    @Test
    fun `an app that is partly selected is selected whole first, then unselected`() {
        val whole = ActionSelection(setOf("a", "f"), "a").toggled(rows.first())

        assertEquals(setOf("a", "b", "c", "f"), whole.picked)
        assertEquals(setOf("f"), whole.toggled(rows.first()).picked)
    }
}
