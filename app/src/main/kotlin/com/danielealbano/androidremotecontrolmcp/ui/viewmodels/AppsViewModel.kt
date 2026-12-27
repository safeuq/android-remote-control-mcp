package com.danielealbano.androidremotecontrolmcp.ui.viewmodels

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.di.IoDispatcher
import com.danielealbano.androidremotecontrolmcp.mcp.McpToolException
import com.danielealbano.androidremotecontrolmcp.services.actions.ActionFile
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedAction
import com.danielealbano.androidremotecontrolmcp.services.actions.LearnedActionStore
import com.danielealbano.androidremotecontrolmcp.services.apps.AppIconCache
import com.danielealbano.androidremotecontrolmcp.utils.UiText
import com.danielealbano.androidremotecontrolmcp.utils.pluralText
import com.danielealbano.androidremotecontrolmcp.utils.uiText
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

/** An action as the Apps tab shows it: [isOn] is its own switch, [isReplaced] that an import would replace it. */
data class ActionEntry(
    val action: LearnedAction,
    val isOn: Boolean,
    val isReplaced: Boolean = false,
)

/** An app and its actions as the Apps tab shows them: [isOn] is the switch for all of them. */
data class AppEntry(
    val packageId: String,
    val name: String,
    val icon: Bitmap?,
    val isInstalled: Boolean,
    val isOn: Boolean,
    val isOpened: Boolean,
    val actions: List<ActionEntry>,
)

/**
 * What the Apps tab shows. [selection] is null when nothing is being selected, [importCount] is the number of actions
 * in the file being imported or null, [opened] is the action whose page is open.
 */
data class AppsUiState(
    val apps: List<AppEntry> = emptyList(),
    val isLoading: Boolean = false,
    val isUnreadable: Boolean = false,
    val selection: ActionSelection? = null,
    val importCount: Int? = null,
    val opened: ActionEntry? = null,
) {
    val names: Set<String> get() = apps.flatMapTo(LinkedHashSet()) { app -> app.actions.map { it.action.name } }

    /** The selected actions that still exist. */
    val selected: Set<String> get() = names.intersect(selection?.picked.orEmpty())

    /** The rows on screen, from top to bottom. */
    val rows: List<SelectableRow>
        get() =
            apps.flatMap { app ->
                val actions = app.actions.map { SelectableRow(it.action.name, listOf(it.action.name)) }
                listOf(SelectableRow(app.packageId, actions.map { it.key }, app.isOpened)) +
                    if (app.isOpened) actions else emptyList()
            }
}

/** Backs the Apps tab: the learned actions by app, their switches, and deleting, exporting and importing them. */
@HiltViewModel
@Suppress("TooManyFunctions")
class AppsViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val store: LearnedActionStore,
        private val appIcons: AppIconCache,
        @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    ) : ViewModel() {
        /** Null in place of the actions when one of them cannot be read. */
        private class Saved(
            val actions: List<LearnedAction>?,
            val off: Set<String>,
        )

        private data class View(
            val openedApps: Set<String> = emptySet(),
            val openedAction: String? = null,
            val selection: ActionSelection? = null,
            val importing: List<LearnedAction>? = null,
        )

        private val view = MutableStateFlow(View())
        private val saved = store.changes.map { read() }

        val state: StateFlow<AppsUiState> =
            combine(saved, view, ::stateOf)
                .flowOn(ioDispatcher)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(FLOW_TIMEOUT_MS), AppsUiState(isLoading = true))

        private val _messages = Channel<UiText>(Channel.BUFFERED)
        val messages: Flow<UiText> = _messages.receiveAsFlow()

        private fun read(): Saved =
            try {
                Saved(store.list(), store.switchedOff())
            } catch (_: McpToolException.InternalError) {
                Saved(null, emptySet())
            }

        private fun stateOf(
            saved: Saved,
            view: View,
        ): AppsUiState {
            val savedNames = saved.actions.orEmpty().mapTo(mutableSetOf()) { it.name }
            val shown = view.importing ?: saved.actions.orEmpty()
            val entries =
                shown.map { action ->
                    ActionEntry(action, action.name !in saved.off, view.importing != null && action.name in savedNames)
                }
            val apps =
                entries
                    .groupBy { it.action.packageId }
                    .map { (packageId, actions) ->
                        AppEntry(
                            packageId = packageId,
                            name = appIcons.nameOf(packageId),
                            icon = appIcons.load(packageId),
                            isInstalled = appIcons.isInstalled(packageId),
                            isOn = packageId !in saved.off,
                            isOpened = packageId in view.openedApps,
                            actions = actions,
                        )
                    }.sortedBy { it.name.lowercase() }
            return AppsUiState(
                apps = apps,
                isUnreadable = saved.actions == null && view.importing == null,
                selection = view.selection,
                importCount = view.importing?.size,
                opened = entries.firstOrNull { it.action.name == view.openedAction },
            )
        }

        fun toggleApp(packageId: String) =
            view.update {
                val opened = if (packageId in it.openedApps) it.openedApps - packageId else it.openedApps + packageId
                it.copy(openedApps = opened)
            }

        fun openAction(name: String) = view.update { it.copy(openedAction = name) }

        fun closeAction() = view.update { it.copy(openedAction = null) }

        /** Switches an action, by its name, or all of an app, by its package name, on or off for agents. */
        fun setOn(
            name: String,
            on: Boolean,
        ) {
            changeStore { store.setOn(setOf(name), on) }
        }

        fun startSelecting() = view.update { it.copy(selection = ActionSelection()) }

        /** Ends the selection, and with it the import it is for. */
        fun stopSelecting() = view.update { it.copy(selection = null, importing = null) }

        fun toggleSelected(key: String) {
            val row = state.value.rows.firstOrNull { it.key == key } ?: return
            view.update { it.copy(selection = it.selection?.toggled(row)) }
        }

        /** Starts a selection with the row [key], or adds every row from the last selected one to it. */
        fun selectTo(key: String) {
            val rows = state.value.rows
            view.update { it.copy(selection = (it.selection ?: ActionSelection()).extendedTo(key, rows)) }
        }

        fun selectAll() {
            val names = state.value.names
            view.update { it.copy(selection = it.selection?.copy(picked = names)) }
        }

        fun unselectAll() = view.update { it.copy(selection = it.selection?.let { ActionSelection() }) }

        fun delete(names: Set<String>) {
            closeAction()
            stopSelecting()
            changeStore {
                val deleted = names.count(store::delete)
                _messages.send(pluralText(R.plurals.apps_deleted, deleted, deleted))
            }
        }

        /** Writes the selected actions to [target], the file the user chose. */
        fun export(target: Uri) {
            val names = state.value.selected
            changeStore {
                val actions = store.list().filter { it.name in names }
                val written =
                    actions.isNotEmpty() &&
                        context.contentResolver.openOutputStream(target, "wt")?.use {
                            it.write(ActionFile.encode(actions).toByteArray())
                        } != null
                if (written) {
                    stopSelecting()
                    _messages.send(pluralText(R.plurals.apps_exported, actions.size, actions.size))
                } else {
                    _messages.send(uiText(R.string.apps_file_failed))
                }
            }
        }

        /** Shows the actions in [source] to choose from; those already saved start unselected. */
        fun readImport(source: Uri) {
            changeStore {
                val bytes =
                    context.contentResolver.openInputStream(source)?.use { it.readNBytes(MAX_IMPORT_BYTES + 1) }
                        ?: throw IOException("The file cannot be opened")
                val actions = if (bytes.size <= MAX_IMPORT_BYTES) ActionFile.decode(bytes.decodeToString()) else null
                if (actions == null) {
                    _messages.send(uiText(R.string.apps_import_invalid))
                    return@changeStore
                }
                val savedNames = store.list().mapTo(mutableSetOf()) { it.name }
                view.update {
                    View(
                        openedApps = it.openedApps + actions.map { action -> action.packageId },
                        selection = ActionSelection(actions.map { action -> action.name }.toSet() - savedNames),
                        importing = actions,
                    )
                }
            }
        }

        /** Saves the selected actions of the file, switched off until the user has looked at them. */
        fun import() {
            val names = state.value.selected
            val actions = view.value.importing?.filter { it.name in names } ?: return
            stopSelecting()
            changeStore {
                store.setOn(names, false)
                actions.forEach(store::save)
                _messages.send(pluralText(R.plurals.apps_imported, actions.size, actions.size))
            }
        }

        private fun changeStore(change: suspend () -> Unit) {
            viewModelScope.launch(ioDispatcher) {
                try {
                    change()
                } catch (_: IOException) {
                    _messages.send(uiText(R.string.apps_file_failed))
                } catch (_: SecurityException) {
                    // The other app took back access to the file
                    _messages.send(uiText(R.string.apps_file_failed))
                } catch (_: McpToolException.InternalError) {
                    _messages.send(uiText(R.string.apps_unreadable))
                }
            }
        }

        private companion object {
            const val FLOW_TIMEOUT_MS = 5_000L
            const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
        }
    }
