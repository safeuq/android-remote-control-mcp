package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.mcp.tools.McpToolUtils
import com.danielealbano.androidremotecontrolmcp.mcp.tools.NodeTargetResolver
import com.danielealbano.androidremotecontrolmcp.mcp.tools.WaitForIdleTool
import com.danielealbano.androidremotecontrolmcp.mcp.tools.getFreshWindows
import com.danielealbano.androidremotecontrolmcp.privacy.PrivacyToolGate
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementInfo
import com.danielealbano.androidremotecontrolmcp.services.accessibility.WindowData
import com.danielealbano.androidremotecontrolmcp.services.apps.AppManager
import com.danielealbano.androidremotecontrolmcp.services.mcp.AccessibilityToolDeps
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

internal typealias ToolHandler = suspend (CallToolRequest) -> CallToolResult

internal fun textOf(result: CallToolResult): String {
    val texts = result.content.filterIsInstance<TextContent>()
    return texts.joinToString("\n") { it.text }
}

/** Runs learned actions, one at a time, through the handlers of the tools they were recorded from. */
@Singleton
@Suppress("TooManyFunctions")
class ActionRunner
    @Inject
    constructor(
        private val accessibility: AccessibilityToolDeps,
        private val appManager: AppManager,
        private val waitForIdleTool: WaitForIdleTool,
        private val actionNodes: ActionNodes,
        private val privacyToolGate: PrivacyToolGate,
    ) {
        private val mutex = Mutex()

        /** Runs [block] unless an action is running, which is then left alone. */
        suspend fun <T> exclusively(block: suspend () -> T): T {
            if (!mutex.tryLock()) throw McpToolException.ActionFailed("An action is running: try again when it is done")
            try {
                return block()
            } finally {
                mutex.unlock()
            }
        }

        /** Opens [packageId] at its first screen, so an action always starts from the same place. */
        suspend fun openAtFirstScreen(packageId: String) {
            appManager.openApp(packageId, restart = true).onFailure { failure ->
                throw McpToolException.ActionFailed("Failed to open application '$packageId': ${failure.message}")
            }
            waitForIdle()
        }

        /**
         * Runs [action] with [values], by the name of the parameter, option or index. It stops at the first step that
         * fails, and never repeats a step that ran: a second click could do the task twice. [handlerOf] gives the
         * handler of a tool, null when the user has switched the tool off.
         */
        suspend fun run(
            action: LearnedAction,
            values: Map<String, String>,
            handlerOf: (String) -> ToolHandler?,
        ): CallToolResult =
            exclusively {
                openAtFirstScreen(action.packageId)
                val known = values.toMutableMap()
                action.steps.forEachIndexed { index, step ->
                    val error =
                        errorOf {
                            runStep(action, index, known, handlerOf).also { result ->
                                step.output?.let { known[it] = textOf(result) }
                            }
                        }
                    if (error != null) {
                        return@exclusively failed(
                            "Step ${index + 1} of ${action.steps.size} (${step.tool}) failed: $error\n" +
                                "The app is still on that screen. If the app has changed, repair the action: call " +
                                "learn_start with its name, the same parameter values and from_step ${index + 1}, " +
                                "then do the rest of the task.",
                        )
                    }
                }
                val verify = action.verify.copy(value = fillTemplate(action.verify.value, values))
                val error =
                    errorOf {
                        waitForIdle()
                        val found = lookFor(verify, null) { it > 0 }
                        if (found.matches.isEmpty()) throw notFound(verify, found)
                        null
                    }
                if (error == null) {
                    McpToolUtils.textResult(
                        "Action '${action.name}' is done: ${action.steps.size} steps, result checked.",
                    )
                } else {
                    failed(
                        "All ${action.steps.size} steps ran, but the expected result is not on screen: $error\n" +
                            "Read the screen before running the action again: it may have worked.",
                    )
                }
            }

        @Suppress("ReturnCount")
        private suspend fun runStep(
            action: LearnedAction,
            index: Int,
            values: Map<String, String>,
            handlerOf: (String) -> ToolHandler?,
        ): CallToolResult {
            val step = action.steps[index]
            val handler =
                handlerOf(step.tool)
                    ?: throw McpToolException.PermissionDenied("${step.tool} is switched off in Settings, MCP Tools")
            waitForIdle()
            val arguments = step.arguments.mapValues { (_, value) -> filled(value, values) }
            val target =
                step.target?.let { filled(it, values) } ?: return handler(requestOf(step.tool, arguments))
            if (step.option != null && !isNeeded(action, index, target, values)) {
                return McpToolUtils.textResult("Skipped")
            }
            // An index counts in the list as it was, so it is not used on another look at it
            val attempts = if (step.indexName in values) 1 else MOVED_NODE_ATTEMPTS
            repeat(attempts - 1) {
                try {
                    return handler(requestOf(step.tool, arguments + nodeIdOf(step, target)))
                } catch (_: McpToolException.NodeNotFound) {
                    // The node moved between finding it and using it, so the tool did nothing: find it again
                    waitForIdle()
                }
            }
            return handler(requestOf(step.tool, arguments + nodeIdOf(step, target)))
        }

        /**
         * True when the app shows the [target] of the optional step at [index], false when it went on without it. The
         * node of the next step may also be on the screen that a warning is about to cover, so it has to stay alone for
         * a while.
         */
        private suspend fun isNeeded(
            action: LearnedAction,
            index: Int,
            target: ActionSelector,
            values: Map<String, String>,
        ): Boolean {
            val step = action.steps[index]
            val next =
                action.nextWithout(index).orEmpty().mapNotNull { (tool, node) ->
                    node?.let { filled(it, values) to tool }
                }
            val needed =
                withTimeoutOrNull(TARGET_TIMEOUT_MS) {
                    var looksWithoutIt = 0
                    var shown = false
                    while (!shown && looksWithoutIt < LOOKS_BEFORE_SKIP) {
                        val windows = currentWindowsOrNull().orEmpty()
                        shown = actionNodes.matches(windows, target).isNotEmpty()
                        val wentOn = next.any { (node, tool) -> actionNodes.matches(windows, node, tool).isNotEmpty() }
                        looksWithoutIt = if (wentOn) looksWithoutIt + 1 else 0
                        if (!shown) delay(POLL_INTERVAL_MS)
                    }
                    shown
                } ?: throw McpToolException.ActionFailed(
                    "Neither this step's node nor the one after it is on screen after $TARGET_TIMEOUT_SECONDS seconds",
                )
            if (needed && step.option?.let { fillTemplate(it, values) } != "true") {
                throw McpToolException.ActionFailed(
                    "The app asks for something that is only done with '${step.optionName}' set to true, so it was " +
                        "left as it is. Read what it asks, and run the action again with '${step.optionName}' if " +
                        "that is wanted. The action needs no repair for this",
                )
            }
            return needed
        }

        /** The node [step] acts on: the match of [target] with the index it was given, or the only one. */
        private suspend fun nodeIdOf(
            step: ActionStep,
            target: ActionSelector,
        ): Pair<String, JsonElement> {
            // Not a number when this run was not given one
            val index = target.index?.toIntOrNull()
            val found = lookFor(target, step.tool) { if (index == null) it == 1 else it > index }
            val match = if (index == null) found.matches.singleOrNull() else found.matches.getOrNull(index)
            if (match != null) return actedOnIn(found, match, step.tool)
            if (found.matches.isEmpty()) throw notFound(target, found)
            val problem = if (index == null) "${found.matches.size} match" else "There is no match number $index"
            val advice =
                step.indexName?.let { "Run the action again with '$it' set to the number of the one you mean" }
                    ?: "This step takes no number: do the rest of the task yourself, or save the action again with " +
                    "this step in index_steps"
            throw McpToolException.ActionFailed(
                "$problem, and this step touched nothing. $advice. Only what is on screen is counted, and the " +
                    "order can change, so use a number right away:\n" + describe(found, step.tool),
            )
        }

        private fun actedOnIn(
            found: Found,
            match: ElementInfo,
            tool: String,
        ): Pair<String, JsonElement> {
            val node =
                actionNodes.actedOn(found.windows, match.id, tool)
                    ?: throw McpToolException.ActionFailed("The node found cannot be clicked")
            return NodeTargetResolver.PARAM_NODE_ID to JsonPrimitive(node.id)
        }

        /** A line per match: its index and the texts of its row, with Privacy Mode applied. */
        private suspend fun describe(
            found: Found,
            tool: String,
        ): String {
            val rows = found.matches.map { actionNodes.textsAround(found.windows, it.id, tool) }
            val safe = privacyToolGate.nodeTexts(found.windows, rows.flatten()).iterator()
            return rows
                .mapIndexed { index, texts ->
                    "$index: " + texts.map { safe.next().orEmpty().take(MAX_TEXT_LENGTH) }.joinToString(", ")
                }.joinToString("\n")
        }

        /** The nodes a selector matches in [windows], from the top of the screen down. */
        private class Found(
            val windows: List<WindowData>,
            val matches: List<ElementInfo>,
        )

        /** Looks for [selector] until the number of matches is [enough] or the time is up, and gives the last look. */
        private suspend fun lookFor(
            selector: ActionSelector,
            tool: String?,
            enough: (Int) -> Boolean,
        ): Found {
            var last = Found(emptyList(), emptyList())
            withTimeoutOrNull(TARGET_TIMEOUT_MS) {
                do {
                    val windows = currentWindowsOrNull().orEmpty()
                    val sorted =
                        actionNodes
                            .matches(windows, selector, tool)
                            .sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
                    val matches = if (tool != null) rowsOf(windows, sorted, tool) else sorted
                    last = Found(windows, matches)
                    val done = enough(matches.size)
                    if (!done) delay(POLL_INTERVAL_MS)
                } while (!done)
            }
            return last
        }

        /** [matches] without those [tool] cannot act on, and with one for each node it would act on. */
        private fun rowsOf(
            windows: List<WindowData>,
            matches: List<ElementInfo>,
            tool: String,
        ): List<ElementInfo> =
            matches
                .mapNotNull { match -> actionNodes.actedOn(windows, match.id, tool)?.let { it.id to match } }
                .distinctBy { (row, _) -> row }
                .map { (_, match) -> match }

        private fun notFound(
            selector: ActionSelector,
            found: Found,
        ) = McpToolException.ActionFailed(
            "${found.matches.size} nodes match by=${selector.by} after $TARGET_TIMEOUT_SECONDS seconds",
        )

        /** The windows on screen, or null while the screen changes and none can be read. */
        private fun currentWindowsOrNull(): List<WindowData>? =
            try {
                getFreshWindows(
                    accessibility.treeParser,
                    accessibility.accessibilityServiceProvider,
                    accessibility.nodeCache,
                ).windows
            } catch (_: McpToolException.ActionFailed) {
                null
            }

        // Its own time limit is no failure: a screen with a running animation is never still
        private suspend fun waitForIdle() {
            waitForIdleTool.execute(buildJsonObject { put("timeout", IDLE_TIMEOUT_MS) })
        }

        private fun requestOf(
            tool: String,
            arguments: Map<String, JsonElement>,
        ) = CallToolRequest(CallToolRequestParams(name = tool, arguments = JsonObject(arguments)))

        private fun filled(
            selector: ActionSelector,
            values: Map<String, String>,
        ) = selector.copy(
            value = fillTemplate(selector.value, values),
            index = selector.index?.let { fillTemplate(it, values) },
        )

        private fun filled(
            value: JsonElement,
            values: Map<String, String>,
        ): JsonElement =
            if (value is JsonPrimitive && value.isString) {
                JsonPrimitive(fillTemplate(value.content, values))
            } else {
                value
            }

        /** The error [block] ended with, thrown or returned, or null when it worked. */
        private suspend fun errorOf(block: suspend () -> CallToolResult?): String? =
            try {
                block()?.takeIf { it.isError == true }?.let(::textOf)
            } catch (toolFailure: McpToolException) {
                toolFailure.message ?: toolFailure::class.simpleName.orEmpty()
            }

        // Untrusted: a tool's own error can quote text from the screen
        private fun failed(text: String): CallToolResult = McpToolUtils.untrustedTextResult(text).copy(isError = true)

        private companion object {
            const val TARGET_TIMEOUT_MS = 10_000L
            const val IDLE_TIMEOUT_MS = 3_000L
            const val POLL_INTERVAL_MS = 250L
            const val TARGET_TIMEOUT_SECONDS = TARGET_TIMEOUT_MS / 1_000
            const val MAX_TEXT_LENGTH = 100
            const val MOVED_NODE_ATTEMPTS = 3

            // shortcut: a warning that takes longer than a second is missed, raise it when an app is that slow
            const val LOOKS_BEFORE_SKIP = 5
        }
    }
