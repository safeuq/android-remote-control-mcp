package com.danielealbano.androidremotecontrolmcp.mcp.tools

import com.danielealbano.androidremotecontrolmcp.data.model.ToolPermissionsConfig
import com.danielealbano.androidremotecontrolmcp.services.mcp.ActionToolDeps
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Registers the learned action tools; they run the other tools through [registrar], so register them there first. */
fun registerActionTools(
    registrar: LoggedToolRegistrar,
    deps: ActionToolDeps,
    toolNamePrefix: String,
    perms: ToolPermissionsConfig,
) {
    val handlers = ActionToolHandlers(deps, registrar)

    fun add(
        toolName: String,
        description: String,
        schema: ToolSchema,
        handler: suspend (JsonObject?) -> CallToolResult,
    ) {
        if (!perms.isToolEnabled(toolName)) return
        registrar.addTool(toolName, "$toolNamePrefix$toolName", description, schema) { handler(it.arguments) }
    }

    registerLearnTools(handlers, toolNamePrefix, ::add)
    add(
        "list_actions",
        "List the learned actions: tasks inside apps that ${toolNamePrefix}run_action does with a single call. Look " +
            "here before doing a task in an app step by step.",
        schema(emptyList()) { stringProperty(ActionToolHandlers.PACKAGE_ID, "Only the actions of this app") },
    ) { handlers.listActions(it) }
    add(
        "run_action",
        "Run a learned action from ${toolNamePrefix}list_actions. The app is restarted at its first screen first, so " +
            "unsaved edits in it are lost. Stops at the first step that fails and says how to repair the action.",
        schema(listOf(ActionToolHandlers.NAME)) {
            stringProperty(ActionToolHandlers.NAME, "Name of the action")
            stringMapProperty(
                ActionToolHandlers.ARGUMENTS,
                "The value of each parameter of the action, by name, and \"true\" or \"false\" for its options, " +
                    "which are off when left out. Leave out its indexes at first: when several nodes match, the " +
                    "error lists them with the number to give, such as \"1\"",
            )
        },
    ) { handlers.runAction(it) }
    add(
        "delete_action",
        "Delete a learned action.",
        schema(listOf(ActionToolHandlers.NAME)) { stringProperty(ActionToolHandlers.NAME, "Name of the action") },
    ) { handlers.deleteAction(it) }
}

private fun registerLearnTools(
    handlers: ActionToolHandlers,
    toolNamePrefix: String,
    add: (String, String, ToolSchema, suspend (JsonObject?) -> CallToolResult) -> Unit,
) {
    add(
        "learn_start",
        "Start recording a task in an app as a learned action, for ${toolNamePrefix}run_action to repeat later with " +
            "other values. Restarts the app at its first screen; then do the task with the node, typing and key " +
            "tools. Every such call that succeeds becomes a step, so after a wrong turn use " +
            "${toolNamePrefix}learn_cancel and start again. Coordinate gestures and intents are refused while " +
            "recording. With from_step, repairs a saved action from that step on, from the screen shown now, " +
            "without restarting the app.",
        schema(listOf(ActionToolHandlers.NAME)) {
            stringProperty(ActionToolHandlers.NAME, "Name: lowercase letters, digits and underscores")
            stringProperty(ActionToolHandlers.DESCRIPTION, "What the action does (required for a new action)")
            stringProperty(ActionToolHandlers.PACKAGE_ID, "The app's package name (required for a new action)")
            stringMapProperty(
                ActionToolHandlers.PARAMETERS,
                "What changes from run to run, by parameter name, each with the example value you will use while " +
                    "recording (e.g. {\"flow\": \"Test flow\"}). At least 3 characters each, all different",
            )
            putJsonObject(ActionToolHandlers.FROM_STEP) {
                put("type", "integer")
                put("description", "Repair a saved action: keep the steps before this one and record the rest again")
            }
        },
    ) { handlers.learnStart(it) }
    add(
        "learn_save",
        "Finish recording and save the action. The verify selector names a node that is on screen now and shows that " +
            "the task worked; every run checks for it at the end. Pick one that is not there when the task fails.",
        schema(listOf(ActionToolHandlers.VERIFY_BY, ActionToolHandlers.VERIFY_VALUE)) {
            putJsonObject(ActionToolHandlers.VERIFY_BY) {
                put("type", "string")
                put("enum", JsonArray(ActionToolHandlers.SELECTOR_CRITERIA.map(::JsonPrimitive)))
                put("description", "Selector criteria")
            }
            stringProperty(ActionToolHandlers.VERIFY_VALUE, "Selector value: matches when contained, ignoring case")
            stringProperty(
                ActionToolHandlers.TITLE,
                "Always give a new action one: a short title for people, such as \"Delete a flow\", shown on the " +
                    "device. Left out in a repair, the action keeps the title it had",
            )
            stringMapProperty(
                ActionToolHandlers.OPTIONAL_STEPS,
                "Steps for something the app does not always show, such as a warning: the option that allows each, " +
                    "by step number (e.g. {\"3\": \"accept\"}). A run skips the step when the app does not show it, " +
                    "and stops there when it does and the option is not true",
            )
            stringMapProperty(
                ActionToolHandlers.INDEX_STEPS,
                "Steps whose node may have several matches later, such as rows of the same name: the argument that " +
                    "says which one, by step number (e.g. {\"2\": \"which_contact\", \"5\": \"which_chat\"})",
            )
        },
    ) { handlers.learnSave(it) }
    add(
        "learn_cancel",
        "Stop recording without saving.",
        schema(emptyList()) {},
    ) { handlers.learnCancel() }
}

private fun schema(
    required: List<String>,
    properties: JsonObjectBuilder.() -> Unit,
) = ToolSchema(properties = buildJsonObject(properties), required = required)

private fun JsonObjectBuilder.stringProperty(
    name: String,
    description: String,
) {
    putJsonObject(name) {
        put("type", "string")
        put("description", description)
    }
}

private fun JsonObjectBuilder.stringMapProperty(
    name: String,
    description: String,
) {
    putJsonObject(name) {
        put("type", "object")
        putJsonObject("additionalProperties") { put("type", "string") }
        put("description", description)
    }
}
