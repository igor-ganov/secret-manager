package com.undeadliner.secret.ui.requests

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.approval.Computer
import com.undeadliner.secret.approval.Waiting
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn

/** A computer that wants to be connected; after the finger, the code that proves both hold the same link key. */
@Composable
internal fun NewComputerScreen(
    computer: Waiting.NewComputer,
    decision: Decision,
    onAnswer: suspend (Work) -> Notice?,
    onRefuse: () -> Unit,
    onBack: () -> Unit,
) {
    var isConnected by remember { mutableStateOf(false) }
    if (isConnected) {
        ConnectedScreen(computer, rememberDecision(onAnswer), onBack)
        return
    }
    RequestPage(computer, decision, stringResource(R.string.connect_computer), true, { decision.make({ connect(computer) }) { isConnected = true } }, onRefuse, onBack) {
        CodeToCompare(R.string.computer_code, computer.fingerprint, R.string.computer_code_hint)
        Text(stringResource(R.string.computer_may))
    }
}

@Composable
private fun ConnectedScreen(computer: Waiting.NewComputer, decision: Decision, onBack: () -> Unit) {
    val disconnect = { decision.make({ disconnect(Computer(computer.id, computer.label, computer.since, computer.check)) }, onBack) }
    BackHandler(onBack = onBack)
    Page(stringResource(R.string.connected_title), onBack) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(decision.notice)
            Fact(R.string.field_computer, shown(computer.label))
            CodeToCompare(R.string.connected_code, computer.check, R.string.connected_hint)
            Button(onClick = onBack, enabled = !decision.isBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(stringResource(R.string.connected_same)) }
            OutlinedButton(onClick = disconnect, enabled = !decision.isBusy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.connected_differs), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}
