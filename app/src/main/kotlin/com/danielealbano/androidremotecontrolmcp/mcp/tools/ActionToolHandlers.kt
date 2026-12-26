package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionInput
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionSelector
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
        val saved = deps.store.find(name)
        val fromStep = optionalInt(arguments, FROM_STEP)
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
        requireSameParameters(saved, examples)
        if (fromStep !in 1..saved.steps.size + 1) {
            throw McpToolException.InvalidParams("'$FROM_STEP' must be between 1 and ${saved.steps.size + 1}")
        }
        val kept = saved.steps.take(fromStep - 1)
        deps.recorder.start(Recording(name, saved.description, saved.packageId, examples, kept))
        return McpToolUtils.textResult(
            "Recording '$name' again from step $fromStep, with ${kept.size} steps kept. Do the rest of the task from " +
                "the screen shown now, then call learn_save." + droppedOptions(saved, fromStep),
        )
    }

    /** Tells which options the steps to be recorded again had, since a step saved without its option always runs. */
    private fun droppedOptions(
        saved: LearnedAction,
        fromStep: Int,
    ): String {
        val dropped =
            saved.steps.withIndex().drop(fromStep - 1).mapNotNull { (index, step) ->
                step.option?.let { "${index + 1} (${step.tool}, $it)" }
            }
        return if (dropped.isEmpty()) {
            ""
        } else {
            " These steps were optional, so give them in $OPTIONAL_STEPS again: ${dropped.joinToString()}."
        }
    }

    suspend fun learnSave(arguments: JsonObject?): CallToolResult {
        val by = requireNonEmpty(arguments, VERIFY_BY).lowercase()
        if (mapFindBy(by) == null) {
            throw McpToolException.InvalidParams("'$VERIFY_BY' must be one of: ${SELECTOR_CRITERIA.joinToString()}")
        }
        val verify = ActionSelector(by, requireNonEmpty(arguments, VERIFY_VALUE), exactMatch = false)
        val action = deps.recorder.save(verify, optionalSteps(arguments), deps.store)
        val steps =
            action.steps.mapIndexed { index, step ->
                "${index + 1}. ${step.tool}" + step.target?.let { " by ${it.by}" }.orEmpty() +
                    step.option?.let { ", only with $it" }.orEmpty()
            }
        return McpToolUtils.textResult("Saved '${action.name}':\n${steps.joinToString("\n")}")
    }

    suspend fun learnCancel(): CallToolResult {
        val name = deps.recorder.cancel()
        return McpToolUtils.textResult(if (name == null) "Nothing was being recorded." else "Dropped '$name'.")
    }

    fun listActions(arguments: JsonObject?): CallToolResult {
        val packageId = McpToolUtils.optionalString(arguments, PACKAGE_ID, "")
        val actions =
            buildJsonArray {
                deps.store.list().filter { packageId.isEmpty() || it.packageId == packageId }.forEach { action ->
                    add(
                        buildJsonObject {
                            put(NAME, action.name)
                            put(DESCRIPTION, action.description)
                            put(PACKAGE_ID, action.packageId)
                            put(PARAMETERS, JsonArray(action.parameters.map(::JsonPrimitive)))
                            if (action.options.isNotEmpty()) {
                                put(OPTIONS, JsonArray(action.options.map(::JsonPrimitive)))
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
        val given = realValues(arguments, ARGUMENTS)
        val values = given - action.options
        requireSameParameters(action, values)
        val switchedOn = action.options.filterTo(HashSet()) { isOn(it, given[it]) }
        val index = optionalInt(arguments, INDEX)
        if (index != null && (index < 0 || action.pickingStep < 0)) {
            throw McpToolException.InvalidParams(
                "'$INDEX' counts from 0, and only for an action with a parameter that names what to act on",
            )
        }
        return deps.runner.run(action, ActionInput(values, switchedOn, index), registrar::handlerOf)
    }

    private fun isOn(
        option: String,
        value: String?,
    ): Boolean =
        if (value == null) {
            false
        } else {
            value.toBooleanStrictOrNull() ?: throw McpToolException.InvalidParams("'$option' must be true or false")
        }

    /** The option of each step given as optional, by the step's place counted from 0. */
    private fun optionalSteps(arguments: JsonObject?): Map<Int, String> =
        realValues(arguments, OPTIONAL_STEPS)
            .onEach { (_, option) -> LearnedActionStore.requireValidName("option name", option) }
            .mapKeys { (step, _) ->
                step.toIntOrNull()?.minus(1)
                    ?: throw McpToolException.InvalidParams("'$step' in $OPTIONAL_STEPS is not the number of a step")
            }

    fun deleteAction(arguments: JsonObject?): CallToolResult {
        val name = McpToolUtils.requireString(arguments, NAME)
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
        values: Map<String, String>,
    ) {
        if (values.keys != action.parameters.toSet()) {
            val expected = action.parameters.ifEmpty { listOf("none") }.joinToString()
            val options = if (action.options.isEmpty()) "" else ", and these options: ${action.options.joinToString()}"
            throw McpToolException.InvalidParams("'${action.name}' takes exactly these parameters: $expected$options")
        }
    }

    private fun optionalInt(
        arguments: JsonObject?,
        key: String,
    ): Int? {
        val element = arguments?.get(key) ?: return null
        return (element as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?: throw McpToolException.InvalidParams("'$key' must be a whole number")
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
        const val DESCRIPTION = "description"
        const val PACKAGE_ID = "package_id"
        const val PARAMETERS = "parameters"
        const val ARGUMENTS = "arguments"
        const val FROM_STEP = "from_step"
        const val OPTIONS = "options"
        const val OPTIONAL_STEPS = "optional_steps"
        const val INDEX = "index"
        const val VERIFY_BY = "verify_by"
        const val VERIFY_VALUE = "verify_value"
        val SELECTOR_CRITERIA = listOf("text", "content_desc", "resource_id", "class_name")
        private const val MIN_EXAMPLE_LENGTH = 3
    }
}
