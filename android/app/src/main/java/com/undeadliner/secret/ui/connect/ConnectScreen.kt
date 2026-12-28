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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Asked
import com.undeadliner.secret.app.ConnectStep
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.crypto.parseRecoveryKey
import com.undeadliner.secret.pairing.WayIn
import com.undeadliner.secret.pairing.parsePairingCode
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.NoticeBanner
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.ScrollingColumn

private enum class Way { SignIn, Choosing, Scanning, Typing, Paper }

private val BUTTON = Modifier.fillMaxWidth().heightIn(min = 56.dp)

@Composable
fun ConnectScreen(state: AppState.Connect, hasLink: Boolean, onSignIn: () -> Unit, onConnect: (WayIn) -> Unit, onCancel: () -> Unit) {
    var way by remember { mutableStateOf(Way.SignIn) }
    val isBusy = state.step != ConnectStep.Choosing
    val back = { way = if (way == Way.Choosing) Way.SignIn else Way.Choosing }
    BackHandler(enabled = isBusy || way != Way.SignIn) { if (isBusy) onCancel() else back() }
    when {
        isBusy -> Waiting(state, onCancel)
        way == Way.SignIn -> SignIn(state.notice, hasLink, onSignIn) { way = Way.Choosing }
        way == Way.Scanning -> ScanScreen(
            parse = ::parsePairingCode,
            onCode = { way = Way.SignIn; onConnect(WayIn.Code(it)) },
            onType = { way = Way.Typing },
            onBack = { way = Way.Choosing },
        )
        way == Way.Typing -> TypeScreen(
            words = TypeWords(R.string.code_title, R.string.code_hint, R.string.code_field, Notice.NotACode),
            parse = { text -> parsePairingCode(text)?.let(WayIn::Code) },
            onDone = { way = Way.SignIn; onConnect(it) },
            onBack = { way = Way.Choosing },
        )
        way == Way.Paper -> TypeScreen(
            words = TypeWords(R.string.paper_title, R.string.paper_hint, R.string.paper_field, Notice.NotAKey),
            parse = { text -> parseRecoveryKey(text)?.let(WayIn::Paper) },
            onDone = { way = Way.SignIn; onConnect(it) },
            onBack = { way = Way.Choosing },
        )
        else -> Choices(onBack = back) { way = it }
    }
}

@Composable
private fun SignIn(notice: Notice?, hasLink: Boolean, onSignIn: () -> Unit, onOther: () -> Unit) {
    Page(stringResource(R.string.connect_title)) { inner ->
        ScrollingColumn(inner) {
            NoticeBanner(notice)
            if (hasLink) {
                Banner(stringResource(R.string.link_waits), container = MaterialTheme.colorScheme.secondaryContainer, icon = R.drawable.ic_computer)
            }
            Box(
                Modifier.padding(vertical = 24.dp).size(112.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape).align(Alignment.CenterHorizontally),
                contentAlignment = Alignment.Center,
            ) { Glyph(R.drawable.ic_key, Modifier.size(56.dp)) }
            Text(stringResource(R.string.connect_sso), style = MaterialTheme.typography.bodyLarge)
            Button(onClick = onSignIn, modifier = BUTTON) { Text(stringResource(R.string.sign_in)) }
            TextButton(onClick = onOther, modifier = BUTTON) { Text(stringResource(R.string.connect_other), textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun Choices(onBack: () -> Unit, onChoose: (Way) -> Unit) {
    Page(stringResource(R.string.connect_other), onBack = onBack) { inner ->
        ScrollingColumn(inner) {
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

private fun titleOf(state: AppState.Connect): Int = when {
    state.step == ConnectStep.SigningIn -> R.string.signing_in
    state.asked != null -> R.string.asking
    else -> R.string.connecting
}

@Composable
private fun Waiting(state: AppState.Connect, onCancel: () -> Unit) {
    Page(stringResource(R.string.connect_title)) { inner ->
        ScrollingColumn(inner) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 48.dp).semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                CircularProgressIndicator()
                Text(stringResource(titleOf(state)), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                if (state.step == ConnectStep.SigningIn) {
                    Text(stringResource(R.string.signing_in_how), textAlign = TextAlign.Center)
                }
                state.asked?.let { AskedFor(it) }
            }
            TextButton(onClick = onCancel, modifier = BUTTON) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun AskedFor(asked: Asked) {
    Text(stringResource(if (asked.isOffline) R.string.notice_offline else R.string.asking_how), textAlign = TextAlign.Center)
    Text(
        stringResource(R.string.asking_code),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
    Text(asked.fingerprint, style = MaterialTheme.typography.headlineMedium, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center)
}
