package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

// What every action must hold, checked when it is recorded and when it comes from a file

internal fun requireOwnNames(action: LearnedAction) {
    val names = action.parameters + action.options + action.indexes + action.outputs
    val twice = names.firstOrNull { name -> names.count { it == name } > 1 } ?: return
    throw McpToolException.InvalidParams("'$twice' is used twice: give each its own name")
}

/** What a recorded intent may hold: only what opens a file in an app, and no extras, which could ask for anything. */
internal val FILE_INTENT_ARGUMENTS = setOf("type", "action", "data", "component", "package", "flags")

/** A step may return only a file to open, and an intent may only open one that a step before it returned. */
internal fun requireUsableOutputs(action: LearnedAction) {
    val made = mutableSetOf<String>()
    action.steps.forEachIndexed { index, step ->
        val usable =
            when (step.tool) {
                OPEN_FILE -> step.output != null
                SEND_INTENT -> step.output == null && opensOneOf(made, step.arguments)
                else -> step.output == null
            }
        if (!usable) throw McpToolException.InvalidParams("Step ${index + 1} does not open a file of a step before it")
        step.output?.let { made += it }
    }
}

private fun opensOneOf(
    names: Set<String>,
    arguments: JsonObject,
): Boolean {
    val data = (arguments["data"] as? JsonPrimitive)?.contentOrNull
    return arguments.keys.all { it in FILE_INTENT_ARGUMENTS } && names.any { data == "{$it}" }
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
