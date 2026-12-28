package com.undeadliner.secret.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.undeadliner.secret.BuildConfig
import com.undeadliner.secret.R
import com.undeadliner.secret.device.AppSettings

private const val MINUTE = 60

@Composable
private fun durationOf(seconds: Int): String =
    if (seconds < MINUTE) {
        pluralStringResource(R.plurals.seconds, seconds, seconds)
    } else {
        pluralStringResource(R.plurals.minutes, seconds / MINUTE, seconds / MINUTE)
    }

@Composable
private fun LockChoice(seconds: Int, isChosen: Boolean, onChoose: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(isChosen, role = Role.RadioButton, onClick = onChoose),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = isChosen, onClick = null)
        Text(durationOf(seconds), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ScreenshotSwitch(isOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(isOn, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.block_screenshots), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.block_screenshots_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = isOn, onCheckedChange = null)
    }
}

/** The way to the requests and their history when nothing waits. */
@Composable
private fun RequestsRow(waiting: Int, onOpen: () -> Unit) {
    FilledTonalButton(onClick = onOpen, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        Glyph(R.drawable.ic_bell, Modifier.padding(end = 8.dp).size(20.dp))
        Text(if (waiting == 0) stringResource(R.string.requests) else pluralStringResource(R.plurals.banner_requests, waiting, waiting))
    }
}

@Composable
fun SettingsScreen(
    settings: AppSettings,
    waiting: Int,
    onRequests: () -> Unit,
    onBack: () -> Unit,
    onDisconnect: () -> Unit,
    news: @Composable () -> Unit,
    devices: @Composable () -> Unit,
) {
    val lockAfter by settings.lockAfterSeconds.collectAsStateWithLifecycle()
    val blocksScreenshots by settings.blocksScreenshots.collectAsStateWithLifecycle()
    var isLeaving by remember { mutableStateOf(false) }
    Page(stringResource(R.string.settings), onBack) { inner ->
        ScrollingColumn(inner) {
            news()
            RequestsRow(waiting, onRequests)
            Section(R.string.lock_after)
            Column(Modifier.selectableGroup()) {
                AppSettings.LOCK_CHOICES.forEach { LockChoice(it, it == lockAfter) { settings.lockAfter(it) } }
            }
            ScreenshotSwitch(blocksScreenshots, settings::blockScreenshots)
            devices()
            HorizontalDivider()
            OutlinedButton(onClick = { isLeaving = true }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.disconnect), color = MaterialTheme.colorScheme.error)
            }
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (isLeaving) {
        ConfirmDialog(
            title = stringResource(R.string.disconnect_title),
            text = stringResource(R.string.disconnect_text),
            yes = R.string.disconnect_yes,
            no = R.string.cancel,
            onYes = onDisconnect,
            onNo = { isLeaving = false },
        )
    }
}
