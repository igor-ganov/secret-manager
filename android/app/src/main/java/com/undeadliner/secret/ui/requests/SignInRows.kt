package com.undeadliner.secret.ui.requests

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.hostOf
import com.undeadliner.secret.approval.pathOf
import com.undeadliner.secret.ui.RoundIcon

private val SERVICE_HEIGHT = 56.dp

/** The services as one object, and what will happen and what will not. Nothing here can be left out: the program asked for all of it. */
@Composable
fun ServicesList(services: List<String>, modifier: Modifier = Modifier) {
    Column(modifier) {
        Docked(services.map { service -> { shape -> ServiceRow(service, shape) } }, Modifier.padding(bottom = 8.dp))
        TellingRow(R.drawable.ic_fingerprint, stringResource(R.string.sign_in_next), stringResource(R.string.sign_in_next_text))
        TellingRow(R.drawable.ic_lock, stringResource(R.string.sign_in_own), stringResource(R.string.sign_in_own_text))
    }
}

@Composable
private fun ServiceRow(service: String, shape: Shape) {
    Surface(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, shape = shape, color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.heightIn(min = SERVICE_HEIGHT).padding(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundIcon(R.drawable.ic_service)
            Column(Modifier.weight(1f)) {
                Text(hostOf(service), style = MaterialTheme.typography.bodyLarge)
                pathOf(service)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}
