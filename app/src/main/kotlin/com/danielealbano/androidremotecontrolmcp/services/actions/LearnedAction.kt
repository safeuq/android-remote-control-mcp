package com.danielealbano.androidremotecontrolmcp.services.actions

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Names the node a step acts on. The text of a `text` or `content_desc` selector may hold `{parameter}` parts. [index]
 * is the `{name}` a run may use to say which match to act on when there are several, counted from 0 down the screen.
 */
@Serializable
data class ActionSelector(
    val by: String,
    val value: String,
    val exactMatch: Boolean = true,
    val index: String? = null,
) {
    // The value is text read from the device, so it must not reach a log or an error
    override fun toString(): String = "ActionSelector(by=$by, exactMatch=$exactMatch)"
}

/**
 * One recorded tool call: [tool] on [target] (null for a tool without a node), with its other [arguments]. A step with
 * an [option], the `{name}` of a value of the run, is for something the app does not always show, such as a warning: it
 * is skipped when its target is not there, and otherwise done only when that value is `true`. What a step returns is
 * kept for the rest of the run under the name [output], so that the arguments of a later step can hold it as `{name}`.
 */
@Serializable
data class ActionStep(
    val tool: String,
    val target: ActionSelector? = null,
    val arguments: JsonObject = JsonObject(emptyMap()),
    val option: String? = null,
    val output: String? = null,
) {
    val optionName: String? get() = option?.removeSurrounding("{", "}")
    val indexName: String? get() = target?.index?.removeSurrounding("{", "}")
}

/**
 * A task learned once in the app [packageId]: its [steps], and the node that shows on screen once it worked. [title] is
 * what people see instead of [name], null for an action saved without one.
 */
@Serializable
data class LearnedAction(
    val name: String,
    val description: String,
    val packageId: String,
    val parameters: List<String>,
    val steps: List<ActionStep>,
    val verify: ActionSelector,
    val title: String? = null,
) {
    val options: Set<String> get() = steps.mapNotNullTo(LinkedHashSet()) { it.optionName }

    /** The names a run may give the number of a match under, one per step that takes one. */
    val indexes: List<String> get() = steps.mapNotNull { it.indexName }

    /** The names of what steps return, for the steps after them. */
    val outputs: List<String> get() = steps.mapNotNull { it.output }

    /**
     * The steps of which one is up next when the optional step at [index] is not needed: the optional ones after it and
     * the first that is always done, or [verify] at the end. Null when that step acts on no node, so it cannot tell.
     */
    fun nextWithout(index: Int): List<ActionStep>? {
        val after = steps.drop(index + 1)
        val optional = after.takeWhile { it.option != null }
        val next = after.getOrNull(optional.size) ?: ActionStep(tool = "", target = verify)
        return if (next.target == null) null else optional + next
    }
}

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

internal const val SCROLL_TO_NODE = "scroll_to_node"
internal const val OPEN_FILE = "open_file"
internal const val SEND_INTENT = "send_intent"
