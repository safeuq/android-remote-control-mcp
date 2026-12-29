package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.mcp.tools.ActionToolHandlers
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The file actions are exported to and imported from: a JSON array of them. */
internal object ActionFile {
    private val JSON = Json { ignoreUnknownKeys = true }
    private val PACKAGE = Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")
    private val PLACEHOLDER = Regex("\\{[a-z0-9_]{1,64}\\}")

    fun encode(actions: List<LearnedAction>): String = JSON.encodeToString(actions)

    /** The actions in [text], or null when it is no such file or one of them could not have been recorded here. */
    fun decode(text: String): List<LearnedAction>? =
        try {
            JSON.decodeFromString<List<LearnedAction>>(text).onEach(::requireRecordable).takeIf { actions ->
                actions.isNotEmpty() && actions.distinctBy { it.name }.size == actions.size
            }
        } catch (_: SerializationException) {
            null
        } catch (_: McpToolException) {
            null
        }

    // The file can come from anyone: without this it could run tools that recording refuses, such as shell_exec
    private fun requireRecordable(action: LearnedAction) {
        LearnedActionStore.requireValidName("name", action.name)
        action.parameters.forEach { LearnedActionStore.requireValidName("parameter name", it) }
        val placeholders = action.steps.flatMap { listOfNotNull(it.option, it.target?.index) }
        val selectors = action.steps.mapNotNull { it.target } + action.verify
        val recordable =
            PACKAGE.matches(action.packageId) &&
                action.steps.isNotEmpty() &&
                action.steps.all(::isRecordable) &&
                placeholders.all(PLACEHOLDER::matches) &&
                selectors.all { it.by in ActionToolHandlers.SELECTOR_CRITERIA && it.value.isNotEmpty() }
        if (!recordable) throw McpToolException.InvalidParams("'${action.name}' is not a recorded action")
        action.outputs.forEach { LearnedActionStore.requireValidName("output name", it) }
        requireUsableOutputs(action)
        requireOwnNames(action)
        requireUsableOptions(action, emptySet())
        val indexed = action.steps.indices.filterTo(mutableSetOf()) { action.steps[it].indexName != null }
        requireUsableIndexes(action, indexed)
    }

    private fun isRecordable(step: ActionStep): Boolean =
        if (step.target == null) step.tool in ActionRecorder.SCREEN_TOOLS else step.tool in ActionRecorder.NODE_TOOLS
}
