@file:Suppress("FunctionNaming")

package com.danielealbano.androidremotecontrolmcp.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionStep
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedAction
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarBackButton
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.ActionEntry

/** The page of one action: what it does, step by step, and the switch that lets agents use it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActionScreen(
    entry: ActionEntry,
    isAppOn: Boolean,
    onSetOn: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    val action = entry.action
    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = { ActionTitle(action, Modifier.semantics { heading() }) },
            navigationIcon = { TopBarBackButton(onClick = onBack) },
            actions = {
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.apps_delete_this))
                }
            },
            windowInsets = WindowInsets(0),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
        ) {
            Text(action.description, color = MaterialTheme.colorScheme.onSurfaceVariant)
            ExposeCard(entry, isAppOn, onSetOn)
            Heading(R.string.apps_tool_name)
            Text(action.name, fontFamily = FontFamily.Monospace)
            Values(action)
            Heading(R.string.apps_steps)
            action.steps.forEachIndexed { index, step -> StepRow(index + 1, step) }
            Heading(R.string.apps_done_when)
            Highlighted(stringResource(R.string.apps_done_when_shown, marked(action.verify)))
        }
    }
}

@Composable
private fun ExposeCard(
    entry: ActionEntry,
    isAppOn: Boolean,
    onSetOn: (Boolean) -> Unit,
) {
    Card {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(16.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.apps_expose_title), style = MaterialTheme.typography.bodyLarge)
                Text(
                    text = stringResource(if (isAppOn) R.string.apps_expose_body else R.string.apps_expose_app_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ActionSwitch(entry, isAppOn, onSetOn)
        }
    }
}

@Composable
private fun Values(action: LearnedAction) {
    if (action.parameters.isEmpty() && action.options.isEmpty() && action.indexes.isEmpty()) return
    Heading(R.string.apps_values)
    action.parameters.forEach { Highlighted(mark("{$it}")) }
    action.options.forEach { Highlighted(stringResource(R.string.apps_value_option, mark("{$it}"))) }
    action.indexes.forEach { Highlighted(stringResource(R.string.apps_value_index, mark("{$it}"))) }
}

@Composable
private fun StepRow(
    number: Int,
    step: ActionStep,
) {
    Row {
        Text("$number.", modifier = Modifier.widthIn(min = 28.dp))
        Column {
            Highlighted(stepText(step).resolve())
            step.option?.let { Highlighted(stringResource(R.string.apps_step_optional, mark(it))) }
            step.target?.index?.let { Highlighted(stringResource(R.string.apps_step_index, mark(it))) }
        }
    }
}

@Composable
private fun Heading(text: Int) {
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun Highlighted(text: String) {
    val colors = MaterialTheme.colorScheme
    val name = SpanStyle(color = colors.onSecondaryContainer, background = colors.secondaryContainer)
    Text(highlighted(text, name))
}
