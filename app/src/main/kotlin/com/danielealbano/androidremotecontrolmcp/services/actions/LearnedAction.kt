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

/**
 * One recorded tool call: [tool] on [target] (null for a tool without a node), with its other [arguments]. A step with
 * an [option] is for something the app does not always show, such as a warning: it is skipped when its target is not
 * there, and otherwise done only in a run that switches the option on.
 */
@Serializable
data class ActionStep(
    val tool: String,
    val target: ActionSelector? = null,
    val arguments: JsonObject = JsonObject(emptyMap()),
    val option: String? = null,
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
) {
    val options: Set<String> get() = steps.mapNotNullTo(LinkedHashSet()) { it.option }

    /**
     * The place of the step that picks what the action is about, or -1: the first that acts on a node a parameter
     * names. A scroll only brings nodes on screen, and an optional step may never run, so neither counts.
     */
    val pickingStep: Int get() =
        steps.indexOfFirst { step ->
            step.option == null && step.tool != SCROLL_TO_NODE && step.target?.let(::hasParameter) == true
        }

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

    private fun hasParameter(target: ActionSelector): Boolean =
        PARAMETER_PATTERN.findAll(target.value).any { it.groupValues[1] in parameters }
}

/** What one run is given: the [values] of the parameters, the options [switchedOn], and which match to pick. */
class ActionInput(
    val values: Map<String, String>,
    val switchedOn: Set<String> = emptySet(),
    val index: Int? = null,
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

internal const val SCROLL_TO_NODE = "scroll_to_node"
