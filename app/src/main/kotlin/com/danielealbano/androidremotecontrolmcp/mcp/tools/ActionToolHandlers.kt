package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionSelector
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionStep
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedAction
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedActionStore
import com.danielealbano.androidremotecontrolmcp.services.actions.Recording
import com.danielealbano.androidremotecontrolmcp.services.mcp.ActionToolDeps
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The learned action tools: record a task in an app once, then run it with a single call. */
@Suppress("TooManyFunctions")
internal class ActionToolHandlers(
    private val deps: ActionToolDeps,
    private val registrar: LoggedToolRegistrar,
) {
    suspend fun learnStart(arguments: JsonObject?): CallToolResult {
        val name = McpToolUtils.requireString(arguments, NAME)
        val examples = realValues(arguments, PARAMETERS)
        requireUsableExamples(examples)
        val saved = deps.store.find(name)?.also(::requireOn)
        val fromStep = optionalFromStep(arguments)
        return deps.runner.exclusively {
            if (fromStep == null) {
                recordNew(name, saved, examples, arguments)
            } else {
                resume(name, saved, examples, fromStep)
            }
        }
    }

    private suspend fun recordNew(
        name: String,
        saved: LearnedAction?,
        examples: Map<String, String>,
        arguments: JsonObject?,
    ): CallToolResult {
        if (saved != null) {
            throw McpToolException.InvalidParams(
                "There is already an action '$name'. Give $FROM_STEP to record it again from that step on, 1 for all " +
                    "of it: the old version stays until learn_save",
            )
        }
        val packageId = requireNonEmpty(arguments, PACKAGE_ID)
        requireAppOn(packageId)
        deps.recorder.start(Recording(name, requireNonEmpty(arguments, DESCRIPTION), packageId, examples))
        try {
            deps.runner.openAtFirstScreen(packageId)
        } catch (openFailure: McpToolException) {
            deps.recorder.cancel()
            throw openFailure
        }
        return McpToolUtils.textResult(
            "Recording '$name'. The app is at its first screen. Do the task now, using the example values exactly as " +
                "given, then call learn_save.",
        )
    }

    private suspend fun resume(
        name: String,
        saved: LearnedAction?,
        examples: Map<String, String>,
        fromStep: Int,
    ): CallToolResult {
        if (saved == null) throw McpToolException.InvalidParams("There is no action '$name'")
        requireSameParameters(saved, examples.keys)
        if (fromStep !in 1..saved.steps.size + 1) {
            throw McpToolException.InvalidParams("'$FROM_STEP' must be between 1 and ${saved.steps.size + 1}")
        }
        val kept = saved.steps.take(fromStep - 1)
        deps.recorder.start(Recording(name, saved.description, saved.packageId, examples, kept, saved.title))
        return McpToolUtils.textResult(
            "Recording '$name' again from step $fromStep, with ${kept.size} steps kept. Do the rest of the task from " +
                "the screen shown now, then call learn_save." + droppedMarks(saved, fromStep),
        )
    }

    /** Tells the options and indexes of the steps to be recorded again: a step saved without its option always runs. */
    private fun droppedMarks(
        saved: LearnedAction,
        fromStep: Int,
    ): String {
        fun dropped(
            key: String,
            nameOf: (ActionStep) -> String?,
        ): String {
            val steps =
                saved.steps.withIndex().drop(fromStep - 1).mapNotNull { (index, step) ->
                    nameOf(step)?.let { "${index + 1} (${step.tool}, $it)" }
                }
            return if (steps.isEmpty()) {
                ""
            } else {
                " These steps were in $key, so give them again: ${steps.joinToString()}."
            }
        }
        return dropped(OPTIONAL_STEPS) { it.optionName } + dropped(INDEX_STEPS) { it.indexName }
    }

    suspend fun learnSave(arguments: JsonObject?): CallToolResult {
        val by = requireNonEmpty(arguments, VERIFY_BY).lowercase()
        if (mapFindBy(by) == null) {
            throw McpToolException.InvalidParams("'$VERIFY_BY' must be one of: ${SELECTOR_CRITERIA.joinToString()}")
        }
        val verify = ActionSelector(by, requireNonEmpty(arguments, VERIFY_VALUE), exactMatch = false)
        val options = stepNames(arguments, OPTIONAL_STEPS)
        val title = McpToolUtils.optionalString(arguments, TITLE, "").trim().ifEmpty { null }
        val action = deps.recorder.save(verify, options, stepNames(arguments, INDEX_STEPS), title, deps.store)
        val steps =
            action.steps.mapIndexed { index, step ->
                "${index + 1}. ${step.tool}" + step.target?.let { " by ${it.by}" }.orEmpty() +
                    step.optionName?.let { ", only with $it" }.orEmpty() +
                    step.indexName?.let { ", match number in $it" }.orEmpty() +
                    step.output?.let { ", returns $it" }.orEmpty()
            }
        return McpToolUtils.textResult("Saved '${action.name}':\n${steps.joinToString("\n")}")
    }

    suspend fun learnCancel(): CallToolResult {
        val name = deps.recorder.cancel()
        return McpToolUtils.textResult(if (name == null) "Nothing was being recorded." else "Dropped '$name'.")
    }

    fun listActions(arguments: JsonObject?): CallToolResult {
        val packageId = McpToolUtils.optionalString(arguments, PACKAGE_ID, "")
        val off = deps.store.switchedOff()
        val listed =
            deps.store.list().filter {
                (packageId.isEmpty() || it.packageId == packageId) && it.packageId !in off && it.name !in off
            }
        val actions =
            buildJsonArray {
                listed.forEach { action ->
                    add(
                        buildJsonObject {
                            put(NAME, action.name)
                            action.title?.let { put(TITLE, it) }
                            put(DESCRIPTION, action.description)
                            put(PACKAGE_ID, action.packageId)
                            put(PARAMETERS, JsonArray(action.parameters.map(::JsonPrimitive)))
                            if (action.options.isNotEmpty()) {
                                put(OPTIONS, JsonArray(action.options.map(::JsonPrimitive)))
                            }
                            if (action.indexes.isNotEmpty()) {
                                put(INDEXES, JsonArray(action.indexes.map(::JsonPrimitive)))
                            }
                        },
                    )
                }
            }
        return McpToolUtils.textResult(Json.encodeToString(actions))
    }

    suspend fun runAction(arguments: JsonObject?): CallToolResult {
        val name = McpToolUtils.requireString(arguments, NAME)
        val action =
            deps.store.find(name)
                ?: throw McpToolException.InvalidParams("There is no action '$name': list_actions gives the saved ones")
        requireOn(action)
        val given = realValues(arguments, ARGUMENTS)
        requireSameParameters(action, given.keys - action.options - action.indexes)
        action.options.forEach { requireSwitch(it, given[it]) }
        action.indexes.forEach { requireIndex(it, given[it]) }
        return deps.runner.run(action, given, registrar::handlerOf)
    }

    private fun requireOn(action: LearnedAction) {
        requireAppOn(action.packageId)
        if (action.name in deps.store.switchedOff()) {
            throw McpToolException.PermissionDenied("The user has switched '${action.name}' off in the Apps tab")
        }
    }

    private fun requireAppOn(packageId: String) {
        if (packageId in deps.store.switchedOff()) {
            throw McpToolException.PermissionDenied(
                "The user has switched the learned actions of '$packageId' off in the Apps tab",
            )
        }
    }

    private fun requireIndex(
        name: String,
        value: String?,
    ) {
        if (value != null && (value.toIntOrNull() ?: -1) < 0) {
            throw McpToolException.InvalidParams("'$name' must be a whole number, counted from 0")
        }
    }

    private fun requireSwitch(
        name: String,
        value: String?,
    ) {
        if (value != null && value.toBooleanStrictOrNull() == null) {
            throw McpToolException.InvalidParams("'$name' must be true or false")
        }
    }

    /** The name each step is given in the object [key], by the step's place counted from 0. */
    private fun stepNames(
        arguments: JsonObject?,
        key: String,
    ): Map<Int, String> =
        realValues(arguments, key)
            .onEach { (_, name) -> LearnedActionStore.requireValidName("name in $key", name) }
            .mapKeys { (step, _) ->
                step.toIntOrNull()?.minus(1)
                    ?: throw McpToolException.InvalidParams("'$step' in $key is not the number of a step")
            }

    fun deleteAction(arguments: JsonObject?): CallToolResult {
        val name = McpToolUtils.requireString(arguments, NAME)
        try {
            deps.store.find(name)?.let(::requireOn)
        } catch (_: McpToolException.InternalError) {
            // An action that cannot be read can still be deleted
        }
        val deleted = deps.store.delete(name)
        return McpToolUtils.textResult(if (deleted) "Deleted '$name'." else "There is no action '$name'.")
    }

    /** The strings of the object [key], with Privacy Mode's stand-ins replaced by the text they stand for. */
    private fun realValues(
        arguments: JsonObject?,
        key: String,
    ): Map<String, String> {
        val element = arguments?.get(key) ?: return emptyMap()
        val values = element as? JsonObject ?: throw McpToolException.InvalidParams("'$key' must be an object")
        return values.keys.associateWith { deps.placeholderSubstitutor.substitute(requireNonEmpty(values, it)) }
    }

    private fun requireUsableExamples(examples: Map<String, String>) {
        examples.keys.forEach { LearnedActionStore.requireValidName("parameter name", it) }
        // A short or repeated value would also be found in labels that have nothing to do with the parameter
        if (examples.values.any { it.length < MIN_EXAMPLE_LENGTH } || examples.values.toSet().size != examples.size) {
            throw McpToolException.InvalidParams(
                "Every example value needs at least $MIN_EXAMPLE_LENGTH characters and must differ from the others",
            )
        }
    }

    private fun requireSameParameters(
        action: LearnedAction,
        names: Set<String>,
    ) {
        if (names != action.parameters.toSet()) {
            val expected = action.parameters.ifEmpty { listOf("none") }.joinToString()
            val extra = (action.options + action.indexes).joinToString().ifEmpty { "none" }
            throw McpToolException.InvalidParams(
                "'${action.name}' takes exactly these parameters: $expected. It may also be given: $extra",
            )
        }
    }

    private fun optionalFromStep(arguments: JsonObject?): Int? {
        val element = arguments?.get(FROM_STEP) ?: return null
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: throw McpToolException.InvalidParams("'$FROM_STEP' must be a whole number")
    }

    private fun requireNonEmpty(
        arguments: JsonObject?,
        key: String,
    ): String =
        McpToolUtils.requireString(arguments, key).ifEmpty {
            throw McpToolException.InvalidParams("Parameter '$key' must be non-empty")
        }

    companion object {
        const val NAME = "name"
        const val TITLE = "title"
        const val DESCRIPTION = "description"
        const val PACKAGE_ID = "package_id"
        const val PARAMETERS = "parameters"
        const val ARGUMENTS = "arguments"
        const val FROM_STEP = "from_step"
        const val OPTIONS = "options"
        const val OPTIONAL_STEPS = "optional_steps"
        const val INDEXES = "indexes"
        const val INDEX_STEPS = "index_steps"
        const val VERIFY_BY = "verify_by"
        const val VERIFY_VALUE = "verify_value"
        val SELECTOR_CRITERIA = listOf("text", "content_desc", "resource_id", "class_name")
        private const val MIN_EXAMPLE_LENGTH = 3
    }
}
