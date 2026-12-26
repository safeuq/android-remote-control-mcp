package com.danielealbano.androidremotecontrolmcp.services.actions

import com.danielealbano.androidremotecontrolmcp.mcp.tools.mapFindBy
import com.danielealbano.androidremotecontrolmcp.services.accessibility.AccessibilityNodeData
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementFinder
import com.danielealbano.androidremotecontrolmcp.services.accessibility.ElementInfo
import com.danielealbano.androidremotecontrolmcp.services.accessibility.WindowData
import javax.inject.Inject

/** Turns the node a step acted on into a selector that finds it again, and back. */
class ActionNodes
    @Inject
    constructor(
        private val elementFinder: ElementFinder,
    ) {
        /** The nodes [selector] matches; `scroll_to_node` is the one [tool] whose target may be off screen. */
        fun matches(
            windows: List<WindowData>,
            selector: ActionSelector,
            tool: String? = null,
        ): List<ElementInfo> {
            val findBy = requireNotNull(mapFindBy(selector.by)) { "Unknown selector criteria '${selector.by}'" }
            return elementFinder
                .findElements(windows, findBy, selector.value, selector.exactMatch)
                .filter { it.visible || tool == SCROLL_TO_NODE }
        }

        /**
         * The node [tool] acts on when its selector matches [nodeId]: for a click, the nearest clickable node that
         * holds it, because a list row or menu entry often has no name of its own, only a label inside.
         */
        fun actedOn(
            windows: List<WindowData>,
            nodeId: String,
            tool: String,
        ): AccessibilityNodeData? {
            val path = windows.firstNotNullOfOrNull { pathTo(it.tree, nodeId) } ?: return null
            return when (tool) {
                CLICK_NODE -> path.lastOrNull { it.clickable }
                LONG_CLICK_NODE -> path.lastOrNull { it.longClickable }
                else -> path.last()
            }
        }

        /** The texts, each with its node's id, that tell the match [nodeId] apart: those of the row [tool] acts on. */
        fun textsAround(
            windows: List<WindowData>,
            nodeId: String,
            tool: String,
        ): List<Pair<String, String>> {
            val row = actedOn(windows, nodeId, tool) ?: return emptyList()
            return (listOf(row) + descendants(row)).flatMap { node ->
                listOfNotNull(node.text, node.contentDescription).filter { it.isNotBlank() }.map { it to node.id }
            }
        }

        /**
         * A selector that finds [node], and only it, for [tool]; null when there is none. A label holding one of the
         * [examples] comes before everything else, even [given] (the caller's own selector): a resource id can be
         * unique just because the list has a single row today, and would then pick the wrong row later.
         */
        fun selectorFor(
            windows: List<WindowData>,
            node: AccessibilityNodeData,
            tool: String,
            examples: Map<String, String>,
            given: ActionSelector?,
        ): ActionSelector? {
            val inside = if (tool in TOOLS_NAMED_BY_LABEL_INSIDE) descendants(node) else emptyList()
            val named = (listOf(node) + inside).flatMap(::labels)
            val withExample = named.filter { label -> examples.values.any { it in label.value } }
            val candidates =
                withExample.ifEmpty {
                    listOfNotNull(given) + resourceId(node) + labels(node) +
                        inside.flatMap(::labels) + inside.flatMap(::resourceId) +
                        // The only text field on screen is found as such
                        fieldClass(node)
                }
            return candidates.firstOrNull { selector ->
                val match = matches(windows, selector, tool).singleOrNull() ?: return@firstOrNull false
                tool == TAP_NODE || actedOn(windows, match.id, tool)?.id == node.id
            }
        }

        private fun labels(node: AccessibilityNodeData): List<ActionSelector> =
            listOfNotNull(
                node.contentDescription?.takeIf { it.isNotBlank() }?.let { ActionSelector("content_desc", it) },
                // What an editable field holds is its value, not its name
                node.text?.takeIf { it.isNotBlank() && !node.editable }?.let { ActionSelector("text", it) },
            )

        private fun resourceId(node: AccessibilityNodeData): List<ActionSelector> =
            listOfNotNull(node.resourceId?.takeIf { it.isNotBlank() }?.let { ActionSelector("resource_id", it) })

        private fun fieldClass(node: AccessibilityNodeData): List<ActionSelector> =
            listOfNotNull(node.className?.takeIf { node.editable }?.let { ActionSelector("class_name", it) })

        private fun descendants(node: AccessibilityNodeData): List<AccessibilityNodeData> =
            node.children.flatMap { listOf(it) + descendants(it) }

        private fun pathTo(
            node: AccessibilityNodeData,
            nodeId: String,
        ): List<AccessibilityNodeData>? =
            if (node.id == nodeId) {
                listOf(node)
            } else {
                node.children.firstNotNullOfOrNull { pathTo(it, nodeId) }?.let { listOf(node) + it }
            }

        private companion object {
            const val CLICK_NODE = "click_node"
            const val LONG_CLICK_NODE = "long_click_node"
            const val TAP_NODE = "tap_node"
            val TOOLS_NAMED_BY_LABEL_INSIDE = setOf(CLICK_NODE, LONG_CLICK_NODE, TAP_NODE)
        }
    }
