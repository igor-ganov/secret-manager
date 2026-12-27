package com.undeadliner.secret.ui.entries

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.app.AppState
import com.undeadliner.secret.app.Notice
import com.undeadliner.secret.app.Sync
import com.undeadliner.secret.ui.Banner
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.textOf
import java.text.DateFormat
import java.util.Date

/* A state the server should never show is an alarm; a missing network is only news. */
private val ALARMS = setOf(Notice.RolledBack, Notice.Tampered, Notice.Unreadable, Notice.NoVault)

@Composable
fun SyncBanner(state: AppState.Open, onRetry: () -> Unit, onSignIn: () -> Unit) {
    when (val sync = state.sync) {
        Sync.Live -> Unit
        Sync.Working -> stringResource(R.string.working).let { label ->
            LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp).semantics { contentDescription = label })
        }
        is Sync.Stale -> {
            val since = remember(state.syncedAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.syncedAt)) }
            val needsSignIn = sync.why == Notice.SignInNeeded || sync.why == Notice.SignInRefused || sync.why == Notice.SignInTimedOut
            Banner(
                text = stringResource(R.string.stale, stringResource(textOf(sync.why)), since),
                modifier = Modifier.padding(horizontal = SCREEN_PADDING, vertical = 8.dp),
                container = MaterialTheme.colorScheme.run { if (sync.why in ALARMS) errorContainer else tertiaryContainer },
                actionLabel = stringResource(if (needsSignIn) R.string.sign_in else R.string.try_again),
                onAction = if (needsSignIn) onSignIn else onRetry,
            )
        }
    }
}
