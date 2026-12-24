package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.mcp.tools.McpToolUtils
import com.danielealbano.androidremotecontrolmcp.mcp.tools.NodeTargetResolver
import com.danielealbano.androidremotecontrolmcp.mcp.tools.WaitForIdleTool
import com.danielealbano.androidremotecontrolmcp.mcp.tools.getFreshWindows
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
         * Runs [action] with [values], the value of each of its parameters. It stops at the first step that fails,
         * and never repeats a step that ran: a second click could do the task twice. [handlerOf] gives the handler of
         * a tool, null when the user has switched the tool off.
         */
        suspend fun run(
            action: LearnedAction,
            values: Map<String, String>,
            handlerOf: (String) -> ToolHandler?,
        ): CallToolResult =
            exclusively {
                openAtFirstScreen(action.packageId)
                action.steps.forEachIndexed { index, step ->
                    val error = errorOf { runStep(step, values, handlerOf) }
                    if (error != null) {
                        return@exclusively failed(
                            "Step ${index + 1} of ${action.steps.size} (${step.tool}) failed: $error\n" +
                                "The app is still on that screen. To repair the action, call learn_start with its " +
                                "name, the same parameter values and from_step ${index + 1}, then do the rest of " +
                                "the task.",
                        )
                    }
                }
                val verify = action.verify.copy(value = fillTemplate(action.verify.value, values))
                val error =
                    errorOf {
                        waitForIdle()
                        awaitMatch(verify, null) { it > 0 }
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
            step: ActionStep,
            values: Map<String, String>,
            handlerOf: (String) -> ToolHandler?,
        ): CallToolResult {
            val handler =
                handlerOf(step.tool)
                    ?: throw McpToolException.PermissionDenied("${step.tool} is switched off in Settings, MCP Tools")
            waitForIdle()
            val arguments = step.arguments.mapValues { (_, value) -> filled(value, values) }
            val target =
                step.target?.let { it.copy(value = fillTemplate(it.value, values)) }
                    ?: return handler(requestOf(step.tool, arguments))
            repeat(MOVED_NODE_ATTEMPTS - 1) {
                try {
                    return handler(requestOf(step.tool, arguments + nodeIdOf(target, step.tool)))
                } catch (_: McpToolException.NodeNotFound) {
                    // The node moved between finding it and using it, so the tool did nothing: find it again
                    waitForIdle()
                }
            }
            return handler(requestOf(step.tool, arguments + nodeIdOf(target, step.tool)))
        }

        private suspend fun nodeIdOf(
            target: ActionSelector,
            tool: String,
        ): Pair<String, JsonElement> {
            val (windows, matchId) = awaitMatch(target, tool) { it == 1 }
            val node =
                actionNodes.actedOn(windows, matchId, tool)
                    ?: throw McpToolException.ActionFailed("The node found by ${target.by} cannot be clicked")
            return NodeTargetResolver.PARAM_NODE_ID to JsonPrimitive(node.id)
        }

        /** Waits for a screen where the number of nodes [selector] matches is [accepted], and returns the first. */
        private suspend fun awaitMatch(
            selector: ActionSelector,
            tool: String?,
            accepted: (Int) -> Boolean,
        ): Pair<List<WindowData>, String> {
            var lastCount = 0
            return withTimeoutOrNull(TARGET_TIMEOUT_MS) {
                var found: Pair<List<WindowData>, String>? = null
                while (found == null) {
                    val windows = currentWindowsOrNull().orEmpty()
                    val matches = actionNodes.matches(windows, selector, tool)
                    lastCount = matches.size
                    if (accepted(lastCount)) found = windows to matches.first().id else delay(POLL_INTERVAL_MS)
                }
                found
            } ?: throw McpToolException.ActionFailed(
                "$lastCount nodes match by=${selector.by} after ${TARGET_TIMEOUT_MS / MS_PER_SECOND} seconds",
            )
        }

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
                block()?.takeIf { it.isError == true }?.let { result ->
                    result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text }
                }
            } catch (toolFailure: McpToolException) {
                toolFailure.message ?: toolFailure::class.simpleName.orEmpty()
            }

        // Untrusted: a tool's own error can quote text from the screen
        private fun failed(text: String): CallToolResult = McpToolUtils.untrustedTextResult(text).copy(isError = true)

        private companion object {
            const val TARGET_TIMEOUT_MS = 10_000L
            const val IDLE_TIMEOUT_MS = 3_000L
            const val POLL_INTERVAL_MS = 250L
            const val MS_PER_SECOND = 1_000L
            const val MOVED_NODE_ATTEMPTS = 3
        }
    }
