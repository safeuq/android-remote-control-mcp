package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException

// What every action must hold, checked when it is recorded and when it comes from a file

internal fun requireOwnNames(action: LearnedAction) {
    val names = action.parameters + action.options + action.indexes
    val twice = names.firstOrNull { name -> names.count { it == name } > 1 } ?: return
    throw McpToolException.InvalidParams("'$twice' is used twice: give each parameter, option and index its own")
}

internal fun requireUsableIndexes(
    action: LearnedAction,
    marked: Set<Int>,
) {
    val unusable =
        marked.firstOrNull { index ->
            val step = action.steps.getOrNull(index)
            step?.target == null || step.tool == SCROLL_TO_NODE
        } ?: return
    throw McpToolException.InvalidParams(
        "Step ${unusable + 1} cannot take an index: only a step that acts on a node can, and not a scroll",
    )
}

internal fun requireUsableOptions(
    action: LearnedAction,
    marked: Set<Int>,
) {
    val unusable =
        (marked + action.steps.indices.filter { action.steps[it].option != null }).firstOrNull { index ->
            action.steps.getOrNull(index)?.target == null || action.nextWithout(index) == null
        }
    if (unusable != null) {
        throw McpToolException.InvalidParams(
            "Step ${unusable + 1} cannot be optional: it and the step after it must each act on a node, " +
                "which tells whether the step is needed",
        )
    }
}
