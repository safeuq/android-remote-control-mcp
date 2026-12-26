@file:Suppress("FunctionNaming", "LongMethod")

package com.danielealbano.androidremotecontrolmcp.ui.screens.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.danielealbano.androidremotecontrolmcp.R
import com.danielealbano.androidremotecontrolmcp.data.model.BindingAddress
import com.danielealbano.androidremotecontrolmcp.data.model.ServerConfig
import com.danielealbano.androidremotecontrolmcp.data.model.ServerStatus
import com.danielealbano.androidremotecontrolmcp.data.model.toUiText
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarBackButton
import com.danielealbano.androidremotecontrolmcp.ui.components.TopBarTitle
import com.danielealbano.androidremotecontrolmcp.ui.viewmodels.MainViewModel
import com.danielealbano.androidremotecontrolmcp.utils.announcedName
import com.danielealbano.androidremotecontrolmcp.utils.autoStopText
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GeneralSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: MainViewModel = hiltViewModel(),
) {
    val serverConfig by viewModel.serverConfig.collectAsStateWithLifecycle()
    val serverStatus by viewModel.serverStatus.collectAsStateWithLifecycle()
    val portInput by viewModel.portInput.collectAsStateWithLifecycle()
    val portError by viewModel.portError.collectAsStateWithLifecycle()
    val specificBindAddressInput by viewModel.specificBindAddressInput.collectAsStateWithLifecycle()
    val listenerCheck by viewModel.listenerCheck.collectAsStateWithLifecycle()
    val deviceAddresses by viewModel.deviceAddresses.collectAsStateWithLifecycle()
    val deviceNameInput by viewModel.deviceNameInput.collectAsStateWithLifecycle()
    val deviceSlugInput by viewModel.deviceSlugInput.collectAsStateWithLifecycle()
    val deviceSlugError by viewModel.deviceSlugError.collectAsStateWithLifecycle()

    val isEnabled =
        serverStatus !is ServerStatus.Running &&
            serverStatus !is ServerStatus.Starting

    // All networks and a specific IP expose the server beyond the device: both ask for the same confirmation
    var pendingExposedBinding by remember { mutableStateOf<BindingAddress?>(null) }

    pendingExposedBinding?.let { pending ->
        AlertDialog(
            onDismissRequest = { pendingExposedBinding = null },
            title = { Text(stringResource(R.string.network_warning_title)) },
            text = { Text(stringResource(R.string.network_warning_message)) },
            confirmButton = {
                TextButton(onClick = {
                    pendingExposedBinding = null
                    viewModel.updateBindingAddress(pending)
                }) {
                    Text(stringResource(R.string.network_warning_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExposedBinding = null }) {
                    Text(stringResource(R.string.network_warning_cancel))
                }
            },
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        TopAppBar(
            title = { TopBarTitle(stringResource(R.string.settings_general_title)) },
            navigationIcon = { TopBarBackButton(onClick = onBack) },
            windowInsets = WindowInsets(0),
        )
        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
        ) {
            BindingAddressDropdown(
                selected = serverConfig.bindingAddress,
                deviceAddresses = deviceAddresses,
                onSelected = { address ->
                    if (bindingNeedsExposureWarning(address)) {
                        pendingExposedBinding = address
                    } else {
                        viewModel.updateBindingAddress(address)
                    }
                },
                enabled = isEnabled,
            )

            if (serverConfig.bindingAddress == BindingAddress.SPECIFIC) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = specificBindAddressInput,
                    onValueChange = viewModel::updateSpecificBindAddress,
                    label = { Text(stringResource(R.string.config_specific_ip_label)) },
                    isError = listenerCheck.specificAddressError != null,
                    supportingText = listenerCheck.specificAddressError?.let { { Text(it.toUiText().resolve()) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    singleLine = true,
                    enabled = isEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Port Input
            OutlinedTextField(
                value = portInput,
                onValueChange = viewModel::updatePort,
                label = { Text(stringResource(R.string.config_port_label)) },
                isError = portError != null,
                supportingText = portError?.let { { Text(it.resolve()) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                enabled = isEnabled,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Auto-discovery names the device in its announcement, the other options in the tool names
            if (serverConfig.bindingAddress == BindingAddress.AUTO_DISCOVERY) {
                OutlinedTextField(
                    value = deviceNameInput,
                    onValueChange = viewModel::updateDeviceName,
                    label = { Text(stringResource(R.string.config_device_name_label)) },
                    placeholder = { Text(ServerConfig().announcedName()) },
                    singleLine = true,
                    enabled = isEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                OutlinedTextField(
                    value = deviceSlugInput,
                    onValueChange = viewModel::updateDeviceSlug,
                    label = { Text(stringResource(R.string.config_device_slug_label)) },
                    placeholder = { Text(stringResource(R.string.config_device_slug_hint)) },
                    isError = deviceSlugError != null,
                    supportingText = deviceSlugError?.let { { Text(it.resolve()) } },
                    singleLine = true,
                    enabled = isEnabled,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Tool-call Indicator Toggle
            Row(
                modifier =
                    Modifier.fillMaxWidth().toggleable(
                        value = serverConfig.toolCallIndicatorEnabled,
                        enabled = isEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::updateToolCallIndicatorEnabled,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.config_tool_call_indicator_label),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.config_tool_call_indicator_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = serverConfig.toolCallIndicatorEnabled,
                    onCheckedChange = null,
                    enabled = isEnabled,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            ToolCallIndicatorWaitSlider(
                waitSeconds = serverConfig.toolCallIndicatorWaitSeconds,
                onWaitChanged = viewModel::updateToolCallIndicatorWaitSeconds,
                enabled = isEnabled && serverConfig.toolCallIndicatorEnabled,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Auto-Start Toggle
            Row(
                modifier =
                    Modifier.fillMaxWidth().toggleable(
                        value = serverConfig.autoStartOnBoot,
                        enabled = isEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::updateAutoStartOnBoot,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.config_auto_start_label),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = serverConfig.autoStartOnBoot,
                    onCheckedChange = null,
                    enabled = isEnabled,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            AutoStopSlider(
                minutes = serverConfig.autoStopAfterInactivityMinutes,
                onMinutesChanged = viewModel::updateAutoStopAfterInactivityMinutes,
                enabled = isEnabled,
            )

            Spacer(modifier = Modifier.height(16.dp))

            // Hide from Recents Toggle
            Row(
                modifier =
                    Modifier.fillMaxWidth().toggleable(
                        value = serverConfig.hideFromRecents,
                        enabled = isEnabled,
                        role = Role.Switch,
                        onValueChange = viewModel::updateHideFromRecents,
                    ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.config_hide_from_recents_label),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    Text(
                        text = stringResource(R.string.config_hide_from_recents_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = serverConfig.hideFromRecents,
                    onCheckedChange = null,
                    enabled = isEnabled,
                    modifier = Modifier.minimumInteractiveComponentSize(),
                )
            }
        }
    }
}

/** The choice of the address the server listens on, with where that reaches this device right now. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BindingAddressDropdown(
    selected: BindingAddress,
    deviceAddresses: List<String>,
    onSelected: (BindingAddress) -> Unit,
    enabled: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    val listensOnAll = selected.address == BindingAddress.NETWORK.address
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it && enabled }) {
        OutlinedTextField(
            value = stringResource(bindingLabelRes(selected)),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            enabled = enabled,
            label = { Text(stringResource(R.string.config_binding_address_label)) },
            supportingText =
                if (listensOnAll && deviceAddresses.isNotEmpty()) {
                    { Text(stringResource(R.string.config_binding_reachable_at, deviceAddresses.joinToString())) }
                } else {
                    null
                },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            BindingAddress.entries.forEach { address ->
                DropdownMenuItem(
                    text = { Text(stringResource(bindingLabelRes(address))) },
                    onClick = {
                        expanded = false
                        if (address != selected) onSelected(address)
                    },
                )
            }
        }
    }
}

@StringRes
private fun bindingLabelRes(address: BindingAddress): Int =
    when (address) {
        BindingAddress.AUTO_DISCOVERY -> R.string.config_binding_auto_discovery
        BindingAddress.LOCALHOST -> R.string.config_binding_localhost
        BindingAddress.NETWORK -> R.string.config_binding_network
        BindingAddress.SPECIFIC -> R.string.config_binding_specific
    }

private const val TOOL_CALL_INDICATOR_SLIDER_STEP_SECONDS = 5
private const val TOOL_CALL_INDICATOR_SLIDER_STEPS =
    (ServerConfig.MAX_TOOL_CALL_INDICATOR_WAIT_SECONDS - ServerConfig.MIN_TOOL_CALL_INDICATOR_WAIT_SECONDS) /
        TOOL_CALL_INDICATOR_SLIDER_STEP_SECONDS - 1

@Composable
private fun ToolCallIndicatorWaitSlider(
    waitSeconds: Int,
    onWaitChanged: (Int) -> Unit,
    enabled: Boolean,
) {
    // ADB accepts every integer in range. Display its exact value without changing the saved setting.
    var pending by remember(waitSeconds) { mutableStateOf<Int?>(null) }
    val visibleSeconds = pending ?: waitSeconds
    val minSeconds = ServerConfig.MIN_TOOL_CALL_INDICATOR_WAIT_SECONDS.toFloat()
    val maxSeconds = ServerConfig.MAX_TOOL_CALL_INDICATOR_WAIT_SECONDS.toFloat()
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.config_tool_call_indicator_wait_label),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.config_tool_call_indicator_wait_value, visibleSeconds),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    Slider(
        value = visibleSeconds.toFloat(),
        onValueChange = {
            val step = TOOL_CALL_INDICATOR_SLIDER_STEP_SECONDS
            pending = (it / step).roundToInt() * step
        },
        onValueChangeFinished = {
            val selected = pending
            pending = null
            if (enabled && selected != null && selected != waitSeconds) onWaitChanged(selected)
        },
        enabled = enabled,
        valueRange = minSeconds..maxSeconds,
        steps = TOOL_CALL_INDICATOR_SLIDER_STEPS,
        modifier = Modifier.fillMaxWidth(),
    )
    Text(
        text = stringResource(R.string.config_tool_call_indicator_wait_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val MINUTES_PER_HOUR = 60
private const val AUTO_STOP_MAX_HOURS = 24

/** The auto-stop times the slider offers, in minutes: off, 5, 15, 30 and 45 minutes, and 1 to 24 hours. */
internal val AUTO_STOP_CHOICES: List<Int> =
    listOf(ServerConfig.AUTO_STOP_OFF, 5, 15, 30, 45) + (1..AUTO_STOP_MAX_HOURS).map { it * MINUTES_PER_HOUR }

/**
 * The slider position for [minutes]: its own, or for a number of minutes only adb can set the next longer choice, so
 * a server that stops never shows as one that does not.
 */
internal fun autoStopPosition(minutes: Int): Int =
    AUTO_STOP_CHOICES.indexOfFirst { it >= minutes }.takeIf { it >= 0 } ?: AUTO_STOP_CHOICES.lastIndex

@Composable
private fun AutoStopSlider(
    minutes: Int,
    onMinutesChanged: (Int) -> Unit,
    enabled: Boolean,
) {
    // The value adb set is shown as it is, and saved again only once the slider moves
    var pending by remember(minutes) { mutableStateOf<Int?>(null) }
    val label = stringResource(R.string.config_auto_stop_label)
    val value = autoStopText(pending ?: minutes).resolve()
    // The gap keeps a long translated label, which wraps, apart from the value
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(text = value, style = MaterialTheme.typography.bodyLarge)
    }
    Slider(
        value = autoStopPosition(pending ?: minutes).toFloat(),
        onValueChange = { pending = AUTO_STOP_CHOICES[it.roundToInt()] },
        onValueChangeFinished = {
            val selected = pending
            pending = null
            if (enabled && selected != null && selected != minutes) onMinutesChanged(selected)
        },
        enabled = enabled,
        valueRange = 0f..AUTO_STOP_CHOICES.lastIndex.toFloat(),
        steps = AUTO_STOP_CHOICES.size - 2,
        modifier =
            Modifier.fillMaxWidth().semantics {
                contentDescription = label
                stateDescription = value
            },
    )
    Text(
        text = stringResource(R.string.config_auto_stop_description),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Whether choosing [address] asks for the exposure warning first: it exposes the server beyond the device. */
internal fun bindingNeedsExposureWarning(address: BindingAddress): Boolean = address != BindingAddress.LOCALHOST
