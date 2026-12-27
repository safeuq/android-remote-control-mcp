package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

/** A row of the Apps tab: an action, or an app standing for all of its actions, whose [names] it selects. */
data class SelectableRow(
    val key: String,
    val names: List<String>,
    val opened: Boolean = false,
)

/** The actions [picked] in the Apps tab, and the row a range is counted from. */
data class ActionSelection(
    val picked: Set<String> = emptySet(),
    val anchor: String? = null,
) {
    /** Selects the row, or unselects it when all of it was selected. */
    fun toggled(row: SelectableRow): ActionSelection =
        if (picked.containsAll(row.names)) {
            copy(picked = picked - row.names.toSet())
        } else {
            ActionSelection(picked + row.names, row.key)
        }

    /** Selects every row from the last selected one to [key], or only that one when none was selected. */
    fun extendedTo(
        key: String,
        rows: List<SelectableRow>,
    ): ActionSelection {
        val end = rows.indexOfFirst { it.key == key }
        if (end < 0) return this
        val start = rows.indexOfFirst { it.key == anchor }.takeIf { it >= 0 } ?: end
        val range = rows.subList(minOf(start, end), maxOf(start, end) + 1)
        // An opened app that the range only passes counts by its own rows: the range may end before its last one
        val names = range.filter { it.key == key || !it.opened }.flatMap { it.names }
        return ActionSelection(picked + names, key)
    }
}
