@file:Suppress("FunctionNaming", "TooManyFunctions")

package com.danielealbano.androidremotecontrolmcp.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Deselect
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedAction
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarTitle
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.ActionEntry
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.AppEntry
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.AppsUiState
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.AppsViewModel

/** The Apps tab: the learned actions under their apps, and the page of the action that is open. */
@Composable
fun AppsScreen(
    modifier: Modifier = Modifier,
    viewModel: AppsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel, resources) {
        viewModel.messages.collect { snackbarHostState.showSnackbar(it.resolve(resources)) }
    }
    var isAskingToDelete by rememberSaveable { mutableStateOf(false) }
    val opened = state.opened
    val doomed = opened?.let { setOf(it.action.name) } ?: state.selected

    BackHandler(enabled = state.selection != null, onBack = viewModel::stopSelecting)
    BackHandler(enabled = opened != null, onBack = viewModel::closeAction)

    if (isAskingToDelete && doomed.isNotEmpty()) {
        DeleteActionsDialog(
            doomed =
                state.apps
                    .flatMap { it.actions }
                    .map { it.action }
                    .filter { it.name in doomed },
            onDelete = {
                isAskingToDelete = false
                viewModel.delete(doomed)
            },
            onDismiss = { isAskingToDelete = false },
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        if (opened != null) {
            ActionScreen(
                entry = opened,
                isAppOn = state.apps.first { it.packageId == opened.action.packageId }.isOn,
                onSetOn = { viewModel.setOn(opened.action.name, it) },
                onDelete = { isAskingToDelete = true },
                onBack = viewModel::closeAction,
            )
        } else {
            AppsList(state = state, viewModel = viewModel, onDelete = { isAskingToDelete = true })
        }
        SnackbarHost(hostState = snackbarHostState, modifier = Modifier.align(Alignment.BottomCenter))
    }
}

@Composable
private fun AppsList(
    state: AppsUiState,
    viewModel: AppsViewModel,
    onDelete: () -> Unit,
) {
    val exportLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { target: Uri? ->
            target?.let(viewModel::export)
        }
    val importLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { source: Uri? ->
            source?.let(viewModel::readImport)
        }
    // Any type, because file managers do not agree on the one of a JSON file
    val pickImport = { importLauncher.launch(arrayOf("*/*")) }

    Column(modifier = Modifier.fillMaxSize()) {
        if (state.selection == null) {
            AppsTopBar(
                canExport = state.apps.isNotEmpty(),
                onExport = viewModel::startSelecting,
                onImport = pickImport,
            )
        } else {
            SelectionTopBar(
                state = state,
                viewModel = viewModel,
                onDelete = onDelete,
                onExport = { exportLauncher.launch(EXPORT_FILE_NAME) },
            )
        }
        when {
            state.isLoading -> Unit
            state.isUnreadable -> IntroText(stringResource(R.string.apps_unreadable))
            state.apps.isEmpty() -> NoActions(onImport = pickImport)
            else -> AppRows(state = state, viewModel = viewModel)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppsTopBar(
    canExport: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    var isMenuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = { TopBarTitle(stringResource(R.string.tab_apps)) },
        actions = {
            Box {
                BarButton(Icons.Default.MoreVert, stringResource(R.string.apps_more_options)) { isMenuOpen = true }
                DropdownMenu(expanded = isMenuOpen, onDismissRequest = { isMenuOpen = false }) {
                    if (canExport) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.apps_export_actions)) },
                            onClick = {
                                isMenuOpen = false
                                onExport()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.apps_import_actions)) },
                        onClick = {
                            isMenuOpen = false
                            onImport()
                        },
                    )
                }
            }
        },
        windowInsets = WindowInsets(0),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    state: AppsUiState,
    viewModel: AppsViewModel,
    onDelete: () -> Unit,
    onExport: () -> Unit,
) {
    val count = state.selected.size
    val isAny = count > 0
    TopAppBar(
        title = { TopBarTitle(pluralStringResource(R.plurals.apps_selected, count, count)) },
        navigationIcon = {
            BarButton(
                Icons.Default.Close,
                stringResource(R.string.apps_stop_selecting),
                onClick = viewModel::stopSelecting,
            )
        },
        actions = {
            BarButton(
                Icons.Default.SelectAll,
                stringResource(R.string.apps_select_all),
                isEnabled = count < state.names.size,
                onClick = viewModel::selectAll,
            )
            BarButton(Icons.Default.Deselect, stringResource(R.string.apps_unselect_all), isAny, viewModel::unselectAll)
            if (state.importCount == null) {
                BarButton(Icons.Default.Delete, stringResource(R.string.apps_delete), isAny, onDelete)
                BarButton(Icons.Default.FileUpload, stringResource(R.string.apps_export), isAny, onExport)
            } else {
                BarButton(Icons.Default.FileDownload, stringResource(R.string.apps_import), isAny, viewModel::import)
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        windowInsets = WindowInsets(0),
    )
}

@Composable
private fun BarButton(
    icon: ImageVector,
    label: String,
    isEnabled: Boolean = true,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, enabled = isEnabled) { Icon(icon, contentDescription = label) }
}

@Composable
private fun AppRows(
    state: AppsUiState,
    viewModel: AppsViewModel,
) {
    val selected = state.selected.takeIf { state.selection != null }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            val count = state.importCount
            IntroText(
                if (count == null) {
                    stringResource(R.string.apps_intro)
                } else {
                    pluralStringResource(R.plurals.apps_import_intro, count, count)
                },
            )
        }
        state.apps.forEach { app ->
            item(key = app.packageId) { AppRow(app, selected, viewModel) }
            if (app.isOpened) {
                items(app.actions, key = { it.action.name }) { entry ->
                    ActionRow(entry, app.isOn, selected?.contains(entry.action.name), viewModel)
                }
            }
        }
    }
}

@Composable
private fun IntroText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** [selected] holds the selected actions, null when nothing is being selected. */
@Composable
private fun AppRow(
    app: AppEntry,
    selected: Set<String>?,
    viewModel: AppsViewModel,
) {
    val count = app.actions.size
    val picked = app.actions.count { it.action.name in selected.orEmpty() }
    ListRow(
        isPicked = selected != null && picked == count,
        onClick = {
            if (selected == null) viewModel.toggleApp(app.packageId) else viewModel.toggleSelected(app.packageId)
        },
        onLongClick = { viewModel.selectTo(app.packageId) },
        minimumHeight = 80,
    ) {
        AppIcon(app)
        Column(modifier = Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = summaryOf(app, selected?.let { picked }),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        BarButton(
            icon = if (app.isOpened) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
            label =
                stringResource(
                    if (app.isOpened) R.string.apps_hide_actions else R.string.apps_show_actions,
                    app.name,
                ),
        ) { viewModel.toggleApp(app.packageId) }
        val label = stringResource(R.string.apps_expose_app, app.name)
        if (selected == null) {
            Switch(
                checked = app.isOn,
                onCheckedChange = { viewModel.setOn(app.packageId, it) },
                modifier = Modifier.semantics { contentDescription = label },
            )
        } else {
            val selectLabel = stringResource(R.string.apps_select_named, app.name)
            TriStateCheckbox(
                state =
                    when (picked) {
                        0 -> ToggleableState.Off
                        count -> ToggleableState.On
                        else -> ToggleableState.Indeterminate
                    },
                onClick = { viewModel.toggleSelected(app.packageId) },
                modifier = Modifier.semantics { contentDescription = selectLabel },
            )
        }
    }
}

/** The line under the name of [app]; [picked] is the number of its selected actions, null when not selecting. */
@Composable
private fun summaryOf(
    app: AppEntry,
    picked: Int?,
): String {
    val count = app.actions.size
    val off = if (app.isOn) app.actions.count { !it.isOn } else count
    return when {
        picked != null -> pluralStringResource(R.plurals.apps_selected_of, count, picked, count)
        !app.isInstalled -> pluralStringResource(R.plurals.apps_action_count_not_installed, count, count)
        off == 0 -> pluralStringResource(R.plurals.apps_action_count, count, count)
        off == count -> pluralStringResource(R.plurals.apps_action_count_off, count, count)
        else -> pluralStringResource(R.plurals.apps_action_count_some_off, count, count, off)
    }
}

/** [isPicked] is null when nothing is being selected. */
@Composable
private fun ActionRow(
    entry: ActionEntry,
    isAppOn: Boolean,
    isPicked: Boolean?,
    viewModel: AppsViewModel,
) {
    val name = entry.action.name
    val title = titleOf(entry.action)
    ListRow(
        isPicked = isPicked == true,
        onClick = { if (isPicked == null) viewModel.openAction(name) else viewModel.toggleSelected(name) },
        onLongClick = { viewModel.selectTo(name) },
        minimumHeight = 72,
        modifier = Modifier.padding(start = 16.dp),
    ) {
        Column(modifier = Modifier.weight(1f).padding(vertical = 8.dp)) {
            ActionTitle(entry.action)
            Text(
                text =
                    if (entry.isReplaced) stringResource(R.string.apps_import_replaces) else entry.action.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (isPicked == null) {
            ActionSwitch(entry, isAppOn) { viewModel.setOn(name, it) }
        } else {
            val label = stringResource(R.string.apps_select_named, title)
            Checkbox(
                checked = isPicked,
                onCheckedChange = { viewModel.toggleSelected(name) },
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
    }
}

@Composable
private fun ListRow(
    isPicked: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    minimumHeight: Int,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Surface(
        color = if (isPicked) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(
                        onLongClickLabel = stringResource(R.string.apps_select),
                        onLongClick = onLongClick,
                        onClick = onClick,
                    ).heightIn(min = minimumHeight.dp)
                    .then(modifier)
                    .padding(horizontal = 16.dp),
            content = content,
        )
    }
}

@Composable
private fun AppIcon(app: AppEntry) {
    if (app.icon != null) {
        val icon = remember(app.icon) { app.icon.asImageBitmap() }
        Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(40.dp))
    } else {
        Icon(
            Icons.Default.Apps,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(40.dp),
        )
    }
}

@Composable
private fun NoActions(onImport: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        modifier = Modifier.fillMaxSize().padding(32.dp),
    ) {
        Text(stringResource(R.string.apps_empty_title), style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(R.string.apps_empty_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onImport) { Text(stringResource(R.string.apps_import_actions)) }
    }
}

@Composable
private fun DeleteActionsDialog(
    doomed: List<LearnedAction>,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val single = doomed.singleOrNull()
    val title = single?.title
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                when {
                    single == null -> pluralStringResource(R.plurals.apps_delete_title, doomed.size, doomed.size)
                    title == null -> stringResource(R.string.apps_delete_title_untitled, single.name)
                    else -> stringResource(R.string.apps_delete_title_named, title)
                },
            )
        },
        text = {
            Text(
                if (single == null) {
                    stringResource(R.string.apps_delete_body)
                } else {
                    stringResource(R.string.apps_delete_body_one)
                },
            )
        },
        confirmButton = { TextButton(onClick = onDelete) { Text(stringResource(R.string.apps_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.apps_delete_cancel)) } },
    )
}

@Composable
internal fun titleOf(action: LearnedAction): String = action.title ?: stringResource(R.string.apps_untitled)

/** The title of [action], in grey italics when it has none so that it does not read as a name. */
@Composable
internal fun ActionTitle(
    action: LearnedAction,
    modifier: Modifier = Modifier,
) {
    Text(
        text = titleOf(action),
        modifier = modifier,
        color = if (action.title == null) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
        fontStyle = if (action.title == null) FontStyle.Italic else null,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** The switch of an action, which does nothing while its app is off. */
@Composable
internal fun ActionSwitch(
    entry: ActionEntry,
    isAppOn: Boolean,
    onSetOn: (Boolean) -> Unit,
) {
    val label = stringResource(R.string.apps_expose_action, titleOf(entry.action))
    Switch(
        checked = entry.isOn,
        onCheckedChange = onSetOn,
        enabled = isAppOn,
        modifier = Modifier.semantics { contentDescription = label },
    )
}

private const val EXPORT_FILE_NAME = "app-actions.json"
