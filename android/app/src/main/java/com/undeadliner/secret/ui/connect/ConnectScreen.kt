package com.undeadliner.secret.ui.connect

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.ConnectStep
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.crypto.parseRecoveryKey
import com.undeadliner.secret.pairing.WayIn
import com.undeadliner.secret.pairing.parsePairingCode
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn

private enum class Way { Choosing, Scanning, Typing, Paper }

private val BUTTON = Modifier.fillMaxWidth().heightIn(min = 56.dp)

@Composable
fun ConnectScreen(state: AppState.Connect, onConnect: (WayIn) -> Unit, onCancel: () -> Unit) {
    var way by remember { mutableStateOf(Way.Choosing) }
    val isBusy = state.step != ConnectStep.Choosing
    BackHandler(enabled = isBusy || way != Way.Choosing) { if (isBusy) onCancel() else way = Way.Choosing }
    when {
        isBusy -> Waiting(state.step, onCancel)
        way == Way.Scanning -> ScanScreen(
            onCode = { way = Way.Choosing; onConnect(WayIn.Code(it)) },
            onType = { way = Way.Typing },
            onBack = { way = Way.Choosing },
        )
        way == Way.Typing -> TypeScreen(
            words = TypeWords(R.string.code_title, R.string.code_hint, R.string.code_field, Notice.NotACode),
            parse = { text -> parsePairingCode(text)?.let(WayIn::Code) },
            onDone = { way = Way.Choosing; onConnect(it) },
            onBack = { way = Way.Choosing },
        )
        way == Way.Paper -> TypeScreen(
            words = TypeWords(R.string.paper_title, R.string.paper_hint, R.string.paper_field, Notice.NotAKey),
            parse = { text -> parseRecoveryKey(text)?.let(WayIn::Paper) },
            onDone = { way = Way.Choosing; onConnect(it) },
            onBack = { way = Way.Choosing },
        )
        else -> Choices(state.notice) { way = it }
    }
}

@Composable
private fun Choices(notice: Notice?, onChoose: (Way) -> Unit) {
    Page(stringResource(R.string.connect_title)) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(notice)
            Box(
                Modifier.padding(vertical = 24.dp).size(112.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).align(Alignment.CenterHorizontally),
                contentAlignment = Alignment.Center,
            ) { Glyph(R.drawable.ic_key, Modifier.size(56.dp)) }
            Text(stringResource(R.string.connect_how), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = { onChoose(Way.Scanning) }, modifier = BUTTON) {
                Glyph(R.drawable.ic_scan, Modifier.padding(end = 8.dp).size(24.dp))
                Text(stringResource(R.string.connect_scan))
            }
            FilledTonalButton(onClick = { onChoose(Way.Typing) }, modifier = BUTTON) { Text(stringResource(R.string.connect_type), textAlign = TextAlign.Center) }
            TextButton(onClick = { onChoose(Way.Paper) }, modifier = BUTTON) { Text(stringResource(R.string.connect_paper), textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun Waiting(step: ConnectStep, onCancel: () -> Unit) {
    val isSigningIn = step == ConnectStep.SigningIn
    Page(stringResource(R.string.connect_title)) { inner ->
        ScrollingColumn(inner) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Text(
                    stringResource(if (isSigningIn) R.string.signing_in else R.string.connecting),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center,
                )
                if (isSigningIn) {
                    Text(stringResource(R.string.signing_in_how), textAlign = TextAlign.Center)
                }
            }
            TextButton(onClick = onCancel, modifier = BUTTON) { Text(stringResource(R.string.cancel)) }
        }
    }
}
