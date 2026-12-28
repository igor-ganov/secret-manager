package com.undeadliner.secret.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.Computer
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.push.PushStatus
import com.undeadliner.secret.ui.requests.timeOf
import com.undeadliner.secret.update.pageOf
import com.undeadliner.secret.vault.StoredKey
import kotlinx.coroutines.launch

/** Something the owner may disconnect. */
private data class Removal(val id: String, val label: String, @param:StringRes val text: Int, val work: suspend () -> Notice?)

@Composable
fun DevicesSection(
    computers: List<Computer>,
    devices: List<StoredKey>,
    onAdd: () -> Unit,
    onDisconnect: suspend (Computer) -> Notice?,
    onRemove: suspend (StoredKey) -> Notice?,
) {
    val scope = rememberCoroutineScope()
    var asked by remember { mutableStateOf<Removal?>(null) }
    /* Said next to the row it is about. */
    var failed by remember { mutableStateOf<Pair<String, Notice>?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    Section(R.string.computers)
    if (computers.isEmpty()) {
        Text(stringResource(R.string.computers_none))
    }
    computers.forEach { computer ->
        val warning = stringResource(R.string.computer_not_here).takeIf { !computer.isConfirmedHere }
        DeviceRow(shown(computer.label), timeOf(computer.connectedAt), isBusy, warning) {
            asked = Removal(computer.clientId, shown(computer.label), R.string.remove_computer_text) { onDisconnect(computer) }
        }
        NoticeBanner(failed?.takeIf { it.first == computer.clientId }?.second)
    }
    FilledTonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Glyph(R.drawable.ic_scan, Modifier.padding(end = 8.dp).size(20.dp))
        Text(stringResource(R.string.computer_add))
    }
    Section(R.string.devices)
    Text(stringResource(if (devices.isEmpty()) R.string.devices_none else R.string.devices_text))
    devices.forEach { device ->
        DeviceRow(shown(device.label), null, isBusy) { asked = Removal(device.keyId, shown(device.label), R.string.remove_device_text) { onRemove(device) } }
        NoticeBanner(failed?.takeIf { it.first == device.keyId }?.second)
    }
    asked?.let { removal ->
        ConfirmDialog(
            title = stringResource(R.string.remove_title, removal.label),
            text = stringResource(removal.text),
            yes = R.string.disconnect_yes,
            no = R.string.cancel,
            onYes = {
                asked = null
                isBusy = true
                scope.launch {
                    failed = null
                    failed = removal.work()?.let { removal.id to it }
                    isBusy = false
                }
            },
            onNo = { asked = null },
        )
    }
}

@Composable
private fun DeviceRow(label: String, detail: String?, isBusy: Boolean, warning: String? = null, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(R.drawable.ic_computer, Modifier.size(24.dp))
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            warning?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
        IconAction(R.drawable.ic_delete, stringResource(R.string.remove_device, label), enabled = !isBusy, onClick = onRemove)
    }
}

/** Why a notification may not come. */
@Composable
fun NotificationState(status: PushStatus) {
    val text = when (status) {
        PushStatus.NoPlayServices -> R.string.notify_no_play
        PushStatus.NoServerKey -> R.string.notify_no_key
        PushStatus.Failed -> R.string.notify_failed
        PushStatus.Working -> R.string.notify_working
        PushStatus.On -> R.string.notify_on
    }
    Text(stringResource(text), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
}

@Composable
fun UpdateBanner(version: String?, modifier: Modifier = Modifier) {
    val browser = LocalUriHandler.current
    version?.let {
        Banner(
            text = stringResource(R.string.update_available, it),
            modifier = modifier,
            container = MaterialTheme.colorScheme.secondaryContainer,
            icon = R.drawable.ic_download,
            actionLabel = stringResource(R.string.update_open),
            onAction = { browser.openUri(pageOf(BuildConfig.REPOSITORY, it)) },
        )
    }
}
