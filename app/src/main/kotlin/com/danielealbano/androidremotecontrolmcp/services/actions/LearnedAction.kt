package com.danielealbano.androidremotecontrolmcp.services.actions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** Names the node a step acts on. The text of a `text` or `content_desc` selector may hold `{parameter}` parts. */
@Serializable
data class ActionSelector(
    val by: String,
    val value: String,
    val exactMatch: Boolean = true,
) {
    // The value is text read from the device, so it must not reach a log or an error
    override fun toString(): String = "ActionSelector(by=$by, exactMatch=$exactMatch)"
}

/** One recorded tool call: [tool] on [target] (null for a tool without a node), with its other [arguments]. */
@Serializable
data class ActionStep(
    val tool: String,
    val target: ActionSelector? = null,
    val arguments: JsonObject = JsonObject(emptyMap()),
)

/** A task learned once in the app [packageId]: its [steps], and the node that shows on screen once it worked. */
@Serializable
data class LearnedAction(
    val name: String,
    val description: String,
    val packageId: String,
    val parameters: List<String>,
    val steps: List<ActionStep>,
    val verify: ActionSelector,
)

/** [text] with every example value of [examples] (by parameter name) replaced by `{parameter}`, longest first. */
internal fun toTemplate(
    text: String,
    examples: Map<String, String>,
): String {
    if (examples.isEmpty()) return text
    val byLength = examples.entries.sortedByDescending { it.value.length }
    val pattern = Regex(byLength.joinToString("|") { Regex.escape(it.value) })
    return pattern.replace(text) { match -> "{${byLength.first { it.value == match.value }.key}}" }
}

/** [template] with its `{parameter}` parts replaced by [values], in one pass: a value is never filled in again. */
internal fun fillTemplate(
    template: String,
    values: Map<String, String>,
): String = PARAMETER_PATTERN.replace(template) { match -> values[match.groupValues[1]] ?: match.value }

// The closing brace is escaped because Android's regex engine rejects a bare one
private val PARAMETER_PATTERN = Regex("\\{([a-z0-9_]+)\\}")
