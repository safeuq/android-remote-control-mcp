package com.danielealbano.androidremotecontrolmcp.ui.screens

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionSelector
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionStep
import com.danielealbano.androidremotecontrolmcp.utils.UiText
import com.danielealbano.androidremotecontrolmcp.utils.uiText
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What [step] does, for people. Its values are marked, so [highlighted] can tell them from the sentence. */
@Suppress("CyclomaticComplexMethod")
internal fun stepText(step: ActionStep): UiText {
    val node = step.target?.let(::marked).orEmpty()

    fun argument(name: String) = mark((step.arguments[name] as? JsonPrimitive)?.contentOrNull.orEmpty())
    return when (step.tool) {
        "click_node", "tap_node" -> uiText(R.string.apps_step_tap, node)
        "long_click_node" -> uiText(R.string.apps_step_long_press, node)
        "perform_node_action" -> uiText(R.string.apps_step_node_action, argument("action"), node)
        "scroll_to_node" -> uiText(R.string.apps_step_scroll_to, node)
        "scroll_node" -> uiText(R.string.apps_step_scroll, node)
        "type_append_text", "type_insert_text" -> uiText(R.string.apps_step_type, argument("text"), node)
        "type_replace_text" -> uiText(R.string.apps_step_replace, argument("search"), argument("new_text"), node)
        "type_clear_text" -> uiText(R.string.apps_step_clear, node)
        "press_key" -> uiText(R.string.apps_step_press_key, argument("key"))
        "press_back" -> uiText(R.string.apps_step_back)
        "dismiss_keyboard" -> uiText(R.string.apps_step_close_keyboard)
        "open_file" -> uiText(R.string.apps_step_open_file, argument("path"))
        "send_intent" -> uiText(R.string.apps_step_send_file, mark(appOf(step)))
        else -> uiText(R.string.apps_step_other, mark(step.tool))
    }
}

/** The app the intent of [step] goes to: Android goes by the component when there is one. */
private fun appOf(step: ActionStep): String {
    val target = step.arguments["component"] ?: step.arguments["package"]
    return (target as? JsonPrimitive)?.contentOrNull.orEmpty().substringBefore('/')
}

/** The node [selector] names: its label, or the last part of its resource id or class name. */
internal fun marked(selector: ActionSelector): String =
    mark(
        when (selector.by) {
            "resource_id" -> selector.value.substringAfterLast('/')
            "class_name" -> selector.value.substringAfterLast('.')
            else -> selector.value
        },
    )

internal fun mark(value: String): String = START + value + END

/** [text] with its marked values in bold, and the `{name}` parts of those shown as [name] without the braces. */
internal fun highlighted(
    text: String,
    name: SpanStyle,
): AnnotatedString =
    buildAnnotatedString {
        var rest = text
        while (START in rest) {
            append(rest.substringBefore(START))
            val value = rest.substringAfter(START).substringBefore(END)
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                var plainFrom = 0
                PLACEHOLDER.findAll(value).forEach { match ->
                    append(value.substring(plainFrom, match.range.first))
                    withStyle(name) { append(" ${match.groupValues[1]} ") }
                    plainFrom = match.range.last + 1
                }
                append(value.substring(plainFrom))
            }
            rest = rest.substringAfter(START).substringAfter(END)
        }
        append(rest)
    }

// Characters of the private use area, which no app's text holds
private const val START = "\uE000"
private const val END = "\uE001"
private val PLACEHOLDER = Regex("\\{([a-z0-9_]+)\\}")
