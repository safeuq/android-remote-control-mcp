@file:Suppress("FunctionNaming")

package com.danielealbano.androidremotecontrolmcp.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.data.repository.PairedComputer
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarBackButton
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarTitle
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.ApprovedComputersViewModel
import java.util.Date

/** The computers the user approved for Auto-discovery, each of which can be removed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApprovedComputersScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ApprovedComputersViewModel = hiltViewModel(),
) {
    val computers by viewModel.computers.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf<PairedComputer?>(null) }

    removing?.let { computer ->
        RemoveComputerDialog(
            name = computer.name,
            onRemove = {
                removing = null
                viewModel.remove(computer.id)
            },
            onDismiss = { removing = null },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { TopBarTitle(stringResource(R.string.approved_computers_title)) },
            navigationIcon = { TopBarBackButton(onClick = onBack) },
            windowInsets = WindowInsets(0),
        )
        if (computers.isEmpty()) {
            Text(
                text = stringResource(R.string.approved_computers_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(computers, key = { it.id }) { computer ->
                    ComputerRow(computer = computer, onRemove = { removing = computer })
                }
            }
        }
    }
}

@Composable
private fun ComputerRow(
    computer: PairedComputer,
    onRemove: () -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) { clientDateFormat(locale) }
    ListItem(
        headlineContent = { Text(computer.name) },
        supportingContent = {
            Column {
                Text(stringResource(R.string.oauth_clients_created, dateFormat.format(Date(computer.createdAtMs))))
                Text(stringResource(R.string.oauth_clients_last_used, dateFormat.format(Date(computer.lastUsedAtMs))))
            }
        },
        trailingContent = {
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Default.Delete,
                    contentDescription = stringResource(R.string.approved_computers_remove_named, computer.name),
                )
            }
        },
    )
}

@Composable
private fun RemoveComputerDialog(
    name: String,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.approved_computers_remove_title, name)) },
        text = { Text(stringResource(R.string.approved_computers_remove_body)) },
        confirmButton = {
            TextButton(onClick = onRemove) { Text(stringResource(R.string.approved_computers_remove_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.oauth_clients_revoke_cancel)) }
        },
    )
}
