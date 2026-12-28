package com.undeadliner.secret.ui.requests

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.undeadliner.secret.R
import com.undeadliner.secret.approval.shown
import com.undeadliner.secret.ui.Glyph
import com.undeadliner.secret.ui.Page
import com.undeadliner.secret.ui.SCREEN_PADDING
import com.undeadliner.secret.ui.entries.groupName
import com.undeadliner.secret.ui.entries.iconOf
import com.undeadliner.secret.vault.OpenedEntry
import com.undeadliner.secret.vault.VaultEntry
import com.undeadliner.secret.vault.search

/** The owner says which entry is meant. The search starts empty: a filled one would already be a guess. */
@Composable
internal fun PickEntry(asked: String, entries: List<OpenedEntry>, onPick: (String) -> Unit, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val found = remember(entries, query) { search(entries, query, null).sortedBy { it.entry.name.lowercase() } }
    BackHandler(onBack = onBack)
    Page(stringResource(R.string.request_choose), onBack) { inner ->
        LazyColumn(Modifier.fillMaxSize().padding(inner).consumeWindowInsets(inner).imePadding()) {
            item(key = "asked") {
                Column(Modifier.padding(horizontal = SCREEN_PADDING, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Fact(R.string.request_asked_name, shown(asked))
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.search)) }, leadingIcon = { Glyph(R.drawable.ic_search) }, singleLine = true)
                }
            }
            items(found, key = OpenedEntry::entryId) { PickRow(it.entry) { onPick(it.entryId) } }
            if (found.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.nothing_found), Modifier.padding(SCREEN_PADDING).semantics { liveRegion = LiveRegionMode.Polite }) }
            }
        }
    }
}

@Composable
private fun PickRow(entry: VaultEntry, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onPick).heightIn(min = 64.dp).padding(horizontal = SCREEN_PADDING, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Glyph(iconOf(entry.kind), Modifier.size(24.dp))
        Column {
            Text(shown(entry.name), style = MaterialTheme.typography.bodyLarge)
            listOf(entry.login.orEmpty(), entry.description, groupName(entry.group)).filter(String::isNotEmpty).take(2).joinToString(" · ") { shown(it) }.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
