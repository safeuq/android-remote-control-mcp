package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.mcp.tools.NodeResolution
import com.danielealbano.androidremotecontrolmcp.mcp.tools.NodeTarget
import com.danielealbano.androidremotecontrolmcp.mcp.tools.NodeTargetResolver
import com.danielealbano.androidremotecontrolmcp.mcp.tools.getFreshWindows
import com.danielealbano.androidremotecontrolmcp.privacy.PlaceholderSubstitutor
import com.danielealbano.androidremotecontrolmcp.services.mcp.AccessibilityToolDeps
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** What is being recorded: the action's own data, its example values by parameter name, and the steps so far. */
class Recording(
    val name: String,
    val description: String,
    val packageId: String,
    val examples: Map<String, String>,
    steps: List<ActionStep> = emptyList(),
    val title: String? = null,
) {
    internal val steps = steps.toMutableList()

    /** The name of each output, by what the step returned while recording. */
    internal val outputs = mutableMapOf<String, String>()

    /** Adds [step], which returned [result]. The same file opened again, as a repair has to, is no new step. */
    internal fun add(
        step: ActionStep,
        result: CallToolResult,
    ) {
        if (step.tool != OPEN_FILE) {
            steps += step
            return
        }
        val known = steps.firstOrNull { it.output != null && it.copy(output = null) == step }
        val output = known?.output ?: freeOutputName()
        if (known == null) steps += step.copy(output = output)
        outputs[textOf(result)] = output
    }

    private fun freeOutputName(): String =
        generateSequence(1) { it + 1 }
            .map { if (it == 1) FILE_OUTPUT else "${FILE_OUTPUT}_$it" }
            .first { name -> name !in examples && steps.none { it.output == name } }

    private companion object {
        const val FILE_OUTPUT = "file_uri"
    }
}

/**
 * Records the tool calls that make up a learned action. A singleton, because every MCP request has its own session:
 * there is one recording at a time, and it takes in the calls of every client.
 */
@Singleton
class ActionRecorder
    @Inject
    constructor(
        private val accessibility: AccessibilityToolDeps,
        private val targetResolver: NodeTargetResolver,
        private val substitutor: PlaceholderSubstitutor,
        private val actionNodes: ActionNodes,
    ) {
        /** Held for a whole recorded call, so steps keep the order they ran in and a save waits for the last one. */
        private val mutex = Mutex()

        @Volatile
        private var recording: Recording? = null

        suspend fun start(newRecording: Recording) =
            mutex.withLock {
                recording?.let {
                    throw McpToolException.InvalidParams(
                        "'${it.name}' is already being recorded: finish it with learn_save or drop it with " +
                            "learn_cancel",
                    )
                }
                recording = newRecording
            }

        /** Drops the recording and returns its name, or null when there was none. */
        suspend fun cancel(): String? =
            mutex.withLock {
                val name = recording?.name
                recording = null
                name
            }

        /**
         * Ends the recording: [store] gets the action, checked by [verify], which must be on screen now. By the
         * place of its step, [options] holds the option of each one that is not always needed, and [indexes] the name
         * a run gives the number of the match under. A null [title] keeps the one the action had.
         */
        suspend fun save(
            verify: ActionSelector,
            options: Map<Int, String>,
            indexes: Map<Int, String>,
            title: String?,
            store: LearnedActionStore,
        ): LearnedAction =
            mutex.withLock {
                val current = recording ?: throw McpToolException.InvalidParams("Nothing is being recorded")
                if (current.steps.isEmpty()) throw McpToolException.InvalidParams("No step has been recorded yet")
                val realValue = substitutor.substitute(verify.value)
                if (actionNodes.matches(currentWindows(), verify.copy(value = realValue)).isEmpty()) {
                    throw McpToolException.NodeNotFound("The verify selector matches nothing on screen now")
                }
                val action =
                    LearnedAction(
                        name = current.name,
                        description = current.description,
                        packageId = current.packageId,
                        parameters = current.examples.keys.toList(),
                        steps =
                            current.steps.mapIndexed { index, step ->
                                step.copy(
                                    target = indexes[index]?.let { step.target?.copy(index = "{$it}") } ?: step.target,
                                    option = options[index]?.let { "{$it}" } ?: step.option,
                                )
                            },
                        verify = templated(verify.copy(value = realValue), current.examples),
                        title = title ?: current.title,
                    )
                requireOwnNames(action)
                requireUsableOptions(action, options.keys)
                requireUsableIndexes(action, indexes.keys)
                store.save(action)
                recording = null
                action
            }

        /** Runs [handler] for [request], adding the call to the recording when there is one and the call succeeds. */
        @Suppress("ReturnCount")
        suspend fun record(
            toolName: String,
            request: CallToolRequest,
            handler: suspend (CallToolRequest) -> CallToolResult,
        ): CallToolResult {
            val name = recording?.name ?: return handler(request)
            if (toolName in REFUSED_TOOLS) {
                throw McpToolException.InvalidParams(
                    "$toolName cannot be part of the action '$name' being recorded: use the node, typing and key " +
                        "tools, or drop the recording with learn_cancel",
                )
            }
            if (toolName !in NODE_TOOLS && toolName !in SCREEN_TOOLS) return handler(request)
            return mutex.withLock {
                val current = recording ?: return@withLock handler(request)
                val target =
                    if (toolName in NODE_TOOLS) {
                        when (val named = nameTarget(toolName, request.arguments, current.examples)) {
                            is NamedTarget.Ambiguous -> return@withLock named.result
                            is NamedTarget.Named -> named.selector
                        }
                    } else {
                        null
                    }
                val arguments =
                    if (toolName == SEND_INTENT) {
                        fileIntentArguments(request.arguments.orEmpty(), current)
                    } else {
                        savedArguments(request.arguments, current.examples)
                    }
                val step = ActionStep(toolName, target, arguments)
                handler(request).also { if (it.isError != true) current.add(step, it) }
            }
        }

        private sealed interface NamedTarget {
            class Named(
                val selector: ActionSelector,
            ) : NamedTarget

            class Ambiguous(
                val result: CallToolResult,
            ) : NamedTarget
        }

        private suspend fun nameTarget(
            toolName: String,
            arguments: JsonObject?,
            examples: Map<String, String>,
        ): NamedTarget {
            val target = targetResolver.parse(arguments)
            val windows = currentWindows()
            val nodeId =
                when (val resolution = targetResolver.resolve(target, windows, toolName != "scroll_to_node")) {
                    is NodeResolution.Ambiguous -> return NamedTarget.Ambiguous(resolution.result)
                    is NodeResolution.Resolved -> resolution.nodeId
                }
            val node =
                targetResolver.nodeOf(windows, nodeId)
                    ?: throw McpToolException.NodeNotFound("Node '$nodeId' is not on screen any more: read it again")
            val given =
                (target as? NodeTarget.BySelector)?.selector?.let {
                    ActionSelector(it.by.lowercase(), it.value, it.exactMatch)
                }
            val selector =
                actionNodes.selectorFor(windows, node, toolName, examples, given)
                    ?: throw McpToolException.InvalidParams(
                        "Node '$nodeId' was not touched: it cannot be recorded, because no resource id, description " +
                            "or text tells it apart from the other nodes on screen. Use another node for this step",
                    )
            return NamedTarget.Named(templated(selector, examples))
        }

        private fun templated(
            selector: ActionSelector,
            examples: Map<String, String>,
        ): ActionSelector =
            if (selector.by in LABEL_CRITERIA) {
                selector.copy(value = toTemplate(selector.value, examples))
            } else {
                selector
            }

        private fun savedArguments(
            arguments: JsonObject?,
            examples: Map<String, String>,
        ): JsonObject =
            JsonObject(
                arguments.orEmpty().filterKeys { it !in TARGET_ARGUMENTS }.mapValues { (key, value) ->
                    if (key in TEXT_ARGUMENTS) savedText(value, examples) else value
                },
            )

        /** The [arguments] of an intent that opens a file, with the output of its step in place of the address. */
        private fun fileIntentArguments(
            arguments: Map<String, JsonElement>,
            current: Recording,
        ): JsonObject {
            val output = current.outputs[(arguments["data"] as? JsonPrimitive)?.contentOrNull]
            if (output == null || arguments.keys.any { it !in FILE_INTENT_ARGUMENTS }) {
                throw McpToolException.InvalidParams(
                    "send_intent can be part of the action '${current.name}' being recorded only to open a file: its " +
                        "data must be what open_file returned in this recording, and it takes no extras",
                )
            }
            return JsonObject(arguments + ("data" to JsonPrimitive("{$output}")))
        }

        // Privacy Mode's stand-ins are only known until the app restarts, so the real text is what gets saved
        private fun savedText(
            value: JsonElement,
            examples: Map<String, String>,
        ): JsonElement =
            if (value is JsonPrimitive && value.isString) {
                JsonPrimitive(toTemplate(substitutor.substitute(value.content), examples))
            } else {
                value
            }

        private fun currentWindows() =
            getFreshWindows(
                accessibility.treeParser,
                accessibility.accessibilityServiceProvider,
                accessibility.nodeCache,
            ).windows

        internal companion object {
            val NODE_TOOLS =
                setOf(
                    "click_node",
                    "long_click_node",
                    "tap_node",
                    "perform_node_action",
                    "scroll_to_node",
                    "scroll_node",
                    "type_append_text",
                    "type_insert_text",
                    "type_replace_text",
                    "type_clear_text",
                )

            /** Tools that act on no node, so there is none to find again. */
            val SCREEN_TOOLS = setOf("press_key", "press_back", "dismiss_keyboard", OPEN_FILE, SEND_INTENT)

            /** Tools that change the screen in a way a saved action cannot repeat on another screen or in one app. */
            val REFUSED_TOOLS =
                setOf(
                    "tap",
                    "long_press",
                    "double_tap",
                    "swipe",
                    "scroll",
                    "pinch",
                    "custom_gesture",
                    "open_app",
                    "close_app",
                    "open_uri",
                    "press_home",
                    "press_recents",
                    "open_notifications",
                    "open_quick_settings",
                    "lock_screen",
                    "set_clipboard",
                    "notification_open",
                    "shell_exec",
                    "shell_start",
                    "send_sms",
                    "place_call",
                    "run_action",
                )
            private val TARGET_ARGUMENTS =
                setOf(
                    NodeTargetResolver.PARAM_NODE_ID,
                    NodeTargetResolver.PARAM_BY,
                    NodeTargetResolver.PARAM_VALUE,
                    NodeTargetResolver.PARAM_EXACT_MATCH,
                )
            private val TEXT_ARGUMENTS = setOf("text", "search", "new_text", "path")
            private val LABEL_CRITERIA = setOf("text", "content_desc")
        }
    }
