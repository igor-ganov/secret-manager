package com.undeadliner.secret.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Notice

private val BUTTON_HEIGHT = 56.dp

@Composable
fun LockedScreen(state: AppState.Locked, onUnlock: () -> Unit, onConnectAgain: () -> Unit) {
    /* The fingerprint is asked for at once; after a refusal the owner presses the button. */
    LaunchedEffect(Unit) { onUnlock() }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Glyph(R.drawable.ic_lock, Modifier.size(64.dp))
        Text(
            stringResource(R.string.locked_title),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            textAlign = TextAlign.Center,
        )
        NoticeBanner(state.notice)
        Button(onClick = onUnlock, enabled = !state.isBusy, modifier = Modifier.fillMaxWidth().heightIn(min = BUTTON_HEIGHT)) {
            Text(stringResource(R.string.unlock))
        }
        if (state.notice == Notice.KeyLost) {
            TextButton(onClick = onConnectAgain) { Text(stringResource(R.string.connect_again)) }
        }
    }
}
